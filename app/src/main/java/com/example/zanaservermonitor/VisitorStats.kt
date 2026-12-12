package com.example.zanaservermonitor

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * ZANA_VISITOR_STATS_V2
 * Besucher je Webseite und Tag. Der Server liefert nur Tageszahlen
 * (eindeutige Besucher = IP + Browser anonymisiert, ohne Bots; Seitenaufrufe).
 * Das Handy speichert den Verlauf dauerhaft, damit Vergleiche über
 * Monate und Jahre möglich sind, auch wenn der Server alte Logs löscht.
 */
object VisitorStats {
    private const val TAG = "ZanaVisitors"
    private const val FILE = "visitor_stats_v2.json"

    data class Day(val visitors: Int, val views: Int)

    data class Series(
        val host: String,
        val days: Map<String, Day>,
        val firstDay: String?,
        val uncertain: Boolean,
        /** Diagnose: Logzeilen mit dieser Webadresse beim letzten Laden (null = noch nie geladen). */
        val lines: Int? = null,
        /** Diagnose: Caddy protokolliert diese Seite (true/false), null = keine Caddy-Konfiguration gefunden. */
        val caddyLog: Boolean? = null,
        /** ZANA_REAL_IP_V1: Herkunft der Besucher-IP beim letzten Laden (direct, cfResolved, cfUnresolved, proxyResolved, proxyUnresolved). */
        val ipq: Map<String, Int> = emptyMap()
    )

    data class Meta(
        val lastCollected: Long, val sources: List<String>, val limited: Boolean, val error: String,
        /** Diagnose: in den Logs gefundene Webadressen mit Anzahl Zeilen. */
        val seenHosts: List<Pair<String, Int>> = emptyList(),
        /** Diagnose: Logzeilen ohne Webadresse, die keiner Seite zugeordnet werden konnten. */
        val noHostLines: Int = 0
    )

