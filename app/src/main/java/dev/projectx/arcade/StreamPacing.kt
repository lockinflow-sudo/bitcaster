package dev.projectx.arcade

/** Keep motion smooth first. Reduce JPEG quality, then frame rate, under sustained pressure. */
internal class StreamPacing {
    private var level = 0
    private var samples = 0
    private var slow = 0
    private var bytes = 0L
    private var stable = 0
    val quality get() = when (level) {
        0 -> 88
        1 -> 76
        else -> 65
    }
    val interval get() = when (level) {
        3 -> 25
        4 -> 33
        else -> 17
    }

    fun record(size: Int, writeMs: Long) {
        bytes += size
        if (writeMs >= interval) slow++
        if (++samples < 30 && slow < 3) return
        // About 12 Mbit/s. Use a lower recovery threshold to avoid oscillating.
        val rate = bytes * 8 / (samples * interval)
        if (slow >= 3 || rate > 12_000) {
            level = (level + 1).coerceAtMost(4)
            stable = 0
        } else if (slow == 0 && rate < 8_000) {
            if (++stable >= 6) {
                level = (level - 1).coerceAtLeast(0)
                stable = 0
            }
        } else stable = 0
        samples = 0
        slow = 0
        bytes = 0
    }
}
