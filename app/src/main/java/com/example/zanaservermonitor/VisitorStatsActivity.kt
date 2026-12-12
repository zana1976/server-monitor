package com.example.zanaservermonitor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * ZANA_VISITOR_STATS_SCREEN_V1
 * Besucher pro Tag, Woche, Monat, Jahr – mit Vergleich zur Vorperiode.
 */
class VisitorStatsActivity : AppCompatActivity() {

    private enum class Mode { DAY, WEEK, MONTH, YEAR }

    private companion object {
        val BG = Color.parseColor("#0F1B28")
        val CARD = Color.parseColor("#172636")
        val STROKE = Color.parseColor("#24384E")
        val ACCENT = Color.parseColor("#3FD3F0")
        val LILAC = Color.parseColor("#A78BFA")
        val TEXT = Color.parseColor("#EAF3FF")
        val MUTED = Color.parseColor("#8FA3B8")
        val GREEN = Color.parseColor("#4ADE80")
        val RED = Color.parseColor("#FF6B6B")
        val YELLOW = Color.parseColor("#FFC107")
    }

    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var hosts: List<String> = emptyList()
    private var hostIndex = 0
    private var mode = Mode.WEEK
    private var offset = 0
    private var compare = true
    private var views = false
    private var selected = -1
    private var loading = false
    private var progressText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageSettings.applySelectedLanguage(this)
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(32)) }
        scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(content) }
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        hosts = VisitorStats.hosts(this)
        render()
        val m = VisitorStats.meta(this)
        if (hosts.isNotEmpty() && System.currentTimeMillis() - m.lastCollected > 60 * 60 * 1000L) refresh()
    }

    private fun german() = AppLanguageSettings.getSelectedLanguage(this) == AppLanguageSettings.GERMAN
    private fun t(de: String, en: String, ckb: String) = Lang.pick(this, de, en, ckb)
    /** Grund aus caddy_log_enable.py in der gewählten Sprache (ohne englische Tool-Ausgabe). */
    private fun caddyReason(r: String) = when {
        r.startsWith("validate") -> t("Die neue Caddy-Konfiguration war ungültig.", "The new Caddy configuration was invalid.", "ڕێکخستنی نوێی Caddy نادروست بوو.")
        r.startsWith("reload") -> t("Caddy konnte nicht neu geladen werden.", "Caddy could not be reloaded.", "Caddy نەتوانرا دووبارە بار بکرێتەوە.")
        r.startsWith("site check") -> t("Die Webseite antwortete danach anders als vorher.", "The website answered differently afterwards.", "ماڵپەڕەکە دواتر جیاواز لە پێشوو وەڵامی دایەوە.")
        else -> t("Unbekannter Grund.", "Unknown reason.", "هۆکاری نەزانراو.")
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val locale get() = Lang.locale(this)

    private fun label(text: String, color: Int = TEXT, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.12f)
    }

    private fun card(stroke: Int = STROKE, top: Int = 10) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(CARD); setStroke(dp(1), stroke) }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top) }
    }

    private fun pill(text: String, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 14f; gravity = Gravity.CENTER
        setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (active) Color.parseColor("#06202A") else TEXT)
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            if (active) setColor(ACCENT) else { setColor(Color.TRANSPARENT); setStroke(dp(1), STROKE) }
        }
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { onClick() }
    }

    // ---------- Daten ----------

    private fun cal(base: Calendar = Calendar.getInstance()) = (base.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private fun value(s: VisitorStats.Series, c: Calendar): Int? =
        s.days[VisitorStats.key(c)]?.let { if (views) it.views else it.visitors }

    /** Summe über [days] Tage ab [start]; null, wenn für keinen Tag Daten vorliegen. */
    private fun sum(s: VisitorStats.Series, start: Calendar, days: Int): Int? {
        var total = 0
        var any = false
        val c = start.clone() as Calendar
        repeat(days) {
            value(s, c)?.let { total += it; any = true }
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return if (any) total else null
    }

    private data class Chart(
        val title: String, val labels: List<String>, val slotTitles: List<String>, val prevTitles: List<String>,
        val current: List<Int?>, val previous: List<Int?>, val curLegend: String, val prevLegend: String
    )

    private fun dayLabel(c: Calendar, pattern: String) = SimpleDateFormat(pattern, locale).format(c.time)

    private fun build(s: VisitorStats.Series): Chart {
        val today = cal()
        return when (mode) {
            Mode.DAY -> {
                val end = cal(today).apply { add(Calendar.DAY_OF_YEAR, -14 * offset) }
                val start = cal(end).apply { add(Calendar.DAY_OF_YEAR, -13) }
                val days = (0 until 14).map { i -> cal(start).apply { add(Calendar.DAY_OF_YEAR, i) } }
                val prev = days.map { cal(it).apply { add(Calendar.DAY_OF_YEAR, -14) } }
                Chart(
                    "${dayLabel(start, "d.M.")} – ${dayLabel(end, "d.M.yyyy")}",
                    days.map { dayLabel(it, "d") },
                    days.map { dayLabel(it, "EE, d.M.yyyy") }, prev.map { dayLabel(it, "EE, d.M.") },
                    days.map { if (it.after(today)) null else value(s, it) }, prev.map { value(s, it) },
                    t("Diese 14 Tage", "These 14 days", "ئەم ١٤ ڕۆژە"), t("14 Tage davor", "Previous 14 days", "١٤ ڕۆژی پێشوو")
                )
            }
            Mode.WEEK -> {
                val monday = cal(today).apply {
                    firstDayOfWeek = Calendar.MONDAY
                    add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7))
                    add(Calendar.WEEK_OF_YEAR, -offset)
                }
                val days = (0 until 7).map { i -> cal(monday).apply { add(Calendar.DAY_OF_YEAR, i) } }
                val prev = days.map { cal(it).apply { add(Calendar.DAY_OF_YEAR, -7) } }
                val week = cal(monday).apply { minimalDaysInFirstWeek = 4; firstDayOfWeek = Calendar.MONDAY }.get(Calendar.WEEK_OF_YEAR)
                Chart(
                    t("KW $week", "Week $week", "هەفتەی $week") + " · ${dayLabel(days.first(), "d.M.")} – ${dayLabel(days.last(), "d.M.yyyy")}",
                    days.map { dayLabel(it, "EE").take(2) },
                    days.map { dayLabel(it, "EE, d.M.yyyy") }, prev.map { dayLabel(it, "EE, d.M.") },
                    days.map { if (it.after(today)) null else value(s, it) }, prev.map { value(s, it) },
                    if (offset == 0) t("Diese Woche", "This week", "ئەم هەفتەیە") else t("Gewählte Woche", "Selected week", "هەفتەی هەڵبژێردراو"),
                    t("Woche davor", "Week before", "هەفتەی پێشتر")
                )
            }
            Mode.MONTH -> {
                val first = cal(today).apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -offset) }
                val n = first.getActualMaximum(Calendar.DAY_OF_MONTH)
                val days = (0 until n).map { i -> cal(first).apply { add(Calendar.DAY_OF_YEAR, i) } }
                val prevFirst = cal(first).apply { add(Calendar.MONTH, -1) }
                val prevN = prevFirst.getActualMaximum(Calendar.DAY_OF_MONTH)
                val prev = (0 until n).map { i -> if (i < prevN) cal(prevFirst).apply { add(Calendar.DAY_OF_YEAR, i) } else null }
                Chart(
                    dayLabel(first, "MMMM yyyy"),
                    days.map { dayLabel(it, "d") },
                    days.map { dayLabel(it, "EE, d.M.yyyy") }, prev.map { it?.let { p -> dayLabel(p, "EE, d.M.") } ?: "–" },
                    days.map { if (it.after(today)) null else value(s, it) }, prev.map { it?.let { p -> value(s, p) } },
                    dayLabel(first, "MMMM"), dayLabel(prevFirst, "MMMM")
                )
            }
            Mode.YEAR -> {
                val year = today.get(Calendar.YEAR) - offset
                fun monthSum(y: Int, m: Int): Int? {
                    val start = cal().apply { set(Calendar.YEAR, y); set(Calendar.MONTH, m); set(Calendar.DAY_OF_MONTH, 1) }
                    if (start.after(today)) return null
                    return sum(s, start, start.getActualMaximum(Calendar.DAY_OF_MONTH))
                }
                val months = (0 until 12).map { m -> cal().apply { set(Calendar.YEAR, year); set(Calendar.MONTH, m); set(Calendar.DAY_OF_MONTH, 1) } }
                Chart(
                    year.toString(),
                    months.map { dayLabel(it, "MMM").take(3) },
                    months.map { dayLabel(it, "MMMM yyyy") }, months.map { dayLabel(it, "MMMM") + " ${year - 1}" },
                    (0 until 12).map { monthSum(year, it) }, (0 until 12).map { monthSum(year - 1, it) },
                    year.toString(), (year - 1).toString()
                )
            }
        }
    }

    // ---------- Laden ----------

    private fun refresh() {
        if (loading) return
        loading = true
        progressText = t("Wird geladen …", "Loading …", "بار دەکرێت …")
        render()
        Thread {
            val error = runCatching { VisitorStats.collect(applicationContext) { msg -> runOnUiThread { progressText = msg; render() } } }
                .getOrElse { it.javaClass.simpleName }
            runOnUiThread {
                loading = false
                progressText = error ?: ""
                if (!isFinishing && !isDestroyed) render()
            }
        }.start()
    }

    // ---------- Anzeige ----------

    private fun render() {
        val y = scroll.scrollY
        content.removeAllViews()
        header()
        if (hosts.isEmpty()) {
            content.addView(card().apply {
                addView(label(t("Keine Webseite ausgewählt.", "No website selected.", "هیچ ماڵپەڕێک هەڵنەبژێردراوە."), TEXT, 15f))
                addView(label(t("Füge deine Webseite hinzu, z. B. meine-seite.duckdns.org.",
                    "Add your website, e.g. my-site.duckdns.org.", "ماڵپەڕەکەت زیاد بکە، بۆ نموونە my-site.duckdns.org."), MUTED, 13f))
            })
            addSiteButton()
            return
        }
        hostIndex = hostIndex.coerceIn(0, hosts.size - 1)
        val s = VisitorStats.load(this, hosts[hostIndex])
        if (hosts.size > 1) hostPicker()
        if (loading) content.addView(card().apply {
            addView(ProgressBar(this@VisitorStatsActivity).apply { isIndeterminate = true })
            addView(label(progressText, TEXT, 14f).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
        }) else if (progressText.isNotBlank()) content.addView(card(Color.parseColor("#5A4A1A")).apply {
            addView(label(progressText, YELLOW, 13f))
        })
        if (s.days.isEmpty()) {
            if (!loading) content.addView(card().apply {
                addView(label(t("Noch keine Daten für ${s.host}.", "No data yet for ${s.host}.", "هێشتا هیچ زانیارییەک بۆ ${s.host} نییە."), TEXT, 15f))
                addView(label(t("Tippe oben auf ↻, um die Server-Logs auszuwerten.", "Tap ↻ above to analyse the server logs.", "لە سەرەوە دەست لە ↻ بدە بۆ شیکردنەوەی تۆمارەکانی سێرڤەر."), MUTED, 13f))
            })
            diagnose(s)
            info(s)
            addSiteButton()
            return
        }
        summary(s)
        controls()
        chart(s)
        diagnose(s)
        info(s)
        addSiteButton()
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun header() {
        val h = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
        h.addView(label("←", TEXT, 24f).apply { setPadding(dp(4), 0, dp(16), 0); setOnClickListener { finish() } })
        h.addView(label(t("Besucherstatistik", "Visitor statistics", "ئاماری سەردانکەران"), TEXT, 22f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        h.addView(label("↻", if (loading) MUTED else ACCENT, 24f).apply {
            setPadding(dp(12), 0, dp(4), 0)
            contentDescription = t("Aktualisieren", "Refresh", "نوێکردنەوە")
            setOnClickListener { refresh() }
        })
        content.addView(h)
    }

    private fun hostPicker() {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(4)) }
        hosts.forEachIndexed { i, h ->
            row.addView(pill(h, i == hostIndex) { hostIndex = i; selected = -1; render() }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = dp(8) }
            })
        }
        content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    }

    private fun summary(s: VisitorStats.Series) {
        val today = cal()
        fun startOf(field: Int) = cal(today).apply {
            when (field) {
                Calendar.WEEK_OF_YEAR -> add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7))
                Calendar.MONTH -> set(Calendar.DAY_OF_MONTH, 1)
                Calendar.YEAR -> set(Calendar.DAY_OF_YEAR, 1)
            }
        }
        fun spanDays(start: Calendar) = ((today.timeInMillis - start.timeInMillis) / 86_400_000L).toInt() + 1
        val weekStart = startOf(Calendar.WEEK_OF_YEAR)
        val monthStart = startOf(Calendar.MONTH)
        val yearStart = startOf(Calendar.YEAR)
        val items = listOf(
            Triple(t("Heute", "Today", "ئەمڕۆ"), sum(s, today, 1),
                sum(s, cal(today).apply { add(Calendar.DAY_OF_YEAR, -1) }, 1) to t("ggü. gestern", "vs. yesterday", "بەراورد بە دوێنێ")),
            Triple(t("Diese Woche", "This week", "ئەم هەفتەیە"), sum(s, weekStart, spanDays(weekStart)),
                sum(s, cal(weekStart).apply { add(Calendar.DAY_OF_YEAR, -7) }, spanDays(weekStart)) to t("ggü. Vorwoche", "vs. last week", "بەراورد بە هەفتەی ڕابردوو")),
            Triple(t("Dieser Monat", "This month", "ئەم مانگە"), sum(s, monthStart, spanDays(monthStart)),
                sum(s, cal(monthStart).apply { add(Calendar.MONTH, -1) }, spanDays(monthStart)) to t("ggü. Vormonat", "vs. last month", "بەراورد بە مانگی ڕابردوو")),
            Triple(t("Dieses Jahr", "This year", "ئەمساڵ"), sum(s, yearStart, spanDays(yearStart)),
                sum(s, cal(yearStart).apply { add(Calendar.YEAR, -1) }, spanDays(yearStart)) to t("ggü. Vorjahr", "vs. last year", "بەراورد بە ساڵی ڕابردوو"))
        )
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, (title, cur, cmp) ->
                val box = card(top = 8).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        topMargin = dp(8); if (i == 0) marginEnd = dp(5) else marginStart = dp(5)
                    }
                }
                box.addView(label(title, MUTED, 13f))
                box.addView(label(cur?.let { String.format(locale, "%,d", it) } ?: "–", TEXT, 30f, bold = true))
                val (prev, what) = cmp
                val (text, color) = when {
                    cur == null -> t("keine Daten", "no data", "هیچ زانیارییەک نییە") to MUTED
                    prev == null -> t("kein Vergleich", "no comparison", "بەراورد نییە") to MUTED
                    prev == 0 && cur == 0 -> "± 0 %  $what" to MUTED
                    prev == 0 -> t("neu  $what", "new  $what", "نوێ  $what") to GREEN
                    else -> {
                        val pct = ((cur - prev) * 100.0 / prev).roundToInt()
                        "${if (pct > 0) "▲ +" else if (pct < 0) "▼ " else "± "}$pct %  $what" to
                            (if (pct > 0) GREEN else if (pct < 0) RED else MUTED)
                    }
                }
                box.addView(label(text, color, 12.5f, bold = color != MUTED))
                row.addView(box)
            }
            grid.addView(row)
        }
        content.addView(grid)
    }

    private fun controls() {
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(16), 0, dp(4)) }
        listOf(Mode.DAY to t("Tag", "Day", "ڕۆژ"), Mode.WEEK to t("Woche", "Week", "هەفتە"), Mode.MONTH to t("Monat", "Month", "مانگ"), Mode.YEAR to t("Jahr", "Year", "ساڵ"))
            .forEach { (m, text) ->
                tabs.addView(pill(text, mode == m) { mode = m; offset = 0; selected = -1; render() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
                })
            }
        content.addView(tabs)
        val opts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        opts.addView(pill(t("Besucher", "Visitors", "سەردانکەران"), !views) { views = false; render() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
        })
        opts.addView(pill(t("Seitenaufrufe", "Page views", "بینینی پەڕە"), views) { views = true; render() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
        })
        opts.addView(pill(if (compare) t("✓ Vergleich", "✓ Compare", "✓ بەراورد") else t("Vergleich", "Compare", "بەراورد"), compare) { compare = !compare; render() })
        content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(opts) })
    }

    private fun chart(s: VisitorStats.Series) {
        val c = build(s)
        val box = card(top = 12)
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        nav.addView(label("◀", ACCENT, 22f).apply { setPadding(dp(4), dp(4), dp(16), dp(4)); setOnClickListener { offset++; selected = -1; render() } })
        nav.addView(label(c.title, TEXT, 16f, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        nav.addView(label("▶", if (offset > 0) ACCENT else STROKE, 22f).apply {
            setPadding(dp(16), dp(4), dp(4), dp(4))
            setOnClickListener { if (offset > 0) { offset--; selected = -1; render() } }
        })
        box.addView(nav)

        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(4)) }
        legend.addView(label("■ ${c.curLegend}", ACCENT, 13f, bold = true).apply { setPadding(0, 0, dp(16), 0) })
        if (compare) legend.addView(label("■ ${c.prevLegend}", LILAC, 13f, bold = true))
        box.addView(legend)

        val total = c.current.filterNotNull().sum()
        val prevTotal = c.previous.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
        val metric = if (views) t("Seitenaufrufe", "page views", "بینینی پەڕە") else t("Besuche", "visits", "سەردان")
        box.addView(label(
            String.format(locale, "%,d", total) + " $metric" +
                if (compare && prevTotal != null) "   ·   " + String.format(locale, "%,d", prevTotal) + " " + c.prevLegend else "",
            MUTED, 13f
        ))

        val view = VisitorChartView(this)
        view.update(c.labels, c.current, if (compare) c.previous else null, selected)
        val detail = label(t("Tippe auf einen Balken für Details.", "Tap a bar for details.", "بۆ وردەکاری دەست لە ستوونێک بدە."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) }
        fun describe(i: Int) {
            val cur = c.current.getOrNull(i)
            val prev = c.previous.getOrNull(i)
            val unit = if (views) t("Seitenaufrufe", "page views", "بینینی پەڕە") else t("Besucher", "visitors", "سەردانکەر")
            detail.text = buildString {
                append(c.slotTitles[i]).append(": ").append(cur?.let { "$it $unit" } ?: t("keine Daten", "no data", "هیچ زانیارییەک نییە"))
                if (compare) {
                    append("\n").append(c.prevTitles[i]).append(": ").append(prev?.toString() ?: t("keine Daten", "no data", "هیچ زانیارییەک نییە"))
                    if (cur != null && prev != null && prev > 0) {
                        val pct = ((cur - prev) * 100.0 / prev).roundToInt()
                        append("  (").append(if (pct >= 0) "+" else "").append(pct).append(" %)")
                    }
                }
            }
            detail.setTextColor(TEXT)
        }
        view.onSelect = { i -> selected = i; describe(i) }
        box.addView(view)
        if (selected in c.labels.indices) describe(selected)
        box.addView(detail)
        content.addView(box)
    }

    private fun addSiteButton() {
        content.addView(label(t("+ Weitere Webseite hinzufügen", "+ Add another website", "+ ماڵپەڕێکی تر زیاد بکە"), ACCENT, 15f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(6))
            setOnClickListener {
                val stored = SshCredentialVault.load(this@VisitorStatsActivity) ?: return@setOnClickListener
                ManualTargetDialog.show(this@VisitorStatsActivity) { target ->
                    MonitorTargets.addManual(this@VisitorStatsActivity, stored.host, target)
                    hosts = VisitorStats.hosts(this@VisitorStatsActivity)
                    val h = VisitorStats.norm(runCatching { java.net.URI(target.id).host }.getOrNull() ?: target.id.substringBefore(':'))
                    hostIndex = hosts.indexOf(h).coerceAtLeast(0)
                    refresh()
                }
            }
        })
    }

    private fun copy(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("zana", text))
        Toast.makeText(this, t("Kopiert", "Copied", "کۆپی کرا"), Toast.LENGTH_SHORT).show()
    }

    /** ZANA_VISITOR_DIAG_V1: erklärt, warum für eine Webseite keine Besucher gezählt werden. */
    private fun diagnose(s: VisitorStats.Series) {
        val m = VisitorStats.meta(this)
        if (m.lastCollected == 0L || loading) return
        if (s.caddyLog == false) {
            val box = card(RED)
            box.addView(label(t("Caddy zeichnet ${s.host} nicht auf", "Caddy does not log ${s.host}", "Caddy تۆماری ${s.host} ناکات"), RED, 16f, bold = true))
            box.addView(label(t(
                "Im Caddyfile hat der Block für ${s.host} keine Zeile „log“. Caddy schreibt für diese Seite deshalb keine Besuche auf – es gibt nichts, was die App zählen könnte.",
                "In the Caddyfile the block for ${s.host} has no \"log\" line. Caddy therefore records no visits for this site – there is nothing the app could count."
            , "لە Caddyfile دا بلۆکی ${s.host} هێڵی «log» ی نییە. بۆیە Caddy هیچ سەردانێک بۆ ئەم ماڵپەڕە تۆمار ناکات – هیچ شتێک نییە ئەپەکە بیژمێرێت."), TEXT, 14f).apply { setPadding(0, dp(6), 0, dp(8)) })
            box.addView(TextView(this).apply {
                text = t("Automatisch einschalten (mit Sicherung)", "Turn on automatically (with backup)", "خۆکارانە هەڵیبکە (لەگەڵ پاشەکەوتی یەدەگ)")
                textSize = 15f; gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor("#06202A"))
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(ACCENT) }
                setPadding(dp(16), dp(13), dp(16), dp(13))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(12) }
                setOnClickListener { enableCaddyLog(s.host) }
            })
            box.addView(label(t("Oder von Hand auf dem Server:", "Or manually on the server:", "یان بە دەست لەسەر سێرڤەرەکە:"), MUTED, 13f, bold = true))
            val snippet = "${s.host} {\n    log\n    # " + t("… deine bisherigen Zeilen …", "… your existing lines …", "… هێڵەکانی پێشووت …") + "\n}"
            box.addView(label(snippet, ACCENT, 13f).apply {
                typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(0, dp(6), 0, dp(4))
            })
            box.addView(label(t("Zeile „log“ kopieren", "Copy \"log\" line", "کۆپیکردنی هێڵی «log»"), ACCENT, 13f).apply {
                setPadding(0, dp(2), 0, dp(8)); setOnClickListener { copy("    log") }
            })
            box.addView(label(t(
                "Danach Caddy neu laden, z. B.\n• docker exec <caddy-container> caddy reload --config /etc/caddy/Caddyfile\n• oder: sudo systemctl reload caddy\n\nAb dann wird gezählt. Frühere Besuche lassen sich nicht nachträglich ermitteln.",
                "Then reload Caddy, e.g.\n• docker exec <caddy-container> caddy reload --config /etc/caddy/Caddyfile\n• or: sudo systemctl reload caddy\n\nFrom then on visits are counted. Earlier visits cannot be recovered."
            , "دواتر Caddy دووبارە بار بکەرەوە، بۆ نموونە\n• docker exec <caddy-container> caddy reload --config /etc/caddy/Caddyfile\n• یان: sudo systemctl reload caddy\n\nلەو کاتەوە سەردانەکان دەژمێردرێن. سەردانەکانی پێشوو ناگەڕێنەوە."), MUTED, 13f))
            content.addView(box)
            return
        }
        // ZANA_REAL_IP_V1: Besucherzahl hinter Cloudflare / zweitem Proxy.
        val total = s.ipq.values.sum()
        val cfOpen = s.ipq["cfUnresolved"] ?: 0
        val proxyOpen = s.ipq["proxyUnresolved"] ?: 0
        if (total >= 10 && (cfOpen + proxyOpen) * 5 > total) {
            val box = card(Color.parseColor("#5A4A1A"))
            box.addView(label(t("Besucherzahl wahrscheinlich zu niedrig", "Visitor count probably too low", "ژمارەی سەردانکەران لەوانەیە کەمتر بێت لە ڕاستی"), YELLOW, 15f, bold = true))
            if (cfOpen > 0) box.addView(label(t(
                "Die Seite läuft über Cloudflare. In den Logs stehen aber nur Cloudflare-Adressen statt der echten Besucher – viele Besucher sehen gleich aus.\nLösung: Der Webserver muss den Header „CF-Connecting-IP“ mitschreiben. Caddy macht das von selbst; bei Nginx: real_ip_header CF-Connecting-IP; plus set_real_ip_from für die Cloudflare-Netze.",
                "The site runs through Cloudflare, but the logs only contain Cloudflare addresses instead of real visitors – many visitors look identical.\nFix: the web server must log the \"CF-Connecting-IP\" header. Caddy does this automatically; for Nginx: real_ip_header CF-Connecting-IP; plus set_real_ip_from for the Cloudflare networks."
            , "ماڵپەڕەکە بە Cloudflare دا تێدەپەڕێت، بەڵام تۆمارەکان تەنها ناونیشانی Cloudflare یان تێدایە نەک سەردانکەرانی ڕاستەقینە – زۆر سەردانکەر وەک یەک دەردەکەون.\nچارەسەر: وێب سێرڤەرەکە دەبێت سەرپەڕەی «CF-Connecting-IP» تۆمار بکات. Caddy ئەمە خۆکارانە دەکات؛ بۆ Nginx: real_ip_header CF-Connecting-IP; لەگەڵ set_real_ip_from بۆ تۆڕەکانی Cloudflare."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
            if (proxyOpen > 0) box.addView(label(t(
                "Vor dem Webserver steht ein weiterer Proxy (z. B. Nginx Proxy Manager). In den Logs steht nur dessen interne Adresse.\nLösung: Der vordere Proxy setzt „X-Forwarded-For“ (meist Standard), und der Webserver dahinter muss diesen Header mitschreiben bzw. als echte IP übernehmen.",
                "Another proxy sits in front of the web server (e.g. Nginx Proxy Manager). The logs only contain its internal address.\nFix: the front proxy sets \"X-Forwarded-For\" (usually default) and the web server behind must log it or use it as the real IP."
            , "پرۆکسییەکی تر لە پێش وێب سێرڤەرەکەوەیە (بۆ نموونە Nginx Proxy Manager). تۆمارەکان تەنها ناونیشانی ناوخۆیی ئەویان تێدایە.\nچارەسەر: پرۆکسییە پێشەوەکە «X-Forwarded-For» دادەنێت (زۆرجار بە شێوەی بنەڕەت) و وێب سێرڤەرەکەی دواوە دەبێت تۆماری بکات یان وەک IP ی ڕاستەقینە بەکاری بهێنێت."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
            content.addView(box)
        }
        if (s.lines == 0 || (s.lines == null && s.days.isEmpty())) {
            val box = card(Color.parseColor("#5A4A1A"))
            box.addView(label(t("${s.host} kommt in den Server-Logs nicht vor", "${s.host} does not appear in the server logs", "${s.host} لە تۆمارەکانی سێرڤەردا دەرناکەوێت"), YELLOW, 15f, bold = true))
            if (m.seenHosts.isNotEmpty()) {
                box.addView(label(t("Gefundene Webadressen in den Logs:", "Web addresses found in the logs:", "ناونیشانە وێبییەکانی لە تۆمارەکاندا دۆزراونەتەوە:"), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
                m.seenHosts.forEach { (h, n) ->
                    box.addView(label("• $h  ($n " + t("Zeilen", "lines", "هێڵ") + ")", TEXT, 13f))
                }
            }
            if (m.noHostLines > 0) box.addView(label(t(
                "Außerdem ${m.noHostLines} Logzeilen ohne Webadresse (Nginx-/Apache-Standardformat). Bei mehreren Webseiten lassen sie sich keiner Seite sicher zuordnen. Lösung: pro Webseite eine eigene access_log-Datei oder die Webadresse (\$host) ins Log-Format aufnehmen.",
                "Also ${m.noHostLines} log lines without a web address (Nginx/Apache default format). With several websites they can't be assigned safely. Fix: one access_log file per website, or add the web address (\$host) to the log format."
            , "هەروەها ${m.noHostLines} هێڵی تۆمار بەبێ ناونیشانی وێب (شێوازی بنەڕەتی Nginx/Apache). لەگەڵ چەند ماڵپەڕێک ناتوانرێت بە دڵنیاییەوە دابەش بکرێن. چارەسەر: بۆ هەر ماڵپەڕێک فایلێکی access_log ی جیا، یان ناونیشانی وێب (\$host) بخە ناو شێوازی تۆمارەکەوە."), MUTED, 13f).apply { setPadding(0, dp(8), 0, 0) })
            box.addView(label(t(
                "Mögliche Gründe: Der Webserver schreibt für diese Seite kein Zugriffsprotokoll, oder die Seite läuft gar nicht auf diesem Server (z. B. über einen anderen Anbieter).",
                "Possible reasons: the web server writes no access log for this site, or the site does not run on this server at all (e.g. another provider)."
            , "هۆکارە گونجاوەکان: وێب سێرڤەرەکە هیچ access log ێک بۆ ئەم ماڵپەڕە نانووسێت، یان ماڵپەڕەکە هەر لەسەر ئەم سێرڤەرە کار ناکات (بۆ نموونە دابینکەرێکی تر)."), MUTED, 13f).apply { setPadding(0, dp(8), 0, 0) })
            content.addView(box)
        }
    }

    // ---------- ZANA_CADDY_LOG_ENABLE_V1: Protokollierung per Assistent einschalten ----------

    private fun enableCaddyLog(host: String) {
        loading = true
        progressText = t("Caddy-Konfiguration wird geprüft (es wird nichts geändert) …", "Checking Caddy configuration (nothing is changed) …", "ڕێکخستنی Caddy دەپشکنرێت (هیچ شتێک ناگۆڕدرێت) …")
        render()
        Thread {
            val r = runCatching { CaddyLogEnabler.run(applicationContext, "check", host) }
            runOnUiThread {
                loading = false
                progressText = ""
                if (isFinishing || isDestroyed) return@runOnUiThread
                render()
                r.onFailure { showSimple(t("Prüfung fehlgeschlagen", "Check failed", "پشکنین سەرکەوتوو نەبوو"), it.message ?: it.javaClass.simpleName) }
                r.onSuccess { confirmCaddyLog(host, it) }
            }
        }.start()
    }

    private fun showSimple(title: String, message: String) {
        android.app.AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(Lang.ok(this), null).show()
    }

    private fun confirmCaddyLog(host: String, info: org.json.JSONObject) {
        if (!info.optBoolean("found")) {
            showSimple(t("Block nicht gefunden", "Block not found", "بلۆک نەدۆزرایەوە"), t(
                "Im Caddyfile wurde kein Block für $host gefunden. Läuft die Seite vielleicht über einen anderen Webserver?",
                "No block for $host was found in the Caddyfile. Maybe the site runs on a different web server?", "هیچ بلۆکێک بۆ $host لە Caddyfile دا نەدۆزرایەوە. لەوانەیە ماڵپەڕەکە لەسەر وێب سێرڤەرێکی تر کار بکات؟"))
            return
        }
        if (info.optBoolean("hasLog")) {
            showSimple(t("Bereits eingeschaltet", "Already on", "پێشتر هەڵکراوە"), t("Für $host ist „log“ schon eingetragen. Tippe auf ↻, um neu zu laden.",
                "\"log\" is already set for $host. Tap ↻ to reload.", "«log» پێشتر بۆ $host دانراوە. دەست لە ↻ بدە بۆ دووبارە بارکردن."))
            return
        }
        if (info.optBoolean("oneLine") || !info.optBoolean("writable")) {
            showSimple(t("Automatisch nicht möglich", "Not possible automatically", "بە شێوەی خۆکار ناکرێت"), t(
                if (!info.optBoolean("writable")) "Die App darf die Datei ${info.optString("file")} nicht ändern (keine root-Rechte). Bitte von Hand eintragen."
                else "Der Block für $host steht in einer einzigen Zeile. Bitte von Hand eintragen.",
                if (!info.optBoolean("writable")) "The app may not change ${info.optString("file")} (no root rights). Please add it manually."
                else "The block for $host is on a single line. Please add it manually.", if (!info.optBoolean("writable")) "ئەپەکە ناتوانێت ${info.optString("file")} بگۆڕێت (مافی root ی نییە). تکایە بە دەست زیادی بکە." else "بلۆکی $host لەسەر یەک هێڵە. تکایە بە دەست زیادی بکە."))
            return
        }
        val rt = info.optJSONObject("runtime")
        val runtime = if (rt?.optString("kind") == "docker") t("Docker-Container „${rt.optString("name")}“", "Docker container \"${rt.optString("name")}\"", "کۆنتەینەری Docker «${rt.optString("name")}»")
            else t("Systemdienst (systemd)", "system service (systemd)", "خزمەتگوزاریی سیستەم (systemd)")
        val rotationWarn = if (info.has("logRotation") && !info.optBoolean("logRotation")) t(
            "\n\n⚠ Docker begrenzt die Log-Größe dieses Containers nicht. Bei viel Besuch wächst das Log mit der Zeit. Empfehlung: in /etc/docker/daemon.json \"max-size\" setzen.",
            "\n\n⚠ Docker does not limit this container's log size. With many visits the log grows over time. Recommendation: set \"max-size\" in /etc/docker/daemon.json.", "\n\n⚠ Docker قەبارەی تۆماری ئەم کۆنتەینەرە سنووردار ناکات. لەگەڵ سەردانی زۆر تۆمارەکە بە تێپەڕبوونی کات گەورە دەبێت. پێشنیار: «max-size» لە /etc/docker/daemon.json دابنێ.") else ""
        val message = t(
            "Datei: ${info.optString("file")}\nZeile ${info.optInt("line")}: ${info.optString("header")}\n\nEingefügt wird direkt darunter genau eine Zeile:\n    log\n\nCaddy läuft als: $runtime\n\nAblauf:\n1. Sicherungskopie der Datei\n2. Zeile einfügen\n3. Konfiguration prüfen (caddy validate)\n4. Caddy neu laden\n5. Webseite testen\nBei einem Fehler in Schritt 3–5 wird automatisch der alte Stand wiederhergestellt.",
            "File: ${info.optString("file")}\nLine ${info.optInt("line")}: ${info.optString("header")}\n\nExactly one line is inserted below it:\n    log\n\nCaddy runs as: $runtime\n\nSteps:\n1. Backup copy of the file\n2. Insert the line\n3. Validate configuration (caddy validate)\n4. Reload Caddy\n5. Test the website\nIf step 3–5 fails, the previous state is restored automatically."
        , "فایل: ${info.optString("file")}\nهێڵی ${info.optInt("line")}: ${info.optString("header")}\n\nڕێک یەک هێڵ لە ژێریەوە دادەنرێت:\n    log\n\nCaddy وەک ئەمە کار دەکات: $runtime\n\nهەنگاوەکان:\n١. کۆپیی یەدەگی فایلەکە\n٢. دانانی هێڵەکە\n٣. پشکنینی ڕێکخستن (caddy validate)\n٤. دووبارە بارکردنی Caddy\n٥. تاقیکردنەوەی ماڵپەڕەکە\nئەگەر هەنگاوی ٣–٥ سەرکەوتوو نەبێت، دۆخی پێشوو خۆکارانە دەگەڕێنرێتەوە.") + rotationWarn
        android.app.AlertDialog.Builder(this)
            .setTitle(t("Protokollierung für $host einschalten?", "Turn on logging for $host?", "تۆمارکردن بۆ $host هەڵبکرێت؟"))
            .setMessage(message)
            .setPositiveButton(t("Einschalten", "Turn on", "هەڵکردن")) { _, _ -> applyCaddyLog(host) }
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .show()
    }

    private fun applyCaddyLog(host: String) {
        loading = true
        progressText = t("Protokollierung wird eingeschaltet …", "Turning on logging …", "تۆمارکردن هەڵدەکرێت …")
        render()
        Thread {
            val r = runCatching { CaddyLogEnabler.run(applicationContext, "apply", host) }
            runOnUiThread {
                loading = false
                progressText = ""
                if (isFinishing || isDestroyed) return@runOnUiThread
                val res = r.getOrNull()
                when {
                    res == null -> showSimple(t("Fehlgeschlagen", "Failed", "سەرکەوتوو نەبوو"), r.exceptionOrNull()?.message ?: "?")
                    res.optBoolean("applied") -> {
                        showSimple(t("Eingeschaltet ✓", "Turned on ✓", "هەڵکرا ✓"), t(
                            "Caddy zeichnet Besuche auf $host ab jetzt auf. Die Webseite antwortet wie vorher (HTTP ${res.optInt("after")}).\nSicherung: ${res.optString("backup")}\n\nDie ersten Zahlen erscheinen nach dem nächsten Laden (↻).",
                            "Caddy now records visits to $host. The website answers as before (HTTP ${res.optInt("after")}).\nBackup: ${res.optString("backup")}\n\nFirst numbers appear after the next load (↻).", "ئێستا Caddy سەردانەکانی $host تۆمار دەکات. ماڵپەڕەکە وەک پێشوو وەڵام دەداتەوە (HTTP ${res.optInt("after")}).\nپاشەکەوتی یەدەگ: ${res.optString("backup")}\n\nیەکەم ژمارەکان دوای بارکردنی داهاتوو دەردەکەون (↻)."))
                        refresh()
                    }
                    res.optBoolean("restored") -> showSimple(t("Nicht übernommen – alter Stand wiederhergestellt", "Not applied – previous state restored", "جێبەجێ نەکرا – دۆخی پێشوو گەڕێنرایەوە"), t(
                        "Es gab ein Problem, deshalb wurde nichts geändert:\n${caddyReason(res.optString("reason"))}\n\nDeine Webseite läuft wie vorher.",
                        "There was a problem, so nothing was changed:\n${caddyReason(res.optString("reason"))}\n\nYour website runs as before.", "کێشەیەک ڕوویدا، بۆیە هیچ شتێک نەگۆڕدرا:\n${caddyReason(res.optString("reason"))}\n\nماڵپەڕەکەت وەک پێشوو کار دەکات."))
                    else -> showSimple(t("Nicht geändert", "Not changed", "نەگۆڕدرا"), res.toString(2))
                }
                render()
            }
        }.start()
    }

    private fun info(s: VisitorStats.Series) {
        val m = VisitorStats.meta(this)
        val box = card()
        box.addView(label(t("So wird gezählt", "How it is counted", "چۆن دەژمێردرێت"), TEXT, 15f, bold = true))
        box.addView(label(t(
            "Besucher = eindeutige Besucher pro Tag (IP-Adresse + Browser, nur anonymisiert ausgewertet), ohne Bots, ohne Bilder/Skripte. Woche, Monat und Jahr zeigen die Summe der Tagesbesucher (Besuche). Seitenaufrufe = alle aufgerufenen Seiten.",
            "Visitors = unique visitors per day (IP address + browser, evaluated anonymised only), without bots, images or scripts. Week, month and year show the sum of daily visitors (visits). Page views = all pages requested."
        , "سەردانکەران = سەردانکەری جیاواز لە هەر ڕۆژێکدا (ناونیشانی IP + وێبگەڕ، تەنها بە شێوەی نەناسراو شی دەکرێتەوە)، بەبێ بۆت، وێنە یان سکریپت. هەفتە، مانگ و ساڵ کۆی سەردانکەرانی ڕۆژانە پیشان دەدەن (سەردانەکان). بینینی پەڕە = هەموو ئەو پەڕانەی داواکراون."), MUTED, 12.5f).apply { setPadding(0, dp(4), 0, dp(8)) })
        fun line(a: String, b: String) = box.addView(label("$a: $b", MUTED, 12.5f))
        line(t("Webseite", "Website", "ماڵپەڕ"), s.host)
        line(t("Daten seit", "Data since", "زانیاری لە"), s.firstDay?.let {
            runCatching { DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(it)!!) }.getOrDefault(it)
        } ?: "–")
        line(t("Zuletzt geladen", "Last loaded", "دوایین بارکردن"), if (m.lastCollected > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(m.lastCollected)) else "–")
        if (m.sources.isNotEmpty()) line(t("Quelle", "Source", "سەرچاوە"), m.sources.joinToString(", ") {
            when (it) { "file" -> t("Logdateien", "log files", "فایلی تۆمار"); "docker" -> "Docker"; else -> it }
        })
        val resolved = (s.ipq["cfResolved"] ?: 0) + (s.ipq["proxyResolved"] ?: 0)
        if (resolved > 0) box.addView(label(t(
            "✓ Echte Besucher-IP hinter " + (if ((s.ipq["cfResolved"] ?: 0) > 0) "Cloudflare" else "Proxy") + " wird verwendet.",
            "✓ Real visitor IP behind " + (if ((s.ipq["cfResolved"] ?: 0) > 0) "Cloudflare" else "proxy") + " is used."
        , "✓ IP ی ڕاستەقینەی سەردانکەر لە پشت " + (if ((s.ipq["cfResolved"] ?: 0) > 0) "Cloudflare" else "پرۆکسی") + " بەکاردێت."), GREEN, 12.5f).apply { setPadding(0, dp(6), 0, 0) })
        if (s.uncertain) box.addView(label(t(
            "Hinweis: Die Logs enthalten keine Webadresse. Alle Aufrufe wurden dieser einzigen Webseite zugeordnet.",
            "Note: the logs contain no web address. All requests were assigned to this single website."
        , "تێبینی: تۆمارەکان هیچ ناونیشانێکی وێبیان تێدا نییە. هەموو داواکارییەکان دراونەتە ئەم یەک ماڵپەڕە."), YELLOW, 12.5f).apply { setPadding(0, dp(8), 0, 0) })
        if (m.limited) box.addView(label(t(
            "Die Auswertung wurde wegen Zeitlimit gekürzt. Das nächste Laden ergänzt die fehlenden Tage.",
            "Analysis was cut short by the time limit. The next load fills in the missing days."
        , "شیکردنەوەکە بەهۆی سنووری کاتەوە کورت کرایەوە. بارکردنی داهاتوو ڕۆژە کەمەکان پڕ دەکاتەوە."), YELLOW, 12.5f).apply { setPadding(0, dp(6), 0, 0) })
        box.addView(label(t(
            "Server-Logs werden meist nach einigen Wochen gelöscht. Diese App speichert die Tageszahlen dauerhaft und lädt einmal täglich im Hintergrund nach – so wachsen Monats- und Jahresvergleiche mit der Zeit.",
            "Server logs are usually deleted after a few weeks. This app stores the daily numbers permanently and reloads once a day in the background – so month and year comparisons grow over time."
        , "تۆمارەکانی سێرڤەر زۆرجار دوای چەند هەفتەیەک دەسڕدرێنەوە. ئەم ئەپە ژمارە ڕۆژانەکان بۆ هەمیشە پاشەکەوت دەکات و ڕۆژی جارێک لە پاشبنەمادا دووبارە بار دەکاتەوە – بۆیە بەراوردی مانگ و ساڵ بە تێپەڕبوونی کات زیاد دەبێت."), MUTED, 12f).apply { setPadding(0, dp(8), 0, 0) })
        content.addView(box)
    }
}
