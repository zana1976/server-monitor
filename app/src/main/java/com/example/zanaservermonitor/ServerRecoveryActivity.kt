package com.example.zanaservermonitor

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * ZANA_RECOVERY_V2: Wiederherstellung nach Server-Absturz oder Neuinstallation.
 *
 * - Fingerabdruck prüfen: erkennt eine Neuinstallation und führt durch den neuen Zugang
 * - Server-Steckbrief: nur lesen, speichern, vergleichen (was fehlt nach dem Absturz?), teilen
 * - App-Schlüssel auf dem Server verwalten (alte Handys entfernen)
 * - App-Einstellungen sichern / laden (ohne Passwort und Schlüssel)
 *
 * Nutzt den gespeicherten Zugang aus Internet/Lokal – kein eigener Anmeldeweg.
 * Auf dem Server wird nur etwas verändert, wenn der Nutzer einen App-Schlüssel entfernen lässt.
 */
class ServerRecoveryActivity : AppCompatActivity() {

    private companion object {
        const val TAG = "ZanaRecovery"
        const val PREF = "zana_recovery_v2"
        val BG = Color.parseColor("#0F1B28")
        val CARD = Color.parseColor("#172636")
        val STROKE = Color.parseColor("#24384E")
        val ACCENT = Color.parseColor("#3FD3F0")
        val TEXT = Color.parseColor("#EAF3FF")
        val MUTED = Color.parseColor("#8FA3B8")
        val GREEN = Color.parseColor("#4ADE80")
        val YELLOW = Color.parseColor("#FFC107")
        val RED = Color.parseColor("#FF6B6B")
        val KEY_LINE = Regex("^(\\d+):(ssh-[a-z0-9-]+|ecdsa-[a-z0-9-]+)\\s+([A-Za-z0-9+/=]+)\\s*(.*)$")
    }

    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout

    // Zustand der Ansicht
    private var busy: String? = null
    private var fpState: FpState? = null
    private var baseTakenAt: Long = 0L
    private var keys: List<KeyLine>? = null
    private var message: Pair<String, Int>? = null

    private data class FpState(val stored: String, val current: String, val error: String?)
    private data class KeyLine(val wire: String, val type: String, val comment: String, val own: Boolean)

