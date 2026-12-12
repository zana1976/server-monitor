package com.example.zanaservermonitor

import android.content.Context
import net.schmizz.sshj.SSHClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * ZANA_REMOTE_ACCESS_V1
 * Erkennt auf dem Server Programme für den Fernzugriff (Tailscale/Headscale,
 * ZeroTier, NetBird, WireGuard, Cloudflare Tunnel) samt Adresse.
 * Rein lesend. Ergebnis wird für die Handy-Anleitung gespeichert.
 */
object RemoteAccessDetector {

    enum class Kind(val label: String, val phonePackage: String?) {
        TAILSCALE("Tailscale", "com.tailscale.ipn"),
        ZEROTIER("ZeroTier", "com.zerotier.one"),
        NETBIRD("NetBird", "io.netbird.client"),
        WIREGUARD("WireGuard", "com.wireguard.android"),
        CLOUDFLARE("Cloudflare Tunnel", null)
    }

    data class Found(
        val kind: Kind,
        /** IPv4 des Servers in diesem Netz, leer wenn unbekannt. */
        val ip: String,
        /** Tailscale: MagicDNS-Name; ZeroTier: Netzwerkname; WireGuard: Schnittstelle. */
        val name: String = "",
        /** Tailscale: Tailnet-Name; ZeroTier: Netzwerk-ID. */
        val network: String = "",
        /** Tailscale: eigener Koordinationsserver (Headscale), leer = tailscale.com. */
        val controlUrl: String = "",
        /** Tailscale: DNS-Server, die das Tailnet allen Geräten vorgibt. */
        val tailnetResolvers: List<String> = emptyList(),
        /** Tailscale: ob „tailscale dns status“ auswertbar war. */
        val dnsKnown: Boolean = false,
        /** WireGuard: läuft als wg-easy (Weboberfläche mit QR-Codes). */
        val viaWgEasy: Boolean = false,
        val running: Boolean = true
    )

    private const val PREF = "zana_remote_access_v1"

    val script: String = """
        if command -v tailscale >/dev/null 2>&1; then
          echo "__TS_IP__ ${'$'}(tailscale ip -4 2>/dev/null | head -n 1)"
          echo __TS_JSON_BEGIN__; tailscale status --json --peers=false 2>/dev/null | head -c 30000; echo; echo __TS_JSON_END__
          echo __TS_DNS_BEGIN__; tailscale dns status 2>/dev/null | head -n 80; echo __TS_DNS_END__
          tailscale debug prefs 2>/dev/null | grep -i '"ControlURL"' | head -n 1 | sed 's/^/__TS_CTRL__ /'
        fi
        if command -v zerotier-cli >/dev/null 2>&1; then
          echo __ZT_BEGIN__; zerotier-cli -j listnetworks 2>/dev/null || sudo -n zerotier-cli -j listnetworks 2>/dev/null; echo __ZT_END__
        fi
        if command -v netbird >/dev/null 2>&1; then
          echo __NB_BEGIN__; netbird status 2>/dev/null | head -n 40; echo __NB_END__
        fi
        for i in ${'$'}(ls /sys/class/net 2>/dev/null); do
          case "${'$'}i" in wg*) echo "__WG__ ${'$'}i ${'$'}(ip -4 -o addr show "${'$'}i" 2>/dev/null | awk '{print ${'$'}4}' | head -n 1)" ;; esac
        done
        { docker ps --format '{{.Names}}|{{.Image}}' 2>/dev/null || sudo -n docker ps --format '{{.Names}}|{{.Image}}' 2>/dev/null; } | grep -Ei 'wg-easy|wireguard|cloudflared|netbird|zerotier' | sed 's/^/__DK__ /'
        command -v systemctl >/dev/null 2>&1 && systemctl is-active cloudflared 2>/dev/null | sed 's/^/__CF__ /'
        true
    """.trimIndent()

    private val ipv4 = Regex("""\b(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})\b""")

    private fun block(out: String, begin: String, end: String): String? {
        val a = out.indexOf(begin)
        if (a < 0) return null
        val b = out.indexOf(end, a + begin.length)
        return if (b < 0) out.substring(a + begin.length) else out.substring(a + begin.length, b)
    }

    private fun isCgnat(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        return p.size == 4 && p[0] == 100 && p[1] in 64..127
    }

    /**
     * Nur IPs aus Abschnitten, deren Überschrift „Resolver“ oder „Nameserver“ enthält.
     * So werden z. B. die eigenen Tailscale-IPs des Servers nicht als DNS-Server gewertet.
     */
    fun resolverIps(dnsStatus: String): List<String> {
        val found = mutableListOf<String>()
        var inSection = false
        dnsStatus.lineSequence().forEach { raw ->
            val line = raw.trimEnd()
            val isHeading = line.isNotBlank() && !line.first().isWhitespace() && !line.trimStart().startsWith("-")
            if (isHeading) {
                inSection = line.contains("resolver", ignoreCase = true) || line.contains("nameserver", ignoreCase = true)
            } else if (line.isBlank()) {
                return@forEach
            }
            if (inSection) ipv4.findAll(line).forEach { found += it.groupValues[1] }
        }
        return found.filter { it != "100.100.100.100" }.distinct()
    }

