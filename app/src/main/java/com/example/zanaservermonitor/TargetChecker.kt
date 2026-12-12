package com.example.zanaservermonitor

import android.content.Context
import com.example.zanaservermonitor.MonitorTargets.Type
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/**
 * ZANA_TARGET_CHECK_V1
 * Prüft genau das, was der Nutzer im Scan ausgewählt hat, plus die
 * immer überwachten Grundwerte (Server, Gesundheit, Sicherheit).
 * Universell: keine festen Namen, Pfade oder Programme.
 */
object TargetChecker {

    enum class Level { OK, WARN, PROBLEM, UNKNOWN }
    enum class Category { SERVER, HEALTH, SECURITY, WEBSITE, CERT, HOST, CONTAINER, SERVICE, DISK, FOLDER }

    data class Status(
        val key: String,
        val category: Category,
        val title: String,
        val detail: String,
        val level: Level,
        /** Darf diese Zeile eine Push-Nachricht auslösen? */
        val notify: Boolean,
        /** Prozentwert für Balken (Speicher, CPU, RAM), sonst -1. */
        val percent: Int = -1,
        /** Webseite: Hauptseite */
        val main: Boolean = false,
        /** ZANA_EXPLAIN_V1: Grund-Code für die Erklärung (z. B. PHONE_OFFLINE, HOSTKEY, AUTH, NOT_MOUNTED). */
        val reason: String = ""
    )

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun watched(c: Context, host: String, type: Type) =
        MonitorTargets.load(c, host)?.targets.orEmpty().filter { it.type == type && it.monitor }

    /** Zusätzliche, rein lesende SSH-Befehle für den Hintergrund-Snapshot. */
    fun sshCommands(c: Context, host: String): Map<String, String> {
        val cmds = linkedMapOf<String, String>()
        val services = watched(c, host, Type.SERVICE)
        if (services.isNotEmpty()) {
            cmds["svc_state"] = "for u in ${services.joinToString(" ") { quote(it.id) }}; do " +
                "s=${'$'}(systemctl is-active \"${'$'}u\" 2>/dev/null); echo \"${'$'}u ${'$'}{s:-unknown}\"; done"
        }
        val folders = watched(c, host, Type.FOLDER)
        if (folders.isNotEmpty()) {
            cmds["folders"] = "for p in ${folders.joinToString(" ") { quote(it.id) }}; do " +
                "if [ -d \"${'$'}p\" ]; then echo \"OK|${'$'}p\"; else echo \"MISSING|${'$'}p\"; fi; done"
        }
        cmds["security"] = "for u in ssh sshd fail2ban; do s=${'$'}(systemctl is-active \"${'$'}u\" 2>/dev/null); " +
            "echo \"${'$'}u ${'$'}{s:-unknown}\"; done; " +
            "command -v fail2ban-client >/dev/null 2>&1 && echo F2B_INSTALLED; " +
            "(fail2ban-client status sshd 2>/dev/null || sudo -n fail2ban-client status sshd 2>/dev/null) | head -n 20; true"
        cmds["uptime_s"] = "cut -d. -f1 /proc/uptime 2>/dev/null"
        // ZANA_BACKUP_V1: Status der nächtlichen Sicherung (zana-backup.sh), nur wenn vorhanden.
        cmds["backup"] = "f=/var/lib/zana-backup/status.json; cat \"${'$'}f\" 2>/dev/null || sudo -n cat \"${'$'}f\" 2>/dev/null; echo; date +%s"
        // ZANA_MANUAL_TARGETS_V1: Geräte/Hosts vom Server aus prüfen (Ping bzw. Port).
        val hosts = watched(c, host, Type.HOST)
        if (hosts.isNotEmpty()) {
            cmds["hosts"] = hosts.joinToString("; ") { h ->
                val name = h.id.substringBeforeLast(':', h.id).takeIf { h.id.count { it == ':' } == 1 } ?: h.id
                val port = if (h.id.count { it == ':' } == 1) h.id.substringAfterLast(':') else ""
                if (port.isEmpty())
                    "if ping -c 1 -W 2 ${quote(name)} >/dev/null 2>&1; then echo ${quote("UP " + h.id)}; else echo ${quote("DOWN " + h.id)}; fi"
                else
                    "if command -v nc >/dev/null 2>&1 && nc -z -w 3 ${quote(name)} ${quote(port)} >/dev/null 2>&1; then echo ${quote("UP " + h.id)}; " +
                        "elif timeout 3 bash -c ${quote("</dev/tcp/$name/$port")} >/dev/null 2>&1; then echo ${quote("UP " + h.id)}; " +
                        "else echo ${quote("DOWN " + h.id)}; fi"
            } + "; true"
        }
        val sites = watched(c, host, Type.WEBSITE)
        if (sites.isNotEmpty()) {
            cmds["web_server"] = "command -v curl >/dev/null 2>&1 || exit 0; for u in ${sites.joinToString(" ") { quote(it.id) }}; do " +
                "( c=${'$'}(curl -k -sS -o /dev/null -m 6 -w '%{http_code}' \"${'$'}u\" 2>/dev/null); echo \"${'$'}{c:-000} ${'$'}u\" ) & done; wait"
        }
        return cmds
    }

