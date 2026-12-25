package dev.projectx.arcade

import android.view.KeyEvent.*
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class WifiPadTest {
    @Test fun scanReturnsSeatAndOriginalInvitation() {
        val bytes = ByteArray(500) { it.toByte() }
        val matrix = QRCodeWriter().encode(WifiTicket.encode(2, bytes), BarcodeFormat.QR_CODE, 640, 640)
        val pixels = IntArray(640 * 640) { if (matrix[it % 640, it / 640]) -0x1000000 else -1 }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(640, 640, pixels)))
        val ticket = WifiTicket.decode(QRCodeReader().decode(bitmap).text)!!
        assertEquals(2, ticket.first)
        assertArrayEquals(bytes, ticket.second)
    }

    @Test fun rejectUnrelatedMalformedAndOversizedCodes() {
        assertNull(WifiTicket.decode("https://example.com"))
        assertNull(WifiTicket.decode("bitcaster:pad:1:1:??"))
        assertNull(WifiTicket.decode(WifiTicket.encode(0, ByteArray(500))))
        assertNull(WifiTicket.decode(WifiTicket.encode(1, ByteArray(38))))
        assertNull(WifiTicket.decode(WifiTicket.encode(1, ByteArray(4097))))
    }

    @Test fun wifiSeatKeepsButtonsDirectionsAndSticksUntilDisconnect() {
        val keys = mutableSetOf<Int>()
        var direction = 0 to 0
        val axes = mutableMapOf<Boolean, Pair<Float, Float>>()
        val players = PlayerInputs(4, { p, code, down ->
            assertEquals(2, p)
            if (down) keys.add(code) else keys.remove(code)
        }, { _, x, y -> direction = x to y }, { _, x, y, right -> axes[right] = x to y })
        val seat = PlayerInputs.Pad(-102, "wifi:2", "Wi-Fi P3")
        players.place(2, seat)
        val pad = WifiPad()
        pad.button(KEYCODE_BUTTON_A, true)
        pad.button(KEYCODE_BUTTON_START, true)
        pad.button(KEYCODE_HOME, true)
        pad.x = -1
        pad.y = 1
        val report = pad.report(PlayerLink.Sticks(127, -127, -127, 127))
        assertEquals(8, report.size)
        pad.apply(report, players, 2, PadStyle.PLAYSTATION)
        players.update(listOf(seat))
        assertEquals(setOf(KEYCODE_BUTTON_A, KEYCODE_BUTTON_START), keys)
        assertEquals(-1 to 1, direction)
        assertEquals(1f to -1f, axes[false])
        assertEquals(-1f to 1f, axes[true])
        players.remove(2)
        assertTrue(keys.isEmpty())
        assertEquals(0 to 0, direction)
        assertTrue(axes.values.all { it == 0f to 0f })
    }

    @Test fun switchingVideoDoesNotChangeAnyButtonsOrAxes() {
        val pad = WifiPad()
        pad.button(KEYCODE_BUTTON_START, true)
        pad.button(KEYCODE_BUTTON_THUMBR, true)
        val axes = PlayerLink.Sticks(-88, 90, -55, 67)
        val normal = pad.report(axes)
        assertNull(WifiPad.videoRequest(normal))
        for (enabled in listOf(true, false)) {
            val report = pad.report(axes, enabled)
            assertEquals(enabled, WifiPad.videoRequest(report))
            report[1] = (report[1].toInt() and 15).toByte()
            assertArrayEquals(normal, report)
        }
    }

    @Test fun loopbackDeliversPressAndReleaseAcrossVideoInvitation() = exchange(true)

    @Test fun gamepadCanRequestVideoAndSwitchBackOnTheSameSocket() = exchange(false)

    private fun exchange(initialVideo: Boolean) = runBlocking {
        val invite = ByteArray(500) { it.toByte() }
        val controller = WifiController()
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { server ->
            val received = mutableListOf<ByteArray>()
            val host = launch(Dispatchers.IO) {
                server.soTimeout = 3000
                server.accept().use { socket ->
                    try {
                        var sharing = initialVideo
                        servePad(socket, PadStyle.SNES.ordinal, { assertEquals(initialVideo, it) }, {
                            received.add(it)
                            WifiPad.videoRequest(it)?.let { enabled -> sharing = enabled }
                            if (it.contentEquals(ByteArray(8))) throw EOFException()
                        }, { if (sharing) invite else null })
                    } catch (_: EOFException) {
                        // Close after receiving the release.
                    }
                }
            }
            Socket(loopback, server.localPort).use { socket ->
                socket.soTimeout = 3000
                try {
                    controller.exchange(socket, initialVideo, { style ->
                        assertEquals(PadStyle.SNES, style)
                        controller.pad.button(KEYCODE_BUTTON_A, true)
                        controller.send(PlayerLink.Sticks())
                        if (!initialVideo) controller.requestVideo(true, PlayerLink.Sticks())
                    }, { bytes ->
                        assertArrayEquals(invite, bytes)
                        if (!initialVideo) controller.requestVideo(false, PlayerLink.Sticks())
                        controller.pad.button(KEYCODE_BUTTON_A, false)
                        controller.send(PlayerLink.Sticks())
                    })
                } catch (_: EOFException) {
                    // The host ended this seat.
                }
            }
            host.join()
            if (initialVideo) assertEquals(2, received.size)
            else assertEquals(listOf(true, false), received.mapNotNull(WifiPad::videoRequest))
            assertEquals(1, received.first()[0].toInt())
            assertArrayEquals(ByteArray(8), received.last())
        }
    }

    @Test fun linkedPictureLeavesOutTvBars() {
        assertEquals(listOf(240, 0, 1440, 1080), gameArea(1920, 1080, 4f / 3))
        assertEquals(listOf(0, 0, 1024, 768), gameArea(1024, 768, 4f / 3))
        assertEquals(listOf(0, 75, 1000, 750), gameArea(1000, 900, 4f / 3))
    }

    @Test fun statusKeepsTimePlayedAcrossClocks() {
        val cast = PlayerLink.Cast("Robot Hop", "Living Room", 4_000)
        val status = WifiStatus(WifiStatus.Phase.PLAYING, PadStyle.SNES, cast)
        assertEquals(status.copy(cast = cast.copy(start = 940_000)), WifiStatus.decode(status.encode(64_000), 1_000_000))
        for (phase in WifiStatus.Phase.entries) {
            val plain = WifiStatus(phase, PadStyle.PLAYSTATION)
            assertEquals(plain, WifiStatus.decode(plain.encode(1), 2))
        }
    }

    private fun seat(host: (Socket) -> Unit, guest: suspend (Socket) -> Unit) = runBlocking {
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { server ->
            server.soTimeout = 3000
            val serving = async(Dispatchers.IO) { server.accept().use(host) }
            Socket(loopback, server.localPort).use {
                it.soTimeout = 3000
                guest(it)
            }
            serving.await()
        }
    }

    @Test fun guestFollowsTheHostToAnotherGameUntilItEnds() {
        var status = WifiStatus(WifiStatus.Phase.PLAYING, PadStyle.TWO)
        val seen = mutableListOf<WifiStatus>()
        var listens = 0
        seat({ socket ->
            servePad(socket, 0, {}, { assertArrayEquals(ByteArray(8), it) }, { null }, ByteArray(LinkedVideo.TOKEN),
                { listens++ }, { 0 }) { status }
        }, { socket ->
            WifiController { 0 }.exchange(socket, false, {}, { fail("No video") }) {
                seen.add(it)
                status = when (seen.size) {
                    1 -> it.copy(phase = WifiStatus.Phase.CHOOSING)
                    2 -> WifiStatus(WifiStatus.Phase.PLAYING, PadStyle.PLAYSTATION)
                    else -> it.copy(phase = WifiStatus.Phase.ENDED)
                }
            }
        })
        assertEquals(1, listens)
        assertEquals(listOf(PadStyle.TWO, PadStyle.TWO, PadStyle.PLAYSTATION), seen.map { it.style })
        assertEquals(WifiStatus.Phase.CHOOSING, seen[1].phase)
    }

    @Test fun leavingFreesTheSeatInsteadOfHoldingIt() {
        // servePad throws when a guest is lost, and returns when the guest says goodbye.
        seat({ socket ->
            servePad(socket, 0, {}, {}, { null }, ByteArray(LinkedVideo.TOKEN), clock = { 0 }) {
                WifiStatus(WifiStatus.Phase.PLAYING, PadStyle.TWO)
            }
        }, { socket ->
            val controller = WifiController { 0 }
            runCatching { controller.exchange(socket, false, {}, {}) { controller.close() } }
        })
        assertThrows(java.io.IOException::class.java) {
            seat({ socket -> servePad(socket, 0, {}, {}, { null }) }, { it.outputStream.write(ByteArray(9)) })
        }
    }

    @Test fun olderGuestsNeverSeeHostMessages() {
        val invite = ByteArray(500) { it.toByte() }
        seat({ socket ->
            runCatching {
                servePad(socket, 0, {}, {}, { invite }, clock = { 0 }) { WifiStatus(WifiStatus.Phase.PAUSED, PadStyle.TWO) }
            }
        }, { socket ->
            socket.outputStream.write(ByteArray(9))
            val data = java.io.DataInputStream(socket.inputStream)
            data.readUnsignedByte()
            assertEquals(500, data.readUnsignedShort())
        })
    }
}
