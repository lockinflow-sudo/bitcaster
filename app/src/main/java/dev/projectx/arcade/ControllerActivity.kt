package dev.projectx.arcade

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Guest phone only. The optional video feed never needs the ROM, emulator or saves. */
@SuppressLint("MissingPermission") // startPad and visible check their respective runtime permissions.
class ControllerActivity : ComponentActivity(), GamepadView.Listener {
    private val radio by lazy { getSystemService(BluetoothManager::class.java)?.adapter }
    private var link: HidController? = null
    private var sheet: Sheet? = null
    private lateinit var pad: GamepadView
    private lateinit var display: FrameLayout
    private val feedback by lazy { Feedback(this) }
    private var style = PadStyle.TWO
    private var player: Player? = null
    /** What the host's TV shows, while it casts. */
    private var cast: PlayerLink.Cast? = null
    // The on-screen sticks, for a host that takes them over the player link.
    private val sticks = MutableStateFlow(PlayerLink.Sticks())
    private var monitor: LinkMonitor? = null
    private val picture by lazy { ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        contentDescription = "Linked Play"
    } }
    private var guest: LinkedVideo.Guest? = null
    private var receiving: Job? = null
    private var inviteSheet: Sheet? = null
    private val status by lazy {
        label(getString(R.string.pad_title), 17f, mint, true).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(10, 16, 35))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
    }
    private val access = registerForActivityResult(RequestPermission()) {
        if (it) startPad() else setup("Allow Nearby devices to use this phone as a Bluetooth controller.")
    }
    private var returningFromPicker = false
    private var visibilitySeconds: Int? = null
    private var selectedHost: BluetoothDevice? = null
    private val pairing = ControllerPairing(this, { device ->
        if (!connected) {
            selectedHost = device
            if (link?.registered == true) ready()
        }
    }) { !isFinishing && !isDestroyed && !connected }
    private val visibility = BluetoothVisibility(this) { seconds ->
        visibilitySeconds = seconds
        if (link?.registered == true && !connected) ready()
    }
    private val enable = registerForActivityResult(StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) startPad() else setup("Turn on Bluetooth to join a game.")
    }
    private var connected = false
    private var playerLink: Job? = null
    private val history by lazy { getSharedPreferences("controller_hosts", MODE_PRIVATE) }

    private fun recentHosts(): List<BluetoothDevice> {
        if (!allowed(BLUETOOTH_CONNECT)) return emptyList()
        return runCatching {
            val bonded = radio?.bondedDevices.orEmpty().associateBy { it.address }
            history.getString("recent", "").orEmpty().split(',').mapNotNull { bonded[it] }
        }.getOrDefault(emptyList())
    }

    private fun remember(device: BluetoothDevice) {
        val addresses = (listOf(device) + recentHosts()).distinct().take(3).joinToString(",") { it.address }
        history.edit().putString("recent", addresses).apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Skins.load(this)
        rotate()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        display = FrameLayout(this).apply {
            addView(status, -1, -1)
            addView(picture, -1, -1)
        }
        buildPad()
        onBackPressedDispatcher.addCallback(this) { onMenu() }
        if (scanning) {
            if (savedInstanceState == null) scan()
        } else setup()
    }

    private fun rotate() {
        requestedOrientation = AutoRotate.orientation(intent.getBooleanExtra(EXTRA_ROTATE, false), style.diamond)
    }

    private fun buildPad() {
        (display.parent as? ViewGroup)?.removeView(display)
        val console = Console.entries.first { it.style == style }
        pad = GamepadView(this, display, Player.P2, this, console, false, feedback, remote = true)
        pad.showPlayer(player)
        pad.monitor = monitor
        setContentView(pad)
    }

    private fun showCast(next: PlayerLink.Cast?) {
        if (next == cast) return
        cast = next
        showMonitor()
    }

    /** While the host casts, show the same link monitor as its screen, in this player's colour. */
    private fun showMonitor() {
        monitor?.let { display.removeView(it) }
        val seat = player
        val now = cast
        // Over Wi-Fi, Linked Play shows only the game.
        monitor = if (seat == null || now == null || hostNote != null || wifi != null && wantsVideo && !videoEnded) null else LinkMonitor(this, seat, now.title, now.tv, now.start, wifi = wifi != null).also {
            it.running = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            // Under the Linked Play picture.
            display.addView(it, 1, FrameLayout.LayoutParams(-1, -1))
        }
        status.visibility = if (monitor == null) View.VISIBLE else View.INVISIBLE
        pad.monitor = monitor
    }

    /** The host says which buttons its game uses. Four-button pads are landscape only, as on the host. */
    private fun padStyle(next: PadStyle) {
        if (next == style) return
        pad.release()
        link?.neutral()
        style = next
        rotate()
        buildPad()
        pad.skipBoot()
    }

    private fun show(title: String, detail: String, buttons: Sheet.() -> Unit) {
        if (isFinishing || isDestroyed) return
        sheet?.dismiss()
        sheet = Sheet(this, title, detail).apply {
            setOnCancelListener { if (!connected) finish() }
            buttons()
            show()
        }
    }

    private fun setup(message: String = "Choose the phone running the game. Bluetooth controllers connected to this phone may disconnect.") {
        stopPad()
        selectedHost = null
        visibilitySeconds = null
        pendingBluetooth = null
        returningFromPicker = false
        status.setText(R.string.pad_title)
        options(message)
    }

    private fun withBluetooth(action: () -> Unit) {
        if (link?.registered == true) action() else {
            pendingBluetooth = action
            startPad()
        }
    }

    private fun allowed(permission: String) = SDK_INT < 31 || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private var wifi: WifiController? = null
    private val scanning get() = BuildConfig.LINKED_PLAY && intent.getBooleanExtra("scan", false)
    private var wantsVideo = false
    /** P2 asked for Linked Play, but the host stopped it, so this is a gamepad again. */
    private var videoEnded = false
    /** Why there is no game on this screen, such as while the host picks another one. */
    private var hostNote: String? = null

    private var hostPaused = false

    private fun hostStatus(now: WifiStatus) {
        hostPaused = now.phase == WifiStatus.Phase.PAUSED
        val note = when (now.phase) {
            WifiStatus.Phase.PAUSED -> "Host paused"
            WifiStatus.Phase.CHOOSING -> "Host is choosing a game"
            WifiStatus.Phase.WAITING -> "Waiting for a game with more players"
            else -> null
        }
        if (note == null) padStyle(now.style)
        cast = now.cast
        note(note)
    }

    private fun note(text: String?) {
        hostNote = text
        // The next picture comes with a new invitation.
        if (text != null) closeVideo()
        player?.let { status.text = if (text == null) getString(R.string.pad_playing, it.name, "Wi-Fi") else "${it.name}\n$text" }
        showMonitor()
    }
    private var pendingBluetooth: (() -> Unit)? = null
    private val scanner = registerForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) {
            finish()
        } else {
            val ticket = WifiTicket.decode(result.data?.getStringExtra("SCAN_RESULT").orEmpty())
            if (ticket == null) {
                toast("Scan the invitation from Host a game.")
                finish()
            } else {
                val (port, bytes) = ticket
                show("Join as P${port + 1}", "Send controls over Wi-Fi. Sound stays on the host.") {
                    if (port == 1) item("Linked Play", "See the game and controls here", color = mint, close = true) {
                        joinWifi(port, bytes, true)
                    }
                    item("Gamepad only", "Watch the host phone or TV", close = true) { joinWifi(port, bytes, false) }
                    option("Cancel") { finish() }
                }
            }
        }
    }

    private fun scan() {
        val intent = Intent("com.google.zxing.client.android.SCAN")
            .setClassName(this, "com.journeyapps.barcodescanner.CaptureActivity")
            .putExtra("SCAN_FORMATS", "QR_CODE")
            .putExtra("BEEP_ENABLED", false)
            .putExtra("SCAN_ORIENTATION_LOCKED", false)
            .putExtra("PROMPT_MESSAGE", "Scan the code on the host phone")
        scanner.launch(intent)
    }

    private fun joinWifi(port: Int, bytes: ByteArray, video: Boolean) {
        val controller = WifiController()
        wifi = controller
        wantsVideo = video
        videoEnded = false
        show("Connecting", "Keep both phones on the same Wi-Fi.") {
            option("Cancel") { finish() }
        }
        playerLink = lifecycleScope.launch {
            try {
                controller.join(this@ControllerActivity, bytes, { wantsVideo && !videoEnded }, { next ->
                    if (wifi === controller) {
                        if (!connected) sheet?.dismiss()
                        connected = true
                        setResult(RESULT_OK)
                        padStyle(next)
                        val seat = Player.entries[port]
                        player = seat
                        pad.showPlayer(seat)
                        status.setTextColor(seat.ink)
                        note(null)
                    }
                }, {
                    if (wifi === controller && wantsVideo) {
                        closeVideo()
                        videoEnded = false
                        startVideo(it)
                        showMonitor()
                    }
                }, { if (wifi === controller) hostStatus(it) }, {
                    // Android suspends a host that's in the background, so losing it then is expected.
                    if (wifi === controller && !hostPaused) note("Reconnecting…")
                })
            } catch (_: Exception) {
                // Also reached when the host removes this seat.
            } finally {
                if (wifi === controller && !isFinishing) {
                    toast(if (connected) "Wi-Fi controller disconnected."
                        else "Couldn’t join. Check Wi-Fi and scan a fresh code.")
                    finish()
                }
            }
        }
    }

    private fun startPad() {
        val adapter = radio ?: return setup("Bluetooth isn’t available on this phone.")
        try {
            when {
                !allowed(BLUETOOTH_CONNECT) -> access.launch(BLUETOOTH_CONNECT)
                !adapter.isEnabled -> enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                else -> {
                    stopPad()
                    status.setText(R.string.pad_starting)
                    link = HidController(this, adapter, ::ready, ::confirm, ::setup)
                    link?.start()
                }
            }
        } catch (_: RuntimeException) {
            setup("Couldn’t start Bluetooth. Check Nearby devices access and try again.")
        }
    }

    private fun ready() {
        if (connected) return
        val host = selectedHost
        selectedHost = null
        val pending = pendingBluetooth
        pendingBluetooth = null
        val seconds = visibilitySeconds
        visibilitySeconds = null
        when {
            host != null -> connect(host)
            pending != null -> pending()
            seconds == null -> options()
            seconds == 0 -> options("Visibility canceled. You can still use Find host phone.")
            else -> {
                options("On the host, tap Controllers, an empty player, Pair a new controller, then Show all Bluetooth devices. Look for ${deviceName()} within $seconds seconds.")
                val waiting = sheet
                lifecycleScope.launch {
                    delay(seconds * 1000L)
                    if (sheet === waiting && waiting?.isShowing == true && !connected) {
                        options("Visibility ended. Try Find host phone or connect to a paired phone.")
                    }
                }
            }
        }
    }

    private fun deviceName() = runCatching { radio?.name }.getOrNull() ?: "this phone"

    private fun options(message: String = "Choose the phone running the game.") {
        show("Join over Bluetooth", message) {
            option("Find host phone", mint, close = false) {
                withBluetooth {
                    returningFromPicker = true
                    pairing.start()
                }
            }
            for (host in recentHosts()) {
                val name = runCatching { host.name }.getOrNull() ?: continue
                option("Reconnect to $name", close = false) { withBluetooth { connect(host) } }
            }
            option("Having trouble connecting?") { moreBluetooth() }
            option("Back") { finish() }
        }
    }

    private fun moreBluetooth() {
        show("Bluetooth options", "Choose a paired phone or let the host find this phone.") {
            back = { options() }
            option("Choose a paired device", close = false) { withBluetooth { paired() } }
            option("Make this phone visible", close = false) {
                withBluetooth {
                    returningFromPicker = true
                    visibility.request()
                }
            }
            option("Back") { options() }
        }
    }

    private fun paired() {
        val devices = runCatching {
            radio?.bondedDevices.orEmpty().map { it to (it.name ?: "Unnamed device") }.sortedBy { it.second }
        }
            .getOrElse { return setup("Check Nearby devices access and try again.") }
        show("Paired devices", if (devices.isEmpty()) "No paired devices. Go back and choose Make this phone visible." else "Select the phone running BitCaster.") {
            back = { moreBluetooth() }
            for ((device, name) in devices) option(name) { connect(device) }
            option("Back") { moreBluetooth() }
        }
    }

    private fun connect(device: BluetoothDevice) {
        status.setText(R.string.pad_connecting)
        show("Connecting", "Waiting for the other phone…") {
            option("Cancel") { setup() }
        }
        link?.connect(device)
    }

    private fun confirm(device: BluetoothDevice) {
        val name = runCatching { device.name }.getOrNull() ?: "Bluetooth device"
        connected = true
        show("Send controls?", "Only continue if $name is the device you want to control.") {
            setOnCancelListener { setup() }
            option("Use controller", mint) {
                pad.release()
                setResult(RESULT_OK)
                link?.approve(device)
                remember(device)
                status.text = getString(R.string.pad_connected, name)
                playerLink?.cancel()
                playerLink = lifecycleScope.launch {
                    PlayerLink.watch(device, ::invitation, ::padStyle, ::showCast, {
                        setup("The other phone removed this controller from its game.")
                    }, sticks) { player ->
                        this@ControllerActivity.player = player
                        pad.showPlayer(player)
                        status.setTextColor(player?.ink ?: mint)
                        status.text = if (player == null) getString(R.string.pad_connected, name)
                            else getString(R.string.pad_playing, player.name, name)
                        showMonitor()
                    }
                }
            }
            option("Disconnect") { setup() }
        }
    }

    private fun invitation(bytes: ByteArray?) {
        closeVideo()
        if (bytes == null || !connected || isFinishing || isDestroyed) return
        show("Linked Play", "Show the host’s game above your controls over local Wi-Fi? Sound stays on the host.") {
            option("Join Linked Play", mint) {
                inviteSheet = null
                startVideo(bytes)
            }
            option("Controller only") { inviteSheet = null }
        }
        inviteSheet = sheet
    }

    private fun startVideo(bytes: ByteArray) {
        val client = LinkedVideo.Guest()
        guest = client
        receiving = lifecycleScope.launch {
            try {
                client.receive(this@ControllerActivity, bytes, {
                    if (guest === client) toast("Reconnecting video… Your controls are still available.")
                }) { frame ->
                    picture.setImageBitmap(frame)
                    picture.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                if (guest === client) {
                    android.util.Log.d("LinkedPlay", "Video ended: ${e.javaClass.simpleName}")
                    toast(if (picture.visibility == View.VISIBLE) "Linked Play ended."
                        else "Couldn’t join. Check Wi-Fi and ask the host to restart Linked Play.")
                }
            } finally {
                if (guest === client) {
                    closeVideo()
                    videoEnded = true
                    if (wifi != null) showMonitor()
                }
            }
        }
    }

    private fun closeVideo() {
        inviteSheet?.dismiss()
        inviteSheet = null
        guest?.close()
        guest = null
        receiving?.cancel()
        receiving = null
        picture.visibility = View.GONE
        picture.setImageDrawable(null)
    }

    override fun onInputComplete() { link?.flush(); wifi?.send(sticks.value) }
    override fun onDpad(x: Int, y: Int) {
        link?.move(x, y)
        wifi?.pad?.let { it.x = x; it.y = y }
    }
    override fun onStick(x: Float, y: Float, right: Boolean) {
        fun axis(v: Float) = (v.coerceIn(-1f, 1f) * 127).roundToInt()
        sticks.update { if (right) it.copy(rx = axis(x), ry = axis(y)) else it.copy(lx = axis(x), ly = axis(y)) }
    }
    override fun onButton(code: Int, down: Boolean) { link?.button(code, down); wifi?.pad?.button(code, down) }
    override fun onCast() = Unit
    override fun onMenu() {
        pad.release()
        if (!connected) return finish()
        show("Controller", "Keep this screen open to stay connected.") {
            option("Resume", mint) {}
            val controller = wifi
            if (controller != null && player == Player.P2) {
                if (wantsVideo && !videoEnded) option("Gamepad only") {
                    wantsVideo = false
                    controller.requestVideo(false, sticks.value)
                    closeVideo()
                    showMonitor()
                } else option("Linked Play") {
                    wantsVideo = true
                    videoEnded = false
                    controller.requestVideo(true, sticks.value)
                    toast("Requesting game picture…")
                }
            } else if (guest != null) option("Stop video") { closeVideo() }
            option("Disconnect") { finish() }
        }
    }

    override fun onResume() {
        super.onResume()
        // A full-screen system picker stops this activity and releases its HID registration.
        if (returningFromPicker && link == null) startPad()
        else if (selectedHost != null && link?.registered == true) ready()
        returningFromPicker = false
        monitor?.running = true
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onPause() {
        pad.release()
        link?.neutral()
        monitor?.running = false
        super.onPause()
    }

    private fun stopPad() {
        closeVideo()
        hostNote = null
        wifi?.close()
        wifi = null
        connected = false
        playerLink?.cancel()
        playerLink = null
        player = null
        cast = null
        showMonitor()
        pad.showPlayer(null)
        status.setTextColor(mint)
        link?.close()
        link = null
    }

    private var stoppedWifi = false

    override fun onStop() {
        stoppedWifi = wifi != null
        if (link != null || wifi != null) {
            stopPad()
            sheet?.dismiss()
            sheet = null
        }
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        if (sheet == null && !returningFromPicker) {
            if (!scanning) setup("Controller stopped when BitCaster left the foreground. Choose a host to reconnect.")
            else if (stoppedWifi) finish()
        }
    }

    override fun onDestroy() {
        stopPad()
        sheet?.dismiss()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ROTATE = "rotate"
    }
}
