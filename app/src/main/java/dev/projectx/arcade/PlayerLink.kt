package dev.projectx.arcade

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.SystemClock.elapsedRealtime
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Optional, authenticated Bluetooth return path. Seat updates and optional video invitations. */
@SuppressLint("MissingPermission") // Both callers check Nearby devices access.
internal object PlayerLink {
    private const val VIDEO = 80
    private const val PAD = 81
    // Asks the guest to stop being a controller. Older guests drop the link and keep the gamepad.
    private const val QUIT = 82
    // What the host's TV shows: title, TV name and seconds played. An empty title means it stopped casting.
    private const val CAST = 83
    private const val MAX_TEXT = 120
    /** The host is casting [title] to [tv]. [start] is when play began, on this phone's elapsedRealtime clock. */
    data class Cast(val title: String, val tv: String, val start: Long)
    class Peer(val name: String) {
        val invitation = MutableStateFlow<ByteArray?>(null)
        val quit = MutableStateFlow(false)
    }
    private val service = UUID.fromString("ad52aaa9-49db-457b-b25e-6c38c5b87d22")
    // The same link with CAST messages. Older guests stop at any byte they don't know, so they keep the
    // first service and new guests try this one first.
    private val castService = UUID.fromString("5b0d6e43-8f43-4c4e-9a37-2f1c8e6a91d4")

    // Android's public InputDevice API doesn't expose the Bluetooth address. Require a
    // unique name on both sides, and never use this match to grant control of a player.
    fun number(name: String?, bondedNames: List<String?>, seats: List<String?>): Int {
        if (name.isNullOrBlank() || bondedNames.count { it == name } != 1) return 0
        val port = seats.indices.singleOrNull { seats[it] == name } ?: return 0
        return port + 1
    }

    // Bluetooth accept, connect and read are blocking. Cancelling a coroutine alone
    // won't interrupt them, so close the socket before waiting for its worker.
    private suspend fun <T : Closeable> T.whileOpen(block: suspend T.() -> Unit) = coroutineScope {
        val worker = async(Dispatchers.IO) { block() }
        try {
            worker.await()
        } finally {
            runCatching { close() }
        }
    }

    suspend fun host(adapter: BluetoothAdapter, seats: StateFlow<List<String?>>, style: PadStyle,
        cast: StateFlow<Cast?>, peer: (Peer, Boolean) -> Unit) = coroutineScope {
        launch { serve(adapter, service, "BitCaster player", seats, style, null, peer) }
        launch { serve(adapter, castService, "BitCaster player 2", seats, style, cast, peer) }
    }

