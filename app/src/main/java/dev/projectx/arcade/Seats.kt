package dev.projectx.arcade

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** What a seat's device looks like. A phone running BitCaster as a controller is a gamepad to Android. */
internal enum class Kind(val icon: Int) {
    GAMEPAD(R.drawable.seat_gamepad), PHONE(R.drawable.seat_phone), TABLET(R.drawable.seat_tablet)
}

internal val Context.isTablet get() = resources.configuration.smallestScreenWidthDp >= 600
internal val Context.thisDevice get() = if (isTablet) "This tablet" else "This phone"
internal val Context.thisKind get() = if (isTablet) Kind.TABLET else Kind.PHONE

private fun Context.bluetoothAllowed() = Build.VERSION.SDK_INT < 31 ||
    checkSelfPermission(BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/**
 * Paired Bluetooth devices by name. Android's input API doesn't give the Bluetooth address, so a
 * name shared by two kinds of paired device tells us nothing and is left out. Two of the same
 * gamepad stay in. Null when Bluetooth is off, because Android lists nothing as paired then.
 */
@SuppressLint("MissingPermission") // Checked by bluetoothAllowed().
internal fun Context.pairedKinds(): Map<String, Kind>? {
    if (!bluetoothAllowed()) return null
    val bonded = runCatching {
        getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bondedDevices
    }.getOrNull() ?: return null
    return bonded.mapNotNull { device ->
        val name = runCatching { device.name }.getOrNull() ?: return@mapNotNull null
        val kind = when (runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()) {
            BluetoothClass.Device.Major.PHONE -> Kind.PHONE
            BluetoothClass.Device.Major.COMPUTER -> Kind.TABLET
            else -> Kind.GAMEPAD
        }
        name to kind
    }.groupBy({ it.first }, { it.second }).filterValues { it.distinct().size == 1 }.mapValues { it.value.first() }
}

/** Controllers BitCaster has used, kept on this device only, so they can be picked again later. */
internal class SavedControllers(context: Context) {
    data class Entry(val descriptor: String, val name: String, val kind: Kind, val used: Long)

    private val prefs = context.getSharedPreferences("controllers", Context.MODE_PRIVATE)

    fun all(): List<Entry> = runCatching {
        val list = JSONArray(prefs.getString("saved", "[]"))
        (0 until list.length()).map { i ->
            val item = list.getJSONObject(i)
            Entry(item.getString("descriptor"), item.getString("name"),
                Kind.entries.firstOrNull { it.name == item.optString("kind") } ?: Kind.GAMEPAD, item.getLong("used"))
        }.sortedByDescending { it.used }
    }.getOrDefault(emptyList())

    /** Records a device in use. Writes at most once a minute for each device. */
    fun used(pad: PlayerInputs.Pad, kind: Kind, now: Long = System.currentTimeMillis()) {
        val saved = all()
        val old = saved.find { it.descriptor == pad.descriptor }
        if (old != null && old.name == pad.name && old.kind == kind && now - old.used < 60_000) return
        write(listOf(Entry(pad.descriptor, pad.name, kind, now)) + saved.filter { it.descriptor != pad.descriptor })
    }

    fun forget(descriptor: String) = write(all().filter { it.descriptor != descriptor })

    private fun write(entries: List<Entry>) {
        val list = JSONArray()
        for (entry in entries.take(MAX)) list.put(JSONObject()
            .put("descriptor", entry.descriptor).put("name", entry.name)
            .put("kind", entry.kind.name).put("used", entry.used))
        prefs.edit().putString("saved", list.toString()).apply()
    }

    companion object {
        const val MAX = 12
    }
}

/** Shows only devices that are still paired, when Android lets us check. USB pads are only saved while paired. */
internal fun List<SavedControllers.Entry>.stillPaired(paired: Map<String, Kind>?) =
    if (paired == null) this else filter { it.name in paired }

internal fun Context.lastUsed(time: Long): String =
    "Last used " + DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
        .toString().replaceFirstChar { it.lowercase() }

/** A player's seat: its number, what's connected and a short status. Dashed when the seat is open. */
internal fun Context.seatCard(port: Int, icons: List<Int>, name: String, status: String, open: Boolean,
    dim: Boolean, tap: () -> Unit): View {
    val color = Player.entries[port].ink
    return FrameLayout(this).apply {
        background = GradientDrawable().apply {
            setColor(if (open) Color.TRANSPARENT else panel)
            cornerRadius = dp(16).toFloat()
            if (open) setStroke(dp(2), color, dp(7).toFloat(), dp(5).toFloat()) else setStroke(dp(2), color)
        }
        contentDescription = "Player ${port + 1}. $name. $status"
        addView(label("P${port + 1}", 15f, color, true), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            leftMargin = dp(12)
            topMargin = dp(8)
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(28), dp(8), dp(12))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                if (dim) alpha = .5f
                icons.forEachIndexed { i, icon ->
                    if (i > 0) addView(label("+", 15f, muted).apply { setPadding(dp(6), 0, dp(6), 0) })
                    addView(ImageView(context).apply {
                        setImageResource(icon)
                        imageTintList = ColorStateList.valueOf(color)
                    }, LinearLayout.LayoutParams(dp(40), dp(40)))
                }
            }, MATCH_PARENT, dp(44))
            addView(label(name, 15f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(0, dp(6), 0, 0)
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(label(status, 12.5f, muted).apply {
                gravity = Gravity.CENTER
                maxLines = 2
            }, MATCH_PARENT, WRAP_CONTENT)
        }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        minimumHeight = dp(124)
        tap(tap)
    }
}

/** Seats two to a row. One seat fills the row. */
internal fun Context.seatGrid(cards: List<View>): View = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    for (row in cards.chunked(2)) addView(LinearLayout(context).apply {
        row.forEachIndexed { i, card ->
            addView(card, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = dp(8) })
        }
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
}