    private val dayFormat get() = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getDefault() }

    fun key(cal: Calendar): String = dayFormat.format(cal.time)

    fun norm(host: String): String {
        val h = host.trim().lowercase().trimEnd('.').substringBefore(':')
        return if (h.startsWith("www.")) h.removePrefix("www.") else h
    }

    /**
     * Webadressen für die Statistik (ohne www, ohne Port), Hauptseite zuerst:
     * alle Webseiten aus der Auswahl und als „Host“ eingetragene Domains.
     */
    fun hosts(c: Context): List<String> {
        val stored = SshCredentialVault.load(c) ?: return emptyList()
        val targets = MonitorTargets.load(c, stored.host)?.targets.orEmpty()
        val sites = targets.filter { it.type == MonitorTargets.Type.WEBSITE }
            .sortedWith(compareByDescending<MonitorTargets.Target> { it.main }.thenByDescending { it.monitor })
            .mapNotNull { runCatching { URI(it.id).host }.getOrNull() }
        val domains = targets.filter { it.type == MonitorTargets.Type.HOST }
            .map { it.id.substringBefore(':') }
            .filter { h -> h.contains('.') && h.any { it.isLetter() } }
        return (sites + domains).map(::norm)
            .filter { it.matches(Regex("[a-z0-9.-]{1,253}")) && it.contains('.') }
            .distinct()
    }

    // ---------- Speicher ----------

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun root(c: Context): JSONObject =
        runCatching { JSONObject(file(c).readText()) }.getOrDefault(JSONObject())

    private fun write(c: Context, o: JSONObject) {
        val tmp = File(c.filesDir, "$FILE.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file(c))
    }

    fun load(c: Context, host: String): Series {
        val h = root(c).optJSONObject("hosts")?.optJSONObject(host)
        val days = mutableMapOf<String, Day>()
        h?.optJSONObject("days")?.let { d ->
            d.keys().forEach { k ->
                val a = d.optJSONArray(k) ?: return@forEach
                days[k] = Day(a.optInt(0), a.optInt(1))
            }
        }
        return Series(
            host, days, h?.optString("first")?.takeIf { it.isNotBlank() }, h?.optBoolean("uncertain") ?: false,
            h?.takeIf { it.has("lines") }?.optInt("lines"),
            h?.takeIf { it.has("caddyLog") && !it.isNull("caddyLog") }?.optBoolean("caddyLog"),
            h?.optJSONObject("ipq")?.let { q -> q.keys().asSequence().associateWith { q.optInt(it) } } ?: emptyMap()
        )
    }

    fun meta(c: Context): Meta {
        val r = root(c)
        val src = r.optJSONArray("sources")
        val seen = r.optJSONArray("seenHosts")
        return Meta(
            r.optLong("lastCollected"),
            (0 until (src?.length() ?: 0)).map { src!!.optString(it) },
            r.optBoolean("limited"),
            r.optString("error"),
            (0 until (seen?.length() ?: 0)).mapNotNull { i ->
                seen!!.optJSONArray(i)?.let { it.optString(0) to it.optInt(1) }
            },
            r.optInt("noHostLines")
        )
    }

    private fun saveError(c: Context, error: String) {
        val r = root(c)
        r.put("error", error)
        write(c, r)
    }

    // ---------- Abruf vom Server (nur im Hintergrund) ----------

    fun isDue(c: Context): Boolean =
        hosts(c).isNotEmpty() && System.currentTimeMillis() - meta(c).lastCollected > 20 * 60 * 60 * 1000L

    /** Liefert null bei Erfolg, sonst eine verständliche Fehlermeldung. */
    fun collect(c: Context, progress: ((String) -> Unit)? = null): String? {
        fun t(de: String, en: String, ckb: String) = Lang.pick(c, de, en, ckb)
        val stored = SshCredentialVault.load(c) ?: return t("Kein Server eingerichtet", "No server set up", "هیچ سێرڤەرێک دانەمەزراوە")
        val hosts = hosts(c)
        if (hosts.isEmpty()) return t("Keine Webseite ausgewählt", "No website selected", "هیچ ماڵپەڕێک هەڵنەبژێردراوە")

        val previous = meta(c).lastCollected
        // Ab gestern 00:00 neu zählen (heute ist noch nicht vollständig), beim ersten Mal alles.
        val since = if (previous <= 0) 0L else Calendar.getInstance().apply {
            timeInMillis = previous
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis / 1000
        val zone = TimeZone.getDefault().id.takeIf { it.matches(Regex("[A-Za-z0-9_+./-]{1,80}")) } ?: "UTC"
        val script = Base64.encodeToString(c.assets.open("visitor_collector.py").readBytes(), Base64.NO_WRAP)
        val command = "command -v python3 >/dev/null 2>&1 || { echo ZANA_NO_PYTHON; exit 0; }; " +
            "if [ \"${'$'}(id -u)\" != 0 ] && sudo -n true 2>/dev/null; then PY='sudo -n python3'; else PY=python3; fi; " +
            "f=${'$'}(mktemp) && echo '$script' | base64 -d > \"${'$'}f\" && LC_ALL=C timeout 300 ${'$'}PY \"${'$'}f\" " +
            "'${hosts.filter { it.matches(Regex("[a-z0-9.-]{1,253}")) }.joinToString(",")}' '$zone' $since 240; rm -f \"${'$'}f\""

        progress?.invoke(t("Verbinde mit dem Server …", "Connecting to server …", "پەیوەندی بە سێرڤەرەوە دەکرێت …"))
        val ssh = SshKeys.client(stored.hostFingerprint, timeoutMs = 120000)
        val output = try {
            ssh.connect(SshRoutes.pickHost(c, stored), stored.port)
            SshCredentialVault.authenticate(ssh, stored)
            progress?.invoke(t("Server-Logs werden ausgewertet …\nBeim ersten Mal kann das einige Minuten dauern.",
                "Analysing server logs …\nThe first time this can take a few minutes.", "تۆمارەکانی سێرڤەر شی دەکرێنەوە …\nجاری یەکەم لەوانەیە چەند خولەکێک بخایەنێت."))
            val session = ssh.startSession()
            try {
                val cmd = session.exec(command)
                val text = cmd.inputStream.bufferedReader().readText()
                cmd.join(320, TimeUnit.SECONDS)
                text
            } finally {
                runCatching { session.close() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "collect failed: ${e.javaClass.simpleName}")
            val msg = t("Server nicht erreichbar oder Abbruch: ", "Server not reachable or aborted: ", "سێرڤەر بەردەست نییە یان ڕاگیرا: ") + Lang.error(c, e)
            saveError(c, msg)
            return msg
        } finally {
            runCatching { ssh.disconnect() }
        }

        if (output.contains("ZANA_NO_PYTHON")) {
            val msg = t("Auf dem Server fehlt Python 3 (Paket „python3“). Ohne Python kann die Statistik nicht ausgewertet werden.",
                "Python 3 is missing on the server (package \"python3\"). Statistics cannot be analysed without it.", "Python 3 لەسەر سێرڤەرەکە نییە (پاکێجی «python3»). بەبێ ئەوە ئامار شی ناکرێتەوە.")
            saveError(c, msg)
            return msg
        }
        val line = output.lineSequence().firstOrNull { it.startsWith("ZANA_VISITS:") }
        if (line == null) {
            val msg = t("Keine Antwort vom Auswerte-Skript.", "No answer from the analysis script.", "هیچ وەڵامێک لە سکریپتی شیکردنەوەوە نەهات.")
            saveError(c, msg)
            return msg
        }
        val result = JSONObject(line.removePrefix("ZANA_VISITS:"))
        merge(c, result, since)
        return null
    }

    private fun merge(c: Context, result: JSONObject, since: Long) {
        val r = root(c)
        val allHosts = r.optJSONObject("hosts") ?: JSONObject()
        val today = key(Calendar.getInstance())
        val resHosts = result.optJSONObject("hosts") ?: JSONObject()
        resHosts.keys().forEach { host ->
            val res = resHosts.optJSONObject(host) ?: return@forEach
            val target = allHosts.optJSONObject(host) ?: JSONObject()
            val days = target.optJSONObject("days") ?: JSONObject()
            val got = res.optJSONObject("days") ?: JSONObject()
            got.keys().forEach { d -> days.put(d, got.getJSONArray(d)) }

            // Tage ohne Besuch innerhalb des abgedeckten Zeitraums mit 0 füllen.
            val earliest = res.optDouble("earliest", Double.NaN)
            if (!earliest.isNaN()) {
                val startMs = maxOf((earliest * 1000).toLong(), since * 1000)
                val cal = Calendar.getInstance().apply { timeInMillis = startMs }
                var guard = 0
                while (key(cal) <= today && guard++ < 4000) {
                    val k = key(cal)
                    if (!days.has(k)) days.put(k, org.json.JSONArray().put(0).put(0))
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                val firstNew = key(Calendar.getInstance().apply { timeInMillis = (earliest * 1000).toLong() })
                val oldFirst = target.optString("first")
                target.put("first", if (oldFirst.isBlank() || firstNew < oldFirst) firstNew else oldFirst)
            }
            target.put("days", days)
            target.put("uncertain", res.optBoolean("uncertain"))
            target.put("lines", res.optInt("lines"))
            target.put("ipq", res.optJSONObject("ipq") ?: JSONObject())
            if (res.isNull("caddyLog") || !res.has("caddyLog")) target.remove("caddyLog")
            else target.put("caddyLog", res.optBoolean("caddyLog"))
            allHosts.put(host, target)
        }
        r.put("hosts", allHosts)
        r.put("lastCollected", System.currentTimeMillis())
        r.put("sources", result.optJSONArray("sources") ?: org.json.JSONArray())
        r.put("limited", result.optBoolean("limited"))
        r.put("seenHosts", result.optJSONArray("seenHosts") ?: org.json.JSONArray())
        r.put("noHostLines", result.optInt("noHostLines"))
        r.put("error", "")
        write(c, r)
    }
}
