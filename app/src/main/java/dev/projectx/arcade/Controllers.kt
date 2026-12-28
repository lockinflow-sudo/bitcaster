package dev.projectx.arcade

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.MotionEvent
import java.util.regex.Pattern
import kotlin.math.max

internal fun InputManager.gamepads() = inputDeviceIds.asList().mapNotNull { id ->
    val device = getInputDevice(id) ?: return@mapNotNull null
    if (device.isVirtual || !(device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
            device.supportsSource(InputDevice.SOURCE_JOYSTICK))) return@mapNotNull null
    PlayerInputs.Pad(id, device.descriptor, device.name)
}

private const val SONY = 0x054c

/** The keys that choose and go back in a dashboard menu, and what to call them. */
internal class MenuKeys(val choose: Int, val back: Int, val chooseName: String, val backName: String)

/**
 * Android calls the bottom button A on every controller, even where A is printed on the right one, as on
 * Nintendo's. It can't say what is printed, so [learned] comes from the button someone pressed when asked for A:
 * true if A is on the right, null if they haven't been asked.
 */
internal fun menuKeys(sony: Boolean, learned: Boolean?) = when {
    sony -> MenuKeys(KEYCODE_BUTTON_A, KEYCODE_BUTTON_B, "✕", "○")
    learned == null -> MenuKeys(KEYCODE_BUTTON_A, KEYCODE_BUTTON_B, "Bottom button", "Right button")
    learned -> MenuKeys(KEYCODE_BUTTON_B, KEYCODE_BUTTON_A, "A", "B")
    else -> MenuKeys(KEYCODE_BUTTON_A, KEYCODE_BUTTON_B, "A", "B")
}

internal val InputDevice?.sony get() = this?.vendorId == SONY

internal fun Context.menuKeys(device: InputDevice?): MenuKeys {
    if (device != null) PadSetups.get(this, device.descriptor)?.let { return it.menuKeys }
    val prefs = getSharedPreferences("padLabels", Context.MODE_PRIVATE)
    val name = device?.descriptor
    return menuKeys(device.sony, if (name != null && prefs.contains(name)) prefs.getBoolean(name, false) else null)
}

/** Someone was asked to press A, and pressed [key]. */
internal fun Context.learnA(device: InputDevice?, key: Int) {
    if (device == null || device.sony || PadSetups.get(this, device.descriptor) != null) return
    getSharedPreferences("padLabels", Context.MODE_PRIVATE).edit()
        .putBoolean(device.descriptor, key == KEYCODE_BUTTON_B).apply()
}

/** The snapshot button on some Nintendo-style gamepads. Android has no name for it, only the number it sends. */
private const val SNAPSHOT = 319

internal fun snapshot(code: Int, scan: Int) = code == KEYCODE_UNKNOWN && scan == SNAPSHOT

/** One button that opens or closes the menu: Home, where Android passes it on, or the snapshot button. */
internal val KeyEvent.menuButton get() = keyCode == KEYCODE_BUTTON_MODE || snapshot(keyCode, scanCode)

/** Select and Start together open the menu on any controller. Android keeps Home on some of them for itself. */
internal class MenuCombo {
    private var select = -1
    private var start = -1

    /** True when this press completes the pair on one controller. */
    fun down(device: Int, code: Int): Boolean {
        when (code) {
            KEYCODE_BUTTON_SELECT -> select = device
            KEYCODE_BUTTON_START -> start = device
            else -> return false
        }
        return select == start
    }

    fun up(device: Int, code: Int) {
        if (code == KEYCODE_BUTTON_SELECT && select == device) select = -1
        if (code == KEYCODE_BUTTON_START && start == device) start = -1
    }

    /** The menu gets the releases, so they never arrive here. */
    fun clear() {
        select = -1
        start = -1
    }
}

// Match LibretroDroid's Android-to-RetroPad layout when sending to explicit ports.
internal fun gamepadKey(code: Int): Int? = when (code) {
    KEYCODE_BUTTON_A -> KEYCODE_BUTTON_B
    KEYCODE_BUTTON_B -> KEYCODE_BUTTON_A
    KEYCODE_BUTTON_X -> KEYCODE_BUTTON_Y
    KEYCODE_BUTTON_Y -> KEYCODE_BUTTON_X
    KEYCODE_BUTTON_START, KEYCODE_BUTTON_SELECT, in KEYCODE_BUTTON_L1..KEYCODE_BUTTON_THUMBR,
    in KEYCODE_DPAD_UP..KEYCODE_DPAD_RIGHT, in KEYCODE_DPAD_UP_LEFT..KEYCODE_DPAD_DOWN_RIGHT -> code
    else -> null
}

internal fun MotionEvent.direction(hat: Int, stick: Int): Int {
    val dpad = getAxisValue(hat)
    if (dpad != 0f) return dpad.toInt()
    val deadZone = max(.5f, device?.getMotionRange(stick, source)?.flat ?: 0f)
    val value = getAxisValue(stick)
    return when {
        value > deadZone -> 1
        value < -deadZone -> -1
        else -> 0
    }
}

/** Names that controllers use. Anything else is one tap away under Show all Bluetooth devices. */
internal val CONTROLLER_NAMES: Pattern = Pattern.compile(
    "controller|gamepad|game ?pad|joy-?con|joystick|\\bpad\\b|8bitdo|xbox|dualshock|dualsense|" +
        "\\bps[345]\\b|playstation|gamesir|ipega|moga|backbone|nimbus|stratus|kishi|flydigi|shanwan|" +
        "powera|\\bhori\\b|nacon|betop|abxylute",
    Pattern.CASE_INSENSITIVE)