    // ---------- Webseiten vom Handy aus ----------

    data class WebResult(val ok: Boolean, val code: Int, val certDaysLeft: Int?, val error: String)

    fun checkWebsite(url: String): WebResult = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.instanceFollowRedirects = true
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "ZanaServerMonitor")
        try {
            val code = conn.responseCode
            var days: Int? = null
            if (conn is HttpsURLConnection) {
                val cert = runCatching { conn.serverCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                if (cert != null) days = ((cert.notAfter.time - System.currentTimeMillis()) / 86_400_000L).toInt()
            }
            WebResult(code in 100..499, code, days, "")
        } finally {
            conn.disconnect()
        }
    } catch (e: SSLException) {
        WebResult(false, 0, null, "TLS")
    } catch (e: Exception) {
        WebResult(false, 0, null, e.javaClass.simpleName)
    }

    fun checkWebsites(urls: List<String>): Map<String, WebResult> {
        if (urls.isEmpty()) return emptyMap()
        val pool = Executors.newFixedThreadPool(minOf(6, urls.size))
        return try {
            val futures = urls.associateWith { u -> pool.submit(Callable { checkWebsite(u) }) }
            futures.mapValues { (_, f) ->
                runCatching { f.get(15, TimeUnit.SECONDS) }.getOrDefault(WebResult(false, 0, null, "Timeout"))
            }
        } finally {
            pool.shutdownNow()
        }
    }

    // ---------- Auswertung ----------

    private fun tr(c: Context, de: String, en: String, ckb: String) = Lang.pick(c, de, en, ckb)

    private fun cpuPercent(r: JSONObject): Int? {
        fun counters(line: String): Pair<Long, Long>? {
            val v = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (v.size < 4) return null
            return v.sum() to (v[3] + v.getOrElse(4) { 0L })
        }
        val s = r.optString("cpu_samples").lineSequence().filter { it.startsWith("cpu ") }.mapNotNull(::counters).toList()
        if (s.size < 2) return null
        val total = s[1].first - s[0].first
        val idle = s[1].second - s[0].second
        return if (total > 0) (((total - idle).toDouble() / total) * 100).toInt().coerceIn(0, 100) else null
    }

    private fun tempC(r: JSONObject): Double? =
        r.optString("cpu_temperature").lineSequence().firstOrNull()?.trim()?.toDoubleOrNull()
            ?.let { if (it > 1000) it / 1000.0 else it }?.takeIf { it in -10.0..120.0 }

    private fun memPercent(r: JSONObject): Int? {
        return MemInfo.percent(r.optString("memory"))?.toInt()
    }

    private fun duration(c: Context, seconds: Long): String {
        val d = seconds / 86400
        val h = (seconds % 86400) / 3600
        val m = (seconds % 3600) / 60
        return when {
            d > 0 -> tr(c, "$d Tg. $h Std.", "${d}d ${h}h", "${d} ڕۆژ ${h} کاتژمێر")
            h > 0 -> tr(c, "$h Std. $m Min.", "${h}h ${m}m", "${h} کاتژمێر ${m} خولەک")
            else -> tr(c, "$m Min.", "${m}m", "${m} خولەک")
        }
    }

    /** ZANA_BACKUP_V1: Auswertung von /var/lib/zana-backup/status.json. Rot ab 2 Tagen ohne Erfolg. */
    private fun backupStatus(c: Context, raw: String, notify: Boolean): Status? {
        val text = raw.trim()
        val jsonEnd = text.lastIndexOf('}')
        if (!text.startsWith("{") || jsonEnd < 0) return null
        val j = runCatching { JSONObject(text.substring(0, jsonEnd + 1)) }.getOrNull() ?: return null
        val now = text.substring(jsonEnd + 1).trim().toLongOrNull() ?: (System.currentTimeMillis() / 1000)
        val lastOk = j.optLong("last_ok", 0L)
        val result = j.optString("result")
        val age = if (lastOk > 0) now - lastOk else Long.MAX_VALUE
        val problem = j.optJSONArray("jobs")?.let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { it.optString("result") != "ok" }
        }
        val (level, reason) = when {
            age > 2 * 86400 -> Level.PROBLEM to "BACKUP_OLD"
            result == "error" -> Level.PROBLEM to "BACKUP_ERROR"
            result == "warn" -> Level.WARN to "BACKUP_WARN"
            else -> Level.OK to ""
        }
        val ageText = if (lastOk > 0) tr(c, "letzte erfolgreiche vor ", "last successful ", "دوایین سەرکەوتوو پێش ") + duration(c, age) +
            tr(c, "", " ago", "") else tr(c, "noch keine erfolgreiche", "none successful yet", "هێشتا هیچ سەرکەوتوو نییە")
        val detail = buildString {
            append(ageText)
            if (problem != null && level != Level.OK) append(" · ").append(problem.optString("name"))
        }
        return Status("BACKUP", Category.DISK, tr(c, "Sicherung", "Backup", "پاشەکەوتی یەدەگ"), detail, level, notify, reason = reason)
    }

    fun evaluate(
        c: Context,
        host: String,
        online: Boolean,
        via: String,
        snapshot: JSONObject?,
        web: Map<String, WebResult>,
        s: MonitorSettings,
        hostPhone: Map<String, Boolean> = emptyMap()
    ): List<Status> {
        val out = mutableListOf<Status>()
        out += Status(
            "SERVER", Category.SERVER, tr(c, "Server", "Server", "سێرڤەر"),
            if (online) tr(c, "Erreichbar über $via", "Reachable via $via", "بەردەستە لە ڕێگەی $via") else tr(c, "Nicht erreichbar", "Not reachable", "بەردەست نییە"),
            if (online) Level.OK else Level.PROBLEM, s.notifyServer
        )
        val targets = MonitorTargets.load(c, host)?.targets.orEmpty().filter { it.monitor }
        if (!online || snapshot == null) {
            // Ohne Verbindung sind alle anderen Werte unbekannt – keine Folge-Alarme.
            targets.forEach { t ->
                out += Status("${t.type.name}:${t.id}", categoryOf(t.type), t.name,
                    tr(c, "Unbekannt – Server nicht erreichbar", "Unknown – server not reachable", "نەزانراو – سێرڤەر بەردەست نییە"), Level.UNKNOWN, false,
                    main = t.main)
            }
            return out
        }
        val r = snapshot

        // Gesundheit
        cpuPercent(r)?.let {
            out += Status("CPU", Category.HEALTH, tr(c, "CPU-Auslastung", "CPU usage", "بەکارهێنانی CPU"), "$it %",
                if (it >= 95) Level.WARN else Level.OK, false, it)
        }
        memPercent(r)?.let {
            out += Status("RAM", Category.HEALTH, tr(c, "Arbeitsspeicher", "Memory", "بیرگە"), "$it %",
                if (it >= 95) Level.WARN else Level.OK, false, it)
        }
        tempC(r)?.let {
            out += Status("TEMP", Category.HEALTH, tr(c, "CPU-Temperatur", "CPU temperature", "پلەی گەرمیی CPU"),
                String.format(Lang.locale(c), "%.1f °C", it),
                if (it >= s.tempWarn) Level.WARN else Level.OK, s.notifySystem)
        }
        r.optString("uptime_s").trim().toLongOrNull()?.let {
            out += Status("UPTIME", Category.HEALTH, tr(c, "Laufzeit", "Uptime", "ماوەی کارکردن"), duration(c, it), Level.OK, false)
        }
        val failed = r.optString("systemd").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .map { it.removePrefix("●").trim().substringBefore(' ') }.toList()
        out += Status("SYSTEMD", Category.HEALTH, tr(c, "Fehlgeschlagene Dienste", "Failed services", "خزمەتگوزارییە شکستخواردووەکان"),
            if (failed.isEmpty()) tr(c, "keine", "none", "هیچ") else failed.joinToString(", "),
            if (failed.isEmpty()) Level.OK else Level.PROBLEM, s.notifySystem)

        // Sicherheit
        val sec = r.optString("security")
        fun unitState(u: String) = sec.lineSequence().firstOrNull { it.startsWith("$u ") }?.substringAfter(' ')?.trim()
        val sshActive = unitState("ssh") == "active" || unitState("sshd") == "active"
        out += Status("SSH", Category.SECURITY, "SSH",
            if (sshActive) tr(c, "aktiv", "active", "چالاکە") else tr(c, "Status unklar (Verbindung klappt)", "state unclear (connection works)", "دۆخ ڕوون نییە (پەیوەندی کار دەکات)"),
            Level.OK, false)
        if (sec.contains("F2B_INSTALLED")) {
            val f2b = unitState("fail2ban") == "active"
            out += Status("FAIL2BAN", Category.SECURITY, "Fail2ban",
                if (f2b) tr(c, "aktiv", "active", "چالاکە") else tr(c, "nicht aktiv", "not active", "چالاک نییە"),
                if (f2b) Level.OK else Level.PROBLEM, s.notifySecurity)
            fun num(label: String) = Regex("$label:\\s*(\\d+)", RegexOption.IGNORE_CASE).find(sec)?.groupValues?.get(1)?.toIntOrNull()
            val banned = num("Currently banned")
            val bannedTotal = num("Total banned")
            val failedNow = num("Currently failed")
            if (banned != null) {
                out += Status("BANS", Category.SECURITY, tr(c, "Gesperrte IPs", "Banned IPs", "IP ە قەدەغەکراوەکان"),
                    tr(c, "aktuell $banned · gesamt ${bannedTotal ?: "?"} · Fehlversuche ${failedNow ?: "?"}",
                        "now $banned · total ${bannedTotal ?: "?"} · failed ${failedNow ?: "?"}", "ئێستا $banned · کۆ ${bannedTotal ?: "?"} · شکستخواردوو ${failedNow ?: "?"}"),
                    if (banned > 0) Level.WARN else Level.OK, s.notifyBans)
            }
        }

        // Container
        val docker = r.optString("docker").lineSequence().map { it.trim() }.filter { it.contains('|') }
            .associate { it.substringBefore('|') to it.substringAfter('|') }
        targets.filter { it.type == Type.CONTAINER }.forEach { t ->
            val st = docker[t.id]
            val (level, detail) = when {
                st == null && docker.isEmpty() -> Level.UNKNOWN to tr(c, "Docker nicht abfragbar", "Docker not queryable", "ناتوانرێت پرسیار لە Docker بکرێت")
                st == null -> Level.PROBLEM to tr(c, "Container nicht gefunden", "Container not found", "کۆنتەینەر نەدۆزرایەوە")
                st.contains("unhealthy", true) -> Level.PROBLEM to st
                st.startsWith("Up") -> Level.OK to st
                else -> Level.PROBLEM to st
            }
            out += Status("CONTAINER:${t.id}", Category.CONTAINER, t.name, detail, level, t.notify,
                reason = when { st == null && docker.isNotEmpty() -> "MISSING"; st?.contains("unhealthy", true) == true -> "UNHEALTHY"; else -> "" })
        }

        // Systemdienste
        val svc = r.optString("svc_state").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .associate { it.substringBefore(' ') to it.substringAfter(' ') }
        targets.filter { it.type == Type.SERVICE }.forEach { t ->
            val st = svc[t.id]
            out += Status("SERVICE:${t.id}", Category.SERVICE, t.name, st ?: tr(c, "unbekannt", "unknown", "نەزانراو"),
                when (st) { "active" -> Level.OK; null -> Level.UNKNOWN; else -> Level.PROBLEM }, t.notify)
        }

        // Festplatten
        val mounts = r.optString("disks").lineSequence().drop(1).mapNotNull { line ->
            val p = line.trim().split(Regex("\\s+"))
            if (p.size < 6) null else p.drop(5).joinToString(" ") to p[4].trimEnd('%').toIntOrNull()
        }.toMap()
        targets.filter { it.type == Type.DISK }.forEach { t ->
            val pct = mounts[t.id]
            val level = when {
                !mounts.containsKey(t.id) -> Level.PROBLEM
                pct == null -> Level.UNKNOWN
                pct >= s.diskCritical -> Level.PROBLEM
                pct >= s.diskWarn -> Level.WARN
                else -> Level.OK
            }
            out += Status("DISK:${t.id}", Category.DISK, t.name,
                if (!mounts.containsKey(t.id)) tr(c, "nicht eingehängt", "not mounted", "نەبەستراوە") else tr(c, "$pct % belegt", "$pct % used", "$pct % بەکارهاتووە"),
                level, t.notify, pct ?: -1, reason = if (!mounts.containsKey(t.id)) "NOT_MOUNTED" else "")
        }

        // Ordner
        val folderState = r.optString("folders").lineSequence().map { it.trim() }.filter { it.contains('|') }
            .associate { it.substringAfter('|') to it.substringBefore('|') }
        targets.filter { it.type == Type.FOLDER }.forEach { t ->
            val st = folderState[t.id]
            out += Status("FOLDER:${t.id}", Category.FOLDER, t.name, t.id,
                when (st) { "OK" -> Level.OK; null -> Level.UNKNOWN; else -> Level.PROBLEM }, t.notify)
        }

        // Sicherung (nur wenn zana-backup auf dem Server eingerichtet ist)
        backupStatus(c, r.optString("backup"), s.notifySystem)?.let { out += it }

        // Webseiten
        val serverCodes = r.optString("web_server").lineSequence().map { it.trim() }.filter { it.contains(' ') }
            .associate { it.substringAfter(' ') to (it.substringBefore(' ').toIntOrNull() ?: 0) }
        targets.filter { it.type == Type.WEBSITE }.forEach { t ->
            val phone = web[t.id]
            val serverCode = serverCodes[t.id] ?: 0
            val (level, detail) = when {
                phone?.ok == true -> Level.OK to "HTTP ${phone.code}"
                serverCode in 100..499 -> Level.OK to tr(c, "nur vom Server aus erreichbar (HTTP $serverCode)", "reachable from server only (HTTP $serverCode)", "تەنها لە سێرڤەرەوە بەردەستە (HTTP $serverCode)")
                phone?.error == "TLS" -> Level.PROBLEM to tr(c, "Zertifikat ungültig", "Certificate invalid", "بڕوانامە نادروستە")
                else -> Level.PROBLEM to tr(c, "nicht erreichbar", "not reachable", "بەردەست نییە")
            }
            out += Status("WEBSITE:${t.id}", Category.WEBSITE, t.name, detail, level, t.notify, main = t.main,
                reason = when { level == Level.OK -> ""; phone?.error == "TLS" -> "TLS"; (phone?.code ?: 0) >= 500 -> "HTTP5"; else -> "" })
            phone?.certDaysLeft?.let { days ->
                val lvl = when { days < 0 -> Level.PROBLEM; days < s.certDays -> Level.WARN; else -> Level.OK }
                out += Status("CERT:${t.id}", Category.CERT, t.name,
                    if (days < 0) tr(c, "Zertifikat abgelaufen", "Certificate expired", "بڕوانامە بەسەرچووە")
                    else tr(c, "Zertifikat gültig noch $days Tage", "Certificate valid for $days days", "بڕوانامە بۆ $days ڕۆژ دروستە"),
                    lvl, s.notifyCertificates && t.notify)
            }
        }
        // Geräte / Hosts (selbst hinzugefügt)
        val hostServer = r.optString("hosts").lineSequence().map { it.trim() }.filter { it.contains(' ') }
            .associate { it.substringAfter(' ') to (it.substringBefore(' ') == "UP") }
        targets.filter { it.type == Type.HOST }.forEach { t ->
            val phone = hostPhone[t.id] == true
            val server = hostServer[t.id]
            val (level, detail) = when {
                phone -> Level.OK to tr(c, "online", "online", "سەرهێڵ")
                server == true -> Level.OK to tr(c, "online (vom Server aus geprüft)", "online (checked from server)", "سەرهێڵ (لە سێرڤەرەوە پشکنرا)")
                server == null && hostPhone[t.id] == null -> Level.UNKNOWN to tr(c, "noch nicht geprüft", "not checked yet", "هێشتا نەپشکنراوە")
                else -> Level.PROBLEM to tr(c, "offline", "offline", "دەرهێڵ")
            }
            out += Status("HOST:${t.id}", Category.HOST, t.name, detail, level, t.notify)
        }
        return out
    }

    private fun categoryOf(t: Type) = when (t) {
        Type.WEBSITE -> Category.WEBSITE
        Type.CONTAINER -> Category.CONTAINER
        Type.DISK -> Category.DISK
        Type.FOLDER -> Category.FOLDER
        Type.SERVICE -> Category.SERVICE
        Type.HOST -> Category.HOST
    }

    // ---------- Speicher des letzten Ergebnisses ----------

    private const val STORE = "zana_monitor_status_v1"

    data class Result(
        val checkedAt: Long,
        val configured: Boolean,
        val online: Boolean,
        val via: String,
        val failures: Int,
        val apiUrl: String,
        val error: String,
        val statuses: List<Status>
    )

    fun saveResult(c: Context, r: Result) {
        val arr = JSONArray()
        r.statuses.forEach {
            arr.put(JSONObject().put("key", it.key).put("cat", it.category.name).put("title", it.title)
                .put("detail", it.detail).put("level", it.level.name).put("notify", it.notify)
                .put("pct", it.percent).put("main", it.main).put("reason", it.reason))
        }
        c.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString("last", JSONObject()
            .put("at", r.checkedAt).put("configured", r.configured).put("online", r.online).put("via", r.via)
            .put("failures", r.failures).put("api", r.apiUrl).put("error", r.error).put("statuses", arr)
            .toString()).apply()
    }

    /** Nach Sprachwechsel: gespeicherte Texte sofort neu erzeugen lassen. */
    fun markStale(c: Context) {
        val p = c.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val o = runCatching { JSONObject(p.getString("last", null) ?: return) }.getOrNull() ?: return
        p.edit().putString("last", o.put("at", 0L).toString()).apply()
    }

    fun loadResult(c: Context): Result? = runCatching {
        val o = JSONObject(c.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString("last", null) ?: return null)
        val arr = o.optJSONArray("statuses") ?: JSONArray()
        Result(
            o.optLong("at"), o.optBoolean("configured"), o.optBoolean("online"), o.optString("via"),
            o.optInt("failures"), o.optString("api"), o.optString("error"),
            (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                Status(
                    s.optString("key"),
                    runCatching { Category.valueOf(s.optString("cat")) }.getOrNull() ?: return@mapNotNull null,
                    s.optString("title"), s.optString("detail"),
                    runCatching { Level.valueOf(s.optString("level")) }.getOrDefault(Level.UNKNOWN),
                    s.optBoolean("notify"), s.optInt("pct", -1), s.optBoolean("main"), s.optString("reason")
                )
            }
        )
    }.getOrNull()
}
