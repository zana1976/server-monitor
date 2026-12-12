package com.example.zanaservermonitor

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale

/** Read-only SSH health presentation; API monitoring and security untouched. */
object SshHealthDisplay {
    private const val PREF = "zana_ssh_parallel_v1"
    private fun tr(c: Context, de: String, en: String, ckb: String) = when (AppLanguageSettings.getSelectedLanguage(c)) {
        AppLanguageSettings.ENGLISH -> en
        AppLanguageSettings.SORANI -> ckb
        else -> de
    }

    fun show(a: Activity) {
        val host = SshCredentialVault.load(a)?.host ?: return
        val p = a.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = p.getString("status_$host", null) ?: return
        val r = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val stale = p.getString("state_$host", "") == "ssh_not_reachable"
        val last = p.getLong("last_success_$host", 0L)
        val fresh = last > 0 && System.currentTimeMillis() - last < 45 * 60 * 1000L && !stale
        val green = Color.rgb(76, 175, 80)
        val yellow = Color.rgb(255, 193, 7)
        val color = if (fresh) green else yellow
        val grey = Color.rgb(141, 155, 168)
        val suffix = if (fresh) "" else " (" + tr(a, "zuletzt bekannt", "last known", "دوایین زانراو") + ")"

        // CPU busy time from two consecutive /proc/stat readings.
        fun cpuCounters(line: String): Pair<Long, Long>? {
            val values = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (values.size < 4) return null
            val total = values.sum()
            val idle = values[3] + values.getOrElse(4) { 0L }
            return total to idle
        }
        val samples = r.optString("cpu_samples").lineSequence()
            .filter { it.startsWith("cpu ") }.take(2).mapNotNull(::cpuCounters).toList()
        val percent = if (samples.size == 2) {
            val totalDelta = samples[1].first - samples[0].first
            val idleDelta = samples[1].second - samples[0].second
            if (totalDelta > 0 && idleDelta >= 0) ((totalDelta - idleDelta).toDouble() / totalDelta * 100.0)
                .coerceIn(0.0, 100.0) else null
        } else null
        a.findViewById<TextView>(R.id.txtCpu)?.apply {
            // SERVER_MONITOR_DESIGN_V3: Schriftgröße kommt aus dem Layout (große Prozentzahl).
            text = if (percent != null) String.format(Lang.locale(a),
                tr(a, "CPU-Auslastung: %.0f %%", "CPU usage: %.0f %%", "بەکارهێنانی CPU: %.0f %%"), percent) + suffix
            else tr(a, "CPU: nicht verfügbar", "CPU: unavailable", "CPU: بەردەست نییە")
            setTextColor(if (percent == null) grey else color)
        }
        // ZANA_HEALTH_BARS_V1: compact value + bar, like storage.
        a.findViewById<android.widget.ProgressBar>(R.id.barCpu)?.apply {
            progress = percent?.toInt()?.coerceIn(0, 100) ?: 0
            progressTintList = android.content.res.ColorStateList.valueOf(
                when { percent == null -> grey; percent >= 95 -> Color.RED; percent >= 80 -> Color.YELLOW; else -> Color.rgb(63, 211, 240) }
            )
        }
        a.findViewById<TextView>(R.id.txtCpu)?.text = if (percent != null)
            String.format(Lang.locale(a), "%.0f %%", percent) else "--"

        val memParsed = MemInfo.parse(r.optString("memory"))
        val total = memParsed?.first
        val used = memParsed?.second
        if (total != null && used != null && total > 0) {
            a.findViewById<TextView>(R.id.txtRam)?.apply {
                text = String.format(Lang.locale(a), "%.1f %%", used / total * 100) + suffix
                setTextColor(color)
            }
            a.findViewById<TextView>(R.id.txtRamDetail)?.text =
                String.format(Lang.locale(a), "%.1f / %.1f GiB", used / 1073741824.0, total / 1073741824.0)
        }
        a.findViewById<android.widget.ProgressBar>(R.id.barRam)?.apply {
            val pct = if (total != null && used != null && total > 0) used / total * 100 else null
            progress = pct?.toInt()?.coerceIn(0, 100) ?: 0
            progressTintList = android.content.res.ColorStateList.valueOf(
                when { pct == null -> grey; pct >= 95 -> Color.RED; pct >= 80 -> Color.YELLOW; else -> Color.rgb(167, 139, 250) }
            )
        }
        a.findViewById<TextView>(R.id.txtRam)?.text = if (total != null && used != null && total > 0)
            String.format(Lang.locale(a), "%.0f %%", used / total * 100) else "--"

        val tempRaw = r.optString("cpu_temperature").lineSequence().firstOrNull()?.trim()
        val tempMilli = tempRaw?.toDoubleOrNull()
        val tempC = tempMilli?.let { if (it > 1000) it / 1000.0 else it }
            ?.takeIf { it in -10.0..120.0 }
        a.findViewById<TextView>(R.id.txtTemp)?.apply {
            text = if (tempC != null) String.format(Lang.locale(a),
                tr(a, "CPU-Temperatur: %.1f °C", "CPU temperature: %.1f °C", "پلەی گەرمی CPU: %.1f °C"), tempC) + suffix
            else tr(a, "CPU-Temperatur: nicht verfügbar", "CPU temperature: unavailable",
                "پلەی گەرمی CPU: بەردەست نییە")
            setTextColor(if (tempC == null) grey else color)
        }
    }
}
