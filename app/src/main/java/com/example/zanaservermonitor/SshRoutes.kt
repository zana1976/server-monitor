package com.example.zanaservermonitor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.net.InetSocketAddress
import java.net.Socket

/**
 * ZANA_LOCAL_ROUTE_V1
 * Zwei Wege zum selben Server: Internet (z. B. Tailscale) und Heimnetz.
 * Verbindungen nehmen automatisch den Weg, der gerade erreichbar ist.
 * Der Host-Fingerprint wird bei jedem Weg geprüft, ein fremdes Gerät im WLAN
 * wird also nie als „der Server“ akzeptiert.
 */
object SshRoutes {
    enum class Route { INTERNET, LOCAL }

    private const val PREF = "zana_ssh_routes_v1"
    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun hasLocalNetworkPermission(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 37) return true
        return ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun tcpReachable(host: String, port: Int, timeoutMs: Int = 2500): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
    }.isSuccess

    fun routes(s: SshCredentialVault.Stored): List<Pair<Route, String>> = buildList {
        if (s.localHost.isNotBlank() && s.localHost == s.host) {
            // Nur über das Heimnetz eingerichtet.
            add(Route.LOCAL to s.localHost)
        } else {
            add(Route.INTERNET to s.host)
            if (s.localHost.isNotBlank()) add(Route.LOCAL to s.localHost)
        }
    }

    /** Erster erreichbarer Weg; der zuletzt funktionierende wird zuerst probiert. Netzwerk: nur im Hintergrund aufrufen. */
    fun pick(c: Context, s: SshCredentialVault.Stored): Pair<Route, String>? {
        val last = prefs(c).getString("last_good", null)
        val ordered = routes(s).sortedBy { if (it.first.name == last) 0 else 1 }
        for (r in ordered) {
            if (r.first == Route.LOCAL && !hasLocalNetworkPermission(c)) continue
            val ok = tcpReachable(r.second, s.port)
            remember(c, r.first, ok)
            if (ok) {
                prefs(c).edit().putString("last_good", r.first.name).apply()
                return r
            }
        }
        return null
    }

    /** Adresse für connect(): erreichbarer Weg, sonst die Internet-Adresse (liefert dann die normale Fehlermeldung). */
    fun pickHost(c: Context, s: SshCredentialVault.Stored): String = pick(c, s)?.second ?: s.host

    /** Zuletzt erfolgreich genutzter Weg. */
    fun lastGood(c: Context): Route? =
        prefs(c).getString("last_good", null)?.let { runCatching { Route.valueOf(it) }.getOrNull() }

    fun remember(c: Context, route: Route, reachable: Boolean) {
        prefs(c).edit()
            .putBoolean("ok_${route.name}", reachable)
            .putLong("at_${route.name}", System.currentTimeMillis())
            .apply()
    }
}
