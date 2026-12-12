package com.example.zanaservermonitor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.example.zanaservermonitor.TargetChecker.Category
import com.example.zanaservermonitor.TargetChecker.Level
import java.text.DateFormat
import java.util.Date

/**
 * Startseite. ZANA_MAIN_V2: schlank – Status, Kacheln, CPU/RAM, Webseiten.
 * Alle Details stehen im Monitor (MonitorActivity), die Einrichtung in
 * Internet/Lokal (ServerSetupActivity). Prüfung über MonitorRunner.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var txtServerStatus: TextView
    private lateinit var txtUpdated: TextView
    private var checking = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun t(de: String, en: String, ckb: String): String = Lang.pick(this, de, en, ckb)

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageSettings.applySelectedLanguage(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // SERVER_MONITOR_BUNDLED_ROBOTO_V2: mitgelieferte Schrift statt Hersteller-Aliasen.
        val robotoRegular = android.graphics.Typeface.createFromAsset(assets, "fonts/server_monitor_roboto_regular.ttf")
        val robotoBold = android.graphics.Typeface.createFromAsset(assets, "fonts/server_monitor_roboto_bold.ttf")
        fun applyBundledFont(view: View) {
            if (view is TextView) {
                view.typeface = if (view.typeface?.isBold == true) robotoBold else robotoRegular
                view.includeFontPadding = true
            }
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) applyBundledFont(view.getChildAt(i))
        }
        window.decorView.post { applyBundledFont(window.decorView) }

        // Inhalte nicht unter Statusleiste und Navigationsleiste legen (Edge-to-Edge ab Android 15).
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        txtServerStatus = findViewById(R.id.txtServerStatus)
        txtUpdated = findViewById(R.id.txtUpdated)
        MonitorAlerts.ensureChannel(this)
        // Erster Start ohne Server: Checkliste öffnen; sie fragt auch nach Benachrichtigungen.
        if (savedInstanceState != null || !FirstSetupActivity.startIfNeeded(this)) requestNotificationPermission()
        configureLanguageSelector()
        setupDashboardTiles()
        setupStatusPill()
    }

    override fun onResume() {
        super.onResume()
        showLastResult()
        SshHealthDisplay.show(this)
        updateRouteTiles()
        val last = TargetChecker.loadResult(this)
        if (last == null || System.currentTimeMillis() - last.checkedAt > 60 * 1000L) checkNow()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // ---------- Prüfen und anzeigen ----------

    private fun checkNow() {
        if (checking) return
        checking = true
        if (SshCredentialVault.load(this) != null) {
            txtServerStatus.text = t("● Prüfe …", "● Checking …", "● دەپشکنرێت …")
            txtServerStatus.setTextColor(Color.rgb(255, 193, 7))
        }
        Thread {
            runCatching { MonitorRunner.runOnce(applicationContext) }
            runOnUiThread {
                checking = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                showLastResult()
                SshHealthDisplay.show(this)
                updateRouteTiles()
            }
        }.start()
    }

    private fun showLastResult() {
        val green = Color.rgb(74, 222, 128)
        val yellow = Color.rgb(255, 193, 7)
        val red = Color.rgb(255, 107, 107)
        val grey = Color.rgb(143, 163, 184)
        val websites = findViewById<TextView>(R.id.txtWebsitesState)
        if (SshCredentialVault.load(this) == null) {
            txtServerStatus.text = t("Kein Server eingerichtet", "No server set up", "هیچ سێرڤەرێک دانەمەزراوە")
            txtServerStatus.setTextColor(grey)
            txtUpdated.text = t("Tippe auf „Internet“ oder „Lokal“", "Tap \"Internet\" or \"Local\"", "دەست لە «ئینتەرنێت» یان «ناوخۆیی» بدە")
            websites.text = t("Noch nichts ausgewählt", "Nothing selected yet", "هێشتا هیچ شتێک هەڵنەبژێردراوە")
            websites.setTextColor(grey)
            return
        }
        val r = TargetChecker.loadResult(this)
        if (r == null || !r.configured) {
            txtServerStatus.text = t("● Noch nicht geprüft", "● Not checked yet", "● هێشتا نەپشکنراوە")
            txtServerStatus.setTextColor(grey)
            txtUpdated.text = ""
            return
        }
        val name = ServerReachability.displayName(this)
        // ZANA_EXPLAIN_V1: Kopfzeile wie im Monitor, bei Rot/Gelb mit ⓘ und Erklärung
        val head = Explain.serverHeadline(this, r, name)
        txtServerStatus.text = head.text + if (head.info != null) "  ${Explain.MARK}" else ""
        txtServerStatus.setTextColor(when (head.tone) {
            Explain.Tone.OK -> green; Explain.Tone.WARN -> yellow; Explain.Tone.BAD -> red; Explain.Tone.GREY -> grey
        })
        txtServerStatus.setOnClickListener(head.info?.let { info -> View.OnClickListener { Explain.show(this, name, info) } })
        txtServerStatus.isClickable = head.info != null
        val time = Lang.timeOnly(this, r.checkedAt)
        txtUpdated.text = t("Zuletzt geprüft: $time", "Last checked: $time", "دوایین پشکنین: $time") +
            if (r.online && r.via.isNotBlank()) t(" · über ${r.via}", " · via ${r.via}", " · لە ڕێگەی ${r.via}") else ""

        val sites = r.statuses.filter { it.category == Category.WEBSITE || it.category == Category.HOST }
        val down = sites.count { it.level == Level.PROBLEM }
        when {
            sites.isEmpty() -> { websites.text = t("Keine ausgewählt – „⚙ Auswahl“ im Monitor", "None selected – \"⚙ Selection\" in Monitor", "هیچ هەڵنەبژێردراوە – «⚙ هەڵبژاردن» لە چاودێری"); websites.setTextColor(grey) }
            !r.online -> { websites.text = t("Unbekannt – Server nicht erreichbar", "Unknown – server not reachable", "نەزانراو – سێرڤەر بەردەست نییە"); websites.setTextColor(grey) }
            down == 0 -> { websites.text = t("● Alle ${sites.size} erreichbar", "● All ${sites.size} reachable", "● هەموو ${sites.size} بەردەستن"); websites.setTextColor(green) }
            else -> { websites.text = t("● $down von ${sites.size} nicht erreichbar", "● $down of ${sites.size} not reachable", "● $down لە ${sites.size} بەردەست نین") + "  ${Explain.MARK}"; websites.setTextColor(red) }
        }
        val firstDown = if (r.online) sites.firstOrNull { it.level == Level.PROBLEM } else null
        val downInfo = firstDown?.let { Explain.forStatus(this, it) }
        websites.setOnClickListener(downInfo?.let { info -> View.OnClickListener { Explain.show(this, firstDown?.title.orEmpty(), info) } })
        websites.isClickable = downInfo != null
    }

    /** Status-Pille übernimmt automatisch die Farbe des Statustexts. */
    private fun setupStatusPill() {
        fun applyPill() {
            val c = txtServerStatus.currentTextColor
            val density = resources.displayMetrics.density
            txtServerStatus.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 100f * density
                setColor(ColorUtils.setAlphaComponent(c, 38))
                setStroke((1.5f * density).toInt(), ColorUtils.setAlphaComponent(c, 170))
            }
        }
        txtServerStatus.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { txtServerStatus.post { applyPill() } }
        })
        applyPill()
    }

    // ---------- Kacheln ----------

    private fun setupDashboardTiles() {
        val languagePanel = findViewById<View>(R.id.smLanguagePanel)
        val languageTile = findViewById<View>(R.id.smLanguage)
        fun openMonitor() = startActivity(Intent(this, MonitorActivity::class.java))

        findViewById<View>(R.id.smInternet).setOnClickListener {
            startActivity(Intent(this, ServerSetupActivity::class.java))
        }
        findViewById<View>(R.id.smLocal).setOnClickListener {
            startActivity(Intent(this, ServerSetupActivity::class.java).putExtra(EXTRA_SETUP_MODE, SETUP_MODE_LOCAL))
        }
        findViewById<View>(R.id.smMonitor).setOnClickListener { openMonitor() }
        findViewById<View>(R.id.smVisitors).setOnClickListener {
            startActivity(Intent(this, VisitorStatsActivity::class.java))
        }
        findViewById<View>(R.id.smWebsites).setOnClickListener { openMonitor() }
        // Wartung: vorläufig Monitor, eigene Funktion folgt.
        findViewById<View>(R.id.smMaintenance).setOnClickListener { openMonitor() }
        languageTile.setOnClickListener {
            val show = languagePanel.visibility != View.VISIBLE
            languagePanel.visibility = if (show) View.VISIBLE else View.GONE
            languageTile.setBackgroundResource(if (show) R.drawable.sm_card_active else R.drawable.sm_card)
            if (show) languagePanel.post {
                findViewById<android.widget.ScrollView>(R.id.main).smoothScrollTo(0, languagePanel.top)
            }
        }
        findViewById<View>(R.id.smSetup).setOnClickListener {
            startActivity(Intent(this, FirstSetupActivity::class.java))
        }
        findViewById<View>(R.id.smRecovery).setOnClickListener {
            startActivity(Intent(this, ServerRecoveryActivity::class.java))
        }
        findViewById<View>(R.id.smRefresh).setOnClickListener { checkNow() }
        findViewById<View>(R.id.smInfo).setOnClickListener { startActivity(Intent(this, InfoActivity::class.java)) }
        // Monitor ist die hervorgehobene Hauptkachel (Designentwurf).
        findViewById<View>(R.id.smMonitor).setBackgroundResource(R.drawable.sm_card_active)
    }

    /** ZANA_LOCAL_ROUTE_V1: Erreichbarkeit beider Wege auf den Kacheln Internet und Lokal. */
    private fun updateRouteTiles() {
        val internetState = findViewById<TextView>(R.id.txtInternetState)
        val localState = findViewById<TextView>(R.id.txtLocalState)
        val grey = Color.rgb(143, 163, 184)
        val green = Color.rgb(74, 222, 128)
        val red = Color.rgb(255, 107, 107)
        val yellow = Color.rgb(255, 193, 7)
        fun set(view: TextView, text: String, color: Int) { view.text = text; view.setTextColor(color) }
        val stored = SshCredentialVault.load(this)
        if (stored == null) {
            set(internetState, t("Nicht eingerichtet", "Not set up", "دانەمەزراوە"), grey)
            set(localState, t("Nicht eingerichtet", "Not set up", "دانەمەزراوە"), grey)
            return
        }
        val localPermission = SshRoutes.hasLocalNetworkPermission(this)
        val onlyLocal = stored.host == stored.localHost
        set(internetState, if (onlyLocal) t("Nicht eingerichtet", "Not set up", "دانەمەزراوە") else t("● Prüfe …", "● Checking …", "● دەپشکنرێت …"), grey)
        when {
            stored.localHost.isBlank() -> set(localState, t("Nicht eingerichtet", "Not set up", "دانەمەزراوە"), grey)
            !localPermission -> set(localState, t("● Erlaubnis nötig", "● Permission needed", "● مۆڵەت پێویستە"), yellow)
            else -> set(localState, t("● Prüfe …", "● Checking …", "● دەپشکنرێت …"), grey)
        }
        Thread {
            val inet = if (onlyLocal) null else SshRoutes.tcpReachable(stored.host, stored.port)
            val local = if (stored.localHost.isNotBlank() && localPermission)
                SshRoutes.tcpReachable(stored.localHost, stored.port) else null
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (inet != null) set(internetState,
                    if (inet) t("● Erreichbar", "● Reachable", "● بەردەستە") else t("● Nicht erreichbar", "● Not reachable", "● بەردەست نییە") + "  ${Explain.MARK}",
                    if (inet) green else red)
                if (local != null) set(localState,
                    if (local) t("● Erreichbar", "● Reachable", "● بەردەستە") else t("● Nicht erreichbar", "● Not reachable", "● بەردەست نییە") + "  ${Explain.MARK}",
                    if (local) green else yellow)
                // ZANA_EXPLAIN_V1: Tippen auf den roten Text erklärt; die Kachel selbst öffnet weiter den Assistenten.
                internetState.setOnClickListener(if (inet == false) View.OnClickListener {
                    Explain.show(this, t("Internet", "Internet", "ئینتەرنێت"), Explain.routeDown(this, false)) } else null)
                internetState.isClickable = inet == false
                localState.setOnClickListener(if (local == false) View.OnClickListener {
                    Explain.show(this, t("Lokal", "Local", "ناوخۆیی"), Explain.routeDown(this, true)) } else null)
                localState.isClickable = local == false
            }
        }.start()
    }

    // ---------- Sprache ----------

    private fun configureLanguageSelector() {
        val spinner = findViewById<Spinner>(R.id.spinnerAppLanguage)
        val codes = listOf(AppLanguageSettings.GERMAN, AppLanguageSettings.ENGLISH, AppLanguageSettings.SORANI)
        val labels = listOf("Deutsch", "English", "کوردیی سۆرانی")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
        val current = AppLanguageSettings.getSelectedLanguage(this)
        spinner.setSelection(codes.indexOf(current).coerceAtLeast(0), false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = codes.getOrNull(position) ?: return
                if (selected != AppLanguageSettings.getSelectedLanguage(this@MainActivity)) {
                    // Gespeicherte Prüftexte sind in der alten Sprache: neu prüfen lassen.
                    TargetChecker.markStale(this@MainActivity)
                    getSharedPreferences("zana_monitor_health_v1", MODE_PRIVATE).edit().remove("lastError").apply()
                    AppLanguageSettings.setSelectedLanguage(this@MainActivity, selected)
                }
            }
        }
    }
}
