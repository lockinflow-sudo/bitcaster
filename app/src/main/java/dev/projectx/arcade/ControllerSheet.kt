package dev.projectx.arcade

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.hypot
import kotlin.math.min

/** Controllers for the list: those connected now, then those used before. A new one isn't saved until a game uses it. */
internal class ControllerList(val connected: List<SavedControllers.Entry>, val away: List<SavedControllers.Entry>)

internal fun controllerList(saved: List<SavedControllers.Entry>, live: List<PlayerInputs.Pad>, kinds: Map<String, Kind>?) =
    ControllerList(live.distinctBy { it.descriptor }.map { pad ->
        val kind = kinds?.get(pad.name)
        saved.find { it.descriptor == pad.descriptor }?.let { if (kind == null) it else it.copy(kind = kind) }
            ?: SavedControllers.Entry(pad.descriptor, pad.name, kind ?: Kind.GAMEPAD, 0)
    }, saved.filter { entry -> live.none { it.descriptor == entry.descriptor } })

/** Every controller, with what's connected first. [pair] is null where pairing isn't offered. */
internal fun Sheet.controllers(owner: Activity, list: ControllerList, pair: (() -> Unit)?,
    choose: (SavedControllers.Entry) -> Unit) {
    if (list.connected.isEmpty() && list.away.isEmpty())
        control(owner.note("No controllers yet. Pair one, or turn on one that’s already paired."))
    if (list.connected.isNotEmpty()) control(owner.section("Connected"))
    for (each in list.connected) item(each.name, "●  Connected", each.kind.icon, "›", detailColor = mint) { choose(each) }
    if (list.away.isNotEmpty()) control(owner.section("Not connected"))
    for (each in list.away) item(each.name, owner.lastUsed(each.used), each.kind.icon, "›") { choose(each) }
    if (pair != null) item("Pair a new controller", null, R.drawable.seat_bluetooth, color = mint) { pair() }
}

/** One controller: a button test while it's connected, or how to connect it. */
internal fun Sheet.controller(owner: Activity, entry: SavedControllers.Entry, connected: Boolean, saved: Boolean,
    bluetooth: () -> Unit, setUp: () -> Unit, forget: () -> Unit) {
    page(entry.name)
    if (connected) {
        control(owner.note("●  Connected", mint))
        if (entry.kind == Kind.GAMEPAD && !onDashboard) {
            testButtons(owner, entry)
            item("Button layout", PadSetups.get(owner, entry.descriptor)?.labels?.label ?: "Not set up", mark = "›") { setUp() }
        }
    } else {
        control(owner.note(if (saved) "Not connected  ·  ${owner.lastUsed(entry.used)}" else "Not connected"))
        control(owner.note(if (entry.kind == Kind.GAMEPAD)
            "Turn it on and it will reconnect. If it doesn’t, check that it’s still paired."
            else "It joins while a game is open. Start a game, then choose Pause → Controllers.", Color.WHITE))
        if (entry.kind == Kind.GAMEPAD) option("Open Bluetooth settings", close = false) { bluetooth() }
    }
    if (saved) option("Forget", danger, close = false) { forget() }
}

private fun Sheet.testButtons(owner: Activity, entry: SavedControllers.Entry) {
    val view = ControllerTest(owner, entry.descriptor)
    control(view)
    test = view
}

/**
 * Matches BitCaster to the letters printed on a controller, then to what each of those buttons sends. [leave] is
 * for going back or skipping, and [done] comes after the last button. This adds its own Back.
 */
internal fun Sheet.setUpController(owner: Activity, entry: SavedControllers.Entry, skip: String, leave: () -> Unit,
    done: () -> Unit) {
    page("Set up ${entry.name}")
    back = leave
    control(owner.note("Which buttons does it have?"))
    // The maker's own layout first. Copies often borrow another maker's ID, so it's only a guess.
    val maker = InputDevice.getDeviceIds().asSequence().mapNotNull(InputDevice::getDevice)
        .firstOrNull { it.descriptor == entry.descriptor }?.vendorId
    val guess = when (maker) {
        0x045e -> PadLabels.XBOX
        0x054c -> PadLabels.PLAYSTATION
        else -> PadLabels.NINTENDO
    }
    for (labels in PadLabels.entries.sortedByDescending { it == guess }) item(labels.label, labels.detail, mark = "›") {
        page("Set up ${entry.name}")
        val again = { setUpController(owner, entry, skip, leave, done) }
        back = again
        val view = ControllerTest(owner, entry.descriptor, labels) { codes ->
            PadSetups.set(owner, entry.descriptor, PadSetup(labels, codes))
            done()
        }
        control(view)
        test = view
        option("Start again", close = false) { again() }
    }
    option(skip, close = false) { leave() }
}

