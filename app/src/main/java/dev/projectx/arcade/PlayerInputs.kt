package dev.projectx.arcade

/** One physical pad per port. The phone can also operate P1. All calls are on the UI thread. */
internal class PlayerInputs(
    capacity: Int,
    private val button: (port: Int, key: Int, down: Boolean) -> Unit,
    private val direction: (port: Int, x: Int, y: Int) -> Unit
) {
    init { require(capacity in 1..8) }

    data class Pad(val id: Int, val descriptor: String, val name: String)
    private class State {
        val keys = mutableSetOf<Int>()
        var x = 0
        var y = 0
    }

    private val phone = State()
    private val states = Array(capacity) { State() }
    private val pads = arrayOfNulls<Pad>(capacity)
    private val remembered = arrayOfNulls<String>(capacity)
    val ports get() = pads.indices
    fun pad(port: Int) = pads[port]
    fun port(id: Int) = pads.indexOfFirst { it?.id == id }

    fun remember(port: Int, descriptor: String?) { remembered[port] = descriptor }
    fun descriptor(port: Int) = remembered[port]

    /** Keep live IDs stable. Match reconnects before filling empty seats with new devices. */
    fun update(devices: List<Pad>, guestPorts: IntRange = IntRange.EMPTY) {
        for (p in ports) {
            val old = pads[p] ?: continue
            val live = devices.find { it.id == old.id && it.descriptor == old.descriptor }
            if (live == null) release(p)
            pads[p] = live
        }
        for (device in devices) {
            if (port(device.id) >= 0) continue
            val p = ports.firstOrNull { pads[it] == null && remembered[it] == device.descriptor }
            if (p != null) assign(p, device)
        }
        for (device in devices) {
            if (port(device.id) >= 0) continue
            // In Multiplayer, leave P1 to the touchscreen until guest seats are full.
            val p = guestPorts.firstOrNull { pads[it] == null && remembered[it] == null }
                ?: guestPorts.firstOrNull { pads[it] == null }
                ?: ports.firstOrNull { pads[it] == null && remembered[it] == null }
                ?: ports.firstOrNull { pads[it] == null } ?: break
            assign(p, device)
        }
    }

    fun assign(p: Int, device: Pad) {
        require(p in ports)
        val old = port(device.id)
        if (p == old) return
        release(p)
        if (old >= 0) {
            release(old)
            pads[old] = pads[p]
            remembered[old] = pads[old]?.descriptor
        }
        pads[p] = device
        remembered[p] = device.descriptor
    }

    fun key(p: Int, code: Int, down: Boolean, touch: Boolean = false): Boolean {
        val state = if (touch) phone else states[p]
        val changed = if (down) state.keys.add(code) else state.keys.remove(code)
        if (!changed) return false
        val other = if (touch) states[0] else phone
        if (p != 0 || code !in other.keys) button(p, code, down)
        return true
    }

    fun move(p: Int, x: Int, y: Int, touch: Boolean = false): Boolean {
        val state = if (touch) phone else states[p]
        if (state.x == x && state.y == y) return false
        state.x = x
        state.y = y
        val active = if (p == 0 && (phone.x != 0 || phone.y != 0)) phone else states[p]
        direction(p, active.x, active.y)
        return true
    }

    private fun release(p: Int) {
        for (code in states[p].keys.toList()) key(p, code, false)
        move(p, 0, 0)
    }

    fun clear() {
        for (code in phone.keys.toList()) key(0, code, false, touch = true)
        move(0, 0, 0, touch = true)
        for (p in ports) release(p)
    }
}
