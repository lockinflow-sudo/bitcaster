package dev.projectx.arcade

import android.app.Service
import android.content.*
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.*
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt

private const val START = 1
private const val OFFER = 2
private const val FRAME = 3
private const val END = 4
private const val STREAMING = 5

private fun Messenger.sendBytes(code: Int, bytes: ByteArray? = null, reply: Messenger? = null, pacing: StreamPacing? = null) {
    send(Message.obtain(null, code).apply {
        replyTo = reply
        if (pacing != null) {
            arg1 = pacing.quality
            arg2 = pacing.interval
        }
        if (bytes != null) data.putByteArray("bytes", bytes)
    })
}

/** Bound only while sharing. No network sockets in the process that loads ROMs. */
class VideoService : Service() {
    private val host = LinkedVideo.Host()
    private val frames = ArrayBlockingQueue<ByteArray>(1)
    private var worker: Thread? = null
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            START -> if (worker == null) start(message.replyTo)
            FRAME -> message.data.getByteArray("bytes")?.let { frames.offer(it) }
        }
        true
    })

    private fun start(game: Messenger) {
        worker = thread(name = "Linked video") {
            try {
                var started = false
                host.serve(this, { game.sendBytes(OFFER, it) }) { pacing ->
                    if (!started) {
                        game.sendBytes(STREAMING)
                        started = true
                    }
                    // Only one outstanding capture, even if the receiver falls behind.
                    game.sendBytes(FRAME, pacing = pacing)
                    frames.poll(5, TimeUnit.SECONDS) ?: throw java.io.IOException("Capture timeout")
                }
            } catch (e: Exception) {
                Log.d("LinkedPlay", "Video server ended: ${e.javaClass.simpleName}")
            } finally {
                host.close()
                runCatching { game.sendBytes(END) }
            }
        }
    }

    override fun onBind(intent: Intent): IBinder = inbox.binder

    override fun onDestroy() {
        worker?.interrupt()
        thread { host.close() }
        super.onDestroy()
    }
}

/** The game's x, y, width and height inside its surface. LibretroDroid centers it, so a TV adds bars to leave out. */
internal fun gameArea(width: Int, height: Int, aspect: Float): List<Int> {
    val w = minOf(width, (height * aspect).roundToInt())
    val h = minOf(height, (width / aspect).roundToInt())
    return listOf((width - w) / 2, (height - h) / 2, w, h)
}

/** Copy just the GL surface, never the surrounding app, system dialogs or notifications. */
internal class GameVideo(
    private val context: Context,
    private val surface: SurfaceView,
    private val aspect: Float,
    private val offer: (ByteArray) -> Unit,
    private val ended: (Boolean) -> Unit
) : ServiceConnection {
    private val bitmap = Bitmap.createBitmap(LinkedVideo.WIDTH, LinkedVideo.HEIGHT, Bitmap.Config.ARGB_8888)
    private val thread = HandlerThread("Game capture").apply { start() }
    private val capture = Handler(thread.looper)
    private val jpeg = ByteArrayOutputStream(32768)
    private var bound = false
    private var streaming = false
    private var service: Messenger? = null
    private var last = 0L
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (bound) when (message.what) {
            OFFER -> message.data.getByteArray("bytes")?.let(offer)
            FRAME -> requestFrame(message.arg1, message.arg2)
            STREAMING -> streaming = true
            END -> ended(streaming)
        }
        true
    })

    fun start() {
        bound = context.bindService(Intent(context, VideoService::class.java), this, Context.BIND_AUTO_CREATE)
        if (!bound) ended(false)
    }

    private fun requestFrame(quality: Int, interval: Int) {
        val peer = service ?: return
        val now = SystemClock.uptimeMillis()
        last = maxOf(now, last + interval)
        val deadline = last + 4000
        // PixelCopy can briefly fail while a core changes resolution or a surface is resumed.
        // Retry this request only. The service never has to queue stale pictures.
        fun copy() {
            if (SystemClock.uptimeMillis() >= deadline) return
            fun send() = runCatching { peer.sendBytes(FRAME, jpeg.toByteArray()) }
            fun retry() {
                // A paused game has no new picture. Repeat the last one, or a blank one if sharing started while
                // paused, or the guest would think the video ended.
                if (SystemClock.uptimeMillis() < last + 1000) {
                    capture.postDelayed({ copy() }, 50)
                    return
                }
                if (jpeg.size() !in 1..LinkedVideo.MAX_FRAME) {
                    jpeg.reset()
                    bitmap.eraseColor(android.graphics.Color.BLACK)
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, jpeg)
                }
                send()
            }
            try {
                val (x, y, w, h) = gameArea(surface.holder.surfaceFrame.width(), surface.holder.surfaceFrame.height(), aspect)
                PixelCopy.request(surface, Rect(x, y, x + w, y + h), bitmap, { result ->
                    if (result != PixelCopy.SUCCESS) {
                        retry()
                    } else {
                        jpeg.reset()
                        if (bitmap.compress(Bitmap.CompressFormat.JPEG, quality, jpeg) &&
                            jpeg.size() in 1..LinkedVideo.MAX_FRAME) {
                            send()
                        } else retry()
                    }
                }, capture)
            } catch (_: IllegalArgumentException) {
                retry()
            }
        }
        capture.postAtTime({ copy() }, last)
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (!bound) return
        service = Messenger(binder)
        try { service?.sendBytes(START, reply = inbox) } catch (_: RemoteException) { ended(false) }
    }

    override fun onServiceDisconnected(name: ComponentName) { if (bound) ended(streaming) }
    override fun onBindingDied(name: ComponentName) { if (bound) ended(streaming) }

    fun stop() {
        if (bound) context.unbindService(this)
        bound = false
        service = null
        thread.quitSafely()
    }
}
