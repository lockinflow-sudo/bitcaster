package dev.projectx.arcade

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.doOnLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.roundToInt

internal val mint = Player.P1.ink
internal val muted get() = ti(0xffc3bbdf.toInt())
internal val danger = 0xffffa19e.toInt()
/** Behind a tile that is switched on. */
private const val ON = 0x2662ffe0
internal val panel get() = ti(0xff211b38.toInt())
internal fun Context.dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
internal fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
internal fun Context.label(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
    TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }

internal fun Context.round(fill: Int, radius: Int, border: Int = 0) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = dp(radius).toFloat()
    if (border != 0) setStroke(dp(1), border)
}

internal fun View.tap(action: () -> Unit) {
    isFocusable = true
    setOnClickListener { action() }
    foreground = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff), null,
        context.round(Color.WHITE, 16))
}

/** Uses the whole screen. A swipe from the edge brings the system bars back for a moment. */
internal fun Activity.hideBars() {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

internal fun View.safePadding() {
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
        insets
    }
}

/** A small button for [Sheet.tiles]. With [on] it is a switch, and [change] gets the new state. */
internal class Tile(val name: String, val detail: String? = null, val enabled: Boolean = true, val close: Boolean = true,
    val on: Boolean? = null, val change: (Boolean) -> Unit = {}, val action: () -> Unit = {})

/** How many tiles go in each row. Rows are kept even, so four across never leaves one alone. */
internal fun tileRows(count: Int, across: Int): List<Int> {
    if (count == 0) return emptyList()
    val rows = (count + across - 1) / across
    return List(rows) { count / rows + if (it < count % rows) 1 else 0 }
}

