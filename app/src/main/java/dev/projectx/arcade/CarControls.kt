package dev.projectx.arcade

import android.app.Dialog
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.widget.LinearLayout
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.swordfish.libretrodroid.Variable
import java.lang.ref.WeakReference

internal var Context.fastCarAudio: Boolean
    get() = getSharedPreferences("car", Context.MODE_PRIVATE).getBoolean("fastAudio", true)
    set(value) { getSharedPreferences("car", Context.MODE_PRIVATE).edit().putBoolean("fastAudio", value).apply() }

/** Where a dashboard game's sound goes. Wireless Android Auto buffers car audio by about half a second. */
internal enum class CarSound(val label: String) {
    CAR("Car speakers"), PROMPT("Car speakers · Voice channel (test)"), PHONE("Phone or wired headphones")
}

internal var Context.carSound: CarSound
    get() = getSharedPreferences("car", Context.MODE_PRIVATE).getString("sound", null)
        .let { name -> CarSound.entries.firstOrNull { it.name == name } } ?: CarSound.CAR
    set(value) { getSharedPreferences("car", Context.MODE_PRIVATE).edit().putString("sound", value.name).apply() }

/** Read by the audio patch in scripts/cores. Naming a device skips Android Auto's own routing. */
internal fun Context.carOutput(): Variable = Variable("bitcaster_car_output", when (carSound) {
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
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            safePadding()
            addView(label("Open BitCaster on your phone and choose a game", 24f).apply {
                gravity = Gravity.CENTER
            })
            if (BuildConfig.CAR_AUDIO) {
                fun audioLabel() = if (fastCarAudio) "Audio · Low latency" else "Audio · Standard"
                addView(label(audioLabel(), 20f, mint, true).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(64)
                    setOnClickListener {
                        fastCarAudio = !fastCarAudio
                        text = audioLabel()
                    }
                })
                addView(label("Sound · ${carSound.label}", 20f, mint, true).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(64)
                    setOnClickListener {
                        carSound = CarSound.entries[(carSound.ordinal + 1) % CarSound.entries.size]
                        text = "Sound · ${carSound.label}"
                    }
                })
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) active = this
    }

    override fun onPause() {
        if (active === this) active = null
        super.onPause()
    }

    companion object {
        // Launch from the resumed dashboard activity so the game stays in its task.
        internal var active: CarScreenActivity? = null
            private set
    }
}

/** Both activities run in the phone process. Only the car activity owns the emulator. */
internal object CarControls {
    private var phone = WeakReference<MainActivity>(null)
    private var game: GameActivity? = null
    private var controls: Dialog? = null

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
        val screen = phone.get() ?: return
        if (screen.isFinishing || screen.isDestroyed) return
        // A Bluetooth gamepad paired with the phone may deliver input to its focused window.
        controls = object : Dialog(screen, android.R.style.Theme_Material_NoActionBar_Fullscreen) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (!host.acceptsPhoneInput) return true
                return when (event.action) {
                    KeyEvent.ACTION_DOWN -> host.onKeyDown(event.keyCode, event)
                    KeyEvent.ACTION_UP -> host.onKeyUp(event.keyCode, event)
                    else -> false
                }
            }

            override fun dispatchTouchEvent(event: MotionEvent) =
                !host.acceptsPhoneInput || super.dispatchTouchEvent(event)

            override fun dispatchGenericMotionEvent(event: MotionEvent) = host.dispatchGenericMotionEvent(event)
        }.apply {
            setContentView(host.phonePad(screen))
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            show()
        }
    }
}
