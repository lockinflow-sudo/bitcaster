package dev.projectx.arcade

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.*
import android.text.format.DateUtils
import android.view.*
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.ShaderConfig
import com.swordfish.libretrodroid.Variable
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

class GameActivity : ComponentActivity(), GamepadView.Listener {
    private lateinit var files: GameFiles
    private lateinit var core: Session
    private lateinit var pad: GamepadView
    private val feedback by lazy { Feedback(this) }
    private var impacts: Job? = null
    private val activePlay by lazy { ActiveSensor(this) }
    private val tilt by lazy { TiltSensor(this) }
    private var configuring = false
    private var monitor: LinkMonitor? = null
    private var tv: TvScreen? = null
    private val tvPrefs by lazy { getSharedPreferences("tv", MODE_PRIVATE) }
    private val tvHeight get() = if (tvPrefs.getBoolean("performance", false)) 720 else 1080
    private var phoneChosen = false
    private var resumed = false
    private var paused = false
    private var busy = false
    private var leaving = false
    private var sessionStart = 0L
    private var sheet: Sheet? = null
    private val input by lazy { getSystemService(InputManager::class.java) }
    private lateinit var players: PlayerInputs
    private var fourScore = false
    private val seats = MutableStateFlow<List<String?>>(emptyList())
    private var playerLink: Job? = null
    private var style = PadStyle.TWO

    private val peers = mutableSetOf<PlayerLink.Peer>()
    private var sharing: PlayerLink.Peer? = null
    private var video: GameVideo? = null

    private fun guestPhone() = peers.singleOrNull { it.name == seats.value.getOrNull(1) }

    private fun stopVideo() {
        sharing?.invitation?.value = null
        sharing = null
        video?.stop()
        video = null
    }

    private fun startVideo(peer: PlayerLink.Peer) {
        if (peer !== guestPhone() || video != null) return
        sharing = peer
        video = GameVideo(this, core.view, { bytes -> peer.invitation.value = bytes }) { started ->
            stopVideo()
            if (resumed) toast(if (started) "Linked Play ended."
                else "Linked Play didn’t start. Join within a minute on the same Wi-Fi.")
            multiplayer?.let { renderPlayers(it) }
        }
        video?.start()
    }

    private fun publishPlayers() {
        if (!::players.isInitialized) return
        seats.value = players.ports.map { p ->
            if (p < 2 || fourScore) players.pad(p)?.name else null
        }
        if (sharing != null && sharing !== guestPhone()) stopVideo()
        if (::pad.isInitialized) pad.showGuests(seats.value)
        if (seats.value.all { it == null }) {
            playerLink?.cancel()
            playerLink = null
            return
        }
        if (!resumed || playerLink?.isActive == true) return
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        playerLink = lifecycleScope.launch {
            PlayerLink.host(adapter, seats, style) { peer, online ->
                if (online) peers.add(peer) else peers.remove(peer)
                if (sharing != null && sharing !== guestPhone()) stopVideo()
                if (resumed && !isDestroyed) multiplayer?.let { renderPlayers(it) }
            }
        }
    }

    override fun onStop() {
        stopVideo()
        playerLink?.cancel()
        playerLink = null
        super.onStop()
    }