    private var pendingText: String = ""
    private val saveText = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) writeUri(uri, pendingText)
    }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeUri(uri, pendingText)
    }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadBackup(uri)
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
    }

    override fun onResume() {
        super.onResume()
        applyPendingImport()
        render()
        // Hat der Hintergrund-Prüflauf einen geänderten Fingerabdruck gemeldet? Dann gleich prüfen.
        val s = SshCredentialVault.load(this)
        if (s != null && fpState == null && busy == null &&
            !getSharedPreferences("zana_ssh_parallel_v1", MODE_PRIVATE).getString("fp_mismatch_${s.host}", null).isNullOrBlank()
        ) checkFingerprint()
    }

    // ---------- Hilfen ----------

    private fun t(de: String, en: String, ckb: String): String = Lang.pick(this, de, en, ckb)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun ui(block: () -> Unit) = runOnUiThread { if (!isFinishing && !isDestroyed) block() }
    private fun prefs() = getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun label(text: String, color: Int = TEXT, size: Float = 15f, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
            setTextIsSelectable(false)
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
            isEnabled = busy == null
            alpha = if (busy == null) 1f else 0.5f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener { if (busy == null) onClick() }
        }

    private fun title(box: LinearLayout, text: String, color: Int = TEXT) =
        box.addView(label(text, color, 16f, bold = true))

    private fun note(box: LinearLayout, text: String, color: Int = MUTED) =
        box.addView(label(text, color, 14f).apply { setPadding(0, dp(6), 0, 0) })

    private fun header(text: String, onBack: () -> Unit) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        header.addView(TextView(this).apply {
            this.text = "←"
            textSize = 24f
            setTextColor(TEXT)
            setPadding(dp(4), 0, dp(16), 0)
            contentDescription = t("Zurück", "Back", "گەڕانەوە")
            setOnClickListener { onBack() }
        })
        header.addView(label(text, TEXT, 21f, bold = true))
        content.addView(header)
    }

    private fun work(name: String, block: () -> Unit) {
        busy = name
        message = null
        render()
        Thread {
            try {
                block()
            } catch (e: Throwable) {
                Log.w(TAG, "$name failed: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                ui { message = t("✗ Fehler: ", "✗ Error: ", "✗ هەڵە: ") + friendly(e) to RED }
            } finally {
                ui { busy = null; render() }
            }
        }.start()
    }

    private fun friendly(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.toList()
        return when {
            chain.any { it is net.schmizz.sshj.transport.TransportException && it.message?.contains("verif", true) == true } -> t(
                "Der Fingerabdruck des Servers stimmt nicht mehr. Oben „Fingerabdruck prüfen“ tippen.",
                "The server fingerprint no longer matches. Tap \"Check fingerprint\" above.", "پەنجەمۆری سێرڤەر چیتر ناگونجێت. لە سەرەوە دەست لە «پشکنینی پەنجەمۆر» بدە.")
            chain.any { it is net.schmizz.sshj.userauth.UserAuthException } -> t(
                "Anmeldung abgelehnt. Nach einer Neuinstallation fehlt der App-Schlüssel – Zugang neu einrichten.",
                "Login rejected. After a reinstall the app key is missing – set up access again.", "چوونەژوورەوە ڕەتکرایەوە. دوای دامەزراندنەوە کلیلی ئەپ نەماوە – دەستگەیشتن دووبارە دابمەزرێنە.")
            chain.any { it is java.net.UnknownHostException } -> t("Adresse nicht gefunden.", "Address not found.", "ناونیشان نەدۆزرایەوە.")
            chain.any { it is java.net.SocketTimeoutException || it is java.net.ConnectException || it is java.net.NoRouteToHostException } ->
                t("Server nicht erreichbar.", "Server not reachable.", "سێرڤەر بەردەست نییە.")
            else -> Lang.error(this, e)
        }
    }

    // ---------- Hauptansicht ----------

    private fun render() {
        val y = scroll.scrollY
        content.removeAllViews()
        header(t("Wiederherstellung", "Recovery", "گەڕاندنەوە")) { finish() }
        content.addView(label(t(
            "Für den Fall, dass dein Server abstürzt oder neu installiert wird. Die App liest nur – auf dem Server wird nichts verändert, außer du bestätigst es ausdrücklich.",
            "For when your server crashes or is reinstalled. The app only reads – nothing on the server is changed unless you explicitly confirm it."
        , "بۆ کاتێک سێرڤەرەکەت دەوەستێت یان دووبارە دادەمەزرێنرێتەوە. ئەپەکە تەنها دەخوێنێتەوە – هیچ شتێک لەسەر سێرڤەر ناگۆڕدرێت، مەگەر بە ڕوونی پشتڕاستی بکەیتەوە."), MUTED, 14f).apply { setPadding(0, 0, 0, dp(4)) })

        message?.let { (text, color) ->
            val m = card(color)
            m.addView(label(text, color, 14f))
            content.addView(m)
        }

        val stored = SshCredentialVault.load(this)
        if (stored == null) {
            val box = card(Color.parseColor("#5A4A1A"))
            title(box, t("Noch kein Server eingerichtet", "No server set up yet", "هێشتا هیچ سێرڤەرێک دانەمەزراوە"), YELLOW)
            note(box, t("Richte zuerst den Zugang ein – oder lade unten eine Sicherung deiner App-Einstellungen.",
                "Set up access first – or load a backup of your app settings below.", "سەرەتا دەستگەیشتن دابمەزرێنە – یان لە خوارەوە پاشەکەوتێکی یەدەگی ڕێکخستنەکانی ئەپ بار بکە."))
            box.addView(button(t("Server einrichten", "Set up server", "دامەزراندنی سێرڤەر")) {
                startActivity(Intent(this, ServerSetupActivity::class.java))
            })
            content.addView(box)
            backupCard(null)
            scroll.post { scroll.scrollTo(0, y) }
            return
        }

        fingerprintCard(stored)
        snapshotCard()
        keysCard(stored)
        backupCard(stored)
        rulesCard()
        scroll.post { scroll.scrollTo(0, y) }
    }

    // ---------- 1. Fingerabdruck / Neuinstallation ----------

    private fun fingerprintCard(stored: SshCredentialVault.Stored) {
        val st = fpState
        val changed = st != null && st.error == null && st.current != st.stored
        val box = card(if (changed) RED else STROKE)
        title(box, t("1. Verbindung & Fingerabdruck", "1. Connection & fingerprint", "١. پەیوەندی و پەنجەمۆر"), if (changed) RED else TEXT)
        when {
            busy == "fp" -> { note(box, t("Prüfe …", "Checking …", "دەپشکنرێت …")); box.addView(ProgressBar(this)) }
            st == null -> note(box, t(
                "Prüft, ob der Server noch derselbe ist. Nach einer Neuinstallation hat er einen neuen Fingerabdruck.",
                "Checks whether the server is still the same. After a reinstall it has a new fingerprint.", "دەپشکنێت ئایا سێرڤەرەکە هێشتا هەمان سێرڤەرە. دوای دامەزراندنەوە پەنجەمۆرێکی نوێی دەبێت."))
            st.error != null -> note(box, t("✗ Nicht erreichbar: ", "✗ Not reachable: ", "✗ بەردەست نییە: ") + st.error, RED)
            !changed -> note(box, t("✓ Fingerabdruck unverändert – es ist derselbe Server.\n", "✓ Fingerprint unchanged – it is the same server.\n", "✓ پەنجەمۆر نەگۆڕاوە – هەمان سێرڤەرە.\n") + st.current, GREEN)
            else -> {
                note(box, t("Gespeichert: ", "Stored: ", "پاشەکەوتکراو: ") + st.stored + "\n" + t("Jetzt: ", "Now: ", "ئێستا: ") + st.current, TEXT)
                note(box, t(
                    "Das passiert, wenn der Server neu installiert wurde. Es kann aber auch bedeuten, dass sich jemand zwischen Handy und Server schaltet.\n\nHast du den Server NICHT neu installiert: nicht bestätigen und den Server prüfen.",
                    "This happens when the server was reinstalled. But it can also mean someone is intercepting between phone and server.\n\nIf you did NOT reinstall the server: do not confirm and check the server."
                , "ئەمە ڕوودەدات کاتێک سێرڤەرەکە دووبارە دامەزرێنراوەتەوە. بەڵام دەشکرێت مانای ئەوە بێت کە کەسێک خۆی خستۆتە نێوان مۆبایل و سێرڤەرەوە.\n\nئەگەر سێرڤەرەکەت دووبارە دانەمەزراندووەتەوە: پشتڕاستی مەکەرەوە و سێرڤەرەکە بپشکنە."), YELLOW)
                box.addView(button(t("Server wurde neu installiert – Zugang neu einrichten", "Server was reinstalled – set up access again", "سێرڤەر دووبارە دامەزرێنراوەتەوە – دەستگەیشتن دووبارە دابمەزرێنە"), color = YELLOW) {
                    confirmReinstall(stored)
                })
            }
        }
        if (busy != "fp") box.addView(button(t("Fingerabdruck prüfen", "Check fingerprint", "پشکنینی پەنجەمۆر"), primary = false) { checkFingerprint() })
        content.addView(box)
    }

    private fun checkFingerprint() {
        val s = SshCredentialVault.load(this) ?: return
        work("fp") {
            var found = ""
            val ssh = SshKeys.client(null, seen = { fp, _ -> found = fp })
            val err = try {
                ssh.connect(SshRoutes.pickHost(this, s), s.port)
                null
            } catch (e: Throwable) {
                if (found.isBlank()) friendly(e) else null
            } finally {
                runCatching { ssh.disconnect() }
            }
            ui { fpState = FpState(s.hostFingerprint, found, err) }
        }
    }

    private fun confirmReinstall(stored: SshCredentialVault.Stored) {
        AlertDialog.Builder(this)
            .setTitle(t("Neuen Fingerabdruck akzeptieren?", "Accept new fingerprint?", "پەنجەمۆری نوێ قبووڵ بکرێت؟"))
            .setMessage(t(
                "Du gibst gleich das Passwort für ${stored.user}@${stored.host} ein. Die App zeigt den neuen Fingerabdruck noch einmal zur Bestätigung, richtet einen neuen App-Schlüssel ein und scannt den Server. Deine Auswahl bleibt erhalten.\n\nDanach hier einen neuen Steckbrief erstellen – der Vergleich zeigt, was nach der Neuinstallation noch fehlt.",
                "You will enter the password for ${stored.user}@${stored.host}. The app shows the new fingerprint again for confirmation, sets up a new app key and scans the server. Your selection is kept.\n\nThen create a new profile here – the comparison shows what is still missing after the reinstall.", "ئێستا وشەی نهێنیی ${stored.user}@${stored.host} دەنووسیت. ئەپەکە پەنجەمۆرە نوێیەکە جارێکی تر بۆ پشتڕاستکردنەوە پیشان دەدات، کلیلێکی نوێی ئەپ دادەمەزرێنێت و سێرڤەرەکە دەپشکنێت. هەڵبژاردنەکەت دەمێنێتەوە.\n\nدواتر لێرە ناسنامەیەکی نوێ دروست بکە – بەراوردەکە پیشان دەدات دوای دامەزراندنەوە چی هێشتا کەمە."))
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .setPositiveButton(t("Weiter", "Continue", "بەردەوام بە")) { _, _ ->
                fpState = null
                startActivity(Intent(this, ServerSetupActivity::class.java)
                    .putExtra(EXTRA_SETUP_MODE, SETUP_MODE_ACCESS)
                    .putExtra(EXTRA_PREFILL_HOST, stored.host)
                    .putExtra(EXTRA_PREFILL_PORT, stored.port)
                    .putExtra(EXTRA_PREFILL_USER, stored.user))
            }
            .show()
    }

    // ---------- 2. Steckbrief ----------

    private fun snapshotCard() {
        val list = ServerSnapshot.list(this)
        val box = card()
        title(box, t("2. Server-Steckbrief", "2. Server profile", "٢. ناسنامەی سێرڤەر"))
        note(box, t(
            "Hält fest, was auf deinem Server ist: Festplatten (UUID, Label, Seriennummer), Einhängepunkte, /etc/fstab, Docker-Container mit Compose-Ordner und Volumes, Dienste, offene Ports. Wird zusätzlich einmal pro Woche automatisch erstellt.",
            "Records what is on your server: disks (UUID, label, serial), mount points, /etc/fstab, Docker containers with compose folder and volumes, services, open ports. Also created automatically once a week.", "تۆمار دەکات چی لەسەر سێرڤەرەکەتە: دیسکەکان (UUID، ناونیشانە، ژمارەی زنجیرە)، خاڵەکانی بەستنەوە، /etc/fstab، کۆنتەینەرەکانی Docker لەگەڵ فۆڵدەری compose و volume ەکان، خزمەتگوزارییەکان، پۆرتە کراوەکان. هەروەها هەفتەی جارێک خۆکارانە دروست دەکرێت."))

        if (busy == "snap") {
            note(box, t("Lese den Server …", "Reading the server …", "سێرڤەرەکە دەخوێنرێتەوە …"))
            box.addView(ProgressBar(this))
            content.addView(box)
            return
        }
        val latest = list.firstOrNull()
        if (latest == null) note(box, t("Noch kein Steckbrief vorhanden.", "No profile yet.", "هێشتا هیچ ناسنامەیەک نییە."), YELLOW)
        else note(box, t("Neuester: ", "Latest: ", "نوێترین: ") + ServerSnapshot.time(this, latest.takenAt) +
            (if (latest.auto) t(" (automatisch)", " (automatic)", " (خۆکار)") else "") +
            " · ${latest.disks.size} " + t("Laufwerke", "drives", "دیسک") + " · ${latest.containers.size} Container · ${list.size} " + t("gespeichert", "stored", "پاشەکەوتکراو"), TEXT)

        box.addView(button(t("Jetzt Steckbrief erstellen", "Create profile now", "ئێستا ناسنامە دروست بکە")) {
            work("snap") {
                ServerSnapshot.take(this)
                ui { baseTakenAt = 0L; message = t("✓ Steckbrief gespeichert.", "✓ Profile saved.", "✓ ناسنامە پاشەکەوت کرا.") to GREEN }
            }
        })

        if (latest != null && list.size >= 2) {
            val base = list.firstOrNull { it.takenAt == baseTakenAt && it.takenAt != latest.takenAt } ?: list[1]
            val diffs = ServerSnapshot.compare(this, base, latest)
            val problems = diffs.count { it.severity == ServerSnapshot.Severity.PROBLEM }
            val cmp = card(if (problems > 0) RED else STROKE)
            cmp.addView(label(t("Vergleich", "Comparison", "بەراورد"), TEXT, 15f, bold = true))
            note(cmp, t("Vorher: ", "Before: ", "پێشتر: ") + ServerSnapshot.time(this, base.takenAt) + "\n" +
                t("Jetzt: ", "Now: ", "ئێستا: ") + ServerSnapshot.time(this, latest.takenAt))
            if (diffs.isEmpty()) note(cmp, t("✓ Keine Unterschiede.", "✓ No differences.", "✓ هیچ جیاوازییەک نییە."), GREEN)
            else {
                note(cmp, t("$problems fehlt/kaputt · ${diffs.size - problems} weitere Änderungen",
                    "$problems missing/broken · ${diffs.size - problems} other changes", "$problems کەم/تێکچوو · ${diffs.size - problems} گۆڕانکاریی تر"), if (problems > 0) RED else YELLOW)
                diffs.take(40).forEach { d ->
                    val color = when (d.severity) {
                        ServerSnapshot.Severity.PROBLEM -> RED
                        ServerSnapshot.Severity.CHANGE -> YELLOW
                        ServerSnapshot.Severity.NEW -> MUTED
                    }
                    cmp.addView(label("${ServerSnapshot.mark(d.severity)} ${d.area}: ${d.text}", color, 13f).apply { setPadding(0, dp(6), 0, 0) })
                }
                if (diffs.size > 40) note(cmp, t("… und ${diffs.size - 40} weitere (siehe Teilen).", "… and ${diffs.size - 40} more (see Share).", "… و ${diffs.size - 40} ی تر (بڕوانە هاوبەشکردن)."))
            }
            cmp.addView(button(t("Anderen „Vorher“-Stand wählen", "Choose another \"before\"", "«پێشتر»ێکی تر هەڵبژێرە"), primary = false) { chooseBase(list, latest) })
            box.addView(cmp)
        }

        if (latest != null) {
            box.addView(button(t("Steckbrief ansehen", "View profile", "بینینی ناسنامە"), primary = false) { showFull(latest) })
            box.addView(button(t("Teilen / als Datei speichern", "Share / save as file", "هاوبەشکردن / پاشەکەوتکردن وەک فایل"), primary = false) { shareLatest(list) })
            box.addView(button(t("Verlauf verwalten", "Manage history", "بەڕێوەبردنی مێژوو"), primary = false, color = MUTED) { manageHistory(list) })
        }
        content.addView(box)
    }

    private fun chooseBase(list: List<ServerSnapshot.Snapshot>, latest: ServerSnapshot.Snapshot) {
        val older = list.filter { it.takenAt != latest.takenAt }
        val names = older.map { ServerSnapshot.time(this, it.takenAt) + if (it.auto) t(" (automatisch)", " (automatic)", " (خۆکار)") else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(t("Vergleichen mit (Stand vor dem Absturz)", "Compare with (state before the crash)", "بەراورد لەگەڵ (دۆخی پێش وەستان)"))
            .setItems(names) { _, i -> baseTakenAt = older[i].takenAt; render() }
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .show()
    }

    private fun currentText(list: List<ServerSnapshot.Snapshot>): String {
        val latest = list.first()
        val base = list.firstOrNull { it.takenAt == baseTakenAt && it.takenAt != latest.takenAt } ?: list.getOrNull(1)
        return if (base != null) ServerSnapshot.asText(this, latest, ServerSnapshot.compare(this, base, latest), base)
        else ServerSnapshot.asText(this, latest)
    }

    private fun shareLatest(list: List<ServerSnapshot.Snapshot>) {
        val text = currentText(list)
        AlertDialog.Builder(this)
            .setTitle(t("Steckbrief weitergeben", "Hand over profile", "پێدانی ناسنامە"))
            .setMessage(t(
                "Der Steckbrief enthält Hostname, IP-Adressen, Festplatten-Seriennummern und Ordnerpfade deines Servers (keine Passwörter). Nur an Orte geben, denen du vertraust.",
                "The profile contains your server's hostname, IP addresses, disk serial numbers and folder paths (no passwords). Only hand it to places you trust.", "ناسنامەکە ناوی هۆست، ناونیشانەکانی IP، ژمارەی زنجیرەی دیسکەکان و ڕێڕەوی فۆڵدەرەکانی سێرڤەرەکەتی تێدایە (هیچ وشەیەکی نهێنی نا). تەنها بیدە بە شوێنێک کە متمانەت پێیەتی."))
            .setNegativeButton(t("Als Datei speichern", "Save as file", "پاشەکەوتکردن وەک فایل")) { _, _ ->
                pendingText = text
                saveText.launch("server-steckbrief-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())}.txt")
            }
            .setPositiveButton(t("Teilen", "Share", "هاوبەشکردن")) { _, _ ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, t("Server-Steckbrief", "Server profile", "ناسنامەی سێرڤەر"))
                    .putExtra(Intent.EXTRA_TEXT, text), t("Teilen", "Share", "هاوبەشکردن")))
            }
            .setNeutralButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .show()
    }

    private fun manageHistory(list: List<ServerSnapshot.Snapshot>) {
        val names = list.map { ServerSnapshot.time(this, it.takenAt) + if (it.auto) t(" (automatisch)", " (automatic)", " (خۆکار)") else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(t("Steckbrief löschen", "Delete profile", "سڕینەوەی ناسنامە"))
            .setItems(names) { _, i ->
                AlertDialog.Builder(this)
                    .setMessage(t("Steckbrief vom ${names[i]} löschen?", "Delete profile from ${names[i]}?", "ناسنامەی ${names[i]} بسڕدرێتەوە؟"))
                    .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
                    .setPositiveButton(t("Löschen", "Delete", "سڕینەوە")) { _, _ -> ServerSnapshot.delete(this, list[i].takenAt); render() }
                    .show()
            }
            .setNegativeButton(t("Schließen", "Close", "داخستن"), null)
            .show()
    }

    private fun showFull(s: ServerSnapshot.Snapshot) {
        content.removeAllViews()
        header(t("Steckbrief", "Profile", "ناسنامە")) { render() }
        val box = card()
        box.addView(label(ServerSnapshot.asText(this, s), TEXT, 13f).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        })
        content.addView(box)
        content.addView(button(t("Zurück", "Back", "گەڕانەوە"), primary = false) { render() })
        scroll.post { scroll.scrollTo(0, 0) }
    }

    // ---------- 3. App-Schlüssel auf dem Server ----------

    private fun keysCard(stored: SshCredentialVault.Stored) {
        val box = card()
        title(box, t("3. App-Schlüssel auf dem Server", "3. App keys on the server", "٣. کلیلەکانی ئەپ لەسەر سێرڤەر"))
        note(box, t(
            "Jedes Handy mit dieser App hat einen eigenen Schlüssel in ~/.ssh/authorized_keys. Schlüssel alter oder verlorener Handys solltest du entfernen.",
            "Every phone with this app has its own key in ~/.ssh/authorized_keys. Remove keys of old or lost phones.", "هەر مۆبایلێک کە ئەم ئەپەی هەیە کلیلێکی تایبەتی لە ~/.ssh/authorized_keys دا هەیە. کلیلی مۆبایلە کۆن یان ونبووەکان لاببە."))
        val list = keys
        when {
            busy == "keys" -> box.addView(ProgressBar(this))
            list == null -> box.addView(button(t("Schlüssel anzeigen", "Show keys", "پیشاندانی کلیلەکان"), primary = false) { loadKeys(stored) })
            list.isEmpty() -> note(box, t("Keine App-Schlüssel gefunden (Anmeldung per Passwort).", "No app keys found (password login).", "هیچ کلیلێکی ئەپ نەدۆزرایەوە (چوونەژوورەوە بە وشەی نهێنی)."))
            else -> list.forEach { k ->
                val row = card(if (k.own) GREEN else STROKE)
                row.addView(label(k.comment.ifBlank { k.type }, TEXT, 14f, bold = true))
                row.addView(label(if (k.own) t("Dieses Handy", "This phone", "ئەم مۆبایلە") else "…" + k.wire.takeLast(16), if (k.own) GREEN else MUTED, 12f))
                if (!k.own) row.addView(button(t("Entfernen", "Remove", "لابردن"), primary = false, color = RED) { confirmRemoveKey(stored, k) })
                box.addView(row)
            }
        }
        content.addView(box)
    }

    private fun connect(s: SshCredentialVault.Stored): net.schmizz.sshj.SSHClient {
        val ssh = SshKeys.client(s.hostFingerprint)
        ssh.connect(SshRoutes.pickHost(this, s), s.port)
        SshCredentialVault.authenticate(ssh, s)
        return ssh
    }

    private fun loadKeys(s: SshCredentialVault.Stored) {
        work("keys") {
            val own = if (s.usesKey) SshKeys.wireBase64(SshKeys.keyPair(s.privateKey, s.publicKey).public) else ""
            val ssh = connect(s)
            val out = try {
                ServerInventoryScanner.exec(ssh, "grep -n '${SshKeys.COMMENT_PREFIX}' ~/.ssh/authorized_keys 2>/dev/null; echo ZANA_KEYS_END", 20)
            } finally { runCatching { ssh.disconnect() } }
            if (!out.contains("ZANA_KEYS_END")) error(t("keine Antwort", "no answer", "هیچ وەڵامێک نەهات"))
            val parsed = out.lines().mapNotNull { KEY_LINE.find(it.trim()) }.map {
                KeyLine(it.groupValues[3], it.groupValues[2], it.groupValues[4].trim(), it.groupValues[3] == own)
            }.distinctBy { it.wire }.sortedByDescending { it.own }
            ui { keys = parsed }
        }
    }

    private fun confirmRemoveKey(s: SshCredentialVault.Stored, k: KeyLine) {
        AlertDialog.Builder(this)
            .setTitle(t("Schlüssel entfernen?", "Remove key?", "کلیل لاببرێت؟"))
            .setMessage(t(
                "„${k.comment}“ wird aus ~/.ssh/authorized_keys von ${s.user}@${s.host} entfernt. Das Handy mit diesem Schlüssel kann sich danach nicht mehr anmelden. Andere Schlüssel bleiben unberührt.",
                "\"${k.comment}\" is removed from ~/.ssh/authorized_keys of ${s.user}@${s.host}. The phone with this key can no longer log in. Other keys stay untouched.", "«${k.comment}» لە ~/.ssh/authorized_keys ی ${s.user}@${s.host} لادەبرێت. ئەو مۆبایلەی ئەم کلیلەی هەیە چیتر ناتوانێت بچێتە ژوورەوە. کلیلەکانی تر دەستیان لێ نادرێت."))
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .setPositiveButton(t("Entfernen", "Remove", "لابردن")) { _, _ ->
                work("keys") {
                    require(k.wire.matches(Regex("[A-Za-z0-9+/=]+"))) { "invalid key" }
                    val ssh = connect(s)
                    val out = try { ServerInventoryScanner.exec(ssh, SshKeys.removeCommand(k.wire), 20) }
                    finally { runCatching { ssh.disconnect() } }
                    if (!out.contains("ZANA_KEY_REMOVED")) error(t("keine Bestätigung vom Server", "no confirmation from server", "هیچ پشتڕاستکردنەوەیەک لە سێرڤەرەوە نەهات"))
                    ui {
                        keys = keys?.filter { it.wire != k.wire }
                        message = t("✓ Schlüssel entfernt.", "✓ Key removed.", "✓ کلیل لابرا.") to GREEN
                    }
                }
            }
            .show()
    }

    // ---------- 4. App-Einstellungen sichern / laden ----------

    private fun backupCard(stored: SshCredentialVault.Stored?) {
        val box = card()
        title(box, t(if (stored == null) "Sicherung laden" else "4. App-Einstellungen sichern",
            if (stored == null) "Load backup" else "4. Back up app settings", if (stored == null) "بارکردنی پاشەکەوتی یەدەگ" else "٤. پاشەکەوتی یەدەگی ڕێکخستنەکانی ئەپ"))
        note(box, t(
            "Speichert Serveradresse, Benutzer, Fingerabdruck, Heimnetz-Adresse, Auswahl und Warn-Einstellungen in eine Datei. Passwort und Schlüssel sind NIE enthalten – nach dem Laden gibst du das Passwort einmal ein.",
            "Saves server address, user, fingerprint, home network address, selection and alert settings to a file. Password and key are NEVER included – after loading you enter the password once.", "ناونیشانی سێرڤەر، بەکارهێنەر، پەنجەمۆر، ناونیشانی تۆڕی ماڵەوە، هەڵبژاردن و ڕێکخستنەکانی ئاگاداری لە فایلێکدا پاشەکەوت دەکات. وشەی نهێنی و کلیل هەرگیز تێیدا نین – دوای بارکردن یەک جار وشەی نهێنی دەنووسیت."))
        if (stored != null) box.addView(button(t("Sicherung speichern", "Save backup", "پاشەکەوتکردنی یەدەگ"), primary = false) {
            pendingText = runCatching { AppBackup.export(this) }.getOrElse { "" }
            if (pendingText.isBlank()) return@button
            saveBackup.launch("server-monitor-einstellungen.json")
        })
        box.addView(button(t("Sicherung laden", "Load backup", "بارکردنی پاشەکەوتی یەدەگ"), primary = stored == null) {
            openBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        })
        content.addView(box)
    }

    private fun writeUri(uri: android.net.Uri, text: String) {
        val ok = runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }.isSuccess
        Toast.makeText(this, if (ok) t("Gespeichert.", "Saved.", "پاشەکەوت کرا.") else t("Speichern fehlgeschlagen.", "Saving failed.", "پاشەکەوتکردن سەرکەوتوو نەبوو."), Toast.LENGTH_LONG).show()
    }

    private fun loadBackup(uri: android.net.Uri) {
        val parsed = runCatching {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().take(2_000_000).toByteArray().toString(Charsets.UTF_8) }
            AppBackup.parse(text)
        }.getOrElse {
            AlertDialog.Builder(this).setMessage(t("Diese Datei ist keine Sicherung dieser App.", "This file is not a backup of this app.", "ئەم فایلە پاشەکەوتی یەدەگی ئەم ئەپە نییە."))
                .setPositiveButton(Lang.ok(this), null).show()
            return
        }
        val s = parsed.server
        val current = SshCredentialVault.load(this)
        AlertDialog.Builder(this)
            .setTitle(t("Sicherung laden?", "Load backup?", "پاشەکەوتی یەدەگ بار بکرێت؟"))
            .setMessage(t(
                "Server: ${s.user}@${s.host}:${s.port}\nGesichert: ${ServerSnapshot.time(this, parsed.exportedAt)}\n\nAuswahl und Warn-Einstellungen werden übernommen" +
                    (if (current != null) " und ersetzen die jetzigen" else "") +
                    ". Danach gibst du das Passwort ein, die App prüft den Fingerabdruck und richtet einen neuen App-Schlüssel ein.",
                "Server: ${s.user}@${s.host}:${s.port}\nSaved: ${ServerSnapshot.time(this, parsed.exportedAt)}\n\nSelection and alert settings are taken over" +
                    (if (current != null) " and replace the current ones" else "") +
                    ". Then you enter the password, the app checks the fingerprint and sets up a new app key.", "سێرڤەر: ${s.user}@${s.host}:${s.port}\nپاشەکەوتکراو: ${ServerSnapshot.time(this, parsed.exportedAt)}\n\nهەڵبژاردن و ڕێکخستنەکانی ئاگاداری وەردەگیرێن" + (if (current != null) " و شوێنی ئەوانەی ئێستا دەگرنەوە" else "") + ". دواتر وشەی نهێنی دەنووسیت، ئەپەکە پەنجەمۆرەکە دەپشکنێت و کلیلێکی نوێی ئەپ دادەمەزرێنێت."))
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .setPositiveButton(t("Laden", "Load", "بارکردن")) { _, _ ->
                AppBackup.applyPrefs(this, parsed)
                prefs().edit()
                    .putString("import_host", s.host)
                    .putString("import_local", s.localHost)
                    .putString("import_fp", s.fingerprint)
                    .apply()
                startActivity(Intent(this, ServerSetupActivity::class.java)
                    .putExtra(EXTRA_SETUP_MODE, SETUP_MODE_ACCESS)
                    .putExtra(EXTRA_PREFILL_HOST, s.host)
                    .putExtra(EXTRA_PREFILL_PORT, s.port)
                    .putExtra(EXTRA_PREFILL_USER, s.user))
            }
            .show()
    }

    /** Nach dem Import: sobald der Zugang eingerichtet ist, die Heimnetz-Adresse übernehmen. */
    private fun applyPendingImport() {
        val p = prefs()
        val host = p.getString("import_host", null) ?: return
        val s = SshCredentialVault.load(this) ?: return
        if (s.host != host) return
        val local = p.getString("import_local", "").orEmpty()
        val fp = p.getString("import_fp", "").orEmpty()
        if (local.isNotBlank() && s.localHost.isBlank()) SshCredentialVault.setLocalHost(this, local)
        if (fp.isNotBlank() && fp != s.hostFingerprint) message = t(
            "Hinweis: Der Fingerabdruck weicht von der Sicherung ab. Das ist normal, wenn der Server inzwischen neu installiert wurde.",
            "Note: The fingerprint differs from the backup. That is normal if the server has been reinstalled since.", "تێبینی: پەنجەمۆرەکە جیاوازە لەوەی پاشەکەوتی یەدەگەکە. ئەمە ئاساییە ئەگەر سێرڤەرەکە لەو کاتەوە دووبارە دامەزرێنرابێتەوە.") to YELLOW
        else message = t("✓ Sicherung übernommen.", "✓ Backup restored.", "✓ پاشەکەوتی یەدەگ گەڕێنرایەوە.") to GREEN
        p.edit().remove("import_host").remove("import_local").remove("import_fp").apply()
    }

    // ---------- Sicherheitsregeln ----------

    private fun rulesCard() {
        val box = card()
        title(box, t("Nach einem Absturz – Reihenfolge", "After a crash – order", "دوای وەستانی سێرڤەر – ڕیزبەندی"))
        note(box, t(
            "1. Fingerabdruck prüfen. Neu installiert → Zugang neu einrichten.\n" +
                "2. Neuen Steckbrief erstellen und mit dem Stand vor dem Absturz vergleichen.\n" +
                "3. Fehlende Festplatten über UUID, Label und Seriennummer zuordnen – nie nach Gerätename (sda/sdb), der kann sich ändern.\n" +
                "4. /etc/fstab nur mit Backup ändern und mit „mount -a“ testen, bevor du neu startest.\n" +
                "5. Keine Festplatte formatieren, nur weil sie fehlt oder „unbekannt“ ist.\n" +
                "6. Container aus den Compose-Ordnern wieder starten (docker compose up -d), dann Steckbrief erneut vergleichen.",
            "1. Check the fingerprint. Reinstalled → set up access again.\n" +
                "2. Create a new profile and compare it with the state before the crash.\n" +
                "3. Match missing disks by UUID, label and serial – never by device name (sda/sdb), it can change.\n" +
                "4. Only change /etc/fstab with a backup and test with \"mount -a\" before rebooting.\n" +
                "5. Never format a disk just because it is missing or \"unknown\".\n" +
                "6. Start containers again from their compose folders (docker compose up -d), then compare the profile again.", "١. پەنجەمۆرەکە بپشکنە. دووبارە دامەزرێنراوەتەوە ← دەستگەیشتن دووبارە دابمەزرێنە.\n" + "٢. ناسنامەیەکی نوێ دروست بکە و بەراوردی بکە لەگەڵ دۆخی پێش وەستان.\n" + "٣. دیسکە کەمەکان بە UUID، ناونیشانە و ژمارەی زنجیرە بناسەرەوە – هەرگیز بە ناوی ئامێر (sda/sdb)، چونکە دەگۆڕێت.\n" + "٤. /etc/fstab تەنها لەگەڵ پاشەکەوتی یەدەگ بگۆڕە و پێش دەستپێکردنەوە بە «mount -a» تاقی بکەرەوە.\n" + "٥. هەرگیز دیسکێک فۆرمات مەکە تەنها لەبەر ئەوەی کەمە یان «نەناسراوە».\n" + "٦. کۆنتەینەرەکان لە فۆڵدەرەکانی compose ەوە دووبارە دەست پێ بکەرەوە (docker compose up -d)، دواتر جارێکی تر ناسنامەکە بەراورد بکە."))
        content.addView(box)
    }
}
