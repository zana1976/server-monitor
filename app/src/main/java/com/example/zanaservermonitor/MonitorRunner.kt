package com.example.zanaservermonitor

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * ZANA_MONITOR_RUNNER_V1
 * Ein Prüflauf – derselbe für Hintergrund (Worker) und „Jetzt prüfen“.
 * Nur im Hintergrund aufrufen.
 */
object MonitorRunner {
    private const val TAG = "ZanaMonitor"
    private const val HEALTH = "zana_monitor_health_v1"
    private val lock = Any()

    private fun tr(c: Context, de: String, en: String, ckb: String) = Lang.pick(c, de, en, ckb)

    data class Health(val runs: Int, val lastRun: Long, val lastSuccess: Long, val lastError: String)

    fun health(c: Context): Health {
        val p = c.getSharedPreferences(HEALTH, Context.MODE_PRIVATE)
        return Health(p.getInt("runs", 0), p.getLong("lastRun", 0), p.getLong("lastSuccess", 0), p.getString("lastError", "").orEmpty())
    }

    private fun apiOk(url: String): Boolean = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        try { conn.responseCode == 200 } finally { conn.disconnect() }
    }.getOrDefault(false)

    /** [background] = true nur im Worker: dann auch einmal täglich die Besucherstatistik nachladen. */
    fun runOnce(c: Context, background: Boolean = false): TargetChecker.Result = synchronized(lock) {
        val now = System.currentTimeMillis()
        val hp = c.getSharedPreferences(HEALTH, Context.MODE_PRIVATE)
        hp.edit().putInt("runs", hp.getInt("runs", 0) + 1).putLong("lastRun", now).apply()
        val settings = MonitorSettings.load(c)
        val stored = SshCredentialVault.load(c)
        if (stored == null) {
            val r = TargetChecker.Result(now, false, false, "", 0, "", "", emptyList())
            TargetChecker.saveResult(c, r)
            return r
        }

        // Optionale Zana-API (nur auf Servern, die sie haben).
        val apiUrl = runCatching { ServerReachability.workingStatusUrl(c) }.getOrNull()
        val api = apiUrl != null && apiOk(apiUrl)

        // SSH-Snapshot inkl. Zusatzbefehle für die Auswahl.
        val summary = runCatching { SshParallelMonitor.run(c) }.getOrDefault("FEHLER")
        val sp = c.getSharedPreferences("zana_ssh_parallel_v1", Context.MODE_PRIVATE)
        val sshOk = sp.getLong("last_success_${stored.host}", 0L) >= now
        val snapshot = if (sshOk) runCatching { JSONObject(sp.getString("status_${stored.host}", "{}") ?: "{}") }.getOrNull() else null
        val route = SshRoutes.lastGood(c)
        val reachable = sshOk || api || summary.startsWith("FEHLER") // TCP erreichbar, aber SSH-Fehler
        val via = when {
            sshOk && route == SshRoutes.Route.LOCAL -> tr(c, "Heimnetz", "home network", "تۆڕی ماڵەوە")
            sshOk -> tr(c, "Internet", "internet", "ئینتەرنێت")
            api -> "Zana-API"
            else -> ""
        }

        val prevFailures = TargetChecker.loadResult(c)?.failures ?: 0
        // ZANA_PHONE_NET_V1: Ohne Netz auf dem Handy ist „nicht erreichbar“ kein Serverausfall.
        val phoneOffline = !reachable && !Net.phoneOnline(c)
        val hostKeyChanged = !sshOk && !sp.getString("fp_mismatch_${stored.host}", null).isNullOrBlank()
        val sshRejected = !sshOk && !hostKeyChanged && summary.startsWith("FEHLER")
        val failures = when { reachable -> 0; phoneOffline -> prevFailures; else -> prevFailures + 1 }

        val webTargets = MonitorTargets.load(c, stored.host)?.targets.orEmpty()
            .filter { it.type == MonitorTargets.Type.WEBSITE && it.monitor }.map { it.id }
        val web = if (reachable) TargetChecker.checkWebsites(webTargets) else emptyMap()

        // Geräte/Hosts zusätzlich vom Handy aus (Port: TCP, ohne Port: erreichbar per isReachable).
        val hostTargets = MonitorTargets.load(c, stored.host)?.targets.orEmpty()
            .filter { it.type == MonitorTargets.Type.HOST && it.monitor }
        val hostPhone = hostTargets.associate { h ->
            val one = h.id.count { it == ':' } == 1
            val name = if (one) h.id.substringBeforeLast(':') else h.id
            val port = if (one) h.id.substringAfterLast(':').toIntOrNull() else null
            h.id to runCatching {
                if (port != null) SshRoutes.tcpReachable(name, port, 3000)
                else java.net.InetAddress.getByName(name).isReachable(2500)
            }.getOrDefault(false)
        }

        val statuses = TargetChecker.evaluate(c, stored.host, reachable, via, snapshot, web, settings, hostPhone).map { st ->
            if (st.key != "SERVER") st else when {
                // Sicherheitsrelevant: Server antwortet, aber mit anderem Schlüssel – NICHT als „online“ zeigen.
                hostKeyChanged -> st.copy(detail = tr(c, "Fingerabdruck geändert – Identität nicht bestätigt",
                    "Fingerprint changed – identity not confirmed", "پەنجەمۆر گۆڕاوە – ناسنامە پشتڕاست نەکراوەتەوە"),
                    level = TargetChecker.Level.PROBLEM, notify = true, reason = "HOSTKEY")
                sshRejected -> st.copy(detail = tr(c, "Antwortet, aber SSH-Anmeldung fehlgeschlagen",
                    "Answers, but SSH login failed", "وەڵام دەداتەوە، بەڵام چوونەژوورەوەی SSH سەرکەوتوو نەبوو"),
                    level = TargetChecker.Level.WARN, reason = "AUTH")
                phoneOffline -> st.copy(detail = tr(c, "Handy ohne Internet – nicht geprüft",
                    "Phone has no internet – not checked", "مۆبایل ئینتەرنێتی نییە – نەپشکنرا"),
                    level = TargetChecker.Level.UNKNOWN, reason = "PHONE_OFFLINE")
                st.level == TargetChecker.Level.PROBLEM -> st.copy(reason = "OFFLINE")
                else -> st
            }
        }
        val error = when {
            sshOk -> ""
            phoneOffline -> tr(c, "Handy ohne Internet – Prüfung übersprungen", "Phone has no internet – check skipped", "مۆبایل ئینتەرنێتی نییە – پشکنین تێپەڕێنرا")
            !sp.getString("fp_mismatch_${stored.host}", null).isNullOrBlank() -> tr(c,
                "Server-Fingerabdruck hat sich geändert – Server neu installiert? Kachel „Wiederherstellung“ öffnen.",
                "Server fingerprint changed – server reinstalled? Open the \"Recovery\" tile.", "پەنجەمۆری سێرڤەر گۆڕاوە – سێرڤەر دووبارە دامەزرێنراوەتەوە؟ کاشی «گەڕاندنەوە» بکەرەوە.")
            summary.startsWith("FEHLER") -> tr(c, "SSH-Anmeldung fehlgeschlagen: ", "SSH login failed: ", "چوونەژوورەوەی SSH سەرکەوتوو نەبوو: ") + Lang.errorName(c, summary.removePrefix("FEHLER: ").trim())
            reachable -> tr(c, "Nur Zana-API erreichbar, keine SSH-Daten", "Only Zana API reachable, no SSH data", "تەنها Zana API بەردەستە، هیچ زانیارییەکی SSH نییە")
            else -> tr(c, "Server über keinen Weg erreichbar", "Server not reachable on any route", "سێرڤەر لە هیچ ڕێگەیەکەوە بەردەست نییە")
        }
        val result = TargetChecker.Result(now, true, reachable, via, failures, apiUrl.orEmpty(), error, statuses)
        TargetChecker.saveResult(c, result)
        val e = hp.edit()
        if (reachable) e.putLong("lastSuccess", now).putString("lastError", error) else e.putString("lastError", error)
        e.apply()

        runCatching { MonitorAlerts.process(c, statuses, settings, ServerReachability.displayName(c)) }
        if (background && sshOk && VisitorStats.isDue(c)) runCatching { VisitorStats.collect(c) }
        // ZANA_SERVER_SNAPSHOT_V1: wöchentlicher Steckbrief, damit nach einem Absturz ein aktueller da ist.
        if (background && sshOk) ServerSnapshot.autoIfDue(c)
        Log.i(TAG, "Prüflauf: online=$reachable via=$via statuses=${statuses.size} failures=$failures")
        result
    }
}