    private var multiplayer: Sheet? = null
    private val pairing = ControllerPairing(this) { multiplayer?.isShowing == true }
    private val hostVisibility = BluetoothVisibility(this) { seconds ->
        if (seconds > 0) toast("On the controller phone, tap Find host phone now.")
        else toast("Visibility canceled. You can still use Pair controller.")
    }
    private var joining: Int? = null
    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = updateControllers()
        override fun onInputDeviceRemoved(id: Int) = updateControllers()
        override fun onInputDeviceChanged(id: Int) = updateControllers()
    }
    private val main = Handler(Looper.getMainLooper())
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = recheck()
        override fun onDisplayRemoved(id: Int) = recheck()
        override fun onDisplayChanged(id: Int) = recheck()
    }
    private val checkScreens = Runnable { checkDisplay() }
    private val dim = Runnable { brightness(.05f) }
    private val playing get() = resumed && !paused && !busy && !leaving

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Skins.load(this)
        val game = File(intent.getStringExtra(EXTRA_GAME) ?: run { finish(); return })
        val console = Console.forFile(game) ?: run { finish(); return }
        files = Games.files(this, game)
        style = console.style
        rotate()
        // LibretroDroid 0.14 has exactly four native pad states. NES uses all four with the Four Score.
        val ports = when (console) {
            Console.NES -> 4
            Console.SNES, Console.PLAYSTATION -> 2
            else -> 1
        }
        players = PlayerInputs(ports, { port, code, down ->
            core.view.sendKeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, port)
        }, { port, x, y ->
            core.view.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, x.toFloat(), y.toFloat(), port)
        })
        if (savedInstanceState != null) {
            val connected = input.gamepads()
            for (p in players.ports) {
                val descriptor = savedInstanceState.getString("pad$p") ?: continue
                val id = savedInstanceState.getInt("device$p", -1)
                players.remember(p, descriptor)
                // A cast handoff can keep two identical pads connected with the same descriptor.
                connected.find { it.id == id && it.descriptor == descriptor }?.let { players.assign(p, it) }
            }
        }
        fourScore = console == Console.NES && savedInstanceState?.getBoolean("fourScore") == true
        input.registerInputDeviceListener(devices, main)
        updateControllers()
        phoneChosen = savedInstanceState?.getBoolean("phone") ?: false
        sessionStart = savedInstanceState?.getLong("session") ?: SystemClock.elapsedRealtime()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()
        onBackPressedDispatcher.addCallback(this) { onMenu() }

        lifecycleScope.launch {
            val ram = withContext(Games.io) {
                runCatching {
                    files.migrate(Games.list(this@GameActivity))
                    files.sram.takeIf(File::isFile)?.readBytes()
                }
            }
            if (ram.isFailure) {
                toast("Couldn’t open game saves.")
                finish()
                return@launch
            }
            if (!phoneChosen) Tv.find(this@GameActivity)?.let { display ->
                try {
                    tv = TvScreen(this@GameActivity, display).also { it.show() }
                } catch (_: RuntimeException) {
                    // Pin this connection to the phone until unplug or an explicit retry.
                    phoneChosen = true
                    toast("TV unavailable. Playing on phone.")
                }
            }
            val view = GLRetroView(tv?.context ?: this@GameActivity, GLRetroViewData(this@GameActivity).apply {
                coreFilePath = console.core
                gameFilePath = game.absolutePath
                systemDirectory = Games.system(this@GameActivity).absolutePath
                savesDirectory = Games.saves(this@GameActivity).absolutePath
                saveRAMState = ram.getOrNull()
                shader = ShaderConfig.Sharp
                // The core crops the side borders by default, and some games draw their HUD there.
                if (console == Console.PLAYSTATION) variables = arrayOf(Variable("pcsx_rearmed_show_overscan", "auto"))
                rumbleEventsEnabled = feedback.available
                // Give the audio buffer more headroom during casting.
                preferLowLatencyAudio = tv == null
            })
            core = Session(view, files)
            val player = Player.P1
            monitor = tv?.let { LinkMonitor(this@GameActivity, player, game.nameWithoutExtension, it.display.name, sessionStart) }
            pad = GamepadView(this@GameActivity, monitor ?: view, player, this@GameActivity,
                console, monitor != null, feedback,
                openPlayers = if (players.ports.last > 0) ::openPlayers else null)
            pad.showGuests(seats.value)
            if (savedInstanceState != null) pad.skipBoot()
            launch(start = CoroutineStart.UNDISPATCHED) {
                view.getRumbleEvents().collect { event ->
                    if (playing && event.port == 0) feedback.native(event.strengthWeak, event.strengthStrong)
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                view.getGLRetroErrors().collect { toast("Game stopped (error $it)."); finish() }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                view.getGLRetroEvents().first { it is GLRetroView.GLRetroEvents.FrameRendered }
                if (!core.start(intent.getBooleanExtra(EXTRA_CONTINUE, false) || savedInstanceState != null)) {
                    toast("Couldn’t restore progress.")
                }
                if (fourScore && !core.fourScore(true)) {
                    fourScore = false
                    publishPlayers()
                    toast("Couldn’t enable Four Score.")
                }
                syncPlayback()
                recheck()
                while (isActive) {
                    delay(console.recoveryIntervalMs)
                    if (playing) core.refresh()
                }
            }
            setContentView(pad)
            tv?.attachGame(view, tvHeight)
            syncPlayback()
            displays.registerDisplayListener(listener, main)
            touchBrightness()
        }
    }

    private fun rotate() {
        requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(this), style.diamond)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideBars()
        if (::pad.isInitialized) {
            releaseInputs()
            syncPlayback()
            pad.requestApplyInsets()
            pad.requestLayout()
        }
        sheet?.window?.setLayout(minOf(resources.displayMetrics.widthPixels, dp(520)), -2)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("phone", phoneChosen)
        outState.putBoolean("fourScore", fourScore)
        if (::players.isInitialized) for (p in players.ports) {
            outState.putString("pad$p", players.descriptor(p))
            players.pad(p)?.let { outState.putInt("device$p", it.id) }
        }
        outState.putLong("session", sessionStart)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        updateControllers()
        hideBars()
        syncPlayback()
        touchBrightness()
        recheck()
    }

    override fun onPause() {
        resumed = false
        main.removeCallbacks(checkScreens)
        main.removeCallbacks(dim)
        syncPlayback()
        if (::core.isInitialized && !leaving) core.backgroundSave()
        super.onPause()
    }

    override fun onDestroy() {
        input.unregisterInputDeviceListener(devices)
        displays.unregisterDisplayListener(listener)
        main.removeCallbacksAndMessages(null)
        sheet?.dismiss()
        if (::core.isInitialized) core.destroy()
        tv?.dismiss()
        super.onDestroy()
    }

    private fun syncPlayback() {
        if (!::core.isInitialized) return
        if (playing && core.ready && feedback.available && feedback.options.rumble && feedback.options.impacts) {
            if (impacts == null) impacts = lifecycleScope.launch { watchImpacts(core.view, feedback) }
        } else {
            impacts?.cancel()
            impacts = null
        }
        if (!playing) {
            feedback.stop()
            releaseInputs()
        }
        else if (core.ready && tilt.options.enabled && !tilt.start { _, direction ->
            pad.tilt(direction.x, direction.y)
        }) toast("Tilt unavailable. Use the D-pad.")
        if (playing && core.ready && activePlay.options.enabled && !activePlay.start { movement ->
            pad.active(movement, activePlay.options)
        }) toast("Active Play unavailable. Use the touch controls.")
        monitor?.running = playing
        core.running(playing)
    }

    private fun recheck() {
        main.removeCallbacks(checkScreens)
        main.postDelayed(checkScreens, 450)
    }

    private fun checkDisplay() {
        if (!resumed || busy || leaving || isFinishing || !::core.isInitialized) return
        val connected = Tv.find(this)
        if (connected == null) phoneChosen = false
        val target = if (phoneChosen) null else connected?.displayId
        if (tv?.isShowing == false && target == tv?.display?.displayId) {
            // Android can dismiss a Presentation while the external display is still listed.
            phoneChosen = true
            switchDisplay()
        } else if (target != tv?.display?.displayId) {
            if (!core.ready && tv?.isShowing != false) return
            switchDisplay()
        } else if (!configuring && sheet?.isShowing == true && sheetHasTv != (connected != null)) {
            sheet?.dismiss()
            showPause()
        }
    }

    private fun switchDisplay() = action {
        val lost = tv?.let { !it.isShowing || !Tv.isTv(it.display) } == true
        if (core.ready && !core.save(files.handoff, allowFallback = true) && !lost) {
            phoneChosen = tv == null
            toast("Couldn’t save progress. Try again.")
            return@action
        }
        leaving = true
        recreate()
    }

    /** Serialize menu actions and display callbacks. A switch must finish writing before recreate. */
    private fun action(block: suspend () -> Unit) {
        if (busy || leaving) return
        sheet?.dismiss()
        busy = true
        paused = false
        syncPlayback()
        lifecycleScope.launch {
            try {
                block()
            } finally {
                if (!leaving && !isDestroyed) {
                    busy = false
                    syncPlayback()
                    recheck()
                }
            }
        }
    }

    override fun onMenu() = pauseFor { showPause() }

    private fun openPlayers() = pauseFor {
        sheetHasTv = Tv.find(this) != null
        showPlayers(direct = true)
    }

    private fun pauseFor(show: () -> Unit) {
        if (!playing || !::core.isInitialized || !core.ready) return
        paused = true
        syncPlayback()
        if (style.diamond) lifecycleScope.launch { core.refresh() }
        show()
    }

    private fun resumeGame() {
        paused = false
        syncPlayback()
        hideBars()
        recheck()
    }

    private var sheetHasTv = false
    private fun showPause() {
        val connected = Tv.find(this)
        sheetHasTv = connected != null
        val last = files.quick.lastModified()
        val time = if (last == 0L) "No manual save yet" else "Last save · " +
            DateUtils.formatDateTime(this, last, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        sheet = Sheet(this, "Paused", time).apply {
            setOnCancelListener { resumeGame() }
            option("Resume", mint) { resumeGame() }
            if (players.ports.last > 0) option("Multiplayer") { showPlayers() }
            option("Save") { action { toast(if (core.save(files.quick)) "Saved" else "Couldn’t save.") } }
            option("Load", enabled = last != 0L) {
                action { toast(if (core.restore(files.quick)) "Loaded" else "Couldn’t load that save.") }
            }
            option(if (tv == null) "Play on TV" else "Play on phone") {
                phoneChosen = tv != null
                if (tv == null && connected == null) {
                    Tv.openCastSettings(this@GameActivity)
                    resumeGame()
                } else switchDisplay()
            }
            option("TV rendering · ${tvHeight}p") {
                sheet = Sheet(this@GameActivity, "TV rendering", "Choose a maximum resolution. Lower it if the TV stutters.").apply {
                    setOnCancelListener { showPause() }
                    fun select(height: Int) {
                        tvPrefs.edit().putBoolean("performance", height == 720).apply()
                        tv?.resizeGame(height)
                        showPause()
                    }
                    option("1080p · Balanced") { select(1080) }
                    option("720p · Performance") { select(720) }
                }.also { it.show() }
            }
            if (connected != null) option("Stop casting") {
                action {
                    if (core.save(files.auto, allowFallback = true)) {
                        Tv.stop(this@GameActivity, connected)
                    } else toast("Couldn’t save. Try again.")
                }
            }
            option("Settings") {
                configuring = true
                sheet = settings(tilt, feedback, activePlay, restyle = { pad.reskin() }) {
                    configuring = false
                    rotate()
                    showPause()
                }.also { it.show() }
            }
            option("Restart game") { confirmRestart() }
            option("Exit to games", danger) {
                action {
                    if (core.save(files.auto, allowFallback = true)) {
                        leaving = true
                        finish()
                    } else {
                        toast("Couldn’t save progress.")
                        confirmExit()
                    }
                }
            }
            show()
        }
    }

    private fun confirmExit() {
        paused = true
        sheet = Sheet(this, "Exit without saving?").apply {
            setOnCancelListener { showPause() }
            option("Keep playing", mint) { resumeGame() }
            option("Exit without saving", danger) { leaving = true; finish() }
            show()
        }
    }

    private fun confirmRestart() {
        sheet = Sheet(this, "Restart game?", "You’ll lose unsaved progress.").apply {
            setOnCancelListener { showPause() }
            option("Cancel", mint) { showPause() }
            option("Restart", danger) { action { if (!core.reset()) toast("Couldn’t restart.") } }
            show()
        }
    }

    /** The bezel's cast key: send the game to the TV, or bring it back, without opening the pause menu. */
    override fun onCast() {
        if (!playing || busy || leaving || !::core.isInitialized || !core.ready) return
        phoneChosen = tv != null
        if (tv == null && Tv.find(this) == null) Tv.openCastSettings(this) else switchDisplay()
    }

    private fun updateControllers() {
        val guests = if (multiplayer != null && joining == null) 1..(if (fourScore) 3 else 1) else IntRange.EMPTY
        players.update(input.gamepads(), guests)
        multiplayer?.let { renderPlayers(it) } ?: publishPlayers()
    }

    private fun showPlayers(direct: Boolean = false) {
        val dialog = Sheet(this, "Multiplayer")
        sheet = dialog
        multiplayer = dialog
        dialog.setOnDismissListener {
            if (multiplayer === dialog) {
                multiplayer = null
                joining = null
            }
        }
        dialog.setOnCancelListener { if (direct) resumeGame() else showPause() }
        dialog.setOnKeyListener { _, code, event ->
            val target = joining
            when {
                code == KeyEvent.KEYCODE_BUTTON_MODE -> {
                    if (event.action == KeyEvent.ACTION_UP) dialog.cancel()
                    true
                }
                target != null && gamepadKey(code) != null -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        input.gamepads().find { it.id == event.deviceId }?.let {
                            players.assign(target, it)
                            joining = null
                            renderPlayers(dialog)
                        }
                    }
                    true
                }
                else -> false
            }
        }
        renderPlayers(dialog)
        dialog.show()
    }

    private fun renderPlayers(dialog: Sheet): Unit = with(dialog) {
        publishPlayers()
        page("Multiplayer")
        val target = joining
        if (target != null) {
            option("Press a button on the P${target + 1} pad", enabled = false) {}
            option("Cancel", close = false) { joining = null; renderPlayers(dialog) }
        } else {
            val first = players.pad(0)
            val guest = players.pad(1)
            if (guest == null) {
                if (first != null) {
                    option("Use ${first.name} as P2", mint, close = false) {
                        players.assign(1, first)
                        renderPlayers(dialog)
                    }
                }
                control(label("This phone is P1. Keep this menu open to connect P2 automatically. " +
                    "On the other phone, open Use as controller and tap Reconnect if available.", 14f, muted))
            } else {
                option("Resume · P2 is ${guest.name}", mint) { resumeGame() }
                if (BuildConfig.LINKED_PLAY) guestPhone()?.let { peer ->
                    if (sharing == null) {
                        option("Start Linked Play · ${peer.name}") {
                            startVideo(peer)
                            resumeGame()
                        }
                        control(label("Share the game picture with P2 on the same Wi-Fi. Sound stays here.", 14f, muted))
                    } else option("Stop Linked Play", close = false) {
                        stopVideo()
                        renderPlayers(dialog)
                    }
                }
            }
            if (guest == null || fourScore && (players.pad(2) == null || players.pad(3) == null)) {
                option("Add a phone", if (first == null && guest == null) mint else android.graphics.Color.WHITE, close = false) {
                    hostVisibility.request()
                }
                control(label("First time? Tap Add a phone here, then Start controller → Find host phone on the other phone.", 14f, muted))
            }
            option("Pair controller", close = false) { pairing.start() }
            control(label("Tap a player to change controllers.", 14f, muted))
            for (p in players.ports) {
                if (p >= 2 && !fourScore) break
                val device = players.pad(p)
                val name = when {
                    p == 0 && device != null -> "This phone + ${device.name}"
                    p == 0 -> "This phone"
                    else -> device?.name ?: "Open"
                }
                option("P${p + 1} · $name", Player.entries[p].ink, close = false) { joining = p; renderPlayers(dialog) }
            }
            if (players.ports.last >= 3) option(if (fourScore) "Use two players" else "Enable Four Score · 3–4 players") {
                action {
                    if (core.fourScore(!fourScore)) fourScore = !fourScore
                    else toast("Couldn’t change Four Score.")
                    paused = true
                    showPlayers()
                }
            }
            if (guest == null) option("Resume") { resumeGame() }
        }
    }

    override fun onDpad(x: Int, y: Int) {
        players.move(0, x, y, touch = true)
    }

    override fun onButton(code: Int, down: Boolean) {
        players.key(0, code, down, touch = true)
    }

    private fun releaseInputs() {
        if (!configuring) {
            tilt.stop()
            activePlay.stop()
        }
        pad.active(ActiveInput.idle)
        pad.tilt(0, 0)
        pad.release()
        players.clear()
    }

    private fun controllerPort(id: Int): Int {
        if (!::players.isInitialized) return -1
        val port = players.port(id)
        return if (port in 0..1 || fourScore) port else -1
    }

    private fun isMenuKey(code: Int) = code == KeyEvent.KEYCODE_BUTTON_MODE || code == KeyEvent.KEYCODE_BACK

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isMenuKey(keyCode)) return true
        val port = controllerPort(event.deviceId)
        val code = gamepadKey(keyCode)
        if (port < 0 || code == null) return super.onKeyDown(keyCode, event)
        if (playing && ::core.isInitialized && event.repeatCount == 0 && players.key(port, code, true))
            monitor?.input()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isMenuKey(keyCode)) {
            if (!event.isCanceled) onMenu()
            return true
        }
        val port = controllerPort(event.deviceId)
        val code = gamepadKey(keyCode)
        if (port < 0 || code == null) return super.onKeyUp(keyCode, event)
        if (playing && ::core.isInitialized) players.key(port, code, false)
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val port = controllerPort(event.deviceId)
        if (port < 0 || !event.isFromSource(InputDevice.SOURCE_JOYSTICK))
            return super.dispatchGenericMotionEvent(event)
        if (playing && ::core.isInitialized) {
            val x = event.direction(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X)
            val y = event.direction(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)
            if (players.move(port, x, y) && (x != 0 || y != 0)) monitor?.input()
        }
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                main.removeCallbacks(dim)
                brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                if (::pad.isInitialized) pad.skipBoot()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touchBrightness()
        }
        if (!playing) return true
        return super.dispatchTouchEvent(ev)
    }

    private fun touchBrightness() {
        main.removeCallbacks(dim)
        brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        if (tv != null && resumed) main.postDelayed(dim, 15_000)
    }

    private fun brightness(value: Float) {
        val params = window.attributes
        if (params.screenBrightness != value) {
            params.screenBrightness = value
            window.attributes = params
        }
    }

    companion object {
        const val EXTRA_GAME = "game"
        const val EXTRA_CONTINUE = "continue"
    }
}
