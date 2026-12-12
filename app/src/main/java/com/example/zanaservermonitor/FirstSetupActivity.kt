package com.example.zanaservermonitor

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

/**
 * ZANA_FIRST_SETUP_V2: Ersteinrichtung als Checkliste.
 *
 * Baut nichts doppelt: Jeder Schritt öffnet den vorhandenen Assistenten
 * (Internet, Lokal, Auswahl, Besucherstatistik) und zeigt danach, ob er erledigt ist.
 * Universell – kein Tailscale-Zwang, keine Zana-API.
 */
class FirstSetupActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ZanaFirstSetup"
        private const val PREF = "zana_first_setup_v2"
        private const val KEY_AUTOSTART_SHOWN = "autostart_shown"
        private const val KEY_SKIP_LOCAL = "skip_local"
        private const val KEY_SKIP_VISITORS = "skip_visitors"
        private const val KEY_PROBE_OK_AT = "probe_ok_at"
        private const val KEY_PROBE_INFO = "probe_info"
        private const val KEY_PROBE_HOST = "probe_host"

        /** Diese Einstellungen überleben „Alles zurücksetzen“ (Sprache der App). */
        private val KEEP_PREFS = setOf("zana_app_language")

        private val BG = Color.parseColor("#0F1B28")
        private val CARD = Color.parseColor("#172636")
        private val STROKE = Color.parseColor("#24384E")
        private val ACCENT = Color.parseColor("#3FD3F0")
        private val TEXT = Color.parseColor("#EAF3FF")
        private val MUTED = Color.parseColor("#8FA3B8")
        private val GREEN = Color.parseColor("#4ADE80")
        private val YELLOW = Color.parseColor("#FFC107")
        private val RED = Color.parseColor("#FF6B6B")

        private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

        /**
         * Beim ersten App-Start ohne eingerichteten Server einmal automatisch öffnen.
         * Gibt true zurück, wenn die Checkliste gestartet wurde.
         */
        fun startIfNeeded(activity: android.app.Activity): Boolean {
            if (SshCredentialVault.load(activity) != null) return false
            val p = prefs(activity)
            if (p.getBoolean(KEY_AUTOSTART_SHOWN, false)) return false
            p.edit().putBoolean(KEY_AUTOSTART_SHOWN, true).apply()
            activity.startActivity(Intent(activity, FirstSetupActivity::class.java))
            return true
        }
    }

    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var probeRunning = false
    private var resetRunning = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) openNotificationSettings()
            render()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageSettings.applySelectedLanguage(this)
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(48))
        }
        scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(content)
        }
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        MonitorAlerts.ensureChannel(this)
    }

    override fun onResume() {
        super.onResume()
        // Nach Rückkehr aus einem Assistenten oder den Android-Einstellungen neu bewerten.
        render()
    }

    // ---------- Hilfen ----------

    private fun t(de: String, en: String, ckb: String): String = Lang.pick(this, de, en, ckb)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun ui(block: () -> Unit) = runOnUiThread { if (!isFinishing && !isDestroyed) block() }

    private fun label(text: String, color: Int = TEXT, size: Float = 15f, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    private fun card(stroke: Int = STROKE): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(CARD)
            setStroke(dp(1), stroke)
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
    }

    private fun button(text: String, primary: Boolean = true, color: Int = ACCENT, onClick: () -> Unit) =
        TextView(this).apply {
            this.text = text
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (primary) Color.parseColor("#06202A") else color)
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                if (primary) setColor(color) else { setColor(Color.TRANSPARENT); setStroke(dp(1), color) }
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener { onClick() }
        }

    private enum class State { DONE, OPEN, OPTIONAL, LOCKED, NOT_NEEDED }

    /** Eine Zeile der Checkliste. */
    private fun step(number: Int, title: String, state: State, detail: String, build: (LinearLayout) -> Unit = {}) {
        val (icon, color) = when (state) {
            State.DONE -> "✅" to GREEN
            State.OPEN -> "⚪" to YELLOW
            State.OPTIONAL -> "⚪" to MUTED
            State.LOCKED -> "🔒" to MUTED
            State.NOT_NEEDED -> "➖" to MUTED
        }
        val box = card(if (state == State.OPEN) Color.parseColor("#5A4A1A") else STROKE)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(label(icon, color, 18f).apply { setPadding(0, 0, dp(10), 0) })
        head.addView(label("$number. $title", TEXT, 16f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        box.addView(head)
        box.addView(label(detail, MUTED, 14f).apply { setPadding(0, dp(6), 0, 0) })
        if (state != State.LOCKED) build(box)
        content.addView(box)
    }

    private fun open(mode: String? = null) {
        startActivity(Intent(this, ServerSetupActivity::class.java).apply {
            if (mode != null) putExtra(EXTRA_SETUP_MODE, mode)
        })
    }

    // ---------- Zustand ----------

    private fun notificationsOk(): Boolean {
        val permission = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permission && NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    private fun batteryOk(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun isAppInstalled(pkg: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    // ---------- Anzeige ----------

    private fun render() {
        val y = scroll.scrollY
        content.removeAllViews()
        val p = prefs(this)
        val stored = SshCredentialVault.load(this)
        val hasServer = stored != null
        val host = stored?.host.orEmpty()
        val snapshot = if (hasServer) MonitorTargets.load(this, host) else null
        val selectionDone = snapshot != null
        val notifyDone = notificationsOk() && batteryOk()
        val probeDone = hasServer && p.getLong(KEY_PROBE_OK_AT, 0L) > 0L && p.getString(KEY_PROBE_HOST, "") == host

        // Kopf
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        header.addView(TextView(this).apply {
            text = "←"
            textSize = 24f
            setTextColor(TEXT)
            setPadding(dp(4), 0, dp(16), 0)
            contentDescription = t("Zurück", "Back", "گەڕانەوە")
            setOnClickListener { finish() }
        })
        header.addView(label(t("Ersteinrichtung", "First setup", "دامەزراندنی سەرەتایی"), TEXT, 21f, bold = true))
        content.addView(header)

        val required = listOf(hasServer, selectionDone, notifyDone, probeDone)
        val doneCount = required.count { it }
        content.addView(label(
            t("Schritt für Schritt zu deinem Server. Pflicht: $doneCount von ${required.size} erledigt.",
                "Step by step to your server. Required: $doneCount of ${required.size} done.", "هەنگاو بە هەنگاو بەرەو سێرڤەرەکەت. پێویست: $doneCount لە ${required.size} تەواو بوون."),
            MUTED, 14f
        ).apply { setPadding(0, 0, 0, dp(6)) })
        content.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = required.size
            progress = doneCount
            progressTintList = android.content.res.ColorStateList.valueOf(if (doneCount == required.size) GREEN else ACCENT)
        })

        // 1. Internet
        var n = 0
        step(++n, t("Zugang zum Server (Internet)", "Server access (internet)", "دەستگەیشتن بە سێرڤەر (ئینتەرنێت)"),
            if (hasServer) State.DONE else State.OPEN,
            if (hasServer) t("${stored!!.user}@${stored.host}" + if (stored.usesKey) " · App-Schlüssel" else " · Passwort",
                "${stored!!.user}@${stored.host}" + if (stored.usesKey) " · app key" else " · password", "${stored!!.user}@${stored.host}" + if (stored.usesKey) " · کلیلی ئەپ" else " · وشەی نهێنی")
            else t("Adresse, Benutzer und Passwort deines Servers eingeben. Die App prüft den Fingerabdruck und richtet einen eigenen Schlüssel ein.",
                "Enter your server's address, user and password. The app checks the fingerprint and sets up its own key.", "ناونیشان، بەکارهێنەر و وشەی نهێنیی سێرڤەرەکەت بنووسە. ئەپەکە پەنجەمۆرەکە دەپشکنێت و کلیلێکی تایبەت بە خۆی دادەمەزرێنێت.")
        ) { box ->
            box.addView(button(if (hasServer) t("Ändern", "Change", "گۆڕین") else t("Einrichten", "Set up", "دامەزراندن"), primary = !hasServer) { open() })
        }

        // 2. Lokal (optional)
        val localDone = stored?.localHost?.isNotBlank() == true
        val localSkipped = p.getBoolean(KEY_SKIP_LOCAL, false)
        step(++n, t("Heimnetz (Lokal) – optional", "Home network (local) – optional", "تۆڕی ماڵەوە (ناوخۆیی) – ئارەزوومەندانە"),
            when { !hasServer -> State.LOCKED; localDone -> State.DONE; localSkipped -> State.NOT_NEEDED; else -> State.OPTIONAL },
            when {
                !hasServer -> t("Zuerst Schritt 1.", "Do step 1 first.", "سەرەتا هەنگاوی ١ تەواو بکە.")
                localDone -> t("Zu Hause über ${stored!!.localHost}.", "At home via ${stored!!.localHost}.", "لە ماڵەوە لە ڕێگەی ${stored!!.localHost}.")
                localSkipped -> t("Übersprungen. Du kannst es jederzeit nachholen.", "Skipped. You can do it any time.", "تێپەڕێنرا. هەر کاتێک بتەوێت دەتوانیت ئەنجامی بدەیت.")
                else -> t("Zu Hause schneller und auch ohne Internet: derselbe Server über das Heimnetz.",
                    "Faster at home and without internet: the same server via your home network.", "لە ماڵەوە خێراترە و بێ ئینتەرنێتیش کار دەکات: هەمان سێرڤەر لە ڕێگەی تۆڕی ماڵەوە.")
            }
        ) { box ->
            box.addView(button(if (localDone) t("Ändern", "Change", "گۆڕین") else t("Einrichten", "Set up", "دامەزراندن"), primary = false) {
                open(SETUP_MODE_LOCAL)
            })
            if (!localDone) box.addView(button(
                if (localSkipped) t("Doch anzeigen", "Show again", "دووبارە پیشانی بدە") else t("Überspringen", "Skip", "تێپەڕاندن"), primary = false, color = MUTED
            ) {
                p.edit().putBoolean(KEY_SKIP_LOCAL, !localSkipped).apply()
                render()
            })
        }

        // 3. Fernzugriff – nur wenn auf dem Server ein Programm gefunden wurde
        val remote = if (hasServer) RemoteAccessDetector.load(this) else emptyList()
        if (remote.isNotEmpty()) {
            val withApp = remote.filter { it.kind.phonePackage != null }
            val missing = withApp.filter { !isAppInstalled(it.kind.phonePackage!!) }
            step(++n, t("Fernzugriff", "Remote access", "دەستگەیشتن لە دوورەوە"),
                if (missing.isEmpty()) State.DONE else State.OPTIONAL,
                t("Auf dem Server gefunden: ${remote.joinToString { it.kind.label }}.",
                    "Found on the server: ${remote.joinToString { it.kind.label }}.", "لەسەر سێرڤەرەکە دۆزرایەوە: ${remote.joinToString { it.kind.label }}.") + "\n" +
                    if (missing.isEmpty()) t("Die passende App ist auf diesem Handy installiert.", "The matching app is installed on this phone.", "ئەپی گونجاو لەسەر ئەم مۆبایلە دامەزراوە.")
                    else t("Noch nicht auf dem Handy: ${missing.joinToString { it.kind.label }}. Die Anleitung zeigt Installation, Anmeldung und DNS-Einstellung.",
                        "Not yet on this phone: ${missing.joinToString { it.kind.label }}. The guide shows install, login and DNS setting.", "هێشتا لەسەر ئەم مۆبایلە نییە: ${missing.joinToString { it.kind.label }}. ڕێنماییەکە دامەزراندن، چوونەژوورەوە و ڕێکخستنی DNS پیشان دەدات.")
            ) { box ->
                box.addView(button(t("Anleitung öffnen", "Open guide", "کردنەوەی ڕێنمایی"), primary = false) { open() })
            }
        }

        // 4. Auswahl
        val count = snapshot?.targets?.size ?: 0
        step(++n, t("Was beobachten", "What to watch", "چی چاودێری بکرێت"),
            when { !hasServer -> State.LOCKED; selectionDone -> State.DONE; else -> State.OPEN },
            when {
                !hasServer -> t("Zuerst Schritt 1.", "Do step 1 first.", "سەرەتا هەنگاوی ١ تەواو بکە.")
                selectionDone -> t("$count Einträge werden beobachtet.", "$count items are being watched.", "چاودێریی $count بڕگە دەکرێت.")
                else -> t("Server scannen und auswählen, was beobachtet und gemeldet wird.",
                    "Scan the server and choose what is watched and reported.", "سێرڤەرەکە بپشکنە و هەڵیبژێرە چی چاودێری بکرێت و ئاگادار بکرێیتەوە.")
            }
        ) { box ->
            box.addView(button(if (selectionDone) t("Auswahl ändern", "Change selection", "گۆڕینی هەڵبژاردن") else t("Scannen und auswählen", "Scan and choose", "پشکنین و هەڵبژاردن"),
                primary = !selectionDone) {
                if (selectionDone) open(SETUP_MODE_SELECTION) else open()
            })
        }

        // 5. Benachrichtigungen + Akku
        val notifOk = notificationsOk()
        val batOk = batteryOk()
        step(++n, t("Benachrichtigungen", "Notifications", "ئاگادارکردنەوەکان"),
            if (notifOk && batOk) State.DONE else State.OPEN,
            (if (notifOk) t("✓ Benachrichtigungen erlaubt", "✓ Notifications allowed", "✓ ئاگادارکردنەوە ڕێگەپێدراوە")
            else t("✗ Benachrichtigungen nicht erlaubt – ohne sie bekommst du keine Warnungen.",
                "✗ Notifications not allowed – without them you get no alerts.", "✗ ئاگادارکردنەوە ڕێگەپێنەدراوە – بەبێ ئەوە هیچ ئاگادارییەک وەرناگریت.")) + "\n" +
                (if (batOk) t("✓ Akku-Optimierung aus – Prüfung alle 15 Minuten läuft im Hintergrund",
                    "✓ Battery optimisation off – check every 15 minutes runs in the background", "✓ باشکردنی پاتری کوژاوەتەوە – پشکنین هەموو ١٥ خولەک جارێک لە پاشبنەمادا کار دەکات")
                else t("✗ Akku-Optimierung an – Android kann die Hintergrund-Prüfung verzögern oder stoppen.",
                    "✗ Battery optimisation on – Android may delay or stop the background check.", "✗ باشکردنی پاتری هەڵکراوە – ئەندرۆید لەوانەیە پشکنینی پاشبنەما دوابخات یان ڕایبگرێت."))
        ) { box ->
            if (!notifOk) box.addView(button(t("Benachrichtigungen erlauben", "Allow notifications", "ڕێگەدان بە ئاگادارکردنەوە")) { askNotifications() })
            if (!batOk) box.addView(button(t("Akku: nicht einschränken", "Battery: unrestricted", "پاتری: بێ سنووردارکردن"), primary = notifOk) { askBattery() })
        }

        // 6. Probelauf
        val probeInfo = p.getString(KEY_PROBE_INFO, "").orEmpty()
        step(++n, t("Probelauf", "Test run", "تاقیکردنەوە"),
            when { !hasServer -> State.LOCKED; probeDone -> State.DONE; else -> State.OPEN },
            when {
                !hasServer -> t("Zuerst Schritt 1.", "Do step 1 first.", "سەرەتا هەنگاوی ١ تەواو بکە.")
                probeRunning -> t("Prüfe den Server …", "Checking the server …", "سێرڤەرەکە دەپشکنرێت …")
                probeInfo.isNotBlank() -> probeInfo
                else -> t("Prüft den Server einmal komplett und schickt eine Test-Benachrichtigung.",
                    "Checks the server once and sends a test notification.", "سێرڤەرەکە یەک جار بە تەواوی دەپشکنێت و ئاگادارکردنەوەیەکی تاقیکاری دەنێرێت.")
            }
        ) { box ->
            if (probeRunning) box.addView(ProgressBar(this).apply { setPadding(0, dp(8), 0, 0) })
            else box.addView(button(if (probeDone) t("Nochmal prüfen", "Check again", "دووبارە بپشکنە") else t("Probelauf starten", "Start test run", "دەستپێکردنی تاقیکردنەوە"),
                primary = !probeDone && selectionDone) { runProbe() })
        }

        // 7. Besucherstatistik (optional, nur mit Webseiten)
        val hasWebsite = snapshot?.targets?.any { it.type == MonitorTargets.Type.WEBSITE && it.monitor } == true
        if (hasWebsite) {
            val visitorsDone = VisitorStats.meta(this).lastCollected > 0L && VisitorStats.hosts(this).isNotEmpty()
            val skipped = p.getBoolean(KEY_SKIP_VISITORS, false)
            step(++n, t("Besucherstatistik – optional", "Visitor statistics – optional", "ئاماری سەردانکەران – ئارەزوومەندانە"),
                when { visitorsDone -> State.DONE; skipped -> State.NOT_NEEDED; else -> State.OPTIONAL },
                when {
                    visitorsDone -> t("Besucher werden gezählt (${VisitorStats.hosts(this).size} Webseiten).",
                        "Visitors are counted (${VisitorStats.hosts(this).size} websites).", "سەردانکەران دەژمێردرێن (${VisitorStats.hosts(this).size} ماڵپەڕ).")
                    skipped -> t("Übersprungen.", "Skipped.", "تێپەڕێنرا.")
                    else -> t("Zählt Besucher deiner Webseiten aus den Server-Logs. Es wird nichts installiert.",
                        "Counts your websites' visitors from the server logs. Nothing is installed.", "سەردانکەرانی ماڵپەڕەکانت لە تۆمارەکانی سێرڤەرەوە دەژمێرێت. هیچ شتێک دانامەزرێت.")
                }
            ) { box ->
                box.addView(button(if (visitorsDone) t("Öffnen", "Open", "کردنەوە") else t("Jetzt prüfen", "Check now", "ئێستا بپشکنە"), primary = false) {
                    startActivity(Intent(this, VisitorStatsActivity::class.java))
                })
                if (!visitorsDone) box.addView(button(
                    if (skipped) t("Doch anzeigen", "Show again", "دووبارە پیشانی بدە") else t("Überspringen", "Skip", "تێپەڕاندن"), primary = false, color = MUTED
                ) {
                    p.edit().putBoolean(KEY_SKIP_VISITORS, !skipped).apply()
                    render()
                })
            }
        }

        // Fertig
        val allDone = doneCount == required.size
        content.addView(button(
            if (allDone) t("✅ Fertig – zur Startseite", "✅ Done – go to home screen", "✅ تەواو – بڕۆ بۆ پەڕەی سەرەکی")
            else t("Später weitermachen", "Continue later", "دواتر بەردەوام بە"),
            primary = allDone, color = if (allDone) GREEN else ACCENT
        ) { goHome() })

        // Alles zurücksetzen
        val danger = card(Color.parseColor("#5A2A2A"))
        danger.addView(label(t("Alles zurücksetzen", "Reset everything", "گەڕاندنەوەی هەموو شتێک بۆ سەرەتا"), RED, 15f, bold = true))
        danger.addView(label(t(
            "Entfernt den App-Schlüssel vom Server und löscht alle Einstellungen dieser App auf dem Handy (Zugang, Auswahl, Statistik). Die Sprache bleibt. Auf deinem Server wird sonst nichts verändert.",
            "Removes the app key from the server and deletes all of this app's settings on the phone (access, selection, statistics). The language stays. Nothing else on your server is changed."
        , "کلیلی ئەپەکە لە سێرڤەرەکە لادەبات و هەموو ڕێکخستنەکانی ئەم ئەپە لەسەر مۆبایلەکە دەسڕێتەوە (دەستگەیشتن، هەڵبژاردن، ئامار). زمانەکە دەمێنێتەوە. هیچ شتێکی تر لەسەر سێرڤەرەکەت ناگۆڕدرێت."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
        if (resetRunning) danger.addView(ProgressBar(this).apply { setPadding(0, dp(8), 0, 0) })
        else danger.addView(button(t("Alles zurücksetzen …", "Reset everything …", "گەڕاندنەوەی هەموو شتێک بۆ سەرەتا …"), primary = false, color = RED) { confirmReset() })
        content.addView(danger)

        scroll.post { scroll.scrollTo(0, y) }
    }

    // ---------- Aktionen ----------

    private fun goHome() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else openNotificationSettings()
    }

    private fun openNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= 26)
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }
            .onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        // Direkte Abfrage („Erlauben?“); falls ein Hersteller sie nicht anbietet: Liste in den Einstellungen.
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { startActivity(direct) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                .onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            Toast.makeText(this, t("„Server Monitor“ suchen und „Nicht optimieren“ wählen.",
                "Find \"Server Monitor\" and choose \"Don't optimise\".", "«Server Monitor» بدۆزەرەوە و «باش مەکە» هەڵبژێرە."), Toast.LENGTH_LONG).show()
        }
    }

    private fun runProbe() {
        if (probeRunning) return
        probeRunning = true
        render()
        Thread {
            var info = ""
            var ok = false
            try {
                val r = MonitorRunner.runOnce(this)
                val problems = r.statuses.count { it.level == TargetChecker.Level.PROBLEM }
                val warns = r.statuses.count { it.level == TargetChecker.Level.WARN }
                ok = r.configured && r.online
                info = when {
                    !r.configured -> t("✗ Noch nichts zum Prüfen eingerichtet.", "✗ Nothing set up to check yet.", "✗ هێشتا هیچ شتێک بۆ پشکنین دانەمەزراوە.")
                    !r.online -> t("✗ Server nicht erreichbar" + (if (r.error.isNotBlank()) ": ${r.error}" else "."),
                        "✗ Server not reachable" + (if (r.error.isNotBlank()) ": ${r.error}" else "."), "✗ سێرڤەر بەردەست نییە" + (if (r.error.isNotBlank()) ": ${r.error}" else "."))
                    else -> t("✓ Server erreichbar (${r.via}). ${r.statuses.size} Prüfungen, $problems Probleme, $warns Warnungen.",
                        "✓ Server reachable (${r.via}). ${r.statuses.size} checks, $problems problems, $warns warnings.", "✓ سێرڤەر بەردەستە (${r.via}). ${r.statuses.size} پشکنین، $problems کێشە، $warns ئاگاداری.") +
                        "\n" + if (notificationsOk()) t("Test-Benachrichtigung wurde gesendet – kam sie an?",
                            "Test notification sent – did it arrive?", "ئاگادارکردنەوەی تاقیکاری نێردرا – گەیشت؟")
                        else t("Test-Benachrichtigung nicht möglich: Benachrichtigungen sind nicht erlaubt (Schritt Benachrichtigungen).",
                            "Test notification not possible: notifications are not allowed (Notifications step).", "ئاگادارکردنەوەی تاقیکاری ناکرێت: ئاگادارکردنەوە ڕێگەپێنەدراوە (هەنگاوی ئاگادارکردنەوەکان).")
                }
                if (ok) MonitorAlerts.sendTest(this)
            } catch (e: Throwable) {
                Log.w(TAG, "probe failed: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                ui {
                    probeRunning = false
                    prefs(this).edit().putString(KEY_PROBE_INFO, t("✗ Fehler: ", "✗ Error: ", "✗ هەڵە: ") + Lang.error(this, e)).apply()
                    render()
                }
                return@Thread
            }
            ui {
                probeRunning = false
                prefs(this).edit().putString(KEY_PROBE_INFO, info)
                    .putLong(KEY_PROBE_OK_AT, if (ok) System.currentTimeMillis() else 0L)
                    .putString(KEY_PROBE_HOST, SshCredentialVault.load(this)?.host.orEmpty()).apply()
                render()
            }
        }.start()
    }

    // ---------- Alles zurücksetzen ----------

    private fun confirmReset() {
        val stored = SshCredentialVault.load(this)
        val msg = buildString {
            append(t("Folgendes passiert:\n\n", "This will happen:\n\n", "ئەمە ڕوودەدات:\n\n"))
            if (stored?.usesKey == true) append(t(
                "1. Der App-Schlüssel dieses Handys wird aus ~/.ssh/authorized_keys von ${stored.user}@${stored.host} entfernt. Andere Schlüssel bleiben unberührt.\n",
                "1. This phone's app key is removed from ~/.ssh/authorized_keys of ${stored.user}@${stored.host}. Other keys stay untouched.\n", "١. کلیلی ئەپی ئەم مۆبایلە لە ~/.ssh/authorized_keys ی ${stored.user}@${stored.host} لادەبرێت. کلیلەکانی تر دەستیان لێ نادرێت.\n"))
            append(t(
                "${if (stored?.usesKey == true) "2" else "1"}. Zugang, Passwort, Auswahl, Warnungen und Besucherzahlen werden auf dem Handy gelöscht.\n\n",
                "${if (stored?.usesKey == true) "2" else "1"}. Access, password, selection, alerts and visitor counts are deleted on the phone.\n\n", "${if (stored?.usesKey == true) "٢" else "١"}. دەستگەیشتن، وشەی نهێنی، هەڵبژاردن، ئاگاداری و ژمارەی سەردانکەران لەسەر مۆبایلەکە دەسڕدرێنەوە.\n\n"))
            append(t("Das kann nicht rückgängig gemacht werden. Danach musst du die App neu einrichten.",
                "This cannot be undone. Afterwards you have to set up the app again.", "ئەمە ناگەڕێتەوە. دواتر دەبێت ئەپەکە لە سەرەتاوە دابمەزرێنیتەوە."))
            if (stored?.usesKey == true) append(t(
                "\n\nWichtig: Meldest du dich am Server selbst nur noch mit diesem App-Schlüssel an (Passwort-Anmeldung ausgeschaltet), sperrst du dich damit aus.",
                "\n\nImportant: If you log in to the server only with this app key (password login disabled), this locks you out.", "\n\nگرنگ: ئەگەر تەنها بەم کلیلی ئەپە دەچیتە ناو سێرڤەرەکەوە (چوونەژوورەوە بە وشەی نهێنی کوژاوەتەوە)، ئەوا خۆت دادەخەیتە دەرەوە."))
        }
        AlertDialog.Builder(this)
            .setTitle(t("Alles zurücksetzen?", "Reset everything?", "هەموو شتێک بگەڕێنرێتەوە بۆ سەرەتا؟"))
            .setMessage(msg)
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .setPositiveButton(t("Zurücksetzen", "Reset", "گەڕاندنەوە بۆ سەرەتا")) { _, _ -> startReset(stored) }
            .show()
    }

    private fun startReset(stored: SshCredentialVault.Stored?) {
        resetRunning = true
        render()
        Thread {
            var serverError: String? = null
            if (stored != null && stored.usesKey) {
                serverError = runCatching { removeKeyFromServer(stored) }.exceptionOrNull()
                    ?.let { Lang.error(this, it) }
            }
            ui {
                if (serverError == null) {
                    wipeLocal()
                } else {
                    resetRunning = false
                    render()
                    AlertDialog.Builder(this)
                        .setTitle(t("Server nicht erreichbar", "Server not reachable", "سێرڤەر بەردەست نییە"))
                        .setMessage(t(
                            "Der App-Schlüssel konnte nicht vom Server entfernt werden ($serverError).\n\nNur auf dem Handy löschen? Dann bleibt auf dem Server eine Zeile mit „${SshKeys.COMMENT_PREFIX}“ in ~/.ssh/authorized_keys. Die kannst du später selbst löschen.",
                            "The app key could not be removed from the server ($serverError).\n\nDelete on the phone only? A line containing \"${SshKeys.COMMENT_PREFIX}\" then stays in ~/.ssh/authorized_keys on the server. You can delete it yourself later.", "کلیلی ئەپەکە نەتوانرا لە سێرڤەرەکە لاببرێت ($serverError).\n\nتەنها لەسەر مۆبایلەکە بسڕدرێتەوە؟ ئەوا هێڵێک کە «${SshKeys.COMMENT_PREFIX}» ی تێدایە لە ~/.ssh/authorized_keys ی سێرڤەرەکەدا دەمێنێتەوە. دواتر خۆت دەتوانیت بیسڕیتەوە."))
                        .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
                        .setPositiveButton(t("Nur Handy löschen", "Phone only", "تەنها مۆبایل")) { _, _ -> wipeLocal() }
                        .show()
                }
            }
        }.start()
    }

    /** Entfernt genau den eigenen öffentlichen Schlüssel – über den Weg, der gerade erreichbar ist. */
    private fun removeKeyFromServer(s: SshCredentialVault.Stored) {
        val wire = SshKeys.wireBase64(SshKeys.keyPair(s.privateKey, s.publicKey).public)
        val target = SshRoutes.pickHost(this, s)
        val ssh = SshKeys.client(s.hostFingerprint)
        try {
            ssh.connect(target, s.port)
            SshCredentialVault.authenticate(ssh, s)
            val out = ServerInventoryScanner.exec(ssh, SshKeys.removeCommand(wire), 20)
            if (!out.contains("ZANA_KEY_REMOVED")) error(t("keine Bestätigung vom Server", "no confirmation from server", "هیچ پشتڕاستکردنەوەیەک لە سێرڤەرەوە نەهات"))
        } finally {
            runCatching { ssh.disconnect() }
        }
    }

    private fun wipeLocal() {
        NotificationManagerCompat.from(this).cancelAll()
        SshCredentialVault.delete(this)
        RemoteAccessDetector.clear(this)
        // Alle Einstellungs-Dateien dieser App leeren, außer der Sprache und Android-/Bibliotheks-Dateien.
        val dir = File(applicationInfo.dataDir, "shared_prefs")
        dir.listFiles()?.map { it.name.removeSuffix(".xml") }
            ?.filter { it !in KEEP_PREFS && !it.startsWith("androidx") && !it.startsWith("WebView") }
            ?.forEach { getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        // Gespeicherte Besucherzahlen und Prüfergebnisse
        filesDir.listFiles()?.filter { it.isFile && it.name.startsWith("visitor_stats") }?.forEach { it.delete() }
        // Nach dem Zurücksetzen die Checkliste beim nächsten Start wieder automatisch zeigen.
        prefs(this).edit().clear().commit()
        resetRunning = false
        probeRunning = false
        Toast.makeText(this, t("Alles zurückgesetzt.", "Everything reset.", "هەموو شتێک گەڕێنرایەوە بۆ سەرەتا."), Toast.LENGTH_LONG).show()
        prefs(this).edit().putBoolean(KEY_AUTOSTART_SHOWN, true).apply()
        render()
    }
}
