package dev.projectx.arcade

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.swordfish.libretrodroid.Variable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference

internal var Context.fastCarAudio: Boolean
    get() = getSharedPreferences("car", Context.MODE_PRIVATE).getBoolean("fastAudio", true)
    set(value) { getSharedPreferences("car", Context.MODE_PRIVATE).edit().putBoolean("fastAudio", value).apply() }

/** Where a dashboard game's sound goes. Wireless Android Auto buffers car audio by about half a second. */
internal enum class CarSound(val label: String) {
    CAR("Car speakers"), PROMPT("Car speakers · Voice channel (test)"), PHONE("Phone or wired headphones")
}

/** For games without a choice of their own. */
internal var Context.carSound: CarSound
    get() = carSound(null)
    set(value) { getSharedPreferences("car", Context.MODE_PRIVATE).edit().putString("sound", value.name).apply() }

private fun soundKey(game: File) = "sound." + saveKey(game)

internal fun Context.carSound(game: File?): CarSound =
    chooseCarSound(game) { getSharedPreferences("car", Context.MODE_PRIVATE).getString(it, null) }

/** The game's own choice, then the default, then the car. */
internal fun chooseCarSound(game: File?, saved: (String) -> String?): CarSound =
    listOfNotNull(game?.let(::soundKey), "sound").firstNotNullOfOrNull { key ->
        CarSound.entries.firstOrNull { it.name == saved(key) }
    } ?: CarSound.CAR

internal fun Context.setCarSound(game: File, sound: CarSound) =
    getSharedPreferences("car", Context.MODE_PRIVATE).edit().putString(soundKey(game), sound.name).apply()

/** Read by the audio patch in scripts/cores. Naming a device skips Android Auto's own routing. */
internal fun Context.carOutput(sound: CarSound): Variable = Variable("bitcaster_car_output", when (sound) {
    CarSound.CAR -> "car"
    CarSound.PROMPT -> "prompt"
    CarSound.PHONE -> {
        val outputs = getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        // Bluetooth is left out: it adds its own delay, and may be the car.
        listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            .firstNotNullOfOrNull { type -> outputs.firstOrNull { it.type == type } }
            ?.let { "device:${it.id}" } ?: "car"
    }
})

/** Android Auto owns this display and decides when parked activities may run. */
class CarScreenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 35 || display?.displayId == Display.DEFAULT_DISPLAY) {
            finish()
            return
        }
        Skins.load(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()
        setContentView(CarWelcome(this).also { welcome = it })
    }

    private var welcome: CarWelcome? = null

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        active = this
        hideBars()
        welcome?.start()
        getSystemService(InputManager::class.java).registerInputDeviceListener(devices, null)
        showController()
    }

    override fun onPause() {
        if (active === this) active = null
        getSystemService(InputManager::class.java).unregisterInputDeviceListener(devices)
        games?.dismiss()
        super.onPause()
    }

    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = showController()
        override fun onInputDeviceRemoved(id: Int) = showController()
        override fun onInputDeviceChanged(id: Int) = showController()
    }

    private fun showController() {
        val pad = getSystemService(InputManager::class.java).gamepads().firstOrNull()
        welcome?.controllers(pad?.let {
            PadSetups.get(this, it.descriptor)?.menuKeys?.chooseName ?: if (InputDevice.getDevice(it.id).sony) "✕" else "A"
        }, lobby())
    }

    private var games: Sheet? = null
    private var loading: Job? = null

    /** A controller's keys, from this screen or from the phone's library. Returns false for keys it doesn't use. */
    fun gamepad(event: KeyEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        games?.let { if (it.isShowing) return it.gamepad(event) }
        val setup = event.device?.let { PadSetups.get(this, it.descriptor) }
        when (padPosition(event.device, event.keyCode)) {
            // The screen asks for A, which is either of these. Unused, Android would turn B into Back and close
            // BitCaster on the phone.
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START ->
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                    (event.keyCode == KeyEvent.KEYCODE_BUTTON_START || if (setup != null) event.keyCode == setup.menuKeys.choose
                        else !(event.device.sony && event.keyCode == KeyEvent.KEYCODE_BUTTON_B))) {
                    if (event.keyCode != KeyEvent.KEYCODE_BUTTON_START) learnA(event.device, event.keyCode)
                    showGames(menuKeys(event.device))
                }
            else -> return false
        }
        return true
    }

    fun gamepad(event: MotionEvent) = games?.gamepad(event) == true

    @SuppressLint("RestrictedApi") // A public Activity method. AndroidX only restricts its own override.
    override fun dispatchKeyEvent(event: KeyEvent) = gamepad(event) || super.dispatchKeyEvent(event)

    private fun showGames(keys: MenuKeys) {
        if (loading?.isActive == true) return
        loading = lifecycleScope.launch {
            val all = withContext(Games.io) { Games.library(this@CarScreenActivity) }
            if (active !== this@CarScreenActivity) return@launch
            if (all.isEmpty()) return@launch toast("Add a game on your phone first.")
            games = carGames(this@CarScreenActivity, "Your games", all, keys, "Select + Start opens the menu during a game") {
                startActivity(Intent(this@CarScreenActivity, GameActivity::class.java)
                    .putExtra(GameActivity.EXTRA_CAR, true)
                    .putExtra(GameActivity.EXTRA_GAME, it.files.game.absolutePath)
                    .putExtra(GameActivity.EXTRA_CONTINUE, it.saved))
            }.apply {
                show()
                selectFirst()
            }
        }
    }

    companion object {
        // Launch from the resumed dashboard activity so the game stays in its task.
        internal var active: CarScreenActivity? = null
            private set
    }
}

