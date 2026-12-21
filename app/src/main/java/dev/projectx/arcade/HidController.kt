package dev.projectx.arcade

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Handler
import android.os.Looper

/** One foreground HID registration. The activity checks Nearby devices before starting it. */
@SuppressLint("MissingPermission")
internal class HidController(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val ready: () -> Unit,
    private val incoming: (BluetoothDevice) -> Unit,
    private val failed: (String) -> Unit
) : BluetoothProfile.ServiceListener {
    private val main = Handler(Looper.getMainLooper())
    private var profile: BluetoothHidDevice? = null
    private var closed = false
    var registered = false
        private set
    private var target: BluetoothDevice? = null
    private var approved = false
    private var waitingForHost = false
    private val report = GamepadReport()

    fun start() {
        val requested = runCatching {
            adapter.getProfileProxy(context, this, BluetoothProfile.HID_DEVICE)
        }.getOrDefault(false)
        if (!requested) failed("Bluetooth gamepad mode isn’t available on this device.")
        else main.postDelayed({
            if (!closed && !registered) failed("Couldn’t start gamepad mode. Check Bluetooth or try another phone.")
        }, 8000)
    }

    override fun onServiceConnected(type: Int, proxy: BluetoothProfile) {
        if (closed) {
            adapter.closeProfileProxy(type, proxy)
            return
        }
        val hid = proxy as BluetoothHidDevice
        profile = hid
        val settings = BluetoothHidDeviceAppSdpSettings("BitCaster Pad", "Bluetooth gamepad",
            "BitCaster", BluetoothHidDevice.SUBCLASS2_GAMEPAD, GamepadReport.descriptor)
        val requested = runCatching {
            hid.registerApp(settings, null, null, context.mainExecutor, callbacks)
        }.getOrDefault(false)
        if (!requested) failed("Couldn’t register a gamepad. Close other Bluetooth controller apps and retry.")
    }

    override fun onServiceDisconnected(type: Int) {
        if (!closed) failed("Bluetooth service disconnected.")
    }

    private val callbacks = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (closed) return
            this@HidController.registered = registered
            if (!registered) failed("Gamepad mode stopped. Keep BitCaster open while playing.")
            else ready()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (closed) return
            if (device != target && target != null) {
                if (state == BluetoothProfile.STATE_CONNECTED) runCatching { profile?.disconnect(device) }
                return
            }
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    waitingForHost = false
                    target = device
                    if (!approved) incoming(device)
                }
                BluetoothProfile.STATE_DISCONNECTED -> if (device == target) failed("The other device disconnected.")
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if (closed) return
            runCatching {
                if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && id.toInt() == GamepadReport.ID) {
                    val data = if (approved && device == target) report.bytes() else GamepadReport().bytes()
                    profile?.replyReport(device, type, id, data)
                } else profile?.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
            }
        }
    }

    fun connect(device: BluetoothDevice) {
        target = device
        waitingForHost = true
        if (!runCatching { profile?.connect(device) == true }.getOrDefault(false)) {
            failed("Couldn’t connect. Make sure the other phone is nearby with Bluetooth on.")
        } else main.postDelayed({
            if (!closed && waitingForHost) failed("The host didn’t respond. Check Bluetooth and try again.")
        }, 20_000)
    }

    fun approve(device: BluetoothDevice) {
        if (device != target || closed) return
        approved = true
        neutral()
    }

    fun move(x: Int, y: Int) {
        if (!approved) return
        report.move(x, y)
    }

    fun button(code: Int, down: Boolean) {
        if (!approved) return
        report.button(code, down)
    }

    private val retry = Runnable { reports.retry() }
    private val reports: HidReports = HidReports(
        send = { bytes ->
            val device = target
            device != null && runCatching {
                profile?.sendReport(device, GamepadReport.ID, bytes) == true
            }.getOrDefault(false)
        },
        schedule = { main.postDelayed(retry, 8L) },
        failed = {
            // Never tear down the touch view from inside its own input callback.
            main.post { if (!closed) failed("Couldn’t send controls. Reconnect the controller.") }
        }
    )

    fun flush() {
        if (approved) reports.submit(report.bytes())
    }

    fun neutral() {
        main.removeCallbacks(retry)
        reports.clear()
        report.clear()
        flush()
    }

    fun close() {
        if (closed) return
        closed = true
        neutral()
        approved = false
        main.removeCallbacksAndMessages(null)
        val hid = profile ?: return
        target?.let { runCatching { hid.disconnect(it) } }
        runCatching { hid.unregisterApp() }
        adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
        profile = null
    }
}