    private suspend fun serve(adapter: BluetoothAdapter, uuid: UUID, label: String, seats: StateFlow<List<String?>>,
        style: PadStyle, cast: StateFlow<Cast?>?, peer: (Peer, Boolean) -> Unit) = withContext(Dispatchers.IO) {
        try {
            adapter.listenUsingRfcommWithServiceRecord(label, uuid).whileOpen {
                coroutineScope {
                    while (isActive) {
                        val socket = accept()
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                socket.whileOpen { publish(adapter, seats, style, cast, peer) }
                            } catch (_: IOException) {
                                // Guest disconnected.
                            } catch (_: SecurityException) {
                                // Nearby devices access was revoked.
                            }
                        }
                    }
                }
            }
        } catch (_: IOException) {
            // The HID gamepad still works when the Bluetooth service is unavailable.
        } catch (_: SecurityException) {
            // Nearby devices access was revoked.
        }
    }

    private suspend fun BluetoothSocket.publish(adapter: BluetoothAdapter, seats: StateFlow<List<String?>>, style: PadStyle,
        cast: StateFlow<Cast?>?, peer: (Peer, Boolean) -> Unit) {
        val bonded = adapter.bondedDevices
        if (remoteDevice !in bonded) return
        val name = remoteDevice.name
        val names = bonded.map { it.name }
        if (number(name, names, seats.value) == 0) return
        val connection = Peer(name ?: return)
        val output = DataOutputStream(outputStream)
        // Seats and the TV are sent from two coroutines. Each message is written whole.
        val writing = Mutex()
        try {
            withContext(Dispatchers.Main) { peer(connection, true) }
            coroutineScope {
                val sender = launch {
                    // Which buttons the guest should show.
                    writing.withLock {
                        output.writeByte(PAD)
                        output.writeByte(style.ordinal)
                    }
                    val numbers = seats.map { number(name, names, it) }.distinctUntilChanged()
                    combine(numbers, connection.invitation, connection.quit, ::Triple).collect { (n, invite, quit) ->
                        writing.withLock {
                            if (quit) {
                                output.writeByte(QUIT)
                                return@withLock
                            }
                            output.writeByte(n)
                            if (n == 2 && invite != null) {
                                output.writeByte(VIDEO)
                                output.writeShort(invite.size)
                                output.write(invite)
                            }
                        }
                    }
                }
                val tv = cast?.let { flow ->
                    launch {
                        flow.collect { now ->
                            writing.withLock {
                                output.writeByte(CAST)
                                output.writeUTF(now?.title?.take(MAX_TEXT).orEmpty())
                                output.writeUTF(now?.tv?.take(MAX_TEXT).orEmpty())
                                output.writeInt(now?.let { ((elapsedRealtime() - it.start) / 1000).toInt() } ?: 0)
                            }
                        }
                    }
                }
                // EOF or any unexpected guest data ends this connection.
                try { inputStream.read() } finally { sender.cancel(); tv?.cancel() }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { peer(connection, false) }
        }
    }

    suspend fun watch(device: BluetoothDevice, invitation: (ByteArray?) -> Unit, pad: (PadStyle) -> Unit,
        tv: (Cast?) -> Unit, ended: () -> Unit, changed: (Player?) -> Unit) {
        var retry = 1500L
        var quit = false
        // Try the service with TV details first. A host from before it has only the first one.
        var modern = true
        while (currentCoroutineContext().isActive) {
            var open = false
            try {
                device.createRfcommSocketToServiceRecord(if (modern) castService else service).whileOpen {
                    connect()
                    open = true
                    val input = DataInputStream(inputStream)
                    retry = 1500L
                    while (currentCoroutineContext().isActive) {
                        val number = input.read()
                        if (number == VIDEO) {
                            val size = input.readUnsignedShort()
                            if (size !in 1..LinkedVideo.MAX_INVITE) break
                            val bytes = ByteArray(size)
                            input.readFully(bytes)
                            if (BuildConfig.LINKED_PLAY) withContext(Dispatchers.Main) { invitation(bytes) }
                            continue
                        }
                        if (number == PAD) {
                            val style = PadStyle.entries.getOrNull(input.read()) ?: break
                            withContext(Dispatchers.Main) { pad(style) }
                            continue
                        }
                        if (number == CAST) {
                            val title = input.readUTF()
                            val name = input.readUTF()
                            val seconds = input.readInt()
                            withContext(Dispatchers.Main) {
                                tv(if (title.isEmpty()) null else Cast(title, name, elapsedRealtime() - seconds * 1000L))
                            }
                            continue
                        }
                        if (number == QUIT) {
                            quit = true
                            return@whileOpen
                        }
                        if (number !in 0..Player.entries.size) break
                        withContext(Dispatchers.Main) {
                            invitation(null)
                            changed(Player.entries.getOrNull(number - 1))
                        }
                    }
                }
                if (quit) return ended()
            } catch (_: IOException) {
                // The game can start after the guest connects, or restart while casting.
                if (!open && modern) {
                    modern = false
                    continue
                }
            } catch (_: SecurityException) {
                invitation(null)
                tv(null)
                changed(null)
                return
            }
            modern = true
            invitation(null)
            tv(null)
            changed(null)
            delay(retry)
            retry = (retry * 2).coerceAtMost(30_000L)
        }
    }
}
