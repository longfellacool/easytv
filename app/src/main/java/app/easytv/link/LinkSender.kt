/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The set-up device's side of "link another device": sends everything to the new device,
 * found from its QR code, its access number (looked up on the home network) or its address.
 */
class LinkSender(private val context: Context, http: OkHttpClient) {

    private val client = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    sealed interface Result {
        data class Sent(val to: String) : Result
        data class Problem(val message: String) : Result
    }

    /** From a scanned QR code ("http://host:port/link?t=…"). */
    suspend fun sendToQr(qr: String, bundle: JsonObject): Result = withContext(Dispatchers.IO) {
        val url = qr.trim().toHttpUrlOrNull()
        val token = url?.queryParameter("t")
        if (url == null || token == null || url.encodedPath != "/link") {
            return@withContext Result.Problem("That QR code isn't an Easy TV link code. Scan the one on the other device's \"Link\" screen.")
        }
        post("${url.host}:${url.port}", bundle, "X-Link-Token" to token)
    }

    /**
     * From the access number: looks for Easy TV devices waiting to be linked on the home
     * network and offers each the number; the one showing it accepts. [address] ("192.168.1.20:41234",
     * shown under the number) can be given when the network hides devices from each other.
     */
    suspend fun sendToCode(code: String, bundle: JsonObject, address: String? = null, onStatus: (String) -> Unit = {}): Result {
        val digits = code.filter(Char::isDigit)
        if (digits.length != 6) return Result.Problem("The access number has 6 digits.")
        val targets = if (!address.isNullOrBlank()) listOf(address.trim()) else {
            onStatus("Looking for the other device on your Wi-Fi…")
            discover()
        }
        if (targets.isEmpty()) {
            return Result.Problem(
                "Couldn't find the other device. Make sure both are on the same Wi-Fi and its Link screen is open. " +
                    "If it still isn't found, type the address shown under its access number.",
            )
        }
        onStatus("Sending…")
        var last: Result = Result.Problem("The other device didn't accept the access number. Check it and try again.")
        for (target in targets) {
            val r = withContext(Dispatchers.IO) { post(target, bundle, "X-Link-Code" to digits) }
            if (r is Result.Sent) return r
            last = r
        }
        return last
    }

    private fun post(hostPort: String, bundle: JsonObject, auth: Pair<String, String>): Result {
        val body = Base64.encodeToString(bundle.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val request = runCatching {
            Request.Builder()
                .url("http://$hostPort/link")
                .header(auth.first, auth.second)
                .post(body.toRequestBody("text/plain".toMediaType()))
                .build()
        }.getOrElse { return Result.Problem("That address doesn't look right.") }
        return runCatching {
            client.newCall(request).execute().use { r ->
                val text = r.body?.string().orEmpty()
                when {
                    r.isSuccessful -> Result.Sent(text.removePrefix("OK ").ifBlank { "the other device" })
                    r.code == 403 -> Result.Problem(if ("Too many" in text) "Too many wrong numbers — start linking again on the other device." else "Wrong access number. Check it and try again.")
                    else -> Result.Problem("The other device answered with an error (${r.code}).")
                }
            }
        }.getOrElse { Result.Problem("Couldn't reach the other device. Make sure both are on the same Wi-Fi.") }
    }

    /** Easy TV devices currently showing a Link screen on this network, as "host:port". */
    private suspend fun discover(): List<String> {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching { wifi?.createMulticastLock("easytv-link-find")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val found = CopyOnWriteArrayList<String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, code: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            if (':' !in host) found += "$host:${info.port}"
                        }
                    })
                }
            }
        }
        return try {
            runCatching { nsd.discoverServices(LinkReceiver.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            // Devices answer within a second or two; resolving happens one at a time.
            var waited = 0
            while (waited < 6_000 && !(found.isNotEmpty() && waited >= 3_000)) {
                delay(500)
                waited += 500
            }
            found.distinct()
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            runCatching { lock?.release() }
        }
    }
}
