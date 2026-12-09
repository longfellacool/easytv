/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.net

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Dns

/**
 * Name lookups for the whole app, with optional fixed addresses: when a provider is set to a
 * server IP, every connection to its server name (sign-in, guide, live channels) goes to that
 * IP. The name is still sent to the server, so services that share one IP keep working.
 */
object ServerDns : Dns {
    private val fixed = ConcurrentHashMap<String, String>()

    /** Points [host] at [ip], or back to the normal lookup when [ip] is null. */
    fun point(host: String, ip: String?) {
        val key = host.lowercase()
        if (ip.isNullOrBlank()) fixed.remove(key) else fixed[key] = ip.trim()
    }

    fun clear() = fixed.clear()

    override fun lookup(hostname: String): List<InetAddress> {
        val ip = fixed[hostname.lowercase()] ?: return Dns.SYSTEM.lookup(hostname)
        return listOf(InetAddress.getByName(ip)) // a literal IP: no network lookup happens here
    }

    /** True for a plain IPv4 or IPv6 address (not a name). */
    fun isIpAddress(text: String): Boolean {
        val t = text.trim()
        val v4 = Regex("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$")
        return v4.matches(t) || (t.contains(':') && t.all { it.isLetterOrDigit() || it == ':' || it == '.' })
    }
}
