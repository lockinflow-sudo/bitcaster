package dev.projectx.arcade

import android.Manifest.permission.ACCESS_NETWORK_STATE
import android.content.pm.PackageManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.SystemClock.elapsedRealtime
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.io.*
import java.net.*
import java.security.*
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.*
import kotlinx.coroutines.*

/** One authenticated Wi-Fi video connection. Invitations travel only over paired Bluetooth. */
internal object LinkedVideo {
    const val WIDTH = 384
    const val HEIGHT = 288
    const val MAX_FRAME = 192000
    const val MAX_INVITE = 4096
    private const val ALIAS = "BitCaster.Link.TLS"
    private const val TOKEN = 32

    private data class Wifi(val network: Network, val ip: Inet4Address, val prefix: Int)

    @android.annotation.SuppressLint("MissingPermission") // Only the linked manifest declares it. Guarded below.
    @Suppress("DEPRECATION") // One snapshot at session start, no persistent network callbacks.
    private fun wifi(context: Context): Wifi {
        if (context.checkSelfPermission(ACCESS_NETWORK_STATE) != PackageManager.PERMISSION_GRANTED) {
            throw IOException("Wi-Fi access unavailable")
        }
        val cm = context.getSystemService(ConnectivityManager::class.java)
        // A VPN can also report TRANSPORT_WIFI. Only advertise the physical LAN address.
        val network = cm.allNetworks.firstOrNull { candidate ->
            val caps = cm.getNetworkCapabilities(candidate) ?: return@firstOrNull false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        } ?: throw IOException("No Wi-Fi")
        val local = cm.getLinkProperties(network)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && it.address.isSiteLocalAddress && it.prefixLength in 1..30
        } ?: throw IOException("No local Wi-Fi address")
        return Wifi(network, local.address as Inet4Address, local.prefixLength)
    }

    fun sameSubnet(local: InetAddress, peer: InetAddress, prefix: Int): Boolean {
        if (local !is Inet4Address || peer !is Inet4Address || !peer.isSiteLocalAddress ||
            local == peer || prefix !in 1..30) return false
        return (0 until prefix).all { bit ->
            val mask = 128 shr (bit % 8)
            (local.address[bit / 8].toInt() xor peer.address[bit / 8].toInt()) and mask == 0
        }
    }

    private fun keys(): KeyStore {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    // Conscrypt passes the already hashed TLS transcript to the signing provider.
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE).build())
                generateKeyPair()
            }
        }
        return store
    }

    class Host : Closeable {
        @Volatile private var server: SSLServerSocket? = null
        @Volatile private var client: SSLSocket? = null
        @Volatile private var closed = false

        private val watchdog = Executors.newSingleThreadScheduledExecutor()
        @Volatile private var writingSince = 0L

        fun serve(context: Context, offer: (ByteArray) -> Unit, next: (StreamPacing) -> ByteArray) {
            val local = wifi(context)
            val store = keys()
            // Never let the TLS provider select another application key.
            val manager = object : X509ExtendedKeyManager() {
                override fun chooseServerAlias(type: String, issuers: Array<out Principal>?, socket: Socket?) =
                    ALIAS.takeIf { type == "EC" }
                override fun chooseEngineServerAlias(type: String, issuers: Array<out Principal>?, engine: SSLEngine?) =
                    chooseServerAlias(type, issuers, null)
                override fun getServerAliases(type: String, issuers: Array<out Principal>?) =
                    arrayOf(ALIAS).takeIf { type == "EC" }
                override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = null
                override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
                override fun getCertificateChain(alias: String) =
                    arrayOf(store.getCertificate(ALIAS) as X509Certificate).takeIf { alias == ALIAS }
                override fun getPrivateKey(alias: String) = if (alias == ALIAS) store.getKey(ALIAS, null) as PrivateKey else null
            }
            val tls = SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(manager), null, null) }
            val listener = tls.serverSocketFactory.createServerSocket(0, 1, local.ip) as SSLServerSocket
            server = listener
            if (closed) return close()
            val token = ByteArray(TOKEN).also { SecureRandom().nextBytes(it) }
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).apply {
                write(local.ip.address)
                writeShort(listener.localPort)
                write(token)
                write(store.getCertificate(ALIAS).encoded)
            }
            offer(bytes.toByteArray())
            var deadline = elapsedRealtime() + 60_000
            val pacing = StreamPacing()
            // SO_TIMEOUT covers reads only. Bound a blocked TLS write if Wi-Fi vanishes.
            watchdog.scheduleWithFixedDelay({
                val current = client
                val start = writingSince
                if (start != 0L && elapsedRealtime() - start >= 4000) runCatching { current?.close() }
            }, 1, 1, TimeUnit.SECONDS)
            while (!closed) {
                val remaining = deadline - elapsedRealtime()
                if (remaining <= 0) throw SocketTimeoutException("Invitation expired")
                listener.soTimeout = remaining.toInt()
                val socket = listener.accept() as SSLSocket
                client = socket
                if (closed) return close()
                socket.use {
                    if (!sameSubnet(local.ip, socket.inetAddress, local.prefix)) return@use
                    socket.soTimeout = 4000
                    socket.tcpNoDelay = true
                    socket.sendBufferSize = 64 * 1024
                    val supplied = ByteArray(TOKEN)
                    try {
                        DataInputStream(socket.inputStream).readFully(supplied)
                    } catch (_: IOException) { return@use }
                    if (!MessageDigest.isEqual(token, supplied)) return@use
                    if (elapsedRealtime() >= deadline) throw SocketTimeoutException()
                    val out = DataOutputStream(BufferedOutputStream(socket.outputStream, MAX_FRAME + 4))
                    while (!closed) {
                        val frame = next(pacing)
                        require(frame.size in 1..MAX_FRAME)
                        val start = elapsedRealtime()
                        writingSince = start
                        try {
                            out.writeInt(frame.size)
                            out.write(frame)
                            out.flush()
                        } catch (e: IOException) {
                            if (closed) return
                            // Only this Bluetooth-approved session can reconnect. Never extend
                            // the window for unauthenticated requests.
                            deadline = elapsedRealtime() + 12_000
                            Log.d("LinkedPlay", "Waiting for video reconnect: ${e.javaClass.simpleName}")
                            break
                        } finally {
                            writingSince = 0
                        }
                        pacing.record(frame.size, elapsedRealtime() - start)
                    }
                }
            }
        }

        override fun close() {
            closed = true
            watchdog.shutdownNow()
            runCatching { server?.close() }
            runCatching { client?.close() }
        }
    }

    class Guest : Closeable {
        @Volatile private var socket: Socket? = null
        @Volatile private var closed = false

        suspend fun receive(context: Context, invite: ByteArray, reconnecting: () -> Unit, display: (Bitmap) -> Unit) = withContext(Dispatchers.IO) {
            val local = wifi(context)
            val input = DataInputStream(ByteArrayInputStream(invite))
            val ip = InetAddress.getByAddress(ByteArray(4).also { input.readFully(it) })
            require(sameSubnet(local.ip, ip, local.prefix))
            val port = input.readUnsignedShort()
            val token = ByteArray(TOKEN).also { input.readFully(it) }
            // Trust only the certificate delivered by the approved Bluetooth host.
            val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setCertificateEntry("host", CertificateFactory.getInstance("X.509").generateCertificate(input))
            }
            val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            managers.init(trust)
            val tls = SSLContext.getInstance("TLSv1.3").apply { init(null, managers.trustManagers, null) }
            var retrySince = 0L
            while (isActive && !closed) {
                try {
                    val raw = local.network.socketFactory.createSocket()
                    socket = raw
                    raw.use {
                        if (closed) return@withContext
                        raw.connect(InetSocketAddress(ip, port), 2500)
                        val secure = tls.socketFactory.createSocket(raw, ip.hostAddress, port, true) as SSLSocket
                        secure.use {
                            secure.soTimeout = 5000
                            secure.tcpNoDelay = true
                            secure.startHandshake()
                            secure.outputStream.write(token)
                            val data = DataInputStream(secure.inputStream)
                            val buffer = ByteArray(MAX_FRAME)
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            var frames = 0
                            var since = elapsedRealtime()
                            while (isActive && !closed) {
                                val size = data.readInt()
                                require(size in 1..MAX_FRAME)
                                data.readFully(buffer, 0, size)
                                BitmapFactory.decodeByteArray(buffer, 0, size, bounds)
                                require(bounds.outWidth == WIDTH && bounds.outHeight == HEIGHT && bounds.outMimeType == "image/jpeg")
                                val frame = BitmapFactory.decodeByteArray(buffer, 0, size) ?: throw IOException()
                                withContext(Dispatchers.Main) { if (!closed) display(frame) }
                                retrySince = 0L
                                frames++
                                val now = elapsedRealtime()
                                if (now - since >= 5000) {
                                    Log.d("LinkedPlay", "Delivered $frames frames in ${now - since} ms")
                                    since = now
                                    frames = 0
                                }
                            }
                        }
                    }
                    return@withContext
                } catch (e: IOException) {
                    if (closed || e is SSLHandshakeException) throw e
                    val now = elapsedRealtime()
                    if (retrySince == 0L) {
                        retrySince = now
                        withContext(Dispatchers.Main) { reconnecting() }
                    }
                    if (now - retrySince >= 9000) throw e
                    delay(500)
                }
            }
        }

        override fun close() {
            closed = true
            runCatching { socket?.close() }
        }
    }
}
