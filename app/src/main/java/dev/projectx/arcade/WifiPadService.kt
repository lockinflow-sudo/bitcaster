package dev.projectx.arcade

import android.app.Service
import android.content.*
import android.os.*
import java.io.*
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.*

private const val OPEN = 1
private const val CLOSE = 2
private const val TICKET = 3
private const val JOIN = 4
private const val INPUT = 5
private const val VIDEO = 6
private const val STATUS = 7
private const val LOST = 8
private const val AWARE = 9

// Set in each report by a guest that understands host messages. Older hosts ignore the bit.
private const val LISTENS = 0x80
// Both video request bits together: this guest is leaving and won't be back.
private const val LEAVE = 0x30
// Marks a reply's size as a host message instead of a video invitation. Its first byte is the type.
private const val MESSAGE = 0x8000
private const val RESUME_CODE = 1
private const val HOST_STATUS = 2

private fun Messenger.post(code: Int, value: Int = 0, bytes: ByteArray? = null, reply: Messenger? = null) {
    send(Message.obtain(null, code, value, 0).apply {
        replyTo = reply
        if (bytes != null) data.putByteArray("data", bytes)
    })
}

private fun DataOutputStream.message(type: Int, bytes: ByteArray) {
    writeShort(MESSAGE or bytes.size + 1)
    writeByte(type)
    write(bytes)
}

/**
 * One full report per input change or heartbeat. Replies carry an optional video invitation, and host
 * messages for a guest that [listens]. Returns when either side ends the seat, and throws if the guest is lost.
 */
internal fun servePad(socket: Socket, style: Int, join: (Boolean) -> Unit, report: (ByteArray) -> Unit,
    video: () -> ByteArray?, resume: ByteArray = ByteArray(0), listens: () -> Unit = {},
    clock: () -> Long = SystemClock::elapsedRealtime, status: () -> WifiStatus? = { null }) {
    socket.soTimeout = 2500
    val input = DataInputStream(socket.inputStream)
    val output = DataOutputStream(socket.outputStream)
    val mode = input.readUnsignedByte()
    require(mode in 0..1)
    output.writeByte(style)
    join(mode == 1)
    val state = ByteArray(8)
    var previous: ByteArray? = null
    var sent: ByteArray? = null
    var listening = false
    var told: WifiStatus? = null
    while (!socket.isClosed) {
        input.readFully(state)
        val flags = state[1].toInt()
        if (flags and LISTENS != 0) {
            if (flags and LEAVE == LEAVE) return
            if (!listening) {
                listening = true
                listens()
                output.message(RESUME_CODE, resume)
            }
        }
        state[1] = (flags and 0x3f).toByte()
        if (!state.contentEquals(previous)) {
            previous = state.copyOf()
            report(previous)
        }
        val now = status()
        if (listening && now != null && now != told) {
            told = now
            output.message(HOST_STATUS, now.encode(clock()))
            if (now.phase == WifiStatus.Phase.ENDED) return
        }
        val offer = video()
        if (offer != null && offer !== sent) {
            output.writeShort(offer.size)
            output.write(offer)
            sent = offer
        } else output.writeShort(0)
    }
}

/** Separate process, one listener per invited seat. */
class WifiPadService : Service() {
    private class Session(val game: Messenger, val style: Int) {
        @Volatile var video: ByteArray? = null
        @Volatile var status: WifiStatus? = null
        @Volatile var listens = false
        val host = LinkedVideo.Host({ socket, resume ->
            try {
                servePad(socket, style, { game.post(JOIN, if (it) 1 else 0) }, { game.post(INPUT, bytes = it) },
                    { video }, resume, {
                        listens = true
                        game.post(AWARE)
                    }) { status }
                true
            } catch (_: IOException) {
                // An older guest can't come back.
                !listens
            } finally {
                video = null
            }
        }, { game.post(LOST) })
        fun stop() { thread { host.close() } }
    }