/** Games on the dashboard for a controller, last played first. Left and right turn the library's carousel of systems. */
internal fun carGames(owner: Activity, title: String, games: List<LibraryGame>, keys: MenuKeys, tip: String? = null,
    play: (LibraryGame) -> Unit): Sheet {
    val systems = games.systems()
    val several = systems.size > 2
    val hint = "${if (several) "◀ ▶ System  ·  " else ""}${keys.chooseName} Play  ·  ${keys.backName} Back"
    return Sheet(owner, title, listOfNotNull(hint, tip).joinToString("\n")).apply {
        fun render(system: Console?) {
            page(title)
            for (game in games) if (system == null || game.console == system)
                item(game.name, game.details + if (game.saved) " · Continue" else "", close = true) { play(game) }
        }
        if (several) {
            val carousel = SystemCarousel(owner, systems) {
                render(it)
                selectFirst()
            }
            header(carousel, owner.dp((owner.resources.configuration.screenHeightDp / 5).coerceIn(82, 140)))
            onShoulder = carousel::shift
        }
        render(null)
    }
}

/** Both activities run in the phone process. Only the car activity owns the emulator. */
internal object CarControls {
    private var phone = WeakReference<MainActivity>(null)
    private var game: GameActivity? = null
    private var controls: Dialog? = null

    /** The phone screen showing the controls, which shows the game's menus too. */
    val screen: MainActivity? get() = if (controls != null) phone.get() else null

    fun phone(activity: MainActivity) {
        if (phone.get() === activity) return
        disconnect()
        phone = WeakReference(activity)
        connect()
    }

    fun leave(activity: MainActivity) {
        if (phone.get() !== activity) return
        disconnect()
        phone.clear()
        // A phone that only turned is back in a moment. Otherwise an open menu moves to the dashboard.
        if (!activity.isChangingConfigurations) connect()
    }

    fun game(activity: GameActivity, visible: Boolean) {
        if (visible && game === activity) return
        if (!visible && game !== activity) return
        disconnect()
        game = if (visible) activity else null
        connect()
    }

    private fun disconnect() {
        val dialog = controls ?: return
        controls = null
        game?.detachPhone()
        dialog.dismiss()
    }

    private fun connect() {
        val host = game ?: return
        val screen = phone.get()
        if (screen == null || screen.isFinishing || screen.isDestroyed) return host.phoneGone()
        // A Bluetooth gamepad paired with the phone may deliver input to its focused window.
        controls = object : Dialog(screen, android.R.style.Theme_Material_NoActionBar_Fullscreen) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (host.controllerMenu) return host.menuKey(event) || super.dispatchKeyEvent(event)
                if (!host.acceptsPhoneInput) return true
                return when (event.action) {
                    KeyEvent.ACTION_DOWN -> host.onKeyDown(event.keyCode, event)
                    KeyEvent.ACTION_UP -> host.onKeyUp(event.keyCode, event)
                    else -> false
                }
            }

            override fun dispatchTouchEvent(event: MotionEvent) =
                !(host.acceptsPhoneInput || host.controllerMenu) || super.dispatchTouchEvent(event)

            override fun dispatchGenericMotionEvent(event: MotionEvent) =
                if (host.controllerMenu) host.menuMove(event) else host.dispatchGenericMotionEvent(event)

            // A back swipe opens the menu, as in any game. Closing the controls would leave the phone without them.
            @Deprecated("Deprecated in Java")
            override fun onBackPressed() {
                if (host.controllerMenu) host.menuHere() else if (host.acceptsPhoneInput) host.onMenu()
            }
        }.apply {
            setContentView(host.phoneScreen(screen))
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            show()
        }
        host.showMenu()
    }
}
