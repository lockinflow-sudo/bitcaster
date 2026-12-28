package dev.projectx.arcade

/** One physical pad per port. The phone can also operate P1. All calls are on the UI thread. */
internal class PlayerInputs(
    capacity: Int,
    private val button: (port: Int, key: Int, down: Boolean) -> Unit,
    private val direction: (port: Int, x: Int, y: Int) -> Unit,
    private val analog: (port: Int, x: Float, y: Float, right: Boolean) -> Unit = { _, _, _, _ -> },
) {
    init { require(capacity in 1..8) }

    data class Pad(val id: Int, val descriptor: String, val name: String)
    data class Seat(val descriptor: String, val name: String?)
    /** Who the player put where, and who they took out. Carried from game to game. */
    data class Plan(val seats: List<Seat?>, val benched: Set<String>)
    private class State {
        val keys = mutableSetOf<Int>()
        var x = 0
        var y = 0
        val ax = FloatArray(2)
        val ay = FloatArray(2)
    }

    private val phone = State()
    private val states = Array(capacity) { State() }
    private val pads = arrayOfNulls<Pad>(capacity)
    private val remembered = arrayOfNulls<String>(capacity)
    private val names = arrayOfNulls<String>(capacity)
    // Removed from the game by the player. Never seated automatically until chosen again.
    private val benched = mutableSetOf<String>()
    // Kept by the player for a device that's turned off. Other devices never fill them automatically.
    private val held = BooleanArray(capacity)
    val ports get() = pads.indices
    fun pad(port: Int) = pads[port]
    fun port(id: Int) = pads.indexOfFirst { it?.id == id }
    /** A controller in P1 plays instead of this device, unless they [share] the seat. */
    fun deviceOff(share: Boolean) = !share && pads[0] != null

    fun remember(port: Int, descriptor: String?, name: String? = null) {
        remembered[port] = descriptor
        names[port] = name
        held[port] = false
    }
    fun descriptor(port: Int) = remembered[port]
    /** The seat's device, connected or not. A seat can wait for a device that's turned off. */
    fun name(port: Int) = pads[port]?.name ?: names[port]?.takeIf { remembered[port] != null }
    fun waiting(port: Int) = pads[port] == null && remembered[port] != null
    fun benched() = benched.toList()
    fun bench(descriptors: Collection<String>) { benched += descriptors }
    /** The first [count] seats as they are now, leaving out those that don't [keep]. Later seats stay as in [old]. */
    fun plan(count: Int, old: Plan?, keep: (Int) -> Boolean = { true }): Plan {
        val now = (0 until count).map { p -> remembered[p]?.takeIf { keep(p) }?.let { Seat(it, names[p]) } }
        val placed = now.mapNotNull { it?.descriptor } + benched
        return Plan(now + old?.seats.orEmpty().drop(count).map { seat -> seat?.takeIf { it.descriptor !in placed } }, benched.toSet())
    }

    /** Keeps [plan]'s seats for their devices. A device whose seat isn't in [among] is seated like any other. */
    fun follow(plan: Plan, among: Iterable<Int>) {
        for (p in among) plan.seats.getOrNull(p)?.let { remember(p, it.descriptor, it.name) }
        bench(plan.benched)
    }

    /** Moves connected devices to their seats in [plan], for seats that have just been added. */
    fun rejoin(plan: Plan, among: Iterable<Int>) {
        for (p in among) pads.find { it != null && it.descriptor == plan.seats.getOrNull(p)?.descriptor }?.let { assign(p, it) }
    }
    fun isBenched(descriptor: String) = descriptor in benched

    /**
     * Keep live IDs stable. Match reconnects before filling empty seats with new devices. A new
     * device takes [expected] if set, and reports that by returning true. [guest] devices fill
     * [guestPorts] first.
     */
    fun update(devices: List<Pad>, guestPorts: IntRange = IntRange.EMPTY, expected: Int? = null,
        guest: (Pad) -> Boolean = { true }): Boolean {
        var placed = false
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
            if (port(device.id) >= 0 || device.descriptor in benched) continue
            if (expected != null && expected in ports && !placed) {
                place(expected, device)
                placed = true
                continue
            }
            // Leave P1 to the touchscreen for guests until their seats are full.
            val seats = if (guest(device)) guestPorts else IntRange.EMPTY
            val p = seats.firstOrNull { pads[it] == null && remembered[it] == null }
                ?: seats.firstOrNull { pads[it] == null && !held[it] }
                ?: ports.firstOrNull { pads[it] == null && remembered[it] == null }
                ?: ports.firstOrNull { pads[it] == null && !held[it] } ?: break
            assign(p, device)
        }
        return placed
    }

    /** Puts [device] in [p]. A device it pushes out waits, unseated, until it's chosen again. */
    fun place(p: Int, device: Pad) {
        val displaced = pads[p]
        assign(p, device)
        if (displaced != null && port(displaced.id) < 0) benched += displaced.descriptor
    }

    /** Holds [p] for a device that isn't connected yet. It takes the seat when it connects. */
    fun hold(p: Int, descriptor: String, name: String) {
        for (other in ports) if (other != p && remembered[other] == descriptor && pads[other] == null) remember(other, null)
        remove(p)
        benched -= descriptor
        remember(p, descriptor, name)
        held[p] = true
    }

    /** Empties [p]. Its device stays connected but out of the game. */
    fun remove(p: Int) {
        (pads[p]?.descriptor ?: remembered[p])?.let { benched += it }
        release(p)
        pads[p] = null
        remember(p, null)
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
            names[old] = pads[old]?.name
            held[old] = false
        }
        pads[p] = device
        remembered[p] = device.descriptor
        names[p] = device.name
        held[p] = false
        benched -= device.descriptor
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

    /** Returns true when the stick changed. On P1 a held touch wins on its own stick until released. */
    fun stick(p: Int, x: Float, y: Float, touch: Boolean = false, right: Boolean = false): Boolean {
        val i = if (right) 1 else 0
        val state = if (touch) phone else states[p]
        if (state.ax[i] == x && state.ay[i] == y) return false
        state.ax[i] = x
        state.ay[i] = y
        val active = if (p == 0 && (phone.ax[i] != 0f || phone.ay[i] != 0f)) phone else states[p]
        analog(p, active.ax[i], active.ay[i], right)
        return true
    }

    private fun release(p: Int) {
        stick(p, 0f, 0f)
        stick(p, 0f, 0f, right = true)
        for (code in states[p].keys.toList()) key(p, code, false)
        move(p, 0, 0)
    }

    fun clear() {
        stick(0, 0f, 0f, touch = true)
        stick(0, 0f, 0f, touch = true, right = true)
        for (code in phone.keys.toList()) key(0, code, false, touch = true)
        move(0, 0, 0, touch = true)
        for (p in ports) release(p)
    }
}
