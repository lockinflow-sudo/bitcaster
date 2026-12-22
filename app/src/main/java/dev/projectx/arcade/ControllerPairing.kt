package dev.projectx.arcade

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.companion.*
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build.VERSION.SDK_INT
import android.os.ParcelUuid
import android.os.Parcelable
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Android scans and presents the chooser. A companion association alone isn't a Bluetooth bond. */
@Suppress("DEPRECATION")
internal class ControllerPairing(
    private val owner: ComponentActivity,
    private val hostFound: ((BluetoothDevice) -> Unit)? = null,
    private val open: () -> Boolean
) {
    private val manager get() = owner.getSystemService(CompanionDeviceManager::class.java)
    private val adapter get() = owner.getSystemService(BluetoothManager::class.java)?.adapter
    private var pending = false
    // Android's picker can't filter by device type. Show likely controllers unless asked for everything.
    private var everything = false
    // Some Android versions end the search without calling back. Count searches to ignore late answers.
    private var search = 0

    private val permission = owner.registerForActivityResult(RequestPermission()) { granted ->
        pending = false
        if (granted) start(everything) else fallback("Nearby devices access is needed to pair here. Already connected controllers still work.")
    }
    private val enable = owner.registerForActivityResult(StartActivityForResult()) {
        pending = false
        if (it.resultCode == Activity.RESULT_OK) start(everything)
    }
    private val chooser = owner.registerForActivityResult(StartIntentSenderForResult()) { result ->
        pending = false
        when (result.resultCode) {
            Activity.RESULT_OK -> result.data?.let { bond(it) }
            Activity.RESULT_CANCELED, CompanionDeviceManager.RESULT_USER_REJECTED ->
                if (hostFound == null && !everything) missing("Didn’t see your controller?")
            else -> when {
                hostFound != null -> fallback("Tap Use another phone on the other phone and try again.")
                !everything -> missing("No controller found.")
                else -> fallback("Couldn’t find a controller. Check pairing mode and try again.")
            }
        }
    }

    private fun allowed() = SDK_INT < 31 ||
        owner.checkSelfPermission(BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // Checked by allowed() before every Bluetooth operation.
    fun start(all: Boolean = false) {
        if (!open()) return
        if (pending) {
            owner.toast("Pairing is already in progress.")
            return
        }
        everything = all
        val radio = adapter
        val service = manager
        if (radio == null || service == null ||
            !owner.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) {
            fallback("This device doesn’t support the controller picker.")
            return
        }
        pending = true
        try {
            when {
                !allowed() -> permission.launch(BLUETOOTH_CONNECT)
                !radio.isEnabled -> enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                !owner.getSystemService(LocationManager::class.java).isLocationEnabled ->
                    fallback("Android’s device picker needs Location turned on. BitCaster doesn’t request your location.")
                else -> {
                    val filtered = hostFound == null && !all
                    val request = AssociationRequest.Builder()
                        .addDeviceFilter(BluetoothDeviceFilter.Builder()
                            .apply { if (filtered) setNamePattern(CONTROLLER_NAMES) }.build())
                        // Phone controllers use the Classic HID profile. Avoid unrelated BLE results.
                        .apply {
                            if (hostFound == null) addDeviceFilter(BluetoothLeDeviceFilter.Builder().apply {
                                // Bluetooth LE controllers advertise the HID service while pairing.
                                if (filtered) setScanFilter(ScanFilter.Builder().setServiceUuid(HID_SERVICE).build())
                            }.build())
                        }
                        .setSingleDevice(false)
                        .build()
                    val attempt = ++search
                    var launched = false
                    owner.lifecycleScope.launch {
                        delay(SEARCH_MS)
                        if (attempt != search || launched || !pending) return@launch
                        search++
                        if (hostFound == null && !all) missing("No controller found.")
                        else fallback(if (hostFound != null) "Couldn’t find the other phone. Check that it’s visible and try again."
                            else "Couldn’t find a controller. Check pairing mode and try again.")
                    }
                    service.associate(request, object : CompanionDeviceManager.Callback() {
                        // Once launched, the activity result also reports cancellation and errors.
                        override fun onDeviceFound(sender: IntentSender) {
                            if (attempt != search) return
                            if (!open()) { pending = false; return }
                            runCatching { chooser.launch(IntentSenderRequest.Builder(sender).build()) }
                                .onSuccess { launched = true }
                                .onFailure { fallback("Couldn’t open Android’s controller picker.") }
                        }
                        override fun onFailure(error: CharSequence?) {
                            if (attempt != search) return
                            search++
                            if (!launched) {
                                if (hostFound == null && !all) missing("No controller found.")
                                else fallback("Couldn’t find a controller. Check pairing mode and try again.")
                            }
                        }
                    }, null)
                }
            }
        } catch (_: RuntimeException) {
            fallback("Couldn’t start Bluetooth pairing.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun bond(data: Intent) {
        val info = if (SDK_INT >= 33) data.getParcelableExtra(
            CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java) else null
        val selected = if (SDK_INT >= 34) info?.associatedDevice?.let {
            it.bluetoothDevice ?: it.bleDevice?.device
        } else null
        val legacy = data.getParcelableExtra<Parcelable>(CompanionDeviceManager.EXTRA_DEVICE)
        val device = selected ?: when (legacy) {
            is BluetoothDevice -> legacy
            is ScanResult -> legacy.device
            else -> if (SDK_INT >= 33) info?.deviceMacAddress?.let {
                adapter?.getRemoteDevice(it.toByteArray())
            } else null
        }
        pending = true
        owner.lifecycleScope.launch {
            try {
                if (device == null || !allowed() || !open()) {
                    fallback("Couldn’t identify the selected controller.")
                    return@launch
                }
                if (device.bondState == BluetoothDevice.BOND_BONDED) {
                    hostFound?.invoke(device) ?: owner.toast("Already paired. Turn on the controller to connect it.")
                    return@launch
                }
                if (device.bondState == BluetoothDevice.BOND_BONDING || device.createBond()) {
                    // Bonding is asynchronous. Only Android input events establish a playable pad.
                    for (attempt in 0 until 90) {
                        delay(500)
                        if (!allowed()) return@launch
                        when (device.bondState) {
                            BluetoothDevice.BOND_BONDED -> {
                                hostFound?.invoke(device) ?: owner.toast("Paired. If it doesn’t connect, turn the controller off and on.")
                                return@launch
                            }
                            BluetoothDevice.BOND_NONE -> if (attempt >= 3) break
                        }
                    }
                }
                fallback("Pairing didn’t finish. Check that your controller is in pairing mode.")
            } catch (_: SecurityException) {
                fallback("Bluetooth access is unavailable.")
            } finally {
                pending = false
                // The system HID host owns the connection. No ongoing companion privileges needed.
                runCatching {
                    if (SDK_INT >= 33 && info != null) manager?.disassociate(info.id)
                    else if (device != null) manager?.disassociate(device.address)
                }
            }
        }
    }

    private fun missing(title: String) {
        pending = false
        if (!open() || owner.isFinishing || owner.isDestroyed) return
        Sheet(owner, title, "Check that it’s in pairing mode. Some controllers use a name BitCaster doesn’t recognize.").apply {
            option("Try again", mint) { start() }
            option("Show all Bluetooth devices") { start(all = true) }
            option("Cancel") {}
            show()
        }
    }

    private fun fallback(reason: String) {
        pending = false
        if (!open() || owner.isFinishing || owner.isDestroyed) return
        Sheet(owner, if (hostFound == null) "Pair controller" else "Find host phone", reason).apply {
            option("Bluetooth settings") {
                runCatching { owner.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    .onFailure { owner.toast("Bluetooth settings unavailable.") }
            }
            option("Cancel") {}
            show()
        }
    }
}

private const val SEARCH_MS = 30_000L
private val HID_SERVICE = ParcelUuid.fromString("00001812-0000-1000-8000-00805f9b34fb")
