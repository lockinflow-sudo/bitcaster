package dev.projectx.arcade

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Optional, authenticated Bluetooth return path. Seat updates and optional video invitations. */
@SuppressLint("MissingPermission") // Both callers check Nearby devices access.
internal object PlayerLink {
    private const val VIDEO = 80
    private const val PAD = 81
    class Peer(val name: String) {
        val invitation = MutableStateFlow<ByteArray?>(null)
    }
    private val service = UUID.fromString("ad52aaa9-49db-457b-b25e-6c38c5b87d22")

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

    suspend fun host(adapter: BluetoothAdapter, seats: StateFlow<List<String?>>, style: PadStyle, peer: (Peer, Boolean) -> Unit) = withContext(Dispatchers.IO) {
        try {
            adapter.listenUsingRfcommWithServiceRecord("BitCaster player", service).whileOpen {
                coroutineScope {
                    while (isActive) {
                        val socket = accept()
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                socket.whileOpen { publish(adapter, seats, style, peer) }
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

    private suspend fun BluetoothSocket.publish(adapter: BluetoothAdapter, seats: StateFlow<List<String?>>, style: PadStyle, peer: (Peer, Boolean) -> Unit) {
        val bonded = adapter.bondedDevices
        if (remoteDevice !in bonded) return
        val name = remoteDevice.name
        val names = bonded.map { it.name }
        if (number(name, names, seats.value) == 0) return
        val connection = Peer(name ?: return)
        val output = DataOutputStream(outputStream)
        try {
            withContext(Dispatchers.Main) { peer(connection, true) }
            coroutineScope {
                val sender = launch {
                    // Which buttons the guest should show.
                    output.writeByte(PAD)
                    output.writeByte(style.ordinal)
                    val numbers = seats.map { number(name, names, it) }.distinctUntilChanged()
                    numbers.combine(connection.invitation) { n, invite -> n to invite }.collect { (n, invite) ->
                        output.writeByte(n)
                        if (n == 2 && invite != null) {
                            output.writeByte(VIDEO)
                            output.writeShort(invite.size)
                            output.write(invite)
                        }
                    }
                }
                // EOF or any unexpected guest data ends this connection.
                try { inputStream.read() } finally { sender.cancel() }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { peer(connection, false) }
        }
    }

    suspend fun watch(device: BluetoothDevice, invitation: (ByteArray?) -> Unit, pad: (PadStyle) -> Unit, changed: (Player?) -> Unit) {
        var retry = 1500L
        while (currentCoroutineContext().isActive) {
            try {
                device.createRfcommSocketToServiceRecord(service).whileOpen {
                    connect()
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
                        if (number !in 0..Player.entries.size) break
                        withContext(Dispatchers.Main) {
                            invitation(null)
                            changed(Player.entries.getOrNull(number - 1))
                        }
                    }
                }
            } catch (_: IOException) {
                // The game can start after the guest connects, or restart while casting.
            } catch (_: SecurityException) {
                invitation(null)
                changed(null)
                return
            }
            invitation(null)
            changed(null)
            delay(retry)
            retry = (retry * 2).coerceAtMost(30_000L)
        }
    }
}
