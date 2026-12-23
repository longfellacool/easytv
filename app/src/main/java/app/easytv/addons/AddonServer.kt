/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.addons

import app.easytv.pairing.PairingHttp
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Manage add-ons from your phone": a small web page served by the TV on the home network
 * while the QR screen is open, built the same way as OpenTV's phone sign-in. The phone can
 * add an add-on by pasting its link, or remove one. Every change needs the six-digit code shown
 * on the TV; five wrong codes end the session. Nothing goes through the internet.
 */
class AddonServer(
    private val store: AddonStore,
    /** Phone page "Sign in to Stremio": signs in and brings the add-ons over; returns (message, isProblem). */
    private val onStremio: ((email: String, password: String) -> Pair<String, Boolean>)? = null,
    /** The Stremio email signed in on the TV, for the page to show. */
    private val stremioEmail: () -> String? = { null },
) {

    data class Session(val url: String, val code: String, val host: String, val port: Int) {
        val shortUrl: String get() = "$host:$port"
    }

    sealed interface State {
        data object Idle : State
        data class Listening(val session: Session) : State
        data class Failed(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var socket: ServerSocket? = null
    private var token = ""
    private var code = ""
    private var wrongCodes = 0
    @Volatile private var running = false

    fun start() {
        if (running) return
        val host = lanAddress() ?: run {
            _state.value = State.Failed("This TV doesn't appear to be on a network, so it can't talk to your phone.")
            return
        }
        val random = SecureRandom()
        token = ByteArray(24).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        code = "%06d".format(random.nextInt(1_000_000))
        wrongCodes = 0
        val server = runCatching { ServerSocket(0) }.getOrElse {
            _state.value = State.Failed("Couldn't start the phone manager on this TV.")
            return
        }
        socket = server
        running = true
        _state.value = State.Listening(Session("http://$host:${server.localPort}/?t=$token", code, host, server.localPort))
        thread(name = "easytv-addons", isDaemon = true) {
            while (running) {
                val client = try { server.accept() } catch (_: Exception) { break }
                runCatching { handle(client) }
                runCatching { client.close() }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        token = ""
        if (_state.value is State.Listening) _state.value = State.Idle
    }

    private fun handle(client: Socket) {
        client.soTimeout = 20_000
        val out = client.getOutputStream()
        if (!PairingHttp.isPrivateAddress(client.inetAddress?.hostAddress)) {
            out.write(PairingHttp.httpResponse("403 Forbidden", "text/plain", "Local network only."))
            return
        }
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
        val (method, path, query) = PairingHttp.parseRequestLine(reader.readLine() ?: return) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            PairingHttp.parseHeader(line)?.let { (k, v) -> headers[k] = v }
        }
        val length = (headers["content-length"]?.toIntOrNull() ?: 0).coerceAtMost(16 * 1024)
        val body = if (length > 0) {
            val buf = CharArray(length)
            var got = 0
            while (got < length) {
                val n = reader.read(buf, got, length - got)
                if (n < 0) break
                got += n
            }
            String(buf, 0, got)
        } else ""
        val form = PairingHttp.parseFormEncoded(body)

        val supplied = query["t"] ?: form["t"] ?: ""
        val bare = method == "GET" && supplied.isEmpty() && (path == "/" || path.isEmpty())
        if (token.isEmpty() || (!bare && !PairingHttp.secretsMatch(supplied, token))) {
            out.write(PairingHttp.httpResponse("404 Not Found", "text/plain", "Not found."))
            return
        }
        when {
            method == "GET" -> page(out, null)
            method == "POST" && (path.startsWith("/add") || path.startsWith("/remove") || path.startsWith("/stremio")) -> {
                if (!PairingHttp.secretsMatch(form["code"].orEmpty().filter(Char::isDigit), code)) {
                    wrongCodes++
                    if (wrongCodes >= 5) {
                        out.write(PairingHttp.httpResponse("403 Forbidden", "text/html", AddonPage.message("Too many attempts", "Open the phone manager on the TV again to get a new code.")))
                        stop()
                        _state.value = State.Failed("Too many incorrect codes. Phone manager closed.")
                        return
                    }
                    page(out, "That code doesn't match the one on the TV. ${5 - wrongCodes} attempts left." to true)
                    return
                }
                if (path.startsWith("/stremio")) {
                    val result = onStremio?.invoke(form["email"].orEmpty(), form["password"].orEmpty())
                        ?: ("Stremio sign-in isn't available here." to true)
                    page(out, result)
                    return
                }
                if (path.startsWith("/add")) {
                    val result = store.install(form["url"].orEmpty())
                    page(out, result.fold({ "Added ${it.name}." to false }, { (it.message ?: "Couldn't add that add-on.") to true }))
                } else {
                    val url = form["url"].orEmpty()
                    val name = store.addons.value.firstOrNull { it.manifestUrl == url }?.name ?: "the add-on"
                    store.remove(url)
                    page(out, "Removed $name." to false)
                }
            }
            else -> out.write(PairingHttp.httpResponse("405 Method Not Allowed", "text/plain", "No."))
        }
    }

    private fun page(out: OutputStream, notice: Pair<String, Boolean>?) {
        out.write(PairingHttp.httpResponse("200 OK", "text/html", AddonPage.manager(token, store.addons.value, notice, stremio = onStremio != null, stremioEmail = stremioEmail())))
    }

    private fun lanAddress(): String? {
        val candidates = mutableListOf<InetAddress>()
        runCatching {
            for (nic in NetworkInterface.getNetworkInterfaces()) {
                if (!nic.isUp || nic.isLoopback) continue
                for (a in nic.inetAddresses) {
                    if (a.isLoopbackAddress || a.hostAddress?.contains(':') == true) continue
                    if (PairingHttp.isPrivateAddress(a.hostAddress)) candidates += a
                }
            }
        }
        return candidates.sortedBy { it.hostAddress?.startsWith("169.254") == true }.firstOrNull()?.hostAddress
    }
}

/** The phone's add-on manager page: one self-contained document, no outside requests. */
object AddonPage {

    fun manager(token: String, addons: List<Addon>, notice: Pair<String, Boolean>?, stremio: Boolean = false, stremioEmail: String? = null): String = page(
        buildString {
            append("<h1>Easy TV add-ons</h1><p class=\"sub\">Add or remove Stremio add-ons on your TV.</p>")
            notice?.let { (text, error) -> append("<div class=\"${if (error) "error" else "ok"}\">${esc(text)}</div>") }
            if (stremio) {
                append("<h2>Stremio account</h2>")
                if (stremioEmail != null) append("<p class=\"sub\">Signed in on the TV as ${esc(stremioEmail)}. Sign in again to bring over newly added add-ons.</p>")
                else append("<p class=\"sub\">Sign in and every add-on on your Stremio account is added to Movies &amp; TV Shows on the TV.</p>")
                append("<form method=\"post\" action=\"/stremio\"><input type=\"hidden\" name=\"t\" value=\"${esc(token)}\">")
                append("<label for=\"email\">Stremio email</label><input id=\"email\" name=\"email\" type=\"email\" required autocomplete=\"username\" autocapitalize=\"off\">")
                append("<label for=\"password\">Password</label><input id=\"password\" name=\"password\" type=\"password\" required autocomplete=\"current-password\">")
                append("<label for=\"scode\">Code shown on the TV</label>")
                append("<input id=\"scode\" name=\"code\" class=\"code\" type=\"text\" inputmode=\"numeric\" maxlength=\"6\" required placeholder=\"000000\">")
                append("<p class=\"hint\">Your password goes from this phone to the TV over your Wi-Fi, then to Stremio. The TV keeps only Stremio's sign-in key, not the password.</p>")
                append("<button type=\"submit\">Sign in to Stremio</button></form>")
            }
            append("<h2>Add an add-on</h2>")
            append("<form method=\"post\" action=\"/add\" autocomplete=\"off\"><input type=\"hidden\" name=\"t\" value=\"${esc(token)}\">")
            append("<label for=\"url\">Add-on link</label>")
            append("<input id=\"url\" name=\"url\" type=\"text\" inputmode=\"url\" required placeholder=\"https://…/manifest.json\" autocapitalize=\"off\" autocorrect=\"off\" spellcheck=\"false\">")
            append("<p class=\"hint\">Paste the add-on's link (it usually ends in manifest.json). stremio:// links work too.</p>")
            append("<label for=\"code\">Code shown on the TV</label>")
            append("<input id=\"code\" name=\"code\" class=\"code\" type=\"text\" inputmode=\"numeric\" maxlength=\"6\" required placeholder=\"000000\">")
            append("<button type=\"submit\">Add to TV</button></form>")
            append("<h2>Installed (${addons.size})</h2>")
            if (addons.isEmpty()) append("<p class=\"sub\">None yet.</p>")
            for (a in addons) {
                append("<div class=\"card\"><div class=\"name\">${esc(a.name)} <span class=\"ver\">${esc(a.version)}</span></div>")
                append("<div class=\"url\">${esc(a.manifestUrl)}</div>")
                append("<form method=\"post\" action=\"/remove\"><input type=\"hidden\" name=\"t\" value=\"${esc(token)}\"><input type=\"hidden\" name=\"url\" value=\"${esc(a.manifestUrl)}\">")
                append("<input name=\"code\" class=\"code small\" type=\"text\" inputmode=\"numeric\" maxlength=\"6\" required placeholder=\"TV code\">")
                append("<button type=\"submit\" class=\"remove\">Remove</button></form></div>")
            }
            append("<p class=\"privacy\">This page is served by your TV over your own network. Nothing goes through the internet.</p>")
        },
    )

    fun message(title: String, body: String) = page("<h1>${esc(title)}</h1><p class=\"sub\">${esc(body)}</p>")

    private fun page(content: String) = """
        <!DOCTYPE html><html lang="en"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta name="robots" content="noindex, nofollow"><title>Easy TV add-ons</title>
        <style>
          body { margin:0; background:#000; color:#fff; padding:24px 18px 60px; font:16px/1.5 -apple-system,Roboto,sans-serif; }
          h1 { color:#ffd60a; margin:0 0 4px; } h2 { margin:28px 0 8px; font-size:1.15rem; }
          .sub,.hint,.privacy,.url,.ver { color:#ccc; } .hint,.url,.privacy { font-size:.85rem; }
          label { display:block; font-weight:600; margin:14px 0 6px; }
          input[type=text], input[type=email], input[type=password] { width:100%; box-sizing:border-box; padding:13px; font-size:17px; background:#151515; color:#fff; border:1px solid #555; border-radius:10px; }
          input:focus { outline:none; border-color:#ffd60a; }
          .code { letter-spacing:.3em; text-align:center; font-weight:700; } .small { width:9em !important; display:inline-block; letter-spacing:.15em; }
          button { width:100%; margin-top:16px; padding:15px; font-size:17px; font-weight:700; background:#ffd60a; color:#000; border:0; border-radius:10px; }
          .remove { width:auto; margin:10px 0 0 8px; padding:12px 18px; background:#333; color:#fff; }
          .card { background:#151515; border:1px solid #333; border-radius:12px; padding:14px; margin:10px 0; }
          .name { font-weight:700; } .url { word-break:break-all; }
          .error { background:#3a0e0a; border:1px solid #ff8a80; color:#ffd2cc; padding:12px; border-radius:10px; margin:14px 0; }
          .ok { background:#1e2a00; border:1px solid #ffd60a; padding:12px; border-radius:10px; margin:14px 0; }
        </style></head><body>$content</body></html>
    """.trimIndent()

    private fun esc(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
