package dev.projectx.arcade

import android.hardware.input.InputManager
import android.view.InputDevice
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