    private val sessions = mutableMapOf<IBinder, Session>()
    private val main = Handler(Looper.getMainLooper())
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { message ->
        val game = message.replyTo
        val id = game.binder
        when (message.what) {
            OPEN -> {
                val session = Session(game, message.arg1)
                sessions[id] = session
                thread(name = "Wi-Fi controller") {
                    try {
                        session.host.serve(this, { game.post(TICKET, bytes = it) }) { error("No video on control socket") }
                    } catch (_: Exception) {
                        // Expired, disconnected or no local Wi-Fi.
                    } finally {
                        session.host.close()
                        main.post { sessions.remove(id) }
                        runCatching { game.post(CLOSE) }
                    }
                }
            }
            VIDEO -> sessions[id]?.video = message.data.getByteArray("data")
            STATUS -> sessions[id]?.status = WifiStatus.decode(message.data.getByteArray("data")!!, SystemClock.elapsedRealtime())
            CLOSE -> sessions.remove(id)?.let { session ->
                // Let the guest hear that it's over, or it would keep trying to return.
                session.status = WifiStatus(WifiStatus.Phase.ENDED, PadStyle.entries[session.style])
                if (session.listens) main.postDelayed(session::stop, FAREWELL) else session.stop()
            }
        }
        true
    })

    override fun onBind(intent: Intent): IBinder = inbox.binder
    override fun onDestroy() {
        sessions.values.forEach { it.stop() }
        sessions.clear()
        super.onDestroy()
    }

    companion object { const val FAREWELL = 1000L }
}

/** One player's place over Wi-Fi. It belongs to [WifiParty], not to a game screen. */
internal class WifiSeat(context: Context, val port: Int, private val style: PadStyle) : ServiceConnection {
    private val context = context.applicationContext
    val pad = PlayerInputs.Pad(-100 - port, "wifi:$port", "Wi-Fi P${port + 1}")
    /** Someone took this seat. They may be [live] or on their way back. */
    var connected = false
        private set
    var live = false
        private set
    /** This guest follows the host between games and can come back. */
    var listens = false
        private set
    /** The guest wants Linked Play, so a new game or TV should start it again. */
    var wantsVideo = false
    private var bound = false
    private var service: Messenger? = null
    private var status: WifiStatus? = null
    private val main = Handler(Looper.getMainLooper())
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (bound) when (message.what) {
            TICKET -> WifiParty.host?.ticket(this, message.data.getByteArray("data")!!)
            JOIN -> {
                val back = connected
                connected = true
                live = true
                wantsVideo = message.arg1 == 1 && port == 1
                WifiParty.host?.joined(this, back)
            }
            AWARE -> listens = true
            INPUT -> WifiParty.host?.input(this, message.data.getByteArray("data")!!)
            LOST -> {
                live = false
                WifiParty.host?.lost(this)
            }
            CLOSE -> ended()
        }
        true
    })

    private fun ended() {
        live = false
        WifiParty.host?.ended(this) ?: WifiParty.drop(this)
    }

    fun start() {
        bound = context.bindService(Intent(context, WifiPadService::class.java), this, Context.BIND_AUTO_CREATE)
        if (!bound) ended()
    }

    private fun post(code: Int, value: Int = 0, bytes: ByteArray? = null) {
        try { service?.post(code, value, bytes, inbox) } catch (_: RemoteException) { ended() }
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (!bound) return
        service = Messenger(binder)
        post(OPEN, style.ordinal)
        status?.let { post(STATUS, bytes = it.encode(SystemClock.elapsedRealtime())) }
    }

    fun video(bytes: ByteArray) = post(VIDEO, bytes = bytes)

    fun status(next: WifiStatus) {
        if (next == status) return
        status = next
        post(STATUS, bytes = next.encode(SystemClock.elapsedRealtime()))
    }

    override fun onServiceDisconnected(name: ComponentName) { if (bound) ended() }
    override fun onBindingDied(name: ComponentName) { if (bound) ended() }

    fun close() {
        if (!bound) return
        bound = false
        live = false
        runCatching { service?.post(CLOSE, reply = inbox) }
        // Unbinding stops the service, so leave it a moment to say goodbye.
        if (listens) main.postDelayed({ context.unbindService(this) }, WifiPadService.FAREWELL + 200)
        else context.unbindService(this)
    }
}

/**
 * The Wi-Fi players. They outlast one game screen, so they stay when the game moves to a TV, when the host
 * picks another game, and for a short while when the host leaves BitCaster. All calls are on the UI thread.
 */
internal object WifiParty {
    interface Host {
        fun ticket(seat: WifiSeat, bytes: ByteArray)
        fun joined(seat: WifiSeat, back: Boolean)
        fun input(seat: WifiSeat, state: ByteArray)
        fun lost(seat: WifiSeat)
        fun ended(seat: WifiSeat)
    }

    val seats = mutableMapOf<Int, WifiSeat>()
    var host: Host? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val expire = Runnable { seats.values.toList().forEach { host?.ended(it) ?: drop(it) } }

    fun drop(seat: WifiSeat) {
        if (seats[seat.port] === seat) seats.remove(seat.port)
        seat.close()
    }

