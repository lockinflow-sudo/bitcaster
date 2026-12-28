package dev.projectx.arcade

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.content.Intent
import android.provider.Settings
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.*
import android.text.format.DateUtils
import android.view.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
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
    private var pad: GamepadView? = null
    internal val car by lazy { intent.getBooleanExtra(EXTRA_CAR, false) }
    private val feedback by lazy { Feedback(this) }
    private var impacts: Job? = null
    private val activePlay by lazy { ActiveSensor(this) }
    private val tilt by lazy { TiltSensor(this) }
    private var configuring = false
    private var monitor: LinkMonitor? = null
    /** What the TV shows, for controller phones to show too. */
    private val casting = MutableStateFlow<PlayerLink.Cast?>(null)
    private var tv: TvScreen? = null
    private val tvPrefs by lazy { getSharedPreferences("tv", MODE_PRIVATE) }
    private lateinit var console: Console
    private val picture get() = TvPicture.entries.firstOrNull {
        it.name == tvPrefs.getString(pictureKey, null)
    } ?: if (car) TvPicture.FULL else TvPicture.ORIGINAL
    private val pictureKey get() = if (car) "picture.car.$console" else "picture.$console"
    private var carFrame: FrameLayout? = null
    /**
     * A gamepad's left stick also presses the d-pad. Many PlayStation games came before the stick and ignore it,
     * and the core can't say which. Saved for each game.
     */
    private var stickMoves: Boolean
        get() = getSharedPreferences("sticks", MODE_PRIVATE).getBoolean(saveKey(files.game), console == Console.PLAYSTATION)
        set(value) { getSharedPreferences("sticks", MODE_PRIVATE).edit().putBoolean(saveKey(files.game), value).apply() }
    private val smooth get() = tvPrefs.getBoolean("smooth.$console", false)
    private val pspScale get() = tvPrefs.getInt("pspScale", 1).coerceIn(1, 4)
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
    // A link closing after its last guest was asked to leave.
    private var parting: Job? = null
    private var style = PadStyle.TWO

    private val peers = mutableSetOf<PlayerLink.Peer>()
    private var sharing: PlayerLink.Peer? = null
    private var video: GameVideo? = null

    private val wifiSeats get() = WifiParty.seats
    private val wifiInput = WifiPad()
    private var qr: android.graphics.Bitmap? = null
    private var wifiFailed = false
    private var bluetoothOnly = false
    private var wifiVideo: WifiSeat? = null
    /** The host is picking another game, and then the one picked. */
    private var choosing = false
    private var next: LibraryGame? = null

    private fun dropWifi(seat: WifiSeat) {
        WifiParty.drop(seat)
        if (seat === wifiVideo) stopVideo()
        // Also when it's only being kept for a guest on their way back.
        if (seat.port in players.ports && players.descriptor(seat.port) == seat.pad.descriptor) players.remove(seat.port)
        if (!seat.connected) qr = null
    }

    private fun cancelInvite() {
        wifiSeats.values.firstOrNull { !it.connected }?.let(::dropWifi)
        wifiFailed = false
        bluetoothOnly = false
    }

    private fun offerWifi(dialog: Sheet, p: Int) {
        if (wifiFailed) {
            dialog.item("New QR code", "Code expired or Wi-Fi unavailable. Check your connection.") {
                wifiFailed = false
                renderPlayers(dialog)
            }
        } else {
            val bitmap = qr
            if (bitmap == null) dialog.control(label("Preparing QR code…", 15f))
            else dialog.control(android.widget.ImageView(host).apply {
                adjustViewBounds = true
                maxHeight = dp(248)
                contentDescription = "One-time invitation for P${p + 1}"
                setImageBitmap(bitmap)
            })
            dialog.control(label("On the other phone, choose Play with a friend → Scan to join. Use the same Wi-Fi. Code expires in one minute.", 15f))
            if (wifiSeats[p] == null) listenWifi(p)
        }
        dialog.item("Use Bluetooth instead", "No shared Wi-Fi needed", R.drawable.seat_bluetooth) {
            cancelInvite()
            bluetoothOnly = true
            renderPlayers(dialog)
            if (checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                nearby.launch(BLUETOOTH_CONNECT)
            else turnOnBluetooth()
        }
        dialog.option("Cancel invitation", close = false) { dialog.back?.invoke() }
    }

    private fun listenWifi(p: Int) {
        val seat = WifiSeat(this, p, style)
        wifiSeats[p] = seat
        tellGuests()
        seat.start()
    }

    /** False while a guest waits for a game with enough seats. */
    private fun seated(seat: WifiSeat) = seat.port in players.ports && players.pad(seat.port) == seat.pad

    private val party = object : WifiParty.Host {
        override fun ticket(seat: WifiSeat, bytes: ByteArray) {
            lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.Default) { WifiTicket.bitmap(WifiTicket.encode(seat.port, bytes)) }
                if (wifiSeats[seat.port] === seat && !seat.connected) {
                    qr = bitmap
                    multiplayer?.let(::renderPlayers)
                }
            }
        }

        override fun joined(seat: WifiSeat, back: Boolean) {
            val p = seat.port
            if (back) {
                // Someone else may have been given the seat meanwhile. Extra players wait for a game with room.
                if (p < seatCount && players.pad(p) != null) return dropWifi(seat)
                toast("P${p + 1} is back")
                updateControllers()
                return welcomeGuests()
            }
            qr = null
            val dialog = multiplayer
            if (dialog?.isShowing != true || players.pad(p) != null || p >= seatCount) return dropWifi(seat)
            players.place(p, seat.pad)
            expected = null
            page = ControllersPage.All
            publishPlayers()
            dialog.dismiss()
            if (seat.wantsVideo) startWifiVideo(seat)
            resumeGame()
            toast("P${p + 1} joined over Wi-Fi")
        }

        override fun input(seat: WifiSeat, state: ByteArray) {
            if (!seated(seat)) return
            if (seat.port == 1) when (WifiPad.videoRequest(state)) {
                true -> {
                    seat.wantsVideo = true
                    startWifiVideo(seat)
                }
                false -> {
                    seat.wantsVideo = false
                    if (wifiVideo === seat) stopVideo()
                }
                null -> Unit
            }
            if (playing && ::core.isInitialized && core.ready) wifiInput.apply(state, players, seat.port, style)
        }

        override fun lost(seat: WifiSeat) {
            if (wifiVideo === seat) stopVideo()
            if (seated(seat)) players.hold(seat.port, seat.pad.descriptor, seat.pad.name)
            if (resumed) toast("P${seat.port + 1} lost connection. Keeping the seat for two minutes.")
            multiplayer?.let(::renderPlayers) ?: publishPlayers()
        }

        override fun ended(seat: WifiSeat) {
            dropWifi(seat)
            if (seat.connected) toast("P${seat.port + 1} disconnected") else wifiFailed = true
            multiplayer?.let(::renderPlayers) ?: publishPlayers()
        }
    }

    /** Tells every Wi-Fi guest what to show. */
    private fun tellGuests(phase: WifiStatus.Phase = if (choosing) WifiStatus.Phase.CHOOSING else WifiStatus.Phase.PLAYING) {
        for ((p, seat) in wifiSeats) seat.status(WifiStatus(
            if (phase == WifiStatus.Phase.PLAYING && p >= seatCount) WifiStatus.Phase.WAITING else phase, style, casting.value))
    }

    /** The game is on screen: new, back from another app, or moved to or from a TV. */
    private fun welcomeGuests() {
        if (!resumed || leaving || !::core.isInitialized || !core.ready) return
        tellGuests()
        wifiSeats[1]?.takeIf { it.live && it.wantsVideo && !choosing }?.let(::startWifiVideo)
    }

    private fun startWifiVideo(seat: WifiSeat) {
        if (video != null || seat.port != 1 || wifiSeats[1] !== seat) return
        wifiVideo = seat
        video = GameVideo(this, core.view, console.aspect, seat::video) {
            seat.wantsVideo = false
            stopVideo()
            toast("Linked Play ended. Wi-Fi controls are still connected.")
            multiplayer?.let(::renderPlayers)
        }
        video?.start()
        multiplayer?.let(::renderPlayers)
    }

    private fun guestPhone() = peers.singleOrNull { it.name == seats.value.getOrNull(1) }

    private fun stopVideo() {
        sharing?.invitation?.value = null
        wifiVideo = null
        sharing = null
        video?.stop()
        video = null
    }

    private fun startVideo(peer: PlayerLink.Peer) {
        if (peer !== guestPhone() || video != null) return
        sharing = peer
        video = GameVideo(this, core.view, console.aspect, { bytes -> peer.invitation.value = bytes }) { started ->
            stopVideo()
            if (resumed) toast(if (started) "Linked Play ended."
                else "Linked Play didn’t start. Join within a minute on the same Wi-Fi.")
            multiplayer?.let { renderPlayers(it) }
        }
        video?.start()
    }

    private fun showSeats(pad: GamepadView) {
        val off = players.deviceOff(shareP1)
        val kinds = pairedKinds()
        pad.lobby = Lobby(thisKind.takeUnless { off }, (0 until seatCount).map { p ->
            players.pad(p)?.let { SavedControllers.Entry(it.descriptor, it.name, kind(it, kinds), 0) }
        })
        // The controls are needed again, so light the screen.
        if (pad.locked && !off) touchBrightness()
        pad.locked = off
    }

    override fun onLocked() {
        toast("${players.name(0)} is P1. To use the touchscreen too, open Controllers and tap P1.")
    }

    /** Remembers seats the player just changed, for the next game. Wi-Fi guests come and go with their invitation. */
    private fun keepSeats() {
        val connected = input.gamepads().map { it.descriptor }
        Seating.plan = players.plan(seatCount, Seating.plan) { wifiSeats[it] == null }
            .let { plan -> plan.copy(benched = plan.benched.intersect(connected.toSet())) }
    }

    private fun publishPlayers() {
        if (!::players.isInitialized) return
        seats.value = players.ports.map { p ->
            if (p < 2 || fourScore) players.pad(p)?.name else null
        }
        if (sharing != null && sharing !== guestPhone()) stopVideo()
        pad?.let(::showSeats)
        if (players.ports.none { seats.value[it] != null && wifiSeats[it]?.connected != true }) {
            val link = playerLink ?: return
            playerLink = null
            if (peers.none { it.quit.value }) return link.cancel()
            // A guest that was just asked to leave needs a moment to hear it.
            parting = link
            main.postDelayed({ if (parting === link) stopParting() }, 1000)
            return
        }
        if (!resumed || playerLink?.isActive == true) return
        stopParting()
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        playerLink = lifecycleScope.launch {
            PlayerLink.host(adapter, seats, style, casting, { peer, online ->
                if (online) peers.add(peer) else peers.remove(peer)
                if (sharing != null && sharing !== guestPhone()) stopVideo()
                if (resumed && !isDestroyed) multiplayer?.let { renderPlayers(it) }
            }) { peer, sticks -> guestSticks(peer, sticks) }
        }
    }

    private fun stopParting() {
        parting?.cancel()
        parting = null
    }

    override fun onStop() {
        if (::players.isInitialized) cancelInvite()
        stopVideo()
        when {
            isChangingConfigurations -> Unit // Moving to a TV or another game. Everyone stays.
            isFinishing -> WifiParty.close()
            else -> {
                wifiSeats.values.filter { !it.listens }.forEach(::dropWifi)
                tellGuests(WifiStatus.Phase.PAUSED)
                WifiParty.hold()
            }
        }
        stopParting()
        playerLink?.cancel()
        playerLink = null
        super.onStop()
    }

    private var multiplayer: Sheet? = null
    private val pairing = ControllerPairing(this) { sheet?.isShowing == true }
    private val hostVisibility = BluetoothVisibility(this) { seconds ->
        if (seconds > 0) toast("On the controller phone, tap Find host phone now.")
        else toast("Visibility canceled.")
    }
    /** Opened with Play with a friend, until play starts. Kept when the game moves to a TV. */
    private var inviting = false
    private val nearby = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) turnOnBluetooth()
    }
    private val bluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    private var joining: Int? = null
    private var page: ControllersPage = ControllersPage.All
    private var expected: Int? = null
    private var expectedUntil = 0L
    private val saved by lazy { SavedControllers(this) }
    private val recorded = mutableSetOf<Int>()
    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = updateControllers()
        override fun onInputDeviceRemoved(id: Int) = updateControllers()
        override fun onInputDeviceChanged(id: Int) = updateControllers()
    }
    private val main = Handler(Looper.getMainLooper())
    private var carFrames: CarFrames? = null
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
        val game = File(savedInstanceState?.getString("game") ?: intent.getStringExtra(EXTRA_GAME) ?: run { finish(); return })
        console = Console.forFile(game) ?: run { finish(); return }
        if (!console.available) { finish(); return }
        val psp = console == Console.PSP
        if (console.hardware && getSystemService(android.app.ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion < 0x30000) {
            toast("${console.label} needs OpenGL ES 3.")
            finish()
            return
        }
        if (car && (Build.VERSION.SDK_INT < 35 || display?.displayId == Display.DEFAULT_DISPLAY)) {
            toast("Launch from Android Auto while parked.")
            finish()
            return
        }
        if (owner != null) {
            toast("Close the current game first.")
            finish()
            return
        }
        owner = this
        WifiParty.host = party
        files = Games.files(this, game)
        style = console.style
        rotate()
        // LibretroDroid 0.14 has exactly four native pad states. NES uses all four with the Four Score.
        val ports = when (console) {
            Console.NES -> 4
            Console.SNES, Console.PLAYSTATION, Console.PS2 -> 2
            else -> 1
        }
        players = PlayerInputs(ports, { port, code, down ->
            core.view.sendKeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, port)
        }, { port, x, y ->
            core.view.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, x.toFloat(), y.toFloat(), port)
        }, { port, x, y, right ->
            val source = if (right) GLRetroView.MOTION_SOURCE_ANALOG_RIGHT else GLRetroView.MOTION_SOURCE_ANALOG_LEFT
            core.view.sendMotionEvent(source, x, y, port)
            if (port == 0 && (x != 0f || y != 0f)) monitor?.input()
        })
        if (savedInstanceState != null) {
            val connected = input.gamepads()
            for (p in players.ports) {
                val descriptor = savedInstanceState.getString("pad$p") ?: continue
                val id = savedInstanceState.getInt("device$p", -1)
                players.remember(p, descriptor, savedInstanceState.getString("name$p"))
                // A cast handoff can keep two identical pads connected with the same descriptor.
                connected.find { it.id == id && it.descriptor == descriptor }?.let { players.assign(p, it) }
            }
        }
        // Guests in seats 3 and 4 came from a four-player game, so make room for them in the next one.
        fourScore = console == Console.NES && (savedInstanceState?.getBoolean("fourScore") == true ||
            game.absolutePath in Seating.fourScore || wifiSeats.keys.any { it > 1 })
        // Only a game that's moving to another screen already has its seats.
        if (savedInstanceState?.getBoolean("moved") != true)
            Seating.plan?.let { players.follow(it, (0 until seatCount).filter { p -> wifiSeats[p] == null }) }
        for (seat in wifiSeats.values) if (seat.connected && !seat.live && seat.port in players.ports)
            players.hold(seat.port, seat.pad.descriptor, seat.pad.name)
        savedInstanceState?.getStringArrayList("benched")?.let { players.bench(it) }
        input.registerInputDeviceListener(devices, main)
        updateControllers()
        phoneChosen = savedInstanceState?.getBoolean("phone") ?: false
        inviting = players.ports.last > 0 &&
            (savedInstanceState?.getBoolean("friend") ?: intent.getBooleanExtra(EXTRA_FRIEND, false))
        sessionStart = savedInstanceState?.getLong("session") ?: SystemClock.elapsedRealtime()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()
        onBackPressedDispatcher.addCallback(this) { onMenu() }

        lifecycleScope.launch {
            val setup = withContext(Games.io) {
                runCatching {
                    files.migrate(Games.list(this@GameActivity))
                    val system = if (psp) pspSystem(this@GameActivity) else Games.system(this@GameActivity)
                    system.absolutePath to if (console.hardware) null else files.sram.takeIf(File::isFile)?.readBytes()
                }
            }
            if (setup.isFailure) {
                android.util.Log.e("BitCaster", "Game setup failed", setup.exceptionOrNull())
                toast("Couldn’t open game saves.")
                finish()
                return@launch
            }
            if (!car && !phoneChosen) Tv.find(this@GameActivity)?.let { display ->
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
                systemDirectory = setup.getOrThrow().first
                savesDirectory = Games.saves(this@GameActivity).absolutePath
                saveRAMState = setup.getOrThrow().second
                shader = if (tv != null && smooth) ShaderConfig.Default else ShaderConfig.Sharp
                // The core crops the side borders by default, and some games draw their HUD there.
                if (console == Console.PLAYSTATION) variables = arrayOf(Variable("pcsx_rearmed_show_overscan", "auto"))
                if (psp) variables = arrayOf(
                    Variable("ppsspp_backend", "opengl"),
                    Variable("ppsspp_cpu_core", "JIT"),
                    Variable("ppsspp_fast_memory", "disabled"),
                    Variable("ppsspp_internal_resolution", pspResolution(if (tv != null) pspScale else 1)),
                    Variable("ppsspp_texture_scaling_level", "disabled"),
                    Variable("ppsspp_frameskip", "disabled"),
                    Variable("ppsspp_auto_frameskip", "disabled"),
                    Variable("ppsspp_software_rendering", "disabled"),
                )
                if (car && BuildConfig.CAR_AUDIO && fastCarAudio) {
                    variables = variables + Variable("bitcaster_car_audio", "low_latency")
                }
                if (car && BuildConfig.CAR_AUDIO) variables = variables + carOutput(carSound(game))
                rumbleEventsEnabled = feedback.available
                // Give the audio buffer more headroom during casting.
                preferLowLatencyAudio = tv == null
            })
            if (console == Console.PS2) {
                // Play! reports 60 fps. TV surfaces already request their own display rate.
                view.holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        if (tv == null && Build.VERSION.SDK_INT >= 30 && holder.surface.isValid) {
                            runCatching { holder.surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
                        }
                        if (BuildConfig.DEBUG) android.util.Log.d("BitCasterPerf", "PS2 surface ${width}x$height")
                    }
                })
            }
            if (car && Build.VERSION.SDK_INT >= 35) {
                val hz = display?.refreshRate ?: 60f
                carFrames = CarFrames(view, hz, main)
                if (BuildConfig.DEBUG) android.util.Log.d("BitCasterPerf", "Android Auto display: $hz Hz")
            }
            core = Session(view, files)
            val player = Player.P1
            monitor = tv?.let { LinkMonitor(this@GameActivity, player, game.nameWithoutExtension, it.display.name, sessionStart) }
            casting.value = tv?.let { PlayerLink.Cast(game.nameWithoutExtension, it.display.name, sessionStart) }
            if (!car) {
                pad = GamepadView(this@GameActivity, monitor ?: view, player, this@GameActivity,
                    console, monitor != null, feedback,
                    openPlayers = if (players.ports.last > 0) ::openPlayers else null).also {
                    showSeats(it)
                    if (savedInstanceState != null) it.skipBoot()
                }
            }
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
                // Before restoring, so a saved state comes back with the same pad plugged in.
                if (console == Console.PLAYSTATION) core.dualShock()
                if (!core.start(savedInstanceState?.getBoolean("restore", true) ?: intent.getBooleanExtra(EXTRA_CONTINUE, false))) {
                    toast("Couldn’t restore progress.")
                }
                if (fourScore && !core.fourScore(true)) {
                    fourScore = false
                    publishPlayers()
                    toast("Couldn’t enable Four Score.")
                }
                syncPlayback()
                recheck()
                welcomeGuests()
                invite()
                while (isActive && console.recoveryIntervalMs > 0) {
                    delay(console.recoveryIntervalMs)
                    if (playing) core.refresh()
                }
            }
            if (car) carFrame = FrameLayout(this@GameActivity).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                addView(view, FrameLayout.LayoutParams(-1, -1))
                addView((this@GameActivity as android.content.Context).label("Paused", 40f, bold = true).apply {
                    gravity = Gravity.CENTER
                    setBackgroundColor(0xa8050410.toInt())
                    visibility = View.GONE
                    carPaused = this
                }, FrameLayout.LayoutParams(-1, -1))
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitCar() }
            }
            setContentView(pad ?: carFrame ?: view)
            tv?.attachGame(view, tvHeight, console.aspect, picture)
            syncPlayback()
            displays.registerDisplayListener(listener, main)
            touchBrightness()
        }
    }

    internal val acceptsPhoneInput get() = car && playing && core.ready

    internal fun phonePad(phone: MainActivity): GamepadView {
        val status = LinkMonitor(phone, Player.P1, files.game.nameWithoutExtension,
            "Android Auto", sessionStart, androidAuto = true)
        status.running = playing
        monitor = status
        return GamepadView(phone, status, Player.P1, this, console, true, feedback).also {
            pad = it
            showSeats(it)
        }
    }

    /** The controls, under a note for when a controller opened the menu on the dashboard. */
    internal fun phoneScreen(phone: MainActivity): View = FrameLayout(phone).apply {
        addView(phonePad(phone), FrameLayout.LayoutParams(-1, -1))
        addView(LinearLayout(phone).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xd8050410.toInt())
            isClickable = true
            fun row(view: View) = addView(view, LinearLayout.LayoutParams(-2, -2))
            row(phone.label("Paused", 24f, bold = true))
            row(phone.label("The menu is on the dashboard", 16f, muted).apply { setPadding(0, phone.dp(6), 0, phone.dp(20)) })
            row(phone.label("Open menu here", 16f, panel, true).apply {
                minHeight = phone.dp(48)
                setPadding(phone.dp(24), 0, phone.dp(24), 0)
                background = phone.round(mint, 14)
                tap { menuHere() }
            })
            visibility = if (controllerMenu) View.VISIBLE else View.GONE
            phoneNote = this
        }, FrameLayout.LayoutParams(-1, -1))
    }

    private var phoneNote: View? = null
    private var menuKeys = menuKeys(sony = false, learned = null)
    private val menuCombo = MenuCombo()
    /** A controller opened the menu. It goes on the dashboard, because the phone may be in a pocket. */
    internal var controllerMenu = false
        private set(value) {
            field = value
            phoneNote?.visibility = if (value) View.VISIBLE else View.GONE
        }

    /** The phone gets a paired controller's keys even while the menu is on the dashboard. */
    internal fun menuKey(event: KeyEvent) = sheet?.gamepad(event) == true

    internal fun menuMove(event: MotionEvent) = sheet?.gamepad(event) == true

    internal fun menuHere() {
        controllerMenu = false
        showMenu()
    }

    private var phoneLost = false

    /** Pauses when BitCaster closes on the phone, so the game doesn't play on without its controls. */
    internal fun phoneGone() {
        if (paused) return showMenu()
        // Checked again when the current save or load is done.
        phoneLost = busy
        pauseFor {
            core.backgroundSave()
            menuHost = this
            sheet = Sheet(this, "Open BitCaster on your phone", "Your game is paused and saved.").apply {
                setOnCancelListener { resumeGame() }
                option("Resume", mint) { resumeGame() }
                option("Exit to games", danger) { if (friends) confirmEnd() else exit() }
                show()
            }
        }
    }

    /** Menus open on the phone when it shows the controls, so nobody has to reach for the dashboard. */
    private val host: ComponentActivity get() = if (car && !controllerMenu) CarControls.screen ?: this else this
    // Views and messages are made for the screen that shows them. These replace the Context helpers here.
    private fun toast(text: String) = host.toast(text)
    private fun dp(n: Int) = host.dp(n)
    private fun label(text: String, size: Float, color: Int = android.graphics.Color.WHITE, bold: Boolean = false) =
        host.label(text, size, color, bold)

    private val thisDevice get() = host.thisDevice
    private val thisKind get() = host.thisKind

    private var menuHost: ComponentActivity? = null
    private var menuPage: ControllersPage? = null

    /** Closes the menu without resuming. [showMenu] opens it again where the controls are now. */
    private fun hideMenu() {
        menuPage = if (multiplayer?.isShowing == true) page else null
        val open = sheet
        // Cleared first, so listeners can tell this from a person closing the menu.
        multiplayer = null
        sheet = null
        configuring = false
        open?.dismiss()
    }

    internal fun showMenu() {
        if (!paused || busy || leaving || !resumed) return
        if (sheet?.isShowing == true) {
            if (menuHost === host) return
            hideMenu()
        }
        val page = menuPage
        menuPage = null
        if (page == null) showPause() else {
            showPlayers(direct = inviting, first = page)
            showCarPaused()
        }
    }

    private var carPaused: View? = null
    private fun showCarPaused(show: Boolean = true) {
        carPaused?.visibility = if (show && paused && host !== this) View.VISIBLE else View.GONE
    }

    internal fun detachPhone() {
        if (paused && menuHost !== this) hideMenu()
        clearPad()
        pad = null
        monitor = null
        phoneNote = null
    }

    private fun rotate() {
        if (car) {
            CarControls.screen?.let { it.requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(it)) }
            return
        }
        requestedOrientation = AutoRotate.orientation(AutoRotate.enabled(this), style.diamond)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideBars()
        if (::core.isInitialized) {
            releaseInputs()
            syncPlayback()
            pad?.requestApplyInsets()
            pad?.requestLayout()
        }
        if (host === this) sheet?.window?.setLayout(minOf(resources.displayMetrics.widthPixels, dp(520)), -2)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("phone", phoneChosen)
        outState.putBoolean("friend", inviting)
        outState.putBoolean("fourScore", fourScore && next == null)
        if (::files.isInitialized) outState.putString("game", (next?.files ?: files).game.absolutePath)
        outState.putBoolean("restore", next?.saved ?: true)
        outState.putBoolean("moved", next == null)
        if (::players.isInitialized && (next == null || Seating.plan == null)) for (p in players.ports) {
            if (wifiSeats[p]?.connected == true) continue
            outState.putString("pad$p", players.descriptor(p))
            outState.putString("name$p", players.name(p))
            players.pad(p)?.let { outState.putInt("device$p", it.id) }
        }
        if (::players.isInitialized) outState.putStringArrayList("benched", ArrayList(players.benched()))
        outState.putLong("session", if (next == null) sessionStart else SystemClock.elapsedRealtime())
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        WifiParty.back()
        updateControllers()
        hideBars()
        syncPlayback()
        touchBrightness()
        recheck()
        welcomeGuests()
        invite()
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
        if (car) CarControls.game(this, false)
        if (owner === this) owner = null
        if (WifiParty.host === party) WifiParty.host = null
        if (owner == null && isFinishing) WifiParty.close()
        if (::core.isInitialized) core.destroy()
        tv?.dismiss()
        super.onDestroy()
    }

    private fun syncPlayback() {
        if (!::core.isInitialized) return
        if (!paused) controllerMenu = false
        if (playing && core.ready && feedback.available && feedback.options.rumble && feedback.options.impacts) {
            if (impacts == null) impacts = lifecycleScope.launch { watchImpacts(core.view, feedback) }
        } else {
            impacts?.cancel()
            impacts = null
        }
        if (!playing) {
            menuCombo.clear()
            feedback.stop()
            releaseInputs()
        }
        else if (core.ready && tilt.options.enabled && !tilt.start { _, direction ->
            pad?.tilt(direction.x, direction.y)
        }) toast("Tilt unavailable. Use the D-pad.")
        if (playing && core.ready && activePlay.options.enabled && !activePlay.start { movement ->
            pad?.active(movement, activePlay.options)
        }) toast("Active Play unavailable. Use the touch controls.")
        if (playing) tv?.run { if (limit != tvHeight) resizeGame(tvHeight) }
        monitor?.running = playing
        showCarPaused()
        core.running(playing)
        carFrames?.running = playing
        if (car) CarControls.game(this, resumed && !leaving && core.ready)
    }

    private fun recheck() {
        if (car) return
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

    private fun switchDisplay(newPspScale: Int? = null) = action {
        val lost = tv?.let { !it.isShowing || !Tv.isTv(it.display) } == true
        if (core.ready && !core.save(files.handoff, allowFallback = lost || !core.hardware) && !lost) {
            phoneChosen = tv == null
            toast("Couldn’t save progress. Try again.")
            return@action
        }
        if (newPspScale != null) tvPrefs.edit().putInt("pspScale", newPspScale).apply()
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
                    if (phoneLost && CarControls.screen == null) phoneGone()
                    phoneLost = false
                }
            }
        }
    }

    override fun onMenu() = pauseFor { showPause() }

    private fun openPlayers() = pauseFor {
        sheetHasTv = Tv.find(this) != null
        showPlayers(direct = true)
    }

    /** Goes straight to connecting the other phone, or to the players if P2 is already here. */
    private fun invite() {
        if (!inviting) return
        pauseFor {
            sheetHasTv = Tv.find(this) != null
            val open = players.name(1) == null
            showPlayers(direct = true, first = if (open) ControllersPage.Phone(1) else ControllersPage.All)
            if (BuildConfig.LINKED_PLAY) return@pauseFor
            // The other phone looks for this one by name, and Linked Play needs the same access.
            if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                nearby.launch(BLUETOOTH_CONNECT)
            else turnOnBluetooth()
        }
    }

    private fun turnOnBluetooth() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) runCatching { bluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
    }

    private fun pauseFor(show: () -> Unit) {
        if (!playing || !::core.isInitialized || !core.ready) return
        paused = true
        syncPlayback()
        // Systems with a long recovery interval would otherwise resume from an old snapshot.
        if (style.diamond || console == Console.GBA) lifecycleScope.launch { core.refresh() }
        show()
    }

    private fun resumeGame() {
        if (inviting) setResult(RESULT_OK)
        inviting = false
        paused = false
        syncPlayback()
        hideBars()
        recheck()
        offerSetup()
    }

    private fun fitCar() {
        val frame = carFrame ?: return
        if (frame.width > 0 && frame.height > 0)
            picture.fit(core.view, frame.width.toFloat() / frame.height, console.aspect)
    }

    private var sheetHasTv = false

    private val padStick get() = style.analog && players.ports.any { players.pad(it) != null }

    /** Everything about how this game looks, sounds and plays. Changes apply at once and the menu stays open. */
    private fun showOptions() {
        val connected = if (car) null else Tv.find(this)
        val onTv = tv != null || connected != null
        sheet = Sheet(host, "Game options").apply {
            setOnCancelListener { showPause() }
            if (car || onTv) choice(if (car) "Picture" else "TV picture", "Zoom can cut off the edges",
                TvPicture.entries.map { it to it.label }, picture) {
                tvPrefs.edit().putString(pictureKey, it.name).apply()
                tv?.run { resizeGame(limit, it) }
                fitCar()
            }
            if (car && BuildConfig.CAR_AUDIO) choice("Sound", "Wireless delays the car’s sound",
                listOf(CarSound.CAR to "Car", CarSound.PROMPT to "Car voice (test)", CarSound.PHONE to "Phone"),
                carSound(files.game)) {
                setCarSound(files.game, it)
                lifecycleScope.launch { if (!core.output(carOutput(it))) toast("Restart the game to change the sound.") }
            }
            if (onTv) choice("TV quality", "720p can stop stutter", listOf(1080 to "1080p", 720 to "720p"), tvHeight) {
                // Takes effect on Resume. A paused game can't redraw at the new size.
                tvPrefs.edit().putBoolean("performance", it == 720).apply()
            }
            if (onTv && console == Console.PSP) choice("PSP resolution",
                if (tv == null) "Higher may slow play" else "Higher may slow play. Changing it reloads the game.",
                (1..4).map { it to "${it}×" }, pspScale) {
                if (tv == null) tvPrefs.edit().putInt("pspScale", it).apply() else switchDisplay(it)
            } else if (onTv && !console.hardware) switch("Smoothing", "Softens pixel edges on the TV", smooth) {
                tvPrefs.edit().putBoolean("smooth.$console", it).apply()
                if (tv != null) core.setSmoothing(it)
            }
            if (padStick) switch("Left stick as d-pad", "Turn off if a game already uses the stick", stickMoves) { stickMoves = it }
            tiles(buildList {
                if (!controllerMenu) add(Tile("Restart game") { confirmRestart() })
                if (connected != null) add(Tile("Stop casting") {
                    action {
                        if (core.save(files.auto, allowFallback = !core.hardware)) {
                            Tv.stop(this@GameActivity, connected)
                        } else toast("Couldn’t save. Try again.")
                    }
                })
            })
            option("Back", centered = true) { showPause() }
            show()
            if (controllerMenu) selectFirst()
        }
        menuHost = host
        showCarPaused(false)
    }

    /** Another player is here, or on their way back. */
    private val friends get() = !car && (players.ports.drop(1).any { players.pad(it) != null } || wifiSeats.values.any { it.connected })

    private fun exit() = action {
        if (core.save(files.auto, allowFallback = !core.hardware)) {
            leaving = true
            finish()
        } else {
            toast("Couldn’t save progress.")
            confirmExit()
        }
    }

    private fun confirmEnd() {
        sheet = Sheet(host, "Stop playing together?", "Other phones disconnect. To keep everyone here, change game instead.").apply {
            setOnCancelListener { showPause() }
            option("Change game", mint) { showGames() }
            option("Exit to games", danger) { exit() }
            option("Back") { showPause() }
            show()
        }
    }

    /** Swap games without anyone leaving. */
    private fun showGames() {
        choosing = true
        stopVideo()
        tellGuests()
        lifecycleScope.launch {
            val games = withContext(Games.io) {
                Games.list(this@GameActivity).map { LibraryGame(Games.files(this@GameActivity, it)) }
            }.hostGames().filter { it.files.game != files.game }
            if (games.isEmpty()) {
                toast("Add another multiplayer game first.")
                return@launch showPause()
            }
            sheet = Sheet(host, "Change game", "Everyone stays connected.").apply {
                setOnCancelListener { showPause() }
                for (game in games) item(game.name, game.details + if (game.saved) " · Continue" else "", close = true) { change(game) }
                option("Back") { showPause() }
                show()
            }
        }
    }

    private fun showCarGames() {
        lifecycleScope.launch {
            val games = withContext(Games.io) { Games.library(this@GameActivity) }.filter { it.files.game != files.game }
            // The phone may have opened its own menu while the list loaded.
            if (!paused || busy || leaving || !resumed || sheet?.isShowing == true) return@launch
            if (games.isEmpty()) {
                toast("Add another game on your phone first.")
                return@launch showPause()
            }
            menuHost = this@GameActivity
            sheet = carGames(this@GameActivity, "Change game", games, menuKeys) { change(it) }.apply {
                setOnCancelListener { showPause() }
                show()
                selectFirst()
            }
        }
    }

    private fun change(game: LibraryGame) = action {
        if (core.save(files.auto, allowFallback = !core.hardware)) {
            next = game
            leaving = true
            recreate()
        } else {
            choosing = false
            welcomeGuests()
            toast("Couldn’t save progress. Try again.")
        }
    }

    private fun showPause() {
        inviting = false
        if (choosing) {
            choosing = false
            welcomeGuests()
        }
        val connected = if (car) null else Tv.find(this)
        sheetHasTv = connected != null
        val last = files.quick.lastModified()
        val time = if (last == 0L) "No manual save yet" else "Last save · " +
            DateUtils.formatDateTime(this, last, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        menuHost = host
        showCarPaused()
        sheet = Sheet(host, "Paused", if (controllerMenu) "$time\n${menuKeys.chooseName} Select  ·  ${menuKeys.backName} Back" else time).apply {
            setOnCancelListener { resumeGame() }
            option("Resume", mint, centered = true) { resumeGame() }
            tiles(buildList {
                add(Tile("Save") { action { toast(if (core.save(files.quick)) "Saved" else "Couldn’t save.") } })
                add(Tile("Load", enabled = last != 0L) {
                    action { toast(if (core.restore(files.quick)) "Loaded" else "Couldn’t load that save.") }
                })
                if (friends) add(Tile("Change game") { showGames() })
                // The phone's own library is right there otherwise.
                else if (car && host === this@GameActivity) add(Tile("Change game") { showCarGames() })
                if (!controllerMenu) add(Tile("Controllers") { showPlayers() })
                if (!car) add(Tile(if (tv == null) "Play on TV" else "Play on phone") {
                    phoneChosen = tv != null
                    if (tv == null && connected == null) {
                        Tv.openCastSettings(this@GameActivity)
                        resumeGame()
                    } else switchDisplay()
                })
                // Without a TV, car or stick there is nothing else to set.
                if (car || tv != null || connected != null || padStick) add(Tile("Game options") { showOptions() })
                else add(Tile("Restart game") { confirmRestart() })
                if (!controllerMenu) add(Tile("Settings") { showSettings() })
            })
            option("Exit to games", danger, centered = true) { if (friends) confirmEnd() else exit() }
            show()
            if (controllerMenu) selectFirst()
        }
    }

    private fun showSettings() {
        configuring = true
        var opened: Sheet? = null
        opened = host.settings(tilt, feedback, activePlay, pair = { pairing.start() }, restyle = { pad?.reskin() }) {
            // Already gone when the menu moved to another screen.
            if (sheet !== opened) return@settings
            configuring = false
            rotate()
            if (car && BuildConfig.CAR_AUDIO) lifecycleScope.launch { core.output(carOutput(carSound(files.game))) }
            showPause()
        }
        sheet = opened
        opened.show()
    }

    private fun confirmExit() {
        paused = true
        sheet = Sheet(host, "Exit without saving?").apply {
            setOnCancelListener { showPause() }
            option("Keep playing", mint) { resumeGame() }
            option("Exit without saving", danger) { leaving = true; finish() }
            show()
        }
    }

    private fun confirmRestart() {
        sheet = Sheet(host, "Restart game?", "You’ll lose unsaved progress.").apply {
            setOnCancelListener { showPause() }
            option("Cancel", mint) { showPause() }
            option("Restart", danger) { action { if (!core.reset()) toast("Couldn’t restart.") } }
            show()
        }
    }

    /** The bezel's cast key: send the game to the TV, or bring it back, without opening the pause menu. */
    override fun onCast() {
        if (car) return onMenu()
        if (!playing || busy || leaving || !::core.isInitialized || !core.ready) return
        phoneChosen = tv != null
        if (tv == null && Tv.find(this) == null) Tv.openCastSettings(this) else switchDisplay()
    }

    private fun updateControllers() {
        val connected = input.gamepads()
        val kinds = pairedKinds()
        val guests = 1..minOf(players.ports.last, if (fourScore) 3 else 1)
        // The phone page waits as long as it's open. A friend may be installing BitCaster first.
        val waiting = multiplayer != null && page is ControllersPage.Phone
        val joiningPads = if (waiting || inviting) connected else emptyList()
        PadSetups.offered += joiningPads.map { it.id }
        val target = expected?.takeIf { (waiting || SystemClock.elapsedRealtime() < expectedUntil) && it < seatCount }
        if (target == null) expected = null
        val guestPads = wifiSeats.values.filter { it.live && it.port < seatCount }
        // Each Wi-Fi guest has one seat, whichever game is on.
        for (seat in guestPads) if (players.pad(seat.port) == null) players.assign(seat.port, seat.pad)
        val live = connected + guestPads.map { it.pad }
        if (players.update(live, guests, target) { kind(it, kinds) != Kind.GAMEPAD }) {
            expected = null
            if (page is ControllersPage.Choose || page is ControllersPage.Phone) page = ControllersPage.All
            keepSeats()
            players.pad(target!!)?.let { toast("${it.name} is P${target + 1}") }
        }
        for (p in players.ports) {
            val pad = players.pad(p) ?: continue
            // Once per connection, so a controller forgotten during play isn't saved again at once.
            if (wifiSeats[p]?.pad == pad) continue
            if (recorded.add(pad.id)) saved.used(pad, kind(pad, kinds))
        }
        recorded.retainAll(connected.map { it.id }.toSet())
        multiplayer?.let { renderPlayers(it) } ?: publishPlayers()
        offerSetup()
    }

    /** A controller used for the first time. Setup is on the phone, where its buttons can be compared. */
    private fun offerSetup() {
        if (!resumed || busy || leaving || !::core.isInitialized || !core.ready) return
        val dialog = multiplayer?.takeIf { it.isShowing }
        if (dialog == null && !playing) return
        val pads = input.gamepads().filter { pad -> peers.none { it.name == pad.name } }
        val entry = PadSetups.next(this, pads, saved.all(), pairedKinds()) ?: return
        if (dialog != null) return open(dialog, ControllersPage.Setup(entry, ControllersPage.All))
        pauseFor {
            menuHost = host
            showCarPaused()
            sheet = newController(host, entry) { resumeGame() }.apply { show() }
        }
    }

    private fun kind(pad: PlayerInputs.Pad, kinds: Map<String, Kind>? = pairedKinds()) =
        if (wifiSeats.values.any { it.pad == pad }) Kind.PHONE else kinds?.get(pad.name)?.takeIf { it != Kind.GAMEPAD }
            ?: if (peers.any { it.name == pad.name }) Kind.PHONE else Kind.GAMEPAD

    /** How many seats the game has now. NES has four only with the Four Score on. */
    private val seatCount get() = if (fourScore) 4 else minOf(players.ports.last + 1, 2)

    private fun showPlayers(direct: Boolean = false, first: ControllersPage = ControllersPage.All) {
        val dialog = Sheet(host, "Controllers")
        sheet = dialog
        menuHost = host
        multiplayer = dialog
        page = first
        dialog.setOnDismissListener {
            if (multiplayer === dialog) {
                cancelInvite()
                multiplayer = null
                joining = null
                // Only a new controller while the sheet is open takes the chosen seat.
                expected = null
            }
        }
        dialog.setOnCancelListener {
            when {
                inviting && page is ControllersPage.Phone -> { leaving = true; finish() }
                direct -> resumeGame()
                else -> showPause()
            }
        }
        dialog.setOnKeyListener { _, code, event ->
            val target = joining
            when {
                event.menuButton -> {
                    if (event.action == KeyEvent.ACTION_UP) dialog.cancel()
                    true
                }
                target != null && gamepadKey(padPosition(event.device, code)) != null -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        input.gamepads().find { it.id == event.deviceId }?.let { choose(dialog, target, it) }
                    }
                    true
                }
                else -> false
            }
        }
        renderPlayers(dialog)
        dialog.show()
    }

    private fun open(dialog: Sheet, next: ControllersPage) {
        // Leaving the phone page any way but by a phone joining stops waiting for one.
        if (page is ControllersPage.Phone && next !is ControllersPage.Phone) expected = null
        page = next
        renderPlayers(dialog)
    }

    /** Puts [pad] in [port], after a warning if that ends Linked Play. */
    private fun choose(dialog: Sheet, port: Int, pad: PlayerInputs.Pad, confirmed: Boolean = false) {
        val from = players.port(pad.id)
        if (wifiSeats[from]?.connected == true) return toast("Disconnect the Wi-Fi phone first.")
        if (from == port) return open(dialog, ControllersPage.All)
        if (sharing != null && (from == 1 || port == 1) && !confirmed) return open(dialog, ControllersPage.Move(port, pad))
        wifiSeats[port]?.let(::dropWifi)
        players.place(port, pad)
        keepSeats()
        if (expected == port) expected = null
        toast("${pad.name} is P${port + 1}")
        open(dialog, ControllersPage.All)
        updateControllers()
    }

    private fun card(dialog: Sheet, p: Int, kinds: Map<String, Kind>?): View {
        val pad = players.pad(p)
        val name = players.name(p)
        val me = if (p == 0) listOf(thisKind.icon) else emptyList()
        val waitingKind = name?.let { n -> kinds?.get(n) ?: saved.all().find { it.name == n }?.kind } ?: Kind.GAMEPAD
        return when {
            pad != null -> host.seatCard(p, (if (players.deviceOff(shareP1)) emptyList() else me) + kind(pad, kinds).icon, pad.name, when {
                p == 0 -> if (shareP1) "Touchscreen works too" else "Touchscreen off"
                p == 1 && sharing != null -> "Sharing game picture"
                else -> "Connected"
            }, open = false, dim = false) { open(dialog, ControllersPage.Seat(p)) }
            wifiSeats[p]?.connected == true -> host.seatCard(p, listOf(R.drawable.seat_phone), "Wi-Fi P${p + 1}", "Reconnecting…",
                open = true, dim = true) { open(dialog, ControllersPage.Seat(p)) }
            name != null -> host.seatCard(p, me + if (waitingKind == Kind.GAMEPAD) R.drawable.seat_gamepad_off else waitingKind.icon,
                name, if (waitingKind == Kind.GAMEPAD) "Turn it on to connect" else "Tap Reconnect on that device",
                open = true, dim = true) { open(dialog, ControllersPage.Seat(p)) }
            expected == p -> host.seatCard(p, listOf(R.drawable.seat_bluetooth), "Waiting…",
                if (p == 0) "Pair or turn on a controller" else "Pair a controller or connect a phone",
                open = true, dim = false) { open(dialog, ControllersPage.Choose(p)) }
            p == 0 -> host.seatCard(p, me, thisDevice, "Touchscreen", open = false, dim = false) {
                open(dialog, ControllersPage.Choose(p))
            }
            else -> host.seatCard(p, listOf(R.drawable.seat_add), "Add player", "Tap to connect", open = true, dim = false) {
                open(dialog, ControllersPage.Choose(p))
            }
        }
    }

    private var settingUp: ControllersPage? = null

    private fun renderPlayers(dialog: Sheet): Unit = with(dialog) {
        publishPlayers()
        val before = settingUp
        settingUp = null
        val kinds = pairedKinds()
        val current = page
        if (current !is ControllersPage.Phone) cancelInvite()
        joining = (current as? ControllersPage.Choose)?.port
        back = if (current == ControllersPage.All) null else { -> open(dialog, current.parent ?: ControllersPage.All) }
        when (current) {
            ControllersPage.All -> {
                page(if (seatCount == 1) "Your controller" else "Who’s playing?")
                control(host.seatGrid((0 until seatCount).map { card(dialog, it, kinds) }))
                if (wifiVideo != null) option("Stop Linked Play", close = false) {
                    wifiVideo?.wantsVideo = false
                    stopVideo()
                    renderPlayers(dialog)
                }
                if (BuildConfig.LINKED_PLAY && wifiSeats[1] == null) guestPhone()?.let { peer ->
                    if (sharing == null) item("Start Linked Play", "Show the game on ${peer.name} too. Sound stays here.", close = true) {
                        startVideo(peer)
                        resumeGame()
                    } else option("Stop Linked Play", close = false) {
                        stopVideo()
                        renderPlayers(dialog)
                    }
                }
                if (players.ports.last >= 3) option(if (fourScore) "Use two players" else "Use 3–4 players") {
                    action {
                        if (core.fourScore(!fourScore)) {
                            fourScore = !fourScore
                            if (fourScore) {
                                Seating.fourScore += files.game.absolutePath
                                Seating.plan?.let { players.rejoin(it, 2..3) }
                            } else Seating.fourScore -= files.game.absolutePath
                            if (!fourScore) wifiSeats.values.filter { it.port > 1 }.forEach(::dropWifi)
                            tellGuests()
                        }
                        else toast("Couldn’t change Four Score.")
                        paused = true
                        showPlayers()
                    }
                }
                option("Resume", mint) { resumeGame() }
            }
            is ControllersPage.Seat -> {
                val p = current.port
                val pad = players.pad(p)
                val name = players.name(p) ?: return open(dialog, ControllersPage.All)
                page("P${p + 1} · $name")
                wifiSeats[p]?.let { seat ->
                    item("Disconnect phone", "Release this seat", color = danger) {
                        dropWifi(seat)
                        open(dialog, ControllersPage.All)
                    }
                    option("Back", close = false) { open(dialog, ControllersPage.All) }
                    return
                }
                val phone = pad != null && kind(pad, kinds) != Kind.GAMEPAD
                if (pad != null && p == 0) switch("Use the touchscreen too", "Otherwise it’s off while this controller is on", shareP1) {
                    shareP1 = it
                    publishPlayers()
                }
                if (pad == null) control(label("Not connected. Turn it on, or tap Reconnect on that device, and it takes this seat again.", 14f, muted))
                item("Remove from game", when {
                    pad == null -> "Empties this seat"
                    p == 0 -> "Keep playing on the touchscreen"
                    else -> "Stays connected to ${thisDevice.lowercase()}"
                }) {
                    if (sharing != null && p == 1) stopVideo()
                    players.remove(p)
                    keepSeats()
                    toast("$name removed from the game")
                    open(dialog, ControllersPage.All)
                    updateControllers()
                }
                if (pad != null && phone) item("Disconnect ${name}", "It stops being a controller", color = danger) {
                    disconnectPhone(p, pad)
                    open(dialog, ControllersPage.All)
                } else if (pad != null) item("Disconnect controller", "Opens Android’s Bluetooth settings", color = danger) {
                    bluetoothSettings()
                }
                if (pad != null && !phone) option("Test buttons", close = false) {
                    controllerList(saved.all(), listOf(pad), kinds).connected.forEach { open(dialog, ControllersPage.Details(it, current)) }
                }
                option("Change controller", close = false) { open(dialog, ControllersPage.Choose(p)) }
                option("Back", close = false) { open(dialog, ControllersPage.All) }
            }
            is ControllersPage.Choose -> {
                val p = current.port
                page("P${p + 1} plays with")
                if (p > 0 && players.pad(p) == null) item("Invite a friend", "Join with another phone", R.drawable.seat_phone, color = mint) {
                    open(dialog, ControllersPage.Phone(p))
                }
                if (p == 0) item("$thisDevice only", "Touchscreen", thisKind.icon,
                    if (players.pad(0) == null && !players.waiting(0)) "✓" else null) {
                    players.remove(0)
                    keepSeats()
                    if (expected == 0) expected = null
                    open(dialog, ControllersPage.All)
                    updateControllers()
                }
                val connected = input.gamepads()
                for (pad in connected) {
                    val at = players.port(pad.id)
                    item(pad.name, when {
                        at == p -> "In this seat"
                        at in 0 until seatCount -> "Now P${at + 1}. Tap to move it here"
                        else -> "Connected, not in use"
                    }, kind(pad, kinds).icon, if (at == p) "✓" else null) { choose(dialog, p, pad) }
                }
                if (connected.size > 1) control(label("Or press a button on the controller you want.", 13f, muted))
                val live = connected.map { it.descriptor }.toSet()
                val waiting = saved.all().filter { it.descriptor !in live }.stillPaired(kinds)
                if (waiting.isNotEmpty()) control(label("Saved. Choose one, then turn it on.", 13f, muted).apply {
                    setPadding(dp(10), dp(12), dp(10), 0)
                })
                for (entry in waiting) {
                    val at = players.ports.firstOrNull { players.waiting(it) && players.descriptor(it) == entry.descriptor }
                    item(entry.name, when {
                        at == p -> "Waiting in this seat"
                        at != null && at < seatCount -> "Waiting as P${at + 1}. Tap to move it here"
                        else -> lastUsed(entry.used)
                    }, entry.kind.icon, if (at == p) "✓" else null) {
                        players.hold(p, entry.descriptor, entry.name)
                        keepSeats()
                        if (expected == p) expected = null
                        toast(if (entry.kind == Kind.GAMEPAD) "Turn on ${entry.name} to play as P${p + 1}"
                            else "Tap Reconnect on ${entry.name} to play as P${p + 1}")
                        open(dialog, ControllersPage.All)
                        updateControllers()
                    }
                }
                item("Pair a new controller", null, R.drawable.seat_bluetooth) {
                    expect(p)
                    open(dialog, ControllersPage.All)
                    pairing.start()
                }
                if (connected.isNotEmpty() || saved.all().isNotEmpty()) option("Test or forget controllers", close = false) {
                    open(dialog, ControllersPage.Saved(p))
                }
                option("Back", close = false) { open(dialog, ControllersPage.All) }
            }
            is ControllersPage.Phone -> {
                val p = current.port
                page("Invite P${p + 1} · ${files.game.nameWithoutExtension}")
                back = {
                    when {
                        bluetoothOnly && BuildConfig.LINKED_PLAY -> {
                            bluetoothOnly = false
                            expected = null
                            renderPlayers(dialog)
                        }
                        inviting -> dialog.cancel()
                        else -> open(dialog, ControllersPage.Choose(p))
                    }
                }
                if (BuildConfig.LINKED_PLAY && !bluetoothOnly && players.pad(p) == null) {
                    expected = null
                    return offerWifi(dialog, p)
                }
                expect(p)
                control(label("On the other phone, choose Play with a friend → Join over Bluetooth → Find host phone. " +
                    "Select ${hostName()} or tap Reconnect if you’ve played together before.", 15f).apply {
                    maxLines = 8
                    setPadding(dp(10), 0, dp(10), dp(8))
                })
                item("Make ${thisDevice.lowercase()} visible", "Only if the other phone can’t find it") {
                    hostVisibility.request()
                }
                option(if (bluetoothOnly) "Back to QR code" else "Cancel invitation", close = false) { back?.invoke() }
            }
            is ControllersPage.Saved -> {
                page("All controllers")
                controllers(host, controllerList(saved.all(), input.gamepads(), kinds), null) {
                    open(dialog, ControllersPage.Details(it, current))
                }
                option("Back", close = false) { open(dialog, current.parent ?: ControllersPage.All) }
            }
            is ControllersPage.Details -> {
                val entry = current.entry
                controller(host, entry, input.gamepads().any { it.descriptor == entry.descriptor },
                    saved.all().any { it.descriptor == entry.descriptor }, ::bluetoothSettings,
                    { open(dialog, ControllersPage.Setup(entry, current)) }) {
                    open(dialog, ControllersPage.Forget(current))
                }
                option("Back", close = false) { back?.invoke() }
            }
            is ControllersPage.Setup -> {
                val leave = { open(dialog, current.parent ?: ControllersPage.All) }
                if (input.gamepads().none { it.descriptor == current.entry.descriptor }) return leave()
                // Other changes draw this page again. They mustn't lose the buttons already pressed.
                if (before !== current) setUpController(host, current.entry, "Back", leave, leave)
                settingUp = page
            }
            is ControllersPage.Forget -> {
                val entry = current.from.entry
                forgetController(host, entry) { unpair ->
                    saved.forget(entry.descriptor)
                    PadSetups.forget(this@GameActivity, entry.descriptor)
                    toast("Forgot ${entry.name}")
                    open(dialog, current.from.parent ?: ControllersPage.All)
                    if (unpair) bluetoothSettings()
                }
                option("Back", close = false) { back?.invoke() }
            }
            is ControllersPage.Move -> {
                page("Stop Linked Play?")
                control(label("Only P2 can see the game picture. Moving controllers in or out of P2 turns it off.", 14f, muted))
                option("Move and stop sharing", danger, close = false) {
                    stopVideo()
                    choose(dialog, current.port, current.pad, confirmed = true)
                }
                option("Cancel", close = false) { open(dialog, ControllersPage.All) }
            }
        }
    }

    /** The next new controller or phone goes to [port]. Pairing and joining can take a while. */
    private fun expect(port: Int) {
        expected = port
        expectedUntil = SystemClock.elapsedRealtime() + 3 * 60_000L
    }

    @SuppressLint("MissingPermission") // A failure only drops the name from the hint.
    private fun hostName() = runCatching { getSystemService(BluetoothManager::class.java)?.adapter?.name }.getOrNull()
        ?: thisDevice.lowercase()

    private fun bluetoothSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            .onFailure { toast("Bluetooth settings unavailable.") }
    }

    /** A guest phone running this version leaves when asked. An older one only loses its seat. */
    private fun disconnectPhone(p: Int, pad: PlayerInputs.Pad) {
        val peer = peers.find { it.name == pad.name }
        if (sharing != null && p == 1) stopVideo()
        peer?.quit?.value = true
        players.remove(p)
        updateControllers()
        if (peer == null) {
            toast("Removed. To disconnect, tap ••• then Disconnect on ${pad.name}.")
            return
        }
        main.postDelayed({
            if (!isDestroyed && input.gamepads().any { it.id == pad.id })
                toast("${pad.name} is still connected. Disconnect it on that phone.")
        }, 5000)
    }

    override fun onStick(x: Float, y: Float, right: Boolean) { players.stick(0, x, y, touch = true, right = right) }

    /** A guest phone's sticks, sent over the player link. They go to the seat its gamepad has. */
    private fun guestSticks(peer: PlayerLink.Peer, sticks: PlayerLink.Sticks) {
        if (!::players.isInitialized || !::core.isInitialized) return
        val port = players.ports.singleOrNull { players.pad(it)?.name == peer.name } ?: return
        if (!style.analog || !playing) {
            players.stick(port, 0f, 0f)
            players.stick(port, 0f, 0f, right = true)
            return
        }
        fun axis(v: Int) = v.coerceIn(-127, 127) / 127f
        players.stick(port, axis(sticks.lx), axis(sticks.ly))
        if (style.twinSticks) players.stick(port, axis(sticks.rx), axis(sticks.ry), right = true)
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
        clearPad()
    }

    private fun clearPad() {
        pad?.active(ActiveInput.idle)
        pad?.tilt(0, 0)
        pad?.release()
        players.clear()
    }

    private fun controllerPort(id: Int): Int {
        if (!::players.isInitialized) return -1
        val port = players.port(id)
        return if (port in 0..1 || fourScore) port else -1
    }

    private fun isMenuKey(event: KeyEvent) = event.menuButton || event.keyCode == KeyEvent.KEYCODE_BACK

    private fun controllerPause(event: KeyEvent) {
        if (!car) return onMenu()
        pauseFor {
            menuKeys = menuKeys(event.device)
            controllerMenu = true
            showPause()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isMenuKey(event)) return true
        if (playing && event.repeatCount == 0 && menuCombo.down(event.deviceId, keyCode)) {
            controllerPause(event)
            return true
        }
        val port = controllerPort(event.deviceId)
        val code = gamepadKey(padPosition(event.device, keyCode))
        if (port < 0 || code == null) return super.onKeyDown(keyCode, event)
        // This screen's monitor shows P1. Other players see their own presses on their own phones.
        if (playing && ::core.isInitialized && event.repeatCount == 0 && players.key(port, code, true) && port == 0)
            monitor?.input()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isMenuKey(event)) {
            if (event.isCanceled) return true
            // A back swipe on the phone isn't from a controller.
            if (car && (event.menuButton || event.isFromSource(InputDevice.SOURCE_GAMEPAD)))
                controllerPause(event)
            else onMenu()
            return true
        }
        menuCombo.up(event.deviceId, keyCode)
        val port = controllerPort(event.deviceId)
        val code = gamepadKey(padPosition(event.device, keyCode))
        if (port < 0 || code == null) return super.onKeyUp(keyCode, event)
        if (playing && ::core.isInitialized) players.key(port, code, false)
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val port = controllerPort(event.deviceId)
        if (port < 0 || !event.isFromSource(InputDevice.SOURCE_JOYSTICK))
            return super.dispatchGenericMotionEvent(event)
        if (playing && ::core.isInitialized) {
            // A guest phone's gamepad sends its d-pad on X and Y. Its sticks come over the player link.
            val name = players.pad(port)?.name
            val sticks = style.analog && peers.none { it.name == name }
            fun analog(xAxis: Int, yAxis: Int, right: Boolean) {
                val ax = event.getAxisValue(xAxis)
                val ay = event.getAxisValue(yAxis)
                val length = kotlin.math.hypot(ax, ay)
                val flat = event.device?.getMotionRange(xAxis, event.source)?.flat ?: 0f
                val scale = if (length <= maxOf(.12f, flat)) 0f else 1 / maxOf(1f, length)
                players.stick(port, ax * scale, ay * scale, right = right)
            }
            if (sticks) analog(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, false)
            if (sticks && style.twinSticks) {
                if (event.device?.getMotionRange(MotionEvent.AXIS_Z, event.source) != null)
                    analog(MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, true)
                else analog(MotionEvent.AXIS_RX, MotionEvent.AXIS_RY, true)
            }
            val stickOnly = sticks && !stickMoves
            val x = if (stickOnly) event.getAxisValue(MotionEvent.AXIS_HAT_X).toInt()
                else event.direction(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X)
            val y = if (stickOnly) event.getAxisValue(MotionEvent.AXIS_HAT_Y).toInt()
                else event.direction(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)
            if (players.move(port, x, y) && (x != 0 || y != 0) && port == 0) monitor?.input()
        }
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                main.removeCallbacks(dim)
                brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                pad?.skipBoot()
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
        const val EXTRA_CAR = "car"
        // LibretroDroid has process-wide native state. Never start two games across tasks.
        private var owner: GameActivity? = null
        const val EXTRA_GAME = "game"
        const val EXTRA_CONTINUE = "continue"
        const val EXTRA_FRIEND = "friend"
    }
}

/** The Controllers sheet's pages. Back goes to [parent]. */
private sealed class ControllersPage(val parent: ControllersPage? = null) {
    object All : ControllersPage()
    class Seat(val port: Int) : ControllersPage(All)
    class Choose(val port: Int) : ControllersPage(All)
    class Phone(val port: Int) : ControllersPage(Choose(port))
    class Saved(val port: Int) : ControllersPage(Choose(port))
    class Details(val entry: SavedControllers.Entry, from: ControllersPage) : ControllersPage(from)
    class Setup(val entry: SavedControllers.Entry, from: ControllersPage) : ControllersPage(from)
    class Forget(val from: Details) : ControllersPage(from)
    class Move(val port: Int, val pad: PlayerInputs.Pad) : ControllersPage(All)
}
