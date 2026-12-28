package dev.projectx.arcade

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.ShaderConfig
import com.swordfish.libretrodroid.Variable
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.resume

/** LibretroDroid pauses both the renderer and the native core at ON_PAUSE. Keep that
 * lifecycle independent from the activity so a menu can stay interactive above a stopped core. */
internal class Session(val view: GLRetroView, private val files: GameFiles) : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
    private data class Snapshot(val state: ByteArray, val ram: ByteArray?)
    @Volatile private var latest: Snapshot? = null
    private val gate = CoreGate()
    val hardware = Console.forFile(files.game)?.hardware == true
    var ready = false
        private set

    init {
        lifecycle.addObserver(view)
        lifecycle.currentState = Lifecycle.State.CREATED
    }

    fun running(play: Boolean) {
        lifecycle.currentState = if (play) Lifecycle.State.RESUMED else Lifecycle.State.STARTED
    }

    fun destroy() {
        // Pausing waits for the GL thread, which may itself be waiting for the gate. Do it before closing.
        if (lifecycle.currentState == Lifecycle.State.RESUMED) running(false)
        gate.close(unsaved = { latest?.let(::autosave) }) {
            lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }

    // The GL queue still accepts events while paused. Never wait on a latch on the UI thread.
    private suspend fun <T> onCore(block: () -> T): T? = withTimeoutOrNull(if (hardware) 5000L else 500L) {
        suspendCancellableCoroutine { result ->
            view.queueEvent {
                // After teardown nothing resumes, and the timeout answers null.
                if (result.isActive) gate.use { runCatching(block) }?.let { result.resume(it.getOrNull()) }
            }
        }
    }

    private fun capture(): Snapshot? {
        val started = SystemClock.elapsedRealtimeNanos()
        val state = runCatching { view.serializeState(false) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val ram = if (hardware) null else runCatching { view.serializeSRAM(false) }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (BuildConfig.DEBUG) {
            val micros = (SystemClock.elapsedRealtimeNanos() - started) / 1000
            Log.d("BitCasterPerf", "Recovery capture ${state.size} bytes in $micros µs")
        }
        return Snapshot(state, ram).also { latest = it }
    }

    suspend fun start(continueGame: Boolean): Boolean {
        val source = when {
            files.handoff.isFile -> files.handoff
            continueGame -> files.auto
            else -> null
        }
        val ok = source == null || restore(source)
        if (ok && source == files.handoff) withContext(Games.io) { files.handoff.delete() }
        ready = true
        if (!hardware && latest == null) refresh()
        return ok
    }

    fun setSmoothing(enabled: Boolean) {
        view.queueEvent {
            gate.use { view.shader = if (enabled) ShaderConfig.Default else ShaderConfig.Sharp }
        }
    }

    /** Reopens the audio stream, so only call it while paused. */
    suspend fun output(variable: Variable) = onCore { view.updateVariables(variable); true } == true

    /**
     * PCSX ReARMed reads sticks only from a DualShock: RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_ANALOG, 1).
     * It starts in digital mode like the real pad, so games without analog support still see a plain pad.
     */
    suspend fun dualShock() = onCore {
        for (port in 0..1) view.setControllerType(port, 0x205)
        true
    } == true

    /** FCEUmm enables Four Score when either extra port has a Gamepad. */
    suspend fun fourScore(enabled: Boolean) = onCore {
        // RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_JOYPAD, 1) or RETRO_DEVICE_NONE.
        val type = if (enabled) 0x201 else 0
        for (port in 2..3) view.setControllerType(port, type)
        true
    } == true

    suspend fun refresh() {
        if (ready) onCore { capture() }
    }

    suspend fun restore(file: File): Boolean {
        val data = withContext(Games.io) { runCatching { file.readState() }.getOrNull() } ?: return false
        return onCore {
            view.unserializeState(data, false).also {
                if (it && hardware) latest = Snapshot(data, null)
                else if (it) capture()
            }
        } == true
    }

    suspend fun reset() = onCore { view.reset(false); capture(); true } == true

    private fun persist(snapshot: Snapshot, slot: File): Boolean = runCatching {
        slot.replaceState(snapshot.state)
        snapshot.ram?.let { files.sram.replaceBytes(it) }
    }.isSuccess

    /** If Android tore down the TV surface first, its GL thread can already be gone. */
    suspend fun save(slot: File, allowFallback: Boolean = false): Boolean {
        if (!ready) return false
        val snapshot = onCore { capture() } ?: (if (allowFallback) latest else null) ?: return false
        return withContext(Games.io) { persist(snapshot, slot) }
    }

    /** Schedule a background save even if the activity is destroyed before its coroutine could resume. */
    fun backgroundSave() {
        if (!ready) return
        if (view.isAttachedToWindow) {
            // If the activity goes away before the GL thread gets here, destroy() saves the latest snapshot.
            gate.requestSave()
            view.queueEvent { gate.save { (capture() ?: latest)?.let(::autosave) } }
        } else latest?.let(::autosave)
    }

    private fun autosave(snapshot: Snapshot) {
        Games.io.executor.execute { persist(snapshot, files.auto) }
    }
}
