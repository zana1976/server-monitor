package com.example.zanaservermonitor

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.zanaservermonitor.TargetChecker.Category
import com.example.zanaservermonitor.TargetChecker.Level
import com.example.zanaservermonitor.TargetChecker.Status
import java.text.DateFormat
import java.util.Date

/**
 * ZANA_MONITOR_SCREEN_V1
 * „Wie geht es meinem Server gerade?“ – aufklappbare Bereiche nach dem Designentwurf.
 * Zeigt nur, was im Scan ausgewählt wurde, plus die immer überwachten Grundwerte.
 */
class MonitorActivity : AppCompatActivity() {

    private companion object {
        val BG = Color.parseColor("#0F1B28")
        val CARD = Color.parseColor("#172636")
        val STROKE = Color.parseColor("#24384E")
        val ACCENT = Color.parseColor("#3FD3F0")
        val TEXT = Color.parseColor("#EAF3FF")
        val MUTED = Color.parseColor("#8FA3B8")
        val GREEN = Color.parseColor("#4ADE80")
        val YELLOW = Color.parseColor("#FFC107")
        val RED = Color.parseColor("#FF6B6B")
    }

    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private val expanded = mutableSetOf<String>()
    private var checking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageSettings.applySelectedLanguage(this)
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(32))
        }
        scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(content) }
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
        val last = TargetChecker.loadResult(this)
        if (last == null || System.currentTimeMillis() - last.checkedAt > 2 * 60 * 1000L) checkNow()
    }

    private fun t(de: String, en: String, ckb: String): String = Lang.pick(this, de, en, ckb)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String, color: Int = TEXT, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.12f)
    }

    private fun card(stroke: Int = STROKE) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(CARD); setStroke(dp(1), stroke) }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10) }
    }

    private fun button(text: String, primary: Boolean = true, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 15f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (primary) Color.parseColor("#06202A") else ACCENT)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            if (primary) setColor(ACCENT) else { setColor(Color.TRANSPARENT); setStroke(dp(1), ACCENT) }
        }
        setPadding(dp(16), dp(13), dp(16), dp(13))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12) }
        setOnClickListener { onClick() }
    }

    private fun color(l: Level) = when (l) { Level.OK -> GREEN; Level.WARN -> YELLOW; Level.PROBLEM -> RED; Level.UNKNOWN -> MUTED }

    private fun worst(list: List<Status>): Level = when {
        list.any { it.level == Level.PROBLEM } -> Level.PROBLEM
        list.any { it.level == Level.WARN } -> Level.WARN
        list.isEmpty() || list.all { it.level == Level.UNKNOWN } -> Level.UNKNOWN
        else -> Level.OK
    }

    private fun time(ms: Long) = if (ms <= 0) "–" else Lang.dateTime(this, ms)

    // ---------- Aufbau ----------

    private fun checkNow() {
        if (checking) return
        checking = true
        render()
        Thread {
            runCatching { MonitorRunner.runOnce(applicationContext) }
            runOnUiThread {
                checking = false
                if (!isFinishing && !isDestroyed) render()
            }
        }.start()
    }

    private fun render() {
        val y = scroll.scrollY
        content.removeAllViews()
        header()
        val stored = SshCredentialVault.load(this)
        if (stored == null) {
            content.addView(card().apply {
                addView(label(t("Noch kein Server eingerichtet.", "No server set up yet.", "هێشتا هیچ سێرڤەرێک دانەمەزراوە."), TEXT, 15f))
                addView(label(t("Richte ihn über die Kachel „Internet“ oder „Lokal“ ein.", "Set it up with the \"Internet\" or \"Local\" tile.", "بە کاشی «ئینتەرنێت» یان «ناوخۆیی» دایبمەزرێنە."), MUTED, 13f))
            })
            content.addView(button(t("Server einrichten", "Set up server", "دامەزراندنی سێرڤەر")) {
                startActivity(Intent(this, ServerSetupActivity::class.java))
            })
            return
        }
        val result = TargetChecker.loadResult(this)
        val st = result?.statuses.orEmpty()
        statusCard(result)
        visitorsCard()
        backgroundSection(result)
        section("security", t("Sicherheit", "Security", "ئاسایش"), t("SSH · Fail2ban", "SSH · Fail2ban", "SSH · Fail2ban"),
            st.filter { it.category == Category.SECURITY })
        section("health", t("Systemgesundheit", "System health", "تەندروستیی سیستەم"), t("Auslastung · Temperatur · Dienste", "Load · temperature · services", "بار · پلەی گەرمی · خزمەتگوزارییەکان"),
            st.filter { it.category == Category.HEALTH })
        section("services", t("Dienste", "Services", "خزمەتگوزارییەکان"), t("Docker-Container · Systemdienste", "Docker containers · system services", "کۆنتەینەرەکانی Docker · خزمەتگوزارییەکانی سیستەم"),
            st.filter { it.category == Category.CONTAINER || it.category == Category.SERVICE })
        section("storage", t("Speicher", "Storage", "شوێنی هەڵگرتن"), t("Festplatten · Ordner", "Disks · folders", "دیسکەکان · فۆڵدەرەکان"),
            st.filter { it.category == Category.DISK || it.category == Category.FOLDER })
        section("web", t("Webseiten & Hosts", "Websites & hosts", "ماڵپەڕ و هۆستەکان"), t("Online / offline · Zertifikate", "Online / offline · certificates", "سەرهێڵ / دەرهێڵ · بڕوانامەکان"),
            st.filter { it.category == Category.WEBSITE || it.category == Category.CERT || it.category == Category.HOST },
            emptyHint = t(
                "Hier stehen deine Webseiten und Geräte. Was der Scan nicht findet, fügst du unten selbst hinzu.",
                "Your websites and devices appear here. Add whatever the scan doesn't find below."
            , "ماڵپەڕ و ئامێرەکانت لێرە دەردەکەون. ئەوەی پشکنینەکە نایدۆزێتەوە لە خوارەوە زیادی بکە.")) { body ->
            body.addView(button(t("+ Webseite oder Host hinzufügen", "+ Add website or host", "+ زیادکردنی ماڵپەڕ یان هۆست")) {
                ManualTargetDialog.show(this) { target ->
                    if (MonitorTargets.addManual(this, stored.host, target)) {
                        Toast.makeText(this, t("Hinzugefügt – wird geprüft", "Added – checking", "زیادکرا – دەپشکنرێت"), Toast.LENGTH_SHORT).show()
                        checkNow()
                    } else Toast.makeText(this, t("Ist schon in der Liste", "Already in the list", "پێشتر لە لیستەکەدایە"), Toast.LENGTH_SHORT).show()
                }
            })
            body.addView(label(t("Lange tippen auf einen selbst hinzugefügten Eintrag entfernt ihn.",
                "Long-press a manually added entry to remove it.", "بۆ لابردنی بڕگەیەکی دەستی زیادکراو، پەنجەی لەسەر ڕابگرە."), MUTED, 12f).apply { setPadding(0, dp(8), 0, 0) })
            val urls = MonitorTargets.load(this, stored.host)?.targets.orEmpty()
                .filter { it.type == MonitorTargets.Type.WEBSITE && it.monitor }.map { it.id }
            if (urls.isNotEmpty()) body.addView(button(t("📊 Besucherstatistik", "📊 Visitor statistics", "📊 ئاماری سەردانکەران"), primary = false) {
                startActivity(Intent(this, VisitorStatsActivity::class.java))
            })
        }
        notificationSection()
        diagnosticsSection(stored, result)
        content.addView(button(t("Auswahl bearbeiten", "Edit selection", "دەستکاریکردنی هەڵبژاردن"), primary = false) {
            startActivity(Intent(this, ServerSetupActivity::class.java).putExtra(EXTRA_SETUP_MODE, SETUP_MODE_SELECTION))
        })
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun header() {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        h.addView(label("←", TEXT, 24f).apply {
            setPadding(dp(4), 0, dp(16), 0); setOnClickListener { finish() }
            contentDescription = t("Zurück", "Back", "گەڕانەوە")
        })
        h.addView(label(t("Monitor", "Monitor", "چاودێری"), TEXT, 22f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        h.addView(label(t("⚙ Auswahl", "⚙ Selection", "⚙ هەڵبژاردن"), ACCENT, 14f).apply {
            setPadding(dp(10), dp(6), dp(4), dp(6))
            setOnClickListener {
                startActivity(Intent(this@MonitorActivity, ServerSetupActivity::class.java)
                    .putExtra(EXTRA_SETUP_MODE, SETUP_MODE_SELECTION))
            }
        })
        content.addView(h)
    }

    private fun statusCard(r: TargetChecker.Result?) {
        val box = card()
        val settings = MonitorSettings.load(this)
        val head = Explain.serverHeadline(this, r, t("Server", "Server", "سێرڤەر"))
        val (text, col) = when {
            checking && r == null -> t("● Wird geprüft …", "● Checking …", "● دەپشکنرێت …") to YELLOW
            else -> head.text to when (head.tone) {
                Explain.Tone.OK -> GREEN; Explain.Tone.WARN -> YELLOW; Explain.Tone.BAD -> RED; Explain.Tone.GREY -> MUTED
            }
        }
        box.addView(label(text + if (head.info != null) "  ${Explain.MARK}" else "", col, 19f, bold = true).apply {
            head.info?.let { info -> setOnClickListener { Explain.show(this@MonitorActivity, t("Server", "Server", "سێرڤەر"), info) } }
        })
        val sub = buildString {
            if (r != null) append(t("Zuletzt geprüft: ", "Last checked: ", "دوایین پشکنین: ")).append(time(r.checkedAt))
            if (r?.online == true && r.via.isNotBlank()) append("  ·  ").append(t("über ", "via ", "لە ڕێگەی ")).append(r.via)
        }
        if (sub.isNotBlank()) box.addView(label(sub, MUTED, 13f))
        if (r != null && r.error.isNotBlank()) box.addView(label(r.error, YELLOW, 13f).apply { setPadding(0, dp(4), 0, 0) })
        if (checking) box.addView(ProgressBar(this).apply { isIndeterminate = true; setPadding(0, dp(8), 0, 0) })
        else box.addView(button(t("Jetzt prüfen", "Check now", "ئێستا بپشکنە")) { checkNow() })
        content.addView(box)
    }

    /** Eigene Karte für die Besucherstatistik mit den Zahlen von heute und dieser Woche. */
    private fun visitorsCard() {
        val hosts = VisitorStats.hosts(this)
        val box = card(ACCENT)
        box.isClickable = true
        box.setOnClickListener { startActivity(Intent(this, VisitorStatsActivity::class.java)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(t("📊 Besucherstatistik", "📊 Visitor statistics", "📊 ئاماری سەردانکەران"), TEXT, 16f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(label("›", ACCENT, 22f))
        box.addView(head)
        if (hosts.isEmpty()) {
            box.addView(label(t("Noch keine Webseite ausgewählt", "No website selected yet", "هێشتا هیچ ماڵپەڕێک هەڵنەبژێردراوە"), MUTED, 13f))
        } else {
            val s = VisitorStats.load(this, hosts.first())
            val today = VisitorStats.key(java.util.Calendar.getInstance())
            val todayV = s.days[today]?.visitors
            val week = (0 until 7).mapNotNull { i ->
                val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -i) }
                s.days[VisitorStats.key(c)]?.visitors
            }
            box.addView(label(hosts.first() + if (hosts.size > 1) t("  (+${hosts.size - 1} weitere)", "  (+${hosts.size - 1} more)", "  (+${hosts.size - 1} ی تر)") else "", MUTED, 13f))
            box.addView(label(
                if (s.days.isEmpty()) t("Noch keine Daten – antippen zum Laden", "No data yet – tap to load", "هێشتا هیچ زانیارییەک نییە – دەست لێ بدە بۆ بارکردن")
                else t("Heute ${todayV ?: "–"} · letzte 7 Tage ${if (week.isEmpty()) "–" else week.sum().toString()} Besuche",
                    "Today ${todayV ?: "–"} · last 7 days ${if (week.isEmpty()) "–" else week.sum().toString()} visits", "ئەمڕۆ ${todayV ?: "–"} · ٧ ڕۆژی ڕابردوو ${if (week.isEmpty()) "–" else week.sum().toString()} سەردان"),
                TEXT, 14f
            ).apply { setPadding(0, dp(4), 0, 0) })
        }
        content.addView(box)
    }

    private fun row(body: LinearLayout, s: Status) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("●", color(s.level), 14f).apply { setPadding(0, 0, dp(10), 0) })
        top.addView(label(s.title + if (s.main) t("  (Hauptseite)", "  (main)", "  (سەرەکی)") else "", TEXT, 15f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (s.notify) top.addView(label("🔔", MUTED, 12f))
        // ZANA_EXPLAIN_V1: rote/gelbe Zeilen erklären
        val info = Explain.forStatus(this, s)
        if (info != null) {
            top.addView(label(Explain.MARK, color(s.level), 20f, bold = true).apply {
                setPadding(dp(10), 0, dp(2), 0)
                contentDescription = t("Erklärung", "Explanation", "ڕوونکردنەوە")
            })
            line.setOnClickListener { Explain.show(this, s.title, info) }
        }
        line.addView(top)
        line.addView(label(s.detail, MUTED, 13f).apply { setPadding(dp(24), dp(2), 0, 0) })
        // Selbst hinzugefügte Einträge per langem Tippen entfernen.
        val stored = SshCredentialVault.load(this)
        val target = stored?.let { MonitorTargets.load(this, it.host)?.targets?.firstOrNull { t -> t.key == s.key } }
        if (stored != null && target?.manual == true) line.setOnLongClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle(t("Entfernen?", "Remove?", "لاببرێت؟"))
                .setMessage(target.name)
                .setPositiveButton(t("Entfernen", "Remove", "لابردن")) { _, _ ->
                    MonitorTargets.remove(this, stored.host, target.key)
                    checkNow()
                }
                .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
                .show()
            true
        }
        if (s.percent in 0..100 && (s.category == Category.DISK || s.key == "CPU" || s.key == "RAM")) {
            line.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; progress = s.percent
                progressDrawable = getDrawable(R.drawable.sm_progress)
                progressTintList = android.content.res.ColorStateList.valueOf(
                    if (s.level == Level.OK) (if (s.key == "RAM") Color.parseColor("#A78BFA") else ACCENT) else color(s.level))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(7))
                    .apply { topMargin = dp(6); marginStart = dp(24) }
            })
        }
        body.addView(line)
    }

    private fun collapsible(id: String, title: String, subtitle: String, level: Level?, fill: (LinearLayout) -> Unit) {
        val box = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(title, TEXT, 16f, bold = true))
        texts.addView(label(subtitle, MUTED, 12f))
        head.addView(texts)
        if (level != null) head.addView(label("●", color(level), 16f).apply { setPadding(dp(8), 0, dp(10), 0) })
        val open = id in expanded
        head.addView(label(if (open) "▴" else "▾", MUTED, 18f))
        box.addView(head)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (open) View.VISIBLE else View.GONE }
        if (open) fill(body)
        box.addView(body)
        head.setOnClickListener {
            if (id in expanded) expanded.remove(id) else expanded.add(id)
            render()
        }
        content.addView(box)
    }

    private fun section(
        id: String, title: String, subtitle: String, items: List<Status>,
        emptyHint: String? = null, extra: ((LinearLayout) -> Unit)? = null
    ) {
        val problems = items.count { it.level == Level.PROBLEM || it.level == Level.WARN }
        val sub = when {
            items.isEmpty() -> t("Nichts ausgewählt oder noch keine Daten", "Nothing selected or no data yet", "هێشتا هیچ شتێک هەڵنەبژێردراوە یان هیچ زانیارییەک نییە")
            problems > 0 -> t("$problems von ${items.size} mit Problem", "$problems of ${items.size} with issues", "$problems لە ${items.size} کێشەیان هەیە")
            else -> subtitle
        }
        collapsible(id, title, sub, if (items.isEmpty()) null else worst(items)) { body ->
            if (items.isEmpty()) body.addView(label(emptyHint ?: t(
                "Über „⚙ Auswahl“ legst du fest, was hier beobachtet wird.",
                "Use \"⚙ Selection\" to choose what is watched here.", "بە «⚙ هەڵبژاردن» دیاری بکە چی لێرە چاودێری بکرێت."), MUTED, 13f).apply { setPadding(0, dp(8), 0, 0) })
            items.forEach { row(body, it) }
            extra?.invoke(body)
        }
    }

    private fun backgroundSection(r: TargetChecker.Result?) {
        val h = MonitorRunner.health(this)
        val active = h.lastRun > 0 && System.currentTimeMillis() - h.lastRun < 35 * 60 * 1000L
        collapsible("background", t("Hintergrundmonitor", "Background monitor", "چاودێریی پاشبنەما"),
            (if (active) t("Aktiv", "Active", "چالاکە") else t("Lange nicht gelaufen", "Not run recently", "لەم دواییانەدا کاری نەکردووە")) +
                "  ·  " + t("zuletzt ", "last ", "دوایین ") + time(h.lastRun),
            if (active) Level.OK else Level.WARN) { body ->
            fun line(a: String, b: String) = body.addView(label("$a: $b", MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
            line(t("Prüft automatisch", "Checks automatically", "خۆکارانە دەپشکنێت"), t("etwa alle 15 Minuten", "about every 15 minutes", "نزیکەی هەموو ١٥ خولەک جارێک"))
            line(t("Letzter Lauf", "Last run", "دوایین جار کارکردن"), time(h.lastRun))
            line(t("Zuletzt erreichbar", "Last reachable", "دوایین جار بەردەست"), time(h.lastSuccess))
            line(t("Weg", "Route", "ڕێگە"), r?.via?.ifBlank { "–" } ?: "–")
            line(t("Läufe gesamt", "Total runs", "کۆی کارکردنەکان"), h.runs.toString())
            if (h.lastError.isNotBlank()) line(t("Letzter Hinweis", "Last note", "دوایین تێبینی"), h.lastError)
            body.addView(label(t(
                "Android kann die Prüfung im Energiesparmodus verzögern. Für zuverlässige Meldungen die App in den Akku-Einstellungen von der Optimierung ausnehmen.",
                "Android may delay checks in battery saver mode. For reliable alerts, exclude the app from battery optimization."
            , "ئەندرۆید لەوانەیە لە دۆخی پاشەکەوتکردنی پاتریدا پشکنینەکان دوابخات. بۆ ئاگادارکردنەوەی متمانەپێکراو، ئەپەکە لە باشکردنی پاتری دەربهێنە."), MUTED, 12f).apply { setPadding(0, dp(10), 0, 0) })
        }
    }

    private fun notificationSection() {
        val s = MonitorSettings.load(this)
        collapsible("notify", t("Benachrichtigungen", "Notifications", "ئاگادارکردنەوەکان"),
            if (s.notificationsEnabled) t("An · Warnwerte und Meldungen", "On · thresholds and alerts", "هەڵکراوە · سنوورەکان و ئاگادارکردنەوەکان") else t("Aus", "Off", "کوژاوەتەوە"),
            null) { body ->
            fun switch(text: String, value: Boolean) = Switch(this).apply {
                this.text = text; isChecked = value; setTextColor(TEXT); textSize = 14f
                setPadding(0, dp(6), 0, dp(6))
            }
            fun number(text: String, value: Int): EditText {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
                row.addView(label(text, TEXT, 14f).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
                val e = EditText(this).apply {
                    setText(value.toString()); inputType = InputType.TYPE_CLASS_NUMBER; setTextColor(TEXT)
                    gravity = Gravity.END; minEms = 3; textSize = 15f
                }
                row.addView(e)
                body.addView(row)
                return e
            }
            val enabled = switch(t("Benachrichtigungen an", "Notifications on", "ئاگادارکردنەوە هەڵکراوە"), s.notificationsEnabled).also { body.addView(it) }
            body.addView(label(t("Warnwerte", "Thresholds", "سنوورەکان"), MUTED, 13f, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            val diskWarn = number(t("Speicher: Warnung ab %", "Storage: warn at %", "شوێنی هەڵگرتن: ئاگاداری لە %"), s.diskWarn)
            val diskCrit = number(t("Speicher: kritisch ab %", "Storage: critical at %", "شوێنی هەڵگرتن: مەترسیدار لە %"), s.diskCritical)
            val temp = number(t("CPU-Temperatur: Warnung ab °C", "CPU temperature: warn at °C", "پلەی گەرمیی CPU: ئاگاداری لە °C"), s.tempWarn)
            val offline = number(t("Offline melden nach … Prüfungen", "Report offline after … checks", "دەرهێڵ ڕابگەیەنە دوای … پشکنین"), s.offlineAfter)
            val cert = number(t("Zertifikat: Warnung … Tage vorher", "Certificate: warn … days before", "بڕوانامە: ئاگاداری … ڕۆژ پێشتر"), s.certDays)
            body.addView(label(t("Meldungen", "Alerts", "ئاگادارکردنەوەکان"), MUTED, 13f, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            val server = switch(t("Server nicht erreichbar / wieder da", "Server unreachable / back", "سێرڤەر بەردەست نییە / گەڕایەوە"), s.notifyServer).also { body.addView(it) }
            val system = switch(t("Temperatur und fehlgeschlagene Dienste", "Temperature and failed services", "پلەی گەرمی و خزمەتگوزارییە شکستخواردووەکان"), s.notifySystem).also { body.addView(it) }
            val security = switch(t("Fail2ban ausgefallen", "Fail2ban down", "Fail2ban وەستاوە"), s.notifySecurity).also { body.addView(it) }
            val bans = switch(t("Neue gesperrte IPs (normal, eher aus lassen)", "New banned IPs (normal, better off)", "IP ی نوێی قەدەغەکراو (ئاساییە، باشترە کوژاوە بێت)"), s.notifyBans).also { body.addView(it) }
            val certs = switch(t("HTTPS-Zertifikat läuft ab", "HTTPS certificate expiring", "بڕوانامەی HTTPS خەریکە بەسەر دەچێت"), s.notifyCertificates).also { body.addView(it) }
            body.addView(label(t(
                "Für Webseiten, Container, Dienste, Festplatten und Ordner legst du in der Auswahl pro Eintrag fest, ob er meldet (🔔). Mehrere Probleme kommen gebündelt in einer Nachricht, dazu eine Entwarnung, wenn alles wieder läuft.",
                "For websites, containers, services, disks and folders you choose per entry in the selection whether it notifies (🔔). Several problems arrive bundled in one message, plus an all-clear when everything works again."
            , "بۆ ماڵپەڕ، کۆنتەینەر، خزمەتگوزاری، دیسک و فۆڵدەرەکان لە هەڵبژاردندا بۆ هەر بڕگەیەک دیاری دەکەیت کە ئاگادارت بکاتەوە یان نا (🔔). چەند کێشەیەک پێکەوە لە یەک نامەدا دێن، لەگەڵ نامەیەکی ئاسوودەیی کاتێک هەموو شتێک دووبارە کار دەکات."), MUTED, 12f).apply { setPadding(0, dp(10), 0, 0) })
            body.addView(button(t("Speichern", "Save", "پاشەکەوتکردن")) {
                fun v(e: EditText, d: Int) = e.text.toString().trim().toIntOrNull() ?: d
                MonitorSettings.save(this, MonitorSettings(
                    enabled.isChecked, v(diskWarn, s.diskWarn), v(diskCrit, s.diskCritical), v(temp, s.tempWarn),
                    v(offline, s.offlineAfter), v(cert, s.certDays), server.isChecked, system.isChecked,
                    security.isChecked, bans.isChecked, certs.isChecked
                ))
                Toast.makeText(this, t("Gespeichert", "Saved", "پاشەکەوت کرا"), Toast.LENGTH_SHORT).show()
                render()
            })
            body.addView(button(t("Test-Benachrichtigung senden", "Send test notification", "ناردنی ئاگادارکردنەوەی تاقیکاری"), primary = false) {
                MonitorAlerts.sendTest(this)
            })
        }
    }

    private fun diagnosticsSection(stored: SshCredentialVault.Stored, r: TargetChecker.Result?) {
        collapsible("diag", t("App-Diagnose", "App diagnostics", "دەستنیشانکردنی ئەپ"), t("Technische Details", "Technical details", "وردەکاریی تەکنیکی"), null) { body ->
            fun line(a: String, b: String) = body.addView(label("$a: $b", MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
            val version = runCatching {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0).versionName
            }.getOrNull() ?: "?"
            line(t("App-Version", "App version", "وەشانی ئەپ"), version)
            line(t("SSH-Zugang", "SSH access", "دەستگەیشتنی SSH"), "${stored.user}@${stored.host}:${stored.port}")
            line(t("Heimnetz-Weg", "Home network route", "ڕێگەی تۆڕی ماڵەوە"), stored.localHost.ifBlank { "–" })
            line(t("Anmeldung", "Login", "چوونەژوورەوە"), if (stored.usesKey) t("App-Schlüssel", "App key", "کلیلی ئەپ") else t("Passwort", "Password", "وشەی نهێنی"))
            line(t("Fingerabdruck", "Fingerprint", "پەنجەمۆر"), stored.hostFingerprint)
            line(t("Zana-API (optional)", "Zana API (optional)", "Zana API (ئارەزوومەندانە)"), r?.apiUrl?.ifBlank { t("nicht vorhanden", "not present", "بوونی نییە") } ?: "–")
            line(t("Aufeinanderfolgende Fehlversuche", "Consecutive failures", "شکستە لەدوای یەکەکان"), (r?.failures ?: 0).toString())
            if (!r?.error.isNullOrBlank()) line(t("Letzter Hinweis", "Last note", "دوایین تێبینی"), r!!.error)
        }
    }
}
