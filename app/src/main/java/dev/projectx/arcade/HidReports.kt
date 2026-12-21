package dev.projectx.arcade

/** Main thread only. Send immediately, keeping distinct press/release edges in order during retries. */
internal class HidReports(
    private val send: (ByteArray) -> Boolean,
    private val schedule: () -> Unit,
    private val failed: () -> Unit
) {
    private val pending = ArrayDeque<ByteArray>()
    private var failures = 0
    private var stopped = false

    fun submit(bytes: ByteArray) {
        if (stopped) return
        if (pending.size >= 16) return stop()
        pending.addLast(bytes)
        if (pending.size == 1) retry()
    }

    fun retry() {
        while (!stopped && pending.isNotEmpty()) {
            if (!send(pending.first())) {
                if (++failures >= 3) stop() else schedule()
                return
            }
            failures = 0
            pending.removeFirst()
        }
    }

    private fun stop() {
        stopped = true
        pending.clear()
        failed()
    }

    fun clear() {
        pending.clear()
        failures = 0
        stopped = false
    }
}
