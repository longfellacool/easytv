/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Base64
import app.easytv.pairing.PairingHttp
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The new device's side of "link another device".
 *
 * While its screen is open it listens on the home network, shows a QR code and a six-digit
 * access number, and announces itself (Android's network service discovery, "mDNS") so the other
 * device can find it from the access number alone. The other device sends everything over in one
 * go. Like OpenTV's phone pairing it only answers devices on the home network, needs the QR
 * code's secret or the right access number, ends after five wrong numbers, and closes when the
 * screen closes. Nothing goes through the internet.
 */
class LinkReceiver(private val context: Context, private val onBundle: (JsonObject) -> String) {

    data class Session(val host: String, val port: Int, val code: String, val token: String) {
        /** What the QR code holds. Opened in a phone's browser, it explains what to do. */
        val qr: String get() = "http://$host:$port/link?t=$token"
        val address: String get() = "$host:$port"
    }

    sealed interface State {
        data object Idle : State
        data class Waiting(val session: Session) : State
        data class Done(val summary: String) : State
        data class Failed(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var socket: ServerSocket? = null
    private var session: Session? = null
    private var wrong = 0
    @Volatile private var running = false
    @Volatile private var generation = 0
    private var nsd: NsdManager? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var multicast: WifiManager.MulticastLock? = null

    fun start() {
        if (running) return
        val host = lanAddress() ?: run {
            _state.value = State.Failed("This device doesn't seem to be on Wi-Fi or a home network.")
            return
        }
        val server = runCatching { ServerSocket(0) }.getOrElse {
            _state.value = State.Failed("Couldn't start linking on this device.")
            return
        }
        val random = SecureRandom()
        val s = Session(
            host = host,
            port = server.localPort,
            code = "%06d".format(random.nextInt(1_000_000)),
            token = ByteArray(18).also(random::nextBytes).joinToString("") { "%02x".format(it) },
        )
        socket = server
        session = s
        wrong = 0
        running = true
        val myGeneration = ++generation
        _state.value = State.Waiting(s)
        announce(s.port)
        thread(name = "easytv-link", isDaemon = true) {
            while (running) {
                val client = try { server.accept() } catch (_: Exception) { break }
                runCatching { handle(client) }
                runCatching { client.close() }
            }
        }
        // Give up after 10 minutes so nothing is left listening.
        thread(isDaemon = true) {
            Thread.sleep(10 * 60_000L)
            if (running && generation == myGeneration && _state.value is State.Waiting) {
                stop()
                _state.value = State.Failed("Linking timed out. Start it again when both devices are ready.")
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        runCatching { registration?.let { nsd?.unregisterService(it) } }
        registration = null
        runCatching { multicast?.release() }
        multicast = null
    }

    private fun handle(client: Socket) {
        client.soTimeout = 30_000
        val out = client.getOutputStream()
        val s = session ?: return
        if (!PairingHttp.isPrivateAddress(client.inetAddress?.hostAddress)) {
            out.write(PairingHttp.httpResponse("403 Forbidden", "text/plain", "Home network only."))
            return
        }
        val input = BufferedInputStream(client.getInputStream())
        val (method, path, query) = PairingHttp.parseRequestLine(readLine(input) ?: return) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            PairingHttp.parseHeader(line)?.let { (k, v) -> headers[k] = v }
        }

        if (method == "GET") {
            // Someone scanned the QR code with a phone camera instead of from Easy TV.
            out.write(PairingHttp.httpResponse("200 OK", "text/html", HELP_PAGE))
            return
        }
        if (method != "POST" || !path.startsWith("/link")) {
            out.write(PairingHttp.httpResponse("404 Not Found", "text/plain", "Not found."))
            return
        }
        val token = headers["x-link-token"] ?: query["t"]
        val code = headers["x-link-code"]?.filter(Char::isDigit)
        val allowed = (token != null && PairingHttp.secretsMatch(token, s.token)) ||
            (code != null && PairingHttp.secretsMatch(code, s.code))
        if (!allowed) {
            if (code != null && ++wrong >= 5) {
                out.write(PairingHttp.httpResponse("403 Forbidden", "text/plain", "Too many wrong access numbers."))
                stop()
                _state.value = State.Failed("Too many wrong access numbers. Start linking again.")
            } else {
                out.write(PairingHttp.httpResponse("403 Forbidden", "text/plain", "Wrong access number."))
            }
            return
        }
        val length = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 8 * 1024 * 1024)
        val body = readBytes(input, length)
        val bundle = runCatching {
            Json.parseToJsonElement(String(Base64.decode(body, Base64.NO_WRAP), Charsets.UTF_8)) as JsonObject
        }.getOrNull()
        if (bundle == null) {
            out.write(PairingHttp.httpResponse("400 Bad Request", "text/plain", "That didn't arrive in one piece."))
            return
        }
        val summary = onBundle(bundle)
        out.write(PairingHttp.httpResponse("200 OK", "text/plain", "OK ${deviceName()}"))
        out.flush()
        stop()
        _state.value = State.Done(summary)
    }

    /** Announces "Easy TV on <this device>" so the other device can find it by access number. */
    private fun announce(port: Int) {
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicast = runCatching { wifi?.createMulticastLock("easytv-link")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val info = NsdServiceInfo().apply {
            serviceName = "EasyTV-" + deviceName().take(40)
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
        }
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsd = manager
            registration = listener
        }
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (b == '\n'.code) return buf.toString("UTF-8").trimEnd('\r')
            buf.write(b)
            if (buf.size() > 8192) return null
        }
    }

    private fun readBytes(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var got = 0
        while (got < length) {
            val n = input.read(out, got, length - got)
            if (n < 0) break
            got += n
        }
        return if (got == length) out else out.copyOf(got)
    }

    private fun lanAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .filter { PairingHttp.isPrivateAddress(it) }
            .sortedBy { it.startsWith("169.254") }
            .firstOrNull()
    }.getOrNull()

    companion object {
        const val SERVICE_TYPE = "_easytvlink._tcp."

        fun deviceName(): String = listOfNotNull(Build.MANUFACTURER?.replaceFirstChar { it.uppercase() }, Build.MODEL)
            .distinct().joinToString(" ").ifBlank { "Easy TV device" }

        private val HELP_PAGE = """
            <!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Easy TV</title><style>body{background:#000;color:#fff;font:17px/1.5 sans-serif;padding:24px}h1{color:#ffd60a}</style></head>
            <body><h1>Almost there</h1><p>This code is for the Easy TV app, not the camera.</p>
            <p>On the device that's already set up, open <b>Easy TV &rarr; Settings &rarr; Link another device</b>, then tap
            <b>Scan QR code</b> &mdash; or type the <b>access number</b> shown on the screen.</p></body></html>
        """.trimIndent()
    }
}