/** A scrollable bottom sheet also fits short landscape windows and large system fonts. */
internal class Sheet(private val owner: Activity, title: String, detail: String? = null) : androidx.activity.ComponentDialog(owner) {
    private val column = LinearLayout(owner).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(owner.dp(16), owner.dp(16), owner.dp(16), owner.dp(16))
        background = owner.round(ti(0xff18142b.toInt()), 24, ti(0xff63548b.toInt()))
        addView(owner.label(title, 21f, Color.WHITE, true).apply {
            setPadding(owner.dp(10), 0, owner.dp(10), owner.dp(6))
            maxLines = 2
        })
    }
    private val scroll = ScrollView(owner)
    internal val onDashboard = owner is CarScreenActivity || (owner as? GameActivity)?.car == true
    private var fixed = 0
    private val upOnBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { back?.invoke() }
    }

    init {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setDimAmount(.6f)
        }
        setCanceledOnTouchOutside(true)
        setOnKeyListener { _, _, event ->
            if (onDashboard && gamepad(event)) true
            else if (event.menuButton) {
                if (event.action == KeyEvent.ACTION_UP) cancel()
                true
            } else false
        }
        onBackPressedDispatcher.addCallback(upOnBack)
        if (detail != null) column.addView(owner.label(detail, 14f, muted).apply {
            setPadding(owner.dp(10), 0, owner.dp(10), owner.dp(10))
        })
        fixed = column.childCount
        setContentView(scroll.apply {
            safePadding()
            addView(column)
        })
    }

    private val heading get() = column.getChildAt(0) as TextView

    /** Back calls this instead of closing the sheet while it is set. */
    var back: (() -> Unit)? = null
        set(value) {
            field = value
            upOnBack.isEnabled = value != null
        }

    /** Gets everything one controller sends, so its buttons don't also work the sheet. Gone when the page changes. */
    var test: ControllerTest? = null

    override fun dispatchKeyEvent(event: KeyEvent) = test?.key(event) == true || super.dispatchKeyEvent(event)

    /** Replaces everything below the title, for a sheet that moves between pages. */
    fun page(title: String) {
        test = null
        heading.text = title
        column.removeViews(fixed, column.childCount - fixed)
        scroll.scrollTo(0, 0)
    }

    /** Stays above the page as it changes. A controller moves past it to the buttons below. */
    fun header(view: View, height: Int) {
        column.addView(view, fixed++, LinearLayout.LayoutParams(MATCH_PARENT, height).apply { bottomMargin = owner.dp(3) })
        passed = view
        // The first page is the longest. Shorter ones keep its height, so this doesn't move.
        view.doOnLayout {
            column.minimumHeight = minOf(column.height, scroll.height - scroll.paddingTop - scroll.paddingBottom)
        }
    }
    private var passed: View? = null

    fun control(view: View) { column.addView(view, MATCH_PARENT, WRAP_CONTENT) }

    /** [close] false keeps the sheet open, for buttons that move between pages. */
    fun option(name: String, color: Int = Color.WHITE, enabled: Boolean = true, close: Boolean = true,
        centered: Boolean = false, action: () -> Unit) {
        val button = owner.label(name, 16f, if (color == mint) panel else color, true).apply {
            minHeight = owner.dp(48)
            setPadding(owner.dp(16), owner.dp(8), owner.dp(16), owner.dp(8))
            background = owner.round(if (color == mint) mint else panel, 14)
            if (centered) gravity = Gravity.CENTER
            if (enabled) tap { if (close) dismiss(); action() } else alpha = .45f
        }
        column.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = owner.dp(5) })
    }

    /** A button with a second line, an optional icon and an optional mark on the right, such as ✓. */
    fun item(name: String, detail: String?, icon: Int = 0, mark: String? = null, color: Int = Color.WHITE,
        close: Boolean = false, detailColor: Int = muted, action: () -> Unit) {
        val row = LinearLayout(owner).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = owner.dp(52)
            setPadding(owner.dp(14), owner.dp(8), owner.dp(14), owner.dp(8))
            background = owner.round(panel, 14)
            if (icon != 0) addView(ImageView(owner).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            }, LinearLayout.LayoutParams(owner.dp(28), owner.dp(28)).apply { rightMargin = owner.dp(12) })
            addView(LinearLayout(owner).apply {
                orientation = LinearLayout.VERTICAL
                addView(owner.label(name, 16f, color, true).apply { maxLines = 2 })
                if (detail != null) addView(owner.label(detail, 13f, detailColor).apply { maxLines = 2 })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (mark != null) addView(owner.label(mark, 16f, if (mark == "›") muted else mint, true).apply { setPadding(owner.dp(8), 0, 0, 0) })
            contentDescription = listOfNotNull(name, detail?.removePrefix("●  "),
                mark?.takeIf { it != "›" }?.let { if (it == "✓") "Selected" else it }).joinToString(". ")
            tap { if (close) dismiss(); action() }
        }
        column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = owner.dp(5) })
    }

    /** A short, wide window, such as a dashboard or a phone on its side. */
    private val wide = owner.resources.configuration.run {
        screenWidthDp >= 480 && screenHeightDp < 480 && fontScale <= 1.15f
    }

    /** Buttons side by side, two across, or four in a short, wide window. */
    fun tiles(tiles: List<Tile>) {
        var next = 0
        for (size in tileRows(tiles.size, if (wide) 4 else 2)) {
            val row = LinearLayout(owner).apply { isBaselineAligned = false }
            repeat(size) { at ->
                row.addView(tile(tiles[next++]), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                    if (at > 0) leftMargin = owner.dp(5)
                })
            }
            column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = owner.dp(5) })
        }
    }

    private fun tile(tile: Tile) = LinearLayout(owner).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        val plain = tile.detail == null && tile.on == null
        minimumHeight = owner.dp(if (plain) 48 else 60)
        setPadding(owner.dp(if (plain) 6 else 14), owner.dp(8), owner.dp(if (plain) 6 else 10), owner.dp(8))
        background = owner.round(panel, 14)
        addView(owner.label(tile.name, 16f, Color.WHITE, true).apply {
            maxLines = 2
            if (plain) gravity = Gravity.CENTER
        }, MATCH_PARENT, WRAP_CONTENT)
        val detail = owner.label(tile.detail.orEmpty(), 13f, muted).apply { maxLines = 1 }
        if (!plain) addView(detail)
        contentDescription = listOfNotNull(tile.name, tile.detail).joinToString(". ")
        if (tile.on != null) {
            var on: Boolean = tile.on
            fun show() {
                detail.text = if (on) "On" else "Off"
                detail.setTextColor(if (on) mint else muted)
                background = owner.round(if (on) ON else panel, 14, if (on) mint else 0)
                ViewCompat.setStateDescription(this, detail.text)
            }
            show()
            tap { on = !on; tile.change(on); show() }
        } else if (tile.enabled) tap { if (tile.close) dismiss(); tile.action() }
        else alpha = .45f
    }

    private fun setting(title: String, detail: String?, across: Boolean, control: View) {
        val row = LinearLayout(owner).apply {
            orientation = if (across) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(owner.dp(14), owner.dp(6), owner.dp(8), owner.dp(6))
            background = owner.round(panel, 14)
            addView(LinearLayout(owner).apply {
                orientation = LinearLayout.VERTICAL
                addView(owner.label(title, 16f, Color.WHITE, true))
                if (detail != null) addView(owner.label(detail, 13f, muted))
            }, if (across) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = owner.dp(6) })
            addView(control, if (across && control !is Switch) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.6f)
                else LinearLayout.LayoutParams(if (across) WRAP_CONTENT else MATCH_PARENT, WRAP_CONTENT))
        }
        if (control is Switch) {
            row.minimumHeight = owner.dp(52)
            row.contentDescription = listOfNotNull(title, detail).joinToString(". ")
            fun show() = ViewCompat.setStateDescription(row, if (control.isChecked) "On" else "Off")
            show()
            row.tap { control.toggle(); show() }
        }
        column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = owner.dp(5) })
    }

    /** An on or off setting. The whole line is the switch, so a controller can use it too. */
    fun switch(title: String, detail: String?, on: Boolean, change: (Boolean) -> Unit) =
        setting(title, detail, true, Switch(owner).apply {
            isChecked = on
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnCheckedChangeListener { _, now -> change(now) }
        })

    /** A setting with a few choices side by side. The sheet stays open, to compare them. */
    fun <T> choice(title: String, detail: String?, choices: List<Pair<T, String>>, current: T, pick: (T) -> Unit) {
        var chosen = current
        val row = LinearLayout(owner).apply {
            isBaselineAligned = false
            background = owner.round(ti(0xff120f21.toInt()), 12)
        }
        val buttons = choices.map { (_, name) ->
            owner.label(name, 14f, muted, true).apply {
                gravity = Gravity.CENTER
                minHeight = owner.dp(48)
                maxLines = 2
                setPadding(owner.dp(4), owner.dp(4), owner.dp(4), owner.dp(4))
                contentDescription = "$title. $name"
            }.also { row.addView(it, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
        }
        fun show() = buttons.forEachIndexed { i, button ->
            val on = choices[i].first == chosen
            button.isSelected = on
            button.setTextColor(if (on) panel else muted)
            button.background = if (on) owner.round(mint, 12) else null
        }
        show()
        buttons.forEachIndexed { i, button ->
            button.tap { if (choices[i].first != chosen) { chosen = choices[i].first; show(); pick(chosen) } }
        }
        setting(title, detail, wide, row)
    }

    private var selected = -1
    private var marked: View? = null
    private var unmarked: android.graphics.drawable.Drawable? = null

    /** Marks the first button, for a menu opened from a controller. */
    fun selectFirst() {
        selected = 0
        mark(targets())
    }

    /**
     * Moves through the buttons with a controller. A dashboard's window may not have Android's own focus, so this
     * keeps its own place. Returns false for keys it doesn't use.
     */
    fun gamepad(event: KeyEvent): Boolean {
        if (!isShowing) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val press = down && event.repeatCount == 0
        val keys = owner.menuKeys(event.device)
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) move(0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(0, 1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) sideways(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) sideways(1)
            keys.choose, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (press) {
                val buttons = targets()
                if (selected in buttons.indices) buttons[selected].performClick()
                else selected = 0
                // The button may have changed the page.
                if (isShowing) scroll.post { if (isShowing) mark(targets()) }
            }
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> if (press) {
                onShoulder?.invoke(if (event.keyCode == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1)
            }
            keys.back -> if (press) back?.invoke() ?: cancel()
            // The menu opened when this key was let go, so it closes the same way.
            else -> if (!event.menuButton) return false else if (event.action == KeyEvent.ACTION_UP) cancel()
        }
        return true
    }

    /** L1 and R1, and left and right, for a menu with more than one list. */
    var onShoulder: ((Int) -> Unit)? = null

    private fun sideways(step: Int) { onShoulder?.invoke(step) ?: move(step, 0) }

    private var stickX = 0
    private var stickY = 0

    /** The same for a d-pad or stick that reports movement instead of keys. One push moves one button. */
    fun gamepad(event: MotionEvent): Boolean {
        if (!isShowing || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        val x = event.direction(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X)
        val y = event.direction(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)
        if (x == stickX && y == stickY) return true
        stickX = x
        stickY = y
        if (y != 0) move(0, y) else if (x != 0) sideways(x)
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent) =
        test?.move(event) == true || onDashboard && gamepad(event) || super.dispatchGenericMotionEvent(event)

    private fun targets(): List<View> = buildList {
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE || view === passed) return
            if (view.hasOnClickListeners() && view.isEnabled) add(view)
            else if (view is android.view.ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        visit(column)
    }

    private fun move(dx: Int, dy: Int) {
        val buttons = targets()
        selected = if (selected !in buttons.indices) 0 else nextButton(buttons.map {
            val box = android.graphics.Rect(0, 0, it.width, it.height)
            column.offsetDescendantRectToMyCoords(it, box)
            Box(box.left.toFloat(), box.top.toFloat(), box.width().toFloat(), box.height().toFloat())
        }, selected, dx, dy)
        mark(buttons)
    }

    private fun mark(buttons: List<View>) {
        // Android's own focus would mark a second button.
        column.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        column.focusedChild?.clearFocus()
        marked?.foreground = unmarked
        marked = null
        selected = selected.coerceAtMost(buttons.lastIndex)
        val button = buttons.getOrNull(selected) ?: return
        marked = button
        unmarked = button.foreground
        button.foreground = GradientDrawable().apply {
            cornerRadius = owner.dp(14).toFloat()
            setStroke(owner.dp(3), Color.WHITE)
        }
        button.requestRectangleOnScreen(android.graphics.Rect(0, 0, button.width, button.height))
        // Nothing above the first button can be chosen, so show it whenever there's room.
        if (selected == 0 && button.bottom <= scroll.height) scroll.smoothScrollTo(0, 0)
    }

    override fun show() {
        super.show()
        window?.setLayout(minOf(owner.resources.displayMetrics.widthPixels, owner.dp(520)), WRAP_CONTENT)
    }
}

/** The nearest button in a direction, or the same one at the end of a menu. */
internal fun nextButton(buttons: List<Box>, from: Int, dx: Int, dy: Int): Int {
    val at = buttons[from]
    return buttons.indices.filter {
        val b = buttons[it]
        if (dx != 0) (b.cx - at.cx) * dx > 1 && b.y < at.bottom && b.bottom > at.y
        else (b.cy - at.cy) * dy > 1 && (b.y >= at.bottom || b.bottom <= at.y)
    }.minByOrNull {
        val b = buttons[it]
        // Rows first, then the closest within a row.
        if (dx != 0) kotlin.math.abs(b.cx - at.cx)
        else kotlin.math.abs(b.cy - at.cy) * 100 + kotlin.math.abs(b.cx - at.cx) -
            // A wide button sits over the middle of a pair. The left one wins, whichever way the pixels round.
            if (b.cx < at.cx) 4 else 0
    } ?: from
}

/** The radius of the phone screen's corners in dp, or a typical one when the phone doesn't say. */
internal fun android.view.View.screenCorner(): Float {
    if (android.os.Build.VERSION.SDK_INT < 31) return Shell.FALLBACK
    val insets = rootWindowInsets ?: return Shell.FALLBACK
    val radius = listOf(android.view.RoundedCorner.POSITION_TOP_LEFT, android.view.RoundedCorner.POSITION_TOP_RIGHT,
        android.view.RoundedCorner.POSITION_BOTTOM_LEFT, android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)
        .mapNotNull { insets.getRoundedCorner(it)?.radius }.maxOrNull() ?: return Shell.FALLBACK
    return radius / resources.displayMetrics.density
}