/** Setup for a controller that just connected. [closed] comes once, however the sheet closes. */
internal fun newController(owner: Activity, entry: SavedControllers.Entry, closed: () -> Unit) =
    Sheet(owner, entry.name).apply {
        val skipped = {
            PadSetups.skip(owner, entry.descriptor)
            closed()
        }
        setOnCancelListener { skipped() }
        setUpController(owner, entry, "Not now", { cancel() }) {
            page("${entry.name} is ready")
            back = null
            testButtons(owner, entry)
            control(owner.note("Change this any time in Settings → Controllers."))
            option("Done", mint, centered = true) { closed() }
        }
    }

/** Asks before forgetting. [forget] gets true to open Bluetooth settings too, where it can be unpaired. */
internal fun Sheet.forgetController(owner: Activity, entry: SavedControllers.Entry, forget: (unpair: Boolean) -> Unit) {
    page("Forget ${entry.name}?")
    control(owner.note("BitCaster stops remembering it. It stays paired with ${owner.thisDevice.lowercase()}, so it still works if you turn it on."))
    option("Forget", danger, close = false) { forget(false) }
    if (entry.kind == Kind.GAMEPAD) item("Forget and unpair", "Opens Android’s Bluetooth settings", color = danger) { forget(true) }
}

private fun Context.note(text: String, color: Int = muted) = label(text, 14f, color).apply {
    setPadding(dp(10), dp(4), dp(10), dp(8))
}

private fun Context.section(text: String) = label(text, 13f, muted, true).apply {
    setPadding(dp(10), dp(10), dp(10), 0)
    isAccessibilityHeading = true
}

/** The printed names of the bottom, right, left and top buttons, as well as they are known. See [menuKeys]. */
internal fun faceNames(sony: Boolean, learned: Boolean?) = when {
    sony -> listOf("✕", "○", "□", "△")
    learned == true -> listOf("B", "A", "Y", "X")
    else -> listOf("A", "B", "X", "Y")
}

