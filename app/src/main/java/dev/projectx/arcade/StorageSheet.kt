package dev.projectx.arcade

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

/** Shows the space each console's games use, with a limit. Tap a console for its games. */
@SuppressLint("SetTextI18n")
internal class StorageSheet(private val owner: Activity, private val delete: (LibraryGame) -> Unit,
    private val limitChanged: () -> Unit) {
    private val sheet = Sheet(owner, "Storage")
    private val total = owner.label("", 32f, Color.WHITE, true)
    private val count = owner.label("", 14f, muted)
    private val meter = Bar(owner, ti(0xff373150.toInt()))
    private val room = owner.label("", 13f, muted).apply { maxLines = 3 }
    private val limits = row()
    private val limitNote = owner.label("", 13f, muted).apply { setPadding(0, owner.dp(8), 0, 0) }
    private val measures = row()
    private val consoles = stack()
    private var games = emptyList<GameSize>()
    private var free = 0L
    private var bySpace = true
    private var opened: Console? = null

    init {
        sheet.control(stack().apply {
            setPadding(owner.dp(10), 0, owner.dp(10), owner.dp(8))
            addView(total)
            addView(count)
            addView(meter, LinearLayout.LayoutParams(MATCH_PARENT, owner.dp(12)).apply {
                topMargin = owner.dp(12)
                bottomMargin = owner.dp(8)
            })
            addView(room)
            addView(heading("Space limit"))
            addView(limits, MATCH_PARENT, WRAP_CONTENT)
            addView(limitNote)
            addView(heading("By console"))
            addView(measures, MATCH_PARENT, WRAP_CONTENT)
            addView(consoles, MATCH_PARENT, WRAP_CONTENT)
        })
        sheet.option("Done", mint) {}
    }

    fun show(games: List<GameSize>, free: Long) {
        this.games = games
        this.free = free
        draw()
        if (!sheet.isShowing) sheet.show()
    }

    val isShowing get() = sheet.isShowing
    fun dismiss() = sheet.dismiss()

    private fun size(bytes: Long) = Storage.size(owner, bytes)
    private fun row() = LinearLayout(owner)
    private fun stack() = LinearLayout(owner).apply { orientation = LinearLayout.VERTICAL }
    private fun heading(text: String) = owner.label(text, 15f, Color.WHITE, true).apply {
        setPadding(0, owner.dp(18), 0, owner.dp(8))
    }
    private fun plural(n: Int) = if (n == 1) "1 game" else "$n games"

    private fun draw() {
        // Drawing again replaces the button a controller is on, so put it back on the new one.
        val focused = sheet.currentFocus?.tag
        val used = games.sumOf { it.total }
        val limit = Storage.limit(owner)
        total.text = size(used)
        count.text = "${plural(games.size)}, with their saves"
        meter.set(used.toFloat() / (if (limit > 0) limit else used + free).coerceAtLeast(1))
        room.text = when {
            limit == 0L -> "No limit set"
            used > limit -> "${size(used - limit)} over your ${Storage.limitSize(owner, limit)} limit"
            else -> "${size(limit - used)} left of your ${Storage.limitSize(owner, limit)} limit"
        } + "  ·  ${size(free)} free on this device"

        limits.removeAllViews()
        for (choice in Storage.choices) limits.choice(if (choice == 0L) "Off" else Storage.limitSize(owner, choice), choice == limit) {
            Storage.setLimit(owner, choice)
            draw()
            limitChanged()
        }
        limitNote.text = if (limit == 0L) "BitCaster can use any free space on this device."
            else "BitCaster asks before adding a game that would go over. It never deletes games by itself."

        measures.removeAllViews()
        measures.choice("Space used", bySpace) { bySpace = true; draw() }
        measures.choice("Number of games", !bySpace) { bySpace = false; draw() }

        consoles.removeAllViews()
        fun value(of: List<GameSize>) = if (bySpace) of.sumOf { it.total } else of.size.toLong()
        val groups = games.groupBy { it.game.console }.toList()
            .sortedWith(compareByDescending<Pair<Console, List<GameSize>>> { value(it.second) }.thenBy { it.first })
        val most = groups.firstOrNull()?.let { value(it.second) }?.coerceAtLeast(1) ?: 1
        for ((console, list) in groups) {
            val open = opened == console
            val space = size(list.sumOf { it.total })
            consoles.addView(stack().apply {
                tag = console
                setPadding(0, owner.dp(10), 0, owner.dp(10))
                minimumHeight = owner.dp(56)
                contentDescription = "${console.label}. $space. ${plural(list.size)}. ${if (open) "Hide" else "Show"} games"
                addView(row().apply {
                    addView(owner.label(console.label, 15f, Color.WHITE, true), WRAP_CONTENT, WRAP_CONTENT)
                    addView(owner.label(if (bySpace) plural(list.size) else space, 13f, muted).apply {
                        setPadding(owner.dp(8), 0, owner.dp(8), 0)
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(owner.label((if (bySpace) space else plural(list.size)) + if (open) "  ▴" else "  ▾",
                        15f, Color.WHITE, true), WRAP_CONTENT, WRAP_CONTENT)
                })
                addView(Bar(owner).apply { set(value(list).toFloat() / most) },
                    LinearLayout.LayoutParams(MATCH_PARENT, owner.dp(10)).apply { topMargin = owner.dp(8) })
                tap { opened = if (open) null else console; draw() }
            }, MATCH_PARENT, WRAP_CONTENT)
            if (open) for (game in list.sortedByDescending { it.total }) consoles.addView(gameRow(game), MATCH_PARENT, WRAP_CONTENT)
        }
        if (focused != null && !consoles.isInTouchMode) sheet.window?.decorView?.findViewWithTag<View>(focused)?.requestFocus()
    }

    private fun gameRow(size: GameSize) = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(owner.dp(12), owner.dp(4), 0, owner.dp(4))
        addView(stack().apply {
            addView(owner.label(size.game.title, 14f).apply { maxLines = 3 })
            addView(owner.label("${size(size.gameBytes)} game" +
                if (size.saveBytes > 0) " + ${size(size.saveBytes)} saves" else "", 13f, muted))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(owner.label("Delete", 14f, danger, true).apply {
            tag = size.game.files.game
            contentDescription = "Delete ${size.game.title}"
            gravity = Gravity.CENTER
            minHeight = owner.dp(48)
            setPadding(owner.dp(12), 0, owner.dp(12), 0)
            tap { delete(size.game) }
        }, WRAP_CONTENT, WRAP_CONTENT)
    }

    private fun LinearLayout.choice(name: String, on: Boolean, pick: () -> Unit) {
        addView(owner.label(name, 14f, if (on) 0xff092735.toInt() else Color.WHITE, true).apply {
            tag = name
            gravity = Gravity.CENTER
            minHeight = owner.dp(48)
            maxLines = 2
            background = owner.round(if (on) mint else panel, 12)
            isSelected = on
            tap(pick)
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (childCount > 0) marginStart = owner.dp(6) })
    }

    /** A bar that is filled from the left. Any value above zero shows. */
    private class Bar(context: Context, private val track: Int = 0) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var part = 0f

        fun set(value: Float) {
            part = value.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val corner = height / 3f
            if (track != 0) {
                paint.color = track
                canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, paint)
            }
            if (part <= 0) return
            paint.color = mint
            canvas.drawRoundRect(0f, 0f, maxOf(width * part, height / 2f), height.toFloat(), corner, corner, paint)
        }
    }
}
