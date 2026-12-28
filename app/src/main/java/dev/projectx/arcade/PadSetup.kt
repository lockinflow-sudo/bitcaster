package dev.projectx.arcade

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent.*

/** What is printed on a controller's bottom, right, left and top buttons. [choose] and [back] are the ones menus use. */
internal enum class PadLabels(val label: String, val detail: String, val faces: List<String>, val choose: Int, val back: Int) {
    NINTENDO("Nintendo", "A on the right, B at the bottom", listOf("B", "A", "Y", "X"), 1, 0),
    XBOX("Xbox", "A at the bottom, B on the right", listOf("A", "B", "X", "Y"), 0, 1),
    PLAYSTATION("PlayStation", "✕ at the bottom, ○ on the right", listOf("✕", "○", "□", "△"), 0, 1);

    /** The order setup asks for the buttons in: the choosing one first, then the rest as they read. */
    val order = if (choose == 0) listOf(0, 1, 2, 3) else listOf(1, 0, 3, 2)
}

/**
 * One controller's buttons, as someone set them up. Android names buttons by position, but some controllers send
 * the names in another order, so [codes] has the key each position really sends: bottom, right, left, top.
 */
internal data class PadSetup(val labels: PadLabels, val codes: List<Int>) {
    /** Android's own key for the position of the button that sent [code]. */
    fun position(code: Int) = codes.indexOf(code).let { if (it < 0) code else POSITIONS[it] }

    val menuKeys get() = MenuKeys(codes[labels.choose], codes[labels.back], labels.faces[labels.choose], labels.faces[labels.back])

    fun save() = (listOf(labels.name) + codes).joinToString(",")

    companion object {
        val POSITIONS = listOf(KEYCODE_BUTTON_A, KEYCODE_BUTTON_B, KEYCODE_BUTTON_X, KEYCODE_BUTTON_Y)

        fun read(saved: String?): PadSetup? {
            val parts = saved?.split(',') ?: return null
            val labels = PadLabels.entries.firstOrNull { it.name == parts[0] } ?: return null
            val codes = parts.drop(1).mapNotNull { it.toIntOrNull() }
            return if (codes.size == 4 && codes.distinct().size == 4) PadSetup(labels, codes) else null
        }

        /** Keys that can be one of the four. The others have a fixed place on every controller. */
        fun usable(code: Int) = code in KEYCODE_BUTTON_A..KEYCODE_BUTTON_Z || code in KEYCODE_BUTTON_1..KEYCODE_BUTTON_16
    }
}

/** Kept on this device by controller. All calls are on the UI thread, some for every key, so reads are cached. */
internal object PadSetups {
    private const val ASKED = "asked"
    private val cache = HashMap<String, PadSetup?>()
    /** Connections that were already offered setup. */
    val offered = mutableSetOf<Int>()

    private fun prefs(context: Context) = context.getSharedPreferences("padSetup", Context.MODE_PRIVATE)

    fun get(context: Context, descriptor: String): PadSetup? {
        if (descriptor !in cache) cache[descriptor] = PadSetup.read(prefs(context).getString(descriptor, null))
        return cache[descriptor]
    }

    fun set(context: Context, descriptor: String, setup: PadSetup) {
        cache[descriptor] = setup
        prefs(context).edit().putString(descriptor, setup.save()).apply()
    }

    /** Someone chose not to. It stays in Settings → Controllers. */
    fun skip(context: Context, descriptor: String) {
        if (!prefs(context).contains(descriptor)) prefs(context).edit().putString(descriptor, ASKED).apply()
    }

    fun forget(context: Context, descriptor: String) {
        cache -= descriptor
        prefs(context).edit().remove(descriptor).apply()
    }

    /** A connected gamepad nobody has been asked about, if there is one. Phones have BitCaster's own buttons. */
    fun next(context: Context, pads: List<PlayerInputs.Pad>, saved: List<SavedControllers.Entry>,
        kinds: Map<String, Kind>?): SavedControllers.Entry? {
        val pad = pads.firstOrNull { it.id !in offered && !prefs(context).contains(it.descriptor) &&
            controllerList(saved, listOf(it), kinds).connected.single().kind == Kind.GAMEPAD } ?: return null
        offered += pad.id
        return controllerList(saved, listOf(pad), kinds).connected.single()
    }
}

/** Android's key for where [code]'s button is on this controller. */
internal fun Context.padPosition(device: InputDevice?, code: Int) =
    if (device == null || !PadSetup.usable(code)) code
    else PadSetups.get(this, device.descriptor)?.position(code) ?: code