    fun parse(out: String): List<Found> {
        val result = mutableListOf<Found>()
        val docker = out.lineSequence().filter { it.startsWith("__DK__ ") }.map { it.removePrefix("__DK__ ").lowercase() }.toList()

        // Tailscale / Headscale
        if (out.contains("__TS_JSON_BEGIN__")) {
            var ip = out.lineSequence().firstOrNull { it.startsWith("__TS_IP__") }?.removePrefix("__TS_IP__")?.trim().orEmpty()
            var dnsName = ""
            var tailnet = ""
            var running = true
            runCatching {
                val json = JSONObject(block(out, "__TS_JSON_BEGIN__", "__TS_JSON_END__")!!.trim())
                running = json.optString("BackendState") == "Running"
                val self = json.optJSONObject("Self")
                dnsName = self?.optString("DNSName").orEmpty().trimEnd('.')
                if (ip.isBlank()) {
                    val ips = self?.optJSONArray("TailscaleIPs")
                    ip = (0 until (ips?.length() ?: 0)).map { ips!!.optString(it) }.firstOrNull { it.contains('.') }.orEmpty()
                }
                tailnet = json.optJSONObject("CurrentTailnet")?.optString("Name").orEmpty()
            }
            val dnsBlock = block(out, "__TS_DNS_BEGIN__", "__TS_DNS_END__")?.trim().orEmpty()
            val resolvers = resolverIps(dnsBlock)
            val control = out.lineSequence().firstOrNull { it.startsWith("__TS_CTRL__") }
                ?.let { Regex("https?://[^\"\\s]+").find(it)?.value }.orEmpty()
                .takeUnless { it.contains("controlplane.tailscale.com") || it.contains("login.tailscale.com") }
                .orEmpty()
            if (ip.isNotBlank() || dnsName.isNotBlank()) {
                result += Found(
                    Kind.TAILSCALE, ip, dnsName, tailnet, control, resolvers,
                    dnsKnown = dnsBlock.isNotBlank(), running = running
                )
            }
        }

        // ZeroTier
        block(out, "__ZT_BEGIN__", "__ZT_END__")?.trim()?.takeIf { it.startsWith("[") }?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val n = arr.optJSONObject(i) ?: continue
                    val addrs = n.optJSONArray("assignedAddresses")
                    val ip = (0 until (addrs?.length() ?: 0)).map { addrs!!.optString(it).substringBefore('/') }
                        .firstOrNull { it.contains('.') }.orEmpty()
                    result += Found(
                        Kind.ZEROTIER, ip, n.optString("name"), n.optString("nwid", n.optString("id")),
                        running = n.optString("status") == "OK"
                    )
                }
            }
        }
        if (result.none { it.kind == Kind.ZEROTIER } && docker.any { it.contains("zerotier") }) {
            result += Found(Kind.ZEROTIER, "")
        }

        // NetBird
        val nb = block(out, "__NB_BEGIN__", "__NB_END__")
        if (nb != null || docker.any { it.contains("netbird") && !it.contains("dashboard") && !it.contains("signal") }) {
            val ip = nb?.lineSequence()?.firstOrNull { it.contains("NetBird IP", ignoreCase = true) }
                ?.let { ipv4.find(it)?.groupValues?.get(1) }.orEmpty()
            result += Found(Kind.NETBIRD, ip, running = nb?.contains("Connected", ignoreCase = true) ?: true)
        }

        // WireGuard
        val wgEasy = docker.any { it.contains("wg-easy") }
        out.lineSequence().filter { it.startsWith("__WG__ ") }.forEach { line ->
            val p = line.removePrefix("__WG__ ").trim().split(Regex("\\s+"))
            result += Found(Kind.WIREGUARD, p.getOrNull(1)?.substringBefore('/').orEmpty(), p.getOrNull(0).orEmpty(), viaWgEasy = wgEasy)
        }
        if (result.none { it.kind == Kind.WIREGUARD } && (wgEasy || docker.any { it.contains("wireguard") })) {
            result += Found(Kind.WIREGUARD, "", "", viaWgEasy = wgEasy)
        }

        // Cloudflare Tunnel
        if (out.lineSequence().any { it.trim() == "__CF__ active" } || docker.any { it.contains("cloudflared") }) {
            result += Found(Kind.CLOUDFLARE, "")
        }
        return result
    }

    fun detect(ssh: SSHClient): List<Found> = parse(ServerInventoryScanner.exec(ssh, script, 30))

    /** Tailnet-DNS zeigt auf ein Gerät im Tailnet (z. B. Pi-hole auf dem Server). */
    fun tailnetDnsOnTailnetDevice(f: Found): Boolean = f.tailnetResolvers.any { isCgnat(it) }

    // ---------- Speicherung ----------

    fun save(c: Context, list: List<Found>) {
        val arr = JSONArray()
        list.forEach { f ->
            arr.put(
                JSONObject().put("kind", f.kind.name).put("ip", f.ip).put("name", f.name)
                    .put("network", f.network).put("control", f.controlUrl)
                    .put("resolvers", JSONArray(f.tailnetResolvers)).put("dnsKnown", f.dnsKnown)
                    .put("wgEasy", f.viaWgEasy).put("running", f.running)
            )
        }
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("result", arr.toString()).putLong("at", System.currentTimeMillis()).apply()
    }

    fun load(c: Context): List<Found> = runCatching {
        val arr = JSONArray(c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("result", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrNull() ?: return@mapNotNull null
            val res = o.optJSONArray("resolvers")
            Found(
                kind, o.optString("ip"), o.optString("name"), o.optString("network"), o.optString("control"),
                (0 until (res?.length() ?: 0)).map { res!!.optString(it) },
                o.optBoolean("dnsKnown"), o.optBoolean("wgEasy"), o.optBoolean("running", true)
            )
        }
    }.getOrDefault(emptyList())

    fun clear(c: Context) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