    /** The host left BitCaster. Everyone keeps their seat until it's back or time runs out. */
    fun hold() {
        main.removeCallbacks(expire)
        if (seats.isNotEmpty()) main.postDelayed(expire, LinkedVideo.HOLD)
    }

    fun back() = main.removeCallbacks(expire)

    fun close() {
        back()
        seats.values.toList().forEach(::drop)
    }
}

internal class WifiController(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    val pad = WifiPad()
    private val reports = ArrayBlockingQueue<ByteArray>(64)
    @Volatile private var client: LinkedVideo.Guest? = null
    @Volatile private var leaving = false
    @Volatile private var resume: ByteArray? = null

    fun requestVideo(enabled: Boolean, sticks: PlayerLink.Sticks) {
        enqueue(pad.report(sticks, enabled))
        // Keep the command out of subsequent heartbeats.
        send(sticks)
    }

    fun send(sticks: PlayerLink.Sticks) = enqueue(pad.report(sticks))

    private fun enqueue(state: ByteArray) {
        if (!reports.offer(state)) {
            reports.clear()
            reports.offer(state)
        }
    }

    /** Stays until either side ends it. A host that disappears gets [LinkedVideo.HOLD] to come back. */
    suspend fun join(context: Context, bytes: ByteArray, video: () -> Boolean, ready: (PadStyle) -> Unit,
        offer: (ByteArray) -> Unit, status: (WifiStatus) -> Unit, lost: () -> Unit) {
        var invite = bytes
        var since = 0L
        while (!leaving) {
            val guest = LinkedVideo.Guest { socket ->
                exchange(socket, video(), {
                    since = 0L
                    withContext(Dispatchers.Main) { ready(it) }
                }, { withContext(Dispatchers.Main) { offer(it) } }, { withContext(Dispatchers.Main) { status(it) } })
            }
            client = guest
            try {
                return guest.receive(context, invite, {}, {})
            } catch (e: IOException) {
                val code = resume
                if (leaving || code == null) throw e
                val now = clock()
                if (since == 0L) {
                    since = now
                    withContext(Dispatchers.Main) { lost() }
                }
                if (now - since >= LinkedVideo.HOLD) throw e
                invite = bytes.copyOf().also { code.copyInto(it, LinkedVideo.TOKEN_AT) }
                delay(700)
            }
        }
    }

    internal suspend fun exchange(socket: Socket, video: Boolean, ready: suspend (PadStyle) -> Unit,
        offer: suspend (ByteArray) -> Unit, status: suspend (WifiStatus) -> Unit = {}) {
        socket.outputStream.write(if (video) 1 else 0)
        val data = DataInputStream(socket.inputStream)
        val style = PadStyle.entries[data.readUnsignedByte()]
        ready(style)
        coroutineScope {
            fun write(state: ByteArray, flags: Int) = socket.outputStream.write(state.copyOf().also {
                it[1] = (it[1].toInt() or flags).toByte()
            })
            val writer = launch(Dispatchers.IO) {
                try {
                    var state = pad.report(PlayerLink.Sticks())
                    while (isActive && !leaving) {
                        state = reports.poll(300, TimeUnit.MILLISECONDS) ?: state
                        write(state, LISTENS)
                    }
                    if (leaving) write(ByteArray(8), LISTENS or LEAVE)
                } catch (_: IOException) {
                    // The reader may still have the host's goodbye to read, so it decides if the host is lost.
                }
            }
            try {
                while (isActive) {
                    val size = data.readUnsignedShort()
                    if (size == 0) continue
                    if (size and MESSAGE != 0) {
                        val body = ByteArray(size and MESSAGE.inv()).also { data.readFully(it) }
                        val content = body.copyOfRange(1, body.size)
                        when (body[0].toInt()) {
                            RESUME_CODE -> if (content.size == LinkedVideo.TOKEN) resume = content
                            HOST_STATUS -> {
                                val now = WifiStatus.decode(content, clock())
                                if (now.phase == WifiStatus.Phase.ENDED) return@coroutineScope
                                status(now)
                            }
                        }
                        continue
                    }
                    require(size <= LinkedVideo.MAX_INVITE)
                    val invitation = ByteArray(size).also { data.readFully(it) }
                    offer(invitation)
                }
            } finally {
                writer.cancel()
                socket.close()
            }
        }
    }

    fun close() {
        leaving = true
        // Wake the writer, so the host hears that this seat is free.
        enqueue(ByteArray(8))
        thread {
            Thread.sleep(500)
            client?.close()
        }
    }
}