/** What to call a button in the test. [code] is Android's own name for it, such as KEYCODE_BUTTON_16. */
internal fun buttonName(key: Int, code: String, scan: Int, faces: List<String>, nintendo: Boolean = false): String = when (key) {
    KEYCODE_BUTTON_A -> faces[0]
    KEYCODE_BUTTON_B -> faces[1]
    KEYCODE_BUTTON_X -> faces[2]
    KEYCODE_BUTTON_Y -> faces[3]
    KEYCODE_BUTTON_L1 -> if (nintendo) "L" else "L1"
    KEYCODE_BUTTON_R1 -> if (nintendo) "R" else "R1"
    KEYCODE_BUTTON_L2 -> if (nintendo) "ZL" else "L2"
    KEYCODE_BUTTON_R2 -> if (nintendo) "ZR" else "R2"
    KEYCODE_BUTTON_THUMBL -> "L3"
    KEYCODE_BUTTON_THUMBR -> "R3"
    KEYCODE_BUTTON_START -> if (nintendo) "+" else "Start"
    KEYCODE_BUTTON_SELECT -> if (nintendo) "−" else "Select"
    KEYCODE_BUTTON_MODE -> "Home"
    KEYCODE_DPAD_UP -> "Up"
    KEYCODE_DPAD_DOWN -> "Down"
    KEYCODE_DPAD_LEFT -> "Left"
    KEYCODE_DPAD_RIGHT -> "Right"
    // The scan code still tells one unnamed button from another.
    KEYCODE_UNKNOWN -> if (snapshot(key, scan)) "Snapshot" else "Unnamed button $scan"
    else -> code.removePrefix("KEYCODE_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}

/** Lights up what's pressed on one controller. [Sheet] sends it that controller's input while it's on the page. */
internal class ControllerTest(context: Context, private val descriptor: String, private val asking: PadLabels? = null,
    private val learned: (codes: List<Int>) -> Unit = {}) : LinearLayout(context) {
    private val device = InputDevice.getDeviceIds().asSequence().mapNotNull(InputDevice::getDevice)
        .firstOrNull { it.descriptor == descriptor }
    private val setup = if (asking == null) PadSetups.get(context, descriptor) else null
    private val labels = asking ?: setup?.labels
    private val faces = labels?.faces ?: context.getSharedPreferences("padLabels", Context.MODE_PRIVATE).let {
        faceNames(device.sony, if (it.contains(descriptor)) it.getBoolean(descriptor, false) else null)
    }
    private val nintendo = labels == PadLabels.NINTENDO
    /** Setup: what each position sent so far, and how many were asked for. */
    private val codes = IntArray(4)
    private var asked = 0
    private val wanted get() = asking?.order?.getOrNull(asked)
    private val picture = Picture(context)
    private val last = context.label(if (asking == null) "Press any button" else "Press ${faces[asking.order[0]]}", 16f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        maxLines = 2
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val keys = mutableSetOf<Int>()
    /** What the sticks, triggers and a d-pad that reports movement are doing, by the key each stands for. */
    private val moved = mutableSetOf<Int>()
    private var lx = 0f
    private var ly = 0f
    private var rx = 0f
    private var ry = 0f

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = context.round(ti(0xff120f20.toInt()), 14)
        setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
        addView(picture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(last, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) })
        if (setup == null) addView(context.label(if (asking == null) "Lights up by position. The letters on yours may differ."
            else "Press the lit button on your controller.", 13f, muted).apply {
            gravity = Gravity.CENTER
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(4) })
    }

    /** Some controllers send extra buttons from a second device, such as a keyboard. */
    private fun mine(from: InputDevice?): Boolean {
        if (from == null || from.isVirtual) return false
        if (from.descriptor == descriptor) return true
        val own = device ?: return false
        return from.vendorId != 0 && from.vendorId == own.vendorId && from.productId == own.productId &&
            !from.supportsSource(InputDevice.SOURCE_GAMEPAD) && !from.supportsSource(InputDevice.SOURCE_JOYSTICK)
    }

    fun key(event: KeyEvent): Boolean {
        if (!mine(event.device)) return false
        if (asking != null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) learn(event.keyCode)
            return true
        }
        val key = setup?.position(event.keyCode) ?: event.keyCode
        if (event.action == KeyEvent.ACTION_UP) keys -= key
        else if (event.repeatCount == 0) {
            keys += key
            val name = buttonName(key, keyCodeToString(key), event.scanCode, faces, nintendo)
            val used = gamepadKey(key) != null || event.menuButton
            show(if (event.menuButton) "$name (opens the menu)" else if (used) name else "$name (not used in games)")
        }
        picture.invalidate()
        return true
    }

    private fun learn(code: Int) {
        val at = wanted ?: return
        val name = faces[at]
        val before = codes.indexOf(code)
        when {
            !PadSetup.usable(code) -> last.text = "That’s not one of these four. Press $name"
            before >= 0 -> last.text = "That’s ${faces[before]} already. Press $name"
            else -> {
                codes[at] = code
                asked++
                val next = wanted
                if (next == null) return learned(codes.toList())
                last.text = "Press ${faces[next]}"
                picture.invalidate()
            }
        }
    }

    fun move(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || !mine(event.device)) return false
        if (asking != null) return true
        val z = event.device?.getMotionRange(MotionEvent.AXIS_Z, event.source) != null
        lx = event.getAxisValue(MotionEvent.AXIS_X)
        ly = event.getAxisValue(MotionEvent.AXIS_Y)
        rx = event.getAxisValue(if (z) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX)
        ry = event.getAxisValue(if (z) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        axis(KEYCODE_DPAD_LEFT, hatX < -.5f, "Left")
        axis(KEYCODE_DPAD_RIGHT, hatX > .5f, "Right")
        axis(KEYCODE_DPAD_UP, hatY < -.5f, "Up")
        axis(KEYCODE_DPAD_DOWN, hatY > .5f, "Down")
        axis(KEYCODE_BUTTON_L2, maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)) > .3f, if (nintendo) "ZL" else "L2")
        axis(KEYCODE_BUTTON_R2, maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)) > .3f, if (nintendo) "ZR" else "R2")
        axis(KEYCODE_BUTTON_THUMBL, hypot(lx, ly) > .5f, "Left stick")
        axis(KEYCODE_BUTTON_THUMBR, hypot(rx, ry) > .5f, "Right stick")
        picture.invalidate()
        return true
    }

    private fun axis(key: Int, on: Boolean, name: String) {
        if (!on) moved -= key
        else if (moved.add(key) && key !in keys) show(name)
    }

    private fun show(name: String) { last.text = "Last pressed: $name" }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // Releases go to whatever took over.
        if (!hasWindowFocus) {
            keys.clear()
            moved.clear()
            lx = 0f; ly = 0f; rx = 0f; ry = 0f
            picture.invalidate()
        }
    }

    private inner class Picture(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val off = panel
        private val edge = muted
        private val ink = ti(0xff120f20.toInt())

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val width = MeasureSpec.getSize(widthSpec)
            // A short window needs room for the buttons below.
            val most = context.dp(if (resources.configuration.screenHeightDp < 480) 280 else 400)
            setMeasuredDimension(width, (min(width, most) * H / W).toInt())
        }

        override fun onDraw(canvas: Canvas) {
            val scale = height / H
            canvas.translate((width - W * scale) / 2, 0f)
            canvas.scale(scale, scale)
            bar(canvas, KEYCODE_BUTTON_L2, 22f, 2f, if (nintendo) "ZL" else "L2")
            bar(canvas, KEYCODE_BUTTON_L1, 22f, 24f, if (nintendo) "L" else "L1")
            bar(canvas, KEYCODE_BUTTON_R2, 212f, 2f, if (nintendo) "ZR" else "R2")
            bar(canvas, KEYCODE_BUTTON_R1, 212f, 24f, if (nintendo) "R" else "R1")
            bar(canvas, KEYCODE_BUTTON_SELECT, 88f, 56f, if (nintendo) "−" else "Select")
            bar(canvas, KEYCODE_BUTTON_START, 146f, 56f, if (nintendo) "+" else "Start")
            box(canvas, KEYCODE_DPAD_UP, 37f, 52f, 16f, 16f, 3f)
            box(canvas, KEYCODE_DPAD_DOWN, 37f, 84f, 16f, 16f, 3f)
            box(canvas, KEYCODE_DPAD_LEFT, 21f, 68f, 16f, 16f, 3f)
            box(canvas, KEYCODE_DPAD_RIGHT, 53f, 68f, 16f, 16f, 3f)
            face(canvas, KEYCODE_BUTTON_Y, 235f, 57f, faces[3])
            face(canvas, KEYCODE_BUTTON_X, 215f, 77f, faces[2])
            face(canvas, KEYCODE_BUTTON_B, 255f, 77f, faces[1])
            face(canvas, KEYCODE_BUTTON_A, 235f, 97f, faces[0])
            stick(canvas, KEYCODE_BUTTON_THUMBL, 98f, lx, ly)
            stick(canvas, KEYCODE_BUTTON_THUMBR, 182f, rx, ry)
        }

        private fun lit(key: Int) = key in keys || key in moved || wanted?.let { PadSetup.POSITIONS[it] } == key

        private fun box(canvas: Canvas, key: Int, x: Float, y: Float, w: Float, h: Float, r: Float) {
            val on = lit(key)
            fill.color = if (on) mint else off
            line.color = if (on) mint else edge
            canvas.drawRoundRect(x, y, x + w, y + h, r, r, fill)
            canvas.drawRoundRect(x, y, x + w, y + h, r, r, line)
        }

        private fun bar(canvas: Canvas, key: Int, x: Float, y: Float, name: String) {
            box(canvas, key, x, y, 46f, 18f, 7f)
            name(canvas, key, x + 23, y + 9, name)
        }

        private fun face(canvas: Canvas, key: Int, x: Float, y: Float, name: String) {
            box(canvas, key, x - 11, y - 11, 22f, 22f, 11f)
            name(canvas, key, x, y, name)
        }

        private fun name(canvas: Canvas, key: Int, x: Float, y: Float, name: String) {
            text.color = if (lit(key)) ink else Color.WHITE
            canvas.drawText(name, x, y + 4, text)
        }

        private fun stick(canvas: Canvas, key: Int, x: Float, dx: Float, dy: Float) {
            val on = lit(key)
            line.color = if (on) mint else edge
            fill.color = off
            canvas.drawCircle(x, 121f, 21f, fill)
            canvas.drawCircle(x, 121f, 21f, line)
            fill.color = if (on) mint else edge
            // A square stick gate can pass the edge of the circle.
            val far = maxOf(1f, hypot(dx, dy))
            canvas.drawCircle(x + dx / far * 11, 121f + dy / far * 11, 9f, fill)
        }
    }

    private companion object {
        const val W = 280f
        const val H = 144f
    }
}
