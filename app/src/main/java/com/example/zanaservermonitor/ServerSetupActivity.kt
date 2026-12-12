package com.example.zanaservermonitor

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.zanaservermonitor.MonitorTargets.Target
import com.example.zanaservermonitor.MonitorTargets.Type
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.userauth.UserAuthException
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.DateFormat
import java.util.Date

/** Intent-Extra: Lokal-Kachel öffnet den Assistenten im Heimnetz-Modus. */
const val EXTRA_SETUP_MODE = "zana_setup_mode"
const val SETUP_MODE_LOCAL = "local"
/** Monitor: direkt die Auswahl bearbeiten. */
const val SETUP_MODE_SELECTION = "selection"
/** Wiederherstellung: direkt das Zugangsformular (z. B. nach Neuinstallation des Servers oder Import). */
const val SETUP_MODE_ACCESS = "access"
const val EXTRA_PREFILL_HOST = "zana_prefill_host"
const val EXTRA_PREFILL_PORT = "zana_prefill_port"
const val EXTRA_PREFILL_USER = "zana_prefill_user"

/**
 * ZANA_INTERNET_SETUP_V1
 * Geführter Assistent hinter der Internet-Kachel:
 * Zugang → Fingerprint bestätigen → App-Schlüssel einrichten → Scan → Auswahl.
 * Universell für jeden Linux-Server. Einzige Änderung am Server:
 * eine Zeile in ~/.ssh/authorized_keys, nur nach Zustimmung.
 */
class ServerSetupActivity : AppCompatActivity() {

    private companion object {
        const val TAG = "ZanaSetup"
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

    // Eingaben dieses Durchlaufs. Das Passwort bleibt nur im Arbeitsspeicher.
    private var host = ""
    private var port = 22
    private var user = "root"
    private var password = ""
    private var fingerprint = ""
    private var keyAlgorithm = ""

    /** Bearbeitbarer Zustand der Auswahlliste. */
    private class Row(var target: Target)
    private val rows = linkedMapOf<String, Row>()
    private var pendingSnapshot: MonitorTargets.Snapshot? = null

    /** Lokal-Kachel: Assistent arbeitet mit dem Heimnetz-Weg. */
    private val localMode: Boolean
        get() = intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_LOCAL

    private var afterLocalPermission: ((Boolean) -> Unit)? = null
    private val localPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            afterLocalPermission?.invoke(granted)
            afterLocalPermission = null
        }

    // ---------- Grundgerüst ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageSettings.applySelectedLanguage(this)
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(32))
        }
        scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(content)
        }
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val stored = SshCredentialVault.load(this)
        intent.getStringExtra(EXTRA_PREFILL_HOST)?.takeIf { it.isNotBlank() }?.let {
            host = it
            port = intent.getIntExtra(EXTRA_PREFILL_PORT, 22)
            user = intent.getStringExtra(EXTRA_PREFILL_USER)?.takeIf { u -> u.isNotBlank() } ?: user
        }
        when {
            intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_ACCESS -> showAccessForm(stored)
            intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_LOCAL -> showLocalEntry(stored)
            intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_SELECTION && stored != null ->
                MonitorTargets.load(this, stored.host)?.let { showSelection(stored.host, it) } ?: runScan()
            stored != null && MonitorTargets.isConfigured(this, stored.host) -> showOverview(stored)
            else -> showAccessForm(stored)
        }
    }

    private fun t(de: String, en: String, ckb: String): String = Lang.pick(this, de, en, ckb)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun ui(block: () -> Unit) = runOnUiThread { if (!isFinishing && !isDestroyed) block() }

    private fun background(onError: (Throwable) -> Unit, block: () -> Unit) {
        Thread {
            try {
                block()
            } catch (e: Throwable) {
                Log.w(TAG, "Setup step failed: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                ui { onError(e) }
            }
        }.start()
    }

    private fun reset(title: String, subtitle: String? = null) {
        content.removeAllViews()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(14))
        }
        header.addView(TextView(this).apply {
            text = "←"
            textSize = 24f
            setTextColor(TEXT)
            setPadding(dp(4), 0, dp(16), 0)
            contentDescription = t("Zurück", "Back", "گەڕانەوە")
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = title
            textSize = 21f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(TEXT)
        })
        content.addView(header)
        if (subtitle != null) content.addView(label(subtitle, MUTED, 14f).apply { setPadding(0, 0, 0, dp(12)) })
        scroll.scrollTo(0, 0)
    }

    private fun label(text: String, color: Int = TEXT, size: Float = 15f, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    private fun cardBg(stroke: Int = STROKE) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(CARD)
        setStroke(dp(1), stroke)
    }

    private fun card(stroke: Int = STROKE): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(stroke)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
    }

    private fun button(text: String, primary: Boolean = true, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 15f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (primary) Color.parseColor("#06202A") else ACCENT)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            if (primary) setColor(ACCENT) else { setColor(Color.TRANSPARENT); setStroke(dp(1), ACCENT) }
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
        setOnClickListener { onClick() }
    }

    private fun input(hint: String, value: String, type: Int) = EditText(this).apply {
        this.hint = hint
        setText(value)
        inputType = type
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        textSize = 16f
        isSingleLine = true
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.parseColor("#0F1B28"))
            setStroke(dp(1), STROKE)
        }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) }
    }

    private fun fieldLabel(text: String) = label(text, MUTED, 13f).apply { setPadding(0, dp(12), 0, 0) }

    private fun friendlyError(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.toList()
        return when {
            chain.any { it is UserAuthException } -> t(
                "Anmeldung abgelehnt. Benutzer oder Passwort stimmt nicht, oder der Server erlaubt diese Anmeldung nicht.",
                "Login rejected. User or password is wrong, or the server does not allow this login."
            , "چوونەژوورەوە ڕەتکرایەوە. بەکارهێنەر یان وشەی نهێنی هەڵەیە، یان سێرڤەرەکە ڕێگە بەم چوونەژوورەوەیە نادات.")
            chain.any { it is UnknownHostException } -> t(
                "Adresse nicht gefunden. Bitte Schreibweise prüfen.",
                "Address not found. Please check the spelling."
            , "ناونیشان نەدۆزرایەوە. تکایە ڕێنووسەکەی بپشکنە.")
            chain.any { it is ConnectException || it is NoRouteToHostException } -> t(
                "Server antwortet nicht auf diesem Port. Ist SSH aktiv und der Port richtig? Bei einer Tailscale-Adresse: Ist Tailscale auf dem Handy verbunden?",
                "Server does not answer on this port. Is SSH running and the port correct? For a Tailscale address: is Tailscale connected on this phone?"
            , "سێرڤەر لەسەر ئەم پۆرتە وەڵام ناداتەوە. ئایا SSH کار دەکات و پۆرتەکە دروستە؟ بۆ ناونیشانی Tailscale: ئایا Tailscale لەسەر ئەم مۆبایلە پەیوەستە؟")
            chain.any { it is SocketTimeoutException } -> t(
                "Zeitüberschreitung. Der Server ist von diesem Handy aus gerade nicht erreichbar.",
                "Timed out. The server is not reachable from this phone right now."
            , "کات بەسەرچوو. سێرڤەر لە ئێستادا لەم مۆبایلەوە بەردەست نییە.")
            else -> t("Fehler: ", "Error: ", "هەڵە: ") + Lang.error(this, e)
        }
    }

    private fun showError(title: String, e: Throwable, retry: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(friendlyError(e))
            .setPositiveButton(t("Erneut versuchen", "Try again", "دووبارە هەوڵ بدەرەوە")) { _, _ -> retry() }
            .setNegativeButton(t("Zurück", "Back", "گەڕانەوە"), null)
            .show()
    }

    private fun busy(title: String, message: String): TextView {
        reset(title)
        val box = card()
        box.addView(ProgressBar(this).apply { isIndeterminate = true })
        val status = label(message, TEXT, 15f).apply { setPadding(0, dp(12), 0, 0) }
        box.addView(status)
        content.addView(box)
        return status
    }

    // ---------- Schritt 1: Zugang ----------

    private fun showAccessForm(stored: SshCredentialVault.Stored?) {
        if (stored != null && host.isBlank()) {
            host = stored.host; port = stored.port; user = stored.user
        }
        reset(
            if (localMode) t("Im Heimnetz verbinden", "Connect in home network", "پەیوەندی لە تۆڕی ماڵەوە") else t("Server verbinden", "Connect server", "پەیوەندی بە سێرڤەرەوە"),
            t(
                "Die App meldet sich per SSH an deinem Server an, findet Webseiten, Programme und Festplatten und fragt dann, was sie beobachten soll.",
                "The app logs in to your server via SSH, finds websites, apps and disks, and then asks what to watch."
            , "ئەپەکە لە ڕێگەی SSH ەوە دەچێتە ناو سێرڤەرەکەت، ماڵپەڕ، ئەپ و دیسکەکان دەدۆزێتەوە، دواتر دەپرسێت چی چاودێری بکات.")
        )
        val form = card()
        form.addView(fieldLabel(
            if (localMode) t("Adresse im Heimnetz (Name oder IP)", "Home network address (name or IP)", "ناونیشانی تۆڕی ماڵەوە (ناو یان IP)")
            else t("Adresse (Tailscale-IP, Hostname oder Domain)", "Address (Tailscale IP, hostname or domain)", "ناونیشان (IP ی Tailscale، ناوی هۆست یان دۆمەین)")
        ))
        val hostIn = input(if (localMode) "debian.fritz.box / 192.168.1.20" else "100.x.y.z / server.example.com", host,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        form.addView(hostIn)
        form.addView(fieldLabel(t("SSH-Port", "SSH port", "پۆرتی SSH")))
        val portIn = input("22", port.toString(), InputType.TYPE_CLASS_NUMBER)
        form.addView(portIn)
        form.addView(fieldLabel(t("Benutzer", "User", "بەکارهێنەر")))
        val userIn = input("root", user, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        form.addView(userIn)
        form.addView(fieldLabel(t("Passwort (wird nur für die Einrichtung benutzt)", "Password (used for setup only)", "وشەی نهێنی (تەنها بۆ دامەزراندن بەکاردێت)")))
        val pwIn = input("", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        form.addView(pwIn)
        content.addView(form)

        if (localMode) {
            val hint = card(Color.parseColor("#3A5A2A"))
            hint.addView(label(t("Name oder IP?", "Name or IP?", "ناو یان IP؟"), GREEN, 14f, bold = true))
            hint.addView(label(t(
                "• Name (z. B. debian.fritz.box): bleibt gültig, wenn der Router dem Server eine neue IP gibt. Funktioniert nur, wenn der Router den Namen kennt.\n• IP (z. B. 192.168.1.20): funktioniert immer, sollte im Router aber fest für den Server reserviert sein.\n\nDu musst zu Hause im WLAN sein.",
                "• Name (e.g. debian.fritz.box): stays valid if the router gives the server a new IP. Works only if the router knows the name.\n• IP (e.g. 192.168.1.20): always works, but should be reserved for the server in the router.\n\nYou need to be on your home Wi-Fi."
            , "• ناو (بۆ نموونە debian.fritz.box): ئەگەر ڕاوتەر IP ێکی نوێ بە سێرڤەرەکە بدات هەر دروست دەمێنێتەوە. تەنها کار دەکات ئەگەر ڕاوتەر ناوەکە بناسێت.\n• IP (بۆ نموونە 192.168.1.20): هەمیشە کار دەکات، بەڵام دەبێت لە ڕاوتەردا بۆ سێرڤەرەکە تەرخان بکرێت.\n\nدەبێت لەسەر Wi-Fi ی ماڵەوە بیت."), MUTED, 13f).apply { setPadding(0, dp(4), 0, 0) })
            content.addView(hint)
        } else {
            val hint = card(Color.parseColor("#3A5A2A"))
            hint.addView(label(t("Sicherheitshinweis", "Security note", "تێبینیی ئاسایش"), GREEN, 14f, bold = true))
            hint.addView(label(t(
                "Am sichersten ist die Tailscale-Adresse deines Servers. Gib SSH nicht offen ins Internet frei: Bots probieren dort rund um die Uhr Passwörter durch.",
                "The safest choice is your server's Tailscale address. Don't expose SSH openly to the internet: bots try passwords there around the clock."
            , "سەلامەتترین هەڵبژاردن ناونیشانی Tailscale ی سێرڤەرەکەتە. SSH بە کراوەیی بۆ ئینتەرنێت مەکەرەوە: بۆتەکان لەوێ شەو و ڕۆژ وشەی نهێنی تاقی دەکەنەوە."), MUTED, 13f).apply { setPadding(0, dp(4), 0, 0) })
            content.addView(hint)
        }

        content.addView(button(t("Verbinden", "Connect", "پەیوەندیکردن")) {
            val h = ServerSettings.normalizeHost(hostIn.text.toString())
            val p = portIn.text.toString().trim().toIntOrNull()
            val u = userIn.text.toString().trim()
            val pw = pwIn.text.toString()
            when {
                h.isBlank() || !ServerSettings.isValidHost(h) ->
                    hostIn.error = t("Bitte gültige Adresse eingeben", "Please enter a valid address", "تکایە ناونیشانێکی دروست بنووسە")
                p == null || p !in 1..65535 -> portIn.error = t("Port 1–65535", "Port 1–65535", "پۆرت ١–٦٥٥٣٥")
                u.isBlank() || u.any { it.isWhitespace() } ->
                    userIn.error = t("Bitte Benutzer eingeben", "Please enter a user", "تکایە بەکارهێنەرێک بنووسە")
                pw.isEmpty() -> pwIn.error = t("Bitte Passwort eingeben", "Please enter the password", "تکایە وشەی نهێنی بنووسە")
                else -> {
                    host = h; port = p; user = u; password = pw
                    probeHostKey()
                }
            }
        })
    }

    // ---------- Schritt 2: Fingerprint ----------

    private fun probeHostKey() {
        busy(t("Verbinden", "Connecting", "پەیوەندی دەکرێت"), t("Server wird kontaktiert …", "Contacting server …", "پەیوەندی بە سێرڤەرەوە دەکرێت …"))
        var seenFp: String? = null
        var seenAlg = ""
        background({ e -> showError(t("Keine Verbindung", "No connection", "هیچ پەیوەندییەک نییە"), e) { showAccessForm(null) } }) {
            val ssh = SshKeys.client(null, { fp, alg -> seenFp = fp; seenAlg = alg })
            try {
                runCatching { ssh.connect(host, port) }.onFailure { if (seenFp == null) throw it }
            } finally {
                runCatching { ssh.disconnect() }
            }
            val fp = seenFp ?: error("no host key")
            ui {
                fingerprint = fp
                keyAlgorithm = seenAlg
                val stored = SshCredentialVault.load(this)
                val known = stored?.takeIf { it.host == host && it.port == port }?.hostFingerprint
                if (known == fp) testLogin() else showFingerprint(known)
            }
        }
    }

    private fun showFingerprint(previous: String?) {
        val changed = previous != null && previous != fingerprint
        reset(
            if (changed) t("Achtung: Server-Schlüssel geändert", "Warning: server key changed", "ئاگاداری: کلیلی سێرڤەر گۆڕاوە")
            else t("Server bestätigen", "Confirm server", "پشتڕاستکردنەوەی سێرڤەر")
        )
        val box = card(if (changed) RED else STROKE)
        box.addView(label(
            if (changed) t(
                "Der Server meldet sich mit einem ANDEREN Schlüssel als beim letzten Mal. Das passiert nach einer Neuinstallation – oder wenn sich jemand dazwischenschaltet. Nur fortfahren, wenn du den Server neu installiert hast.",
                "The server presents a DIFFERENT key than last time. This happens after a reinstall – or if someone is intercepting. Only continue if you reinstalled the server."
            , "سێرڤەرەکە کلیلێکی جیاواز لە جاری پێشوو پیشان دەدات. ئەمە دوای دامەزراندنەوە ڕوودەدات – یان ئەگەر کەسێک خۆی خستبێتە نێوانەوە. تەنها بەردەوام بە ئەگەر سێرڤەرەکەت دووبارە دامەزراندبێتەوە.") else t(
                "Erste Verbindung zu diesem Server. Prüfe am besten, ob der Fingerabdruck mit dem auf dem Server übereinstimmt (Befehl: ssh-keygen -lf /etc/ssh/ssh_host_*_key.pub).",
                "First connection to this server. Ideally check that the fingerprint matches the one on the server (command: ssh-keygen -lf /etc/ssh/ssh_host_*_key.pub)."
            , "یەکەم پەیوەندی بەم سێرڤەرەوە. باشترە بپشکنیت کە پەنجەمۆرەکە لەگەڵ ئەوەی سەر سێرڤەرەکە یەک دەگرێتەوە (فەرمان: ssh-keygen -lf /etc/ssh/ssh_host_*_key.pub)."),
            if (changed) RED else TEXT, 14f
        ))
        box.addView(label("$user@$host:$port", MUTED, 13f).apply { setPadding(0, dp(12), 0, 0) })
        box.addView(label("$keyAlgorithm  $fingerprint", ACCENT, 13f).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(6), 0, 0)
        })
        content.addView(box)
        content.addView(button(t("Vertrauen und anmelden", "Trust and log in", "متمانە بکە و بچۆ ژوورەوە")) { testLogin() })
        content.addView(button(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), primary = false) { showAccessForm(null) })
    }

    // ---------- Schritt 3: Anmeldung + Schlüssel ----------

    private fun passwordClient(): SSHClient {
        val ssh = SshKeys.client(fingerprint)
        ssh.connect(host, port)
        ssh.authPassword(user, password)
        return ssh
    }

    private fun testLogin() {
        busy(t("Anmelden", "Logging in", "چوونەژوورەوە"), t("Anmeldung wird geprüft …", "Checking login …", "چوونەژوورەوە دەپشکنرێت …"))
        background({ e -> showError(t("Anmeldung fehlgeschlagen", "Login failed", "چوونەژوورەوە سەرکەوتوو نەبوو"), e) { showAccessForm(null) } }) {
            val ssh = passwordClient()
            runCatching { ssh.disconnect() }
            ui { showKeyChoice() }
        }
    }

    private fun showKeyChoice() {
        reset(t("Dauerhafter Zugang", "Permanent access", "دەستگەیشتنی هەمیشەیی"))
        val box = card(ACCENT)
        box.addView(label(t("Empfohlen: App-Schlüssel", "Recommended: app key", "پێشنیارکراو: کلیلی ئەپ"), ACCENT, 16f, bold = true))
        box.addView(label(t(
            "Die App erzeugt einen eigenen SSH-Schlüssel und trägt ihn auf dem Server in ~/.ssh/authorized_keys ein. Das Passwort wird danach NICHT gespeichert. Du kannst den Schlüssel jederzeit auf dem Server löschen (Zeile mit „zana-server-monitor“).",
            "The app creates its own SSH key and adds it to ~/.ssh/authorized_keys on the server. The password is then NOT stored. You can remove the key on the server at any time (line containing \"zana-server-monitor\")."
        , "ئەپەکە کلیلێکی SSH ی تایبەت بە خۆی دروست دەکات و زیادی دەکات بۆ ~/.ssh/authorized_keys لەسەر سێرڤەرەکە. ئەوکات وشەی نهێنی پاشەکەوت ناکرێت. هەر کاتێک بتەوێت دەتوانیت کلیلەکە لەسەر سێرڤەرەکە لاببەیت (ئەو هێڵەی «zana-server-monitor» ی تێدایە)."), TEXT, 14f).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(box)
        content.addView(button(t("Schlüssel einrichten", "Set up key", "دامەزراندنی کلیل")) { installKey() })

        val alt = card()
        alt.addView(label(t("Alternative: Passwort speichern", "Alternative: store password", "جێگرەوە: پاشەکەوتکردنی وشەی نهێنی"), TEXT, 15f, bold = true))
        alt.addView(label(t(
            "Das Passwort wird verschlüsselt auf diesem Handy gespeichert. Am Server wird nichts geändert. Weniger sicher: Wer das entsperrte Handy hat, kann sich am Server anmelden.",
            "The password is stored encrypted on this phone. Nothing is changed on the server. Less secure: anyone with the unlocked phone can log in to the server."
        , "وشەی نهێنی بە شێوەی کۆدکراو لەسەر ئەم مۆبایلە پاشەکەوت دەکرێت. هیچ شتێک لەسەر سێرڤەر ناگۆڕدرێت. کەمتر سەلامەتە: هەر کەسێک مۆبایلە کراوەکەی هەبێت دەتوانێت بچێتە ناو سێرڤەرەکەوە."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(alt)
        content.addView(button(t("Passwort speichern", "Store password", "پاشەکەوتکردنی وشەی نهێنی"), primary = false) { storePasswordAndScan() })
    }

    private fun onAccessStored() {
        // Die Adresse der optionalen Zana-API wird NICHT überschrieben:
        // ServerReachability findet sie selbst (ZANA_REACHABILITY_V1).
        // Über die Lokal-Kachel eingerichtet: diese Adresse ist der Heimnetz-Weg.
        if (localMode) SshCredentialVault.setLocalHost(this, host)
    }

    private fun storePasswordAndScan() {
        SshCredentialVault.save(this, host, port, user, password, fingerprint)
        password = ""
        onAccessStored()
        runScan()
    }

    private fun installKey() {
        val status = busy(t("Schlüssel einrichten", "Setting up key", "کلیل دادەمەزرێت"), t("Schlüssel wird erzeugt …", "Generating key …", "کلیل دروست دەکرێت …"))
        val previous = SshCredentialVault.load(this)
            ?.takeIf { it.host == host && it.port == port && it.user == user && it.usesKey }
        background({ e ->
            AlertDialog.Builder(this)
                .setTitle(t("Schlüssel konnte nicht eingerichtet werden", "Key could not be set up", "کلیل نەتوانرا دابمەزرێت"))
                .setMessage(friendlyError(e) + "\n\n" + t(
                    "Du kannst stattdessen das Passwort verschlüsselt speichern.",
                    "You can store the password encrypted instead."
                , "دەتوانیت لەبری ئەوە وشەی نهێنی بە شێوەی کۆدکراو پاشەکەوت بکەیت."))
                .setPositiveButton(t("Passwort speichern", "Store password", "پاشەکەوتکردنی وشەی نهێنی")) { _, _ -> storePasswordAndScan() }
                .setNegativeButton(t("Zurück", "Back", "گەڕانەوە")) { _, _ -> showKeyChoice() }
                .show()
        }) {
            val key = SshKeys.generate()
            val oldWire = previous?.let {
                runCatching { SshKeys.wireBase64(SshKeys.keyPair(it.privateKey, it.publicKey).public) }.getOrNull()
            }
            ui { status.text = t("Schlüssel wird auf dem Server eingetragen …", "Adding key on the server …", "کلیل لەسەر سێرڤەرەکە زیاد دەکرێت …") }
            val ssh = passwordClient()
            try {
                // Alten App-Schlüssel erst entfernen, wenn der neue nachweislich funktioniert.
                val out = ServerInventoryScanner.exec(ssh, SshKeys.installCommand(key, null))
                check(out.contains("ZANA_KEY_OK")) { t("Eintragen fehlgeschlagen", "Adding failed", "زیادکردن سەرکەوتوو نەبوو") }
            } finally {
                runCatching { ssh.disconnect() }
            }

            ui { status.text = t("Anmeldung mit Schlüssel wird getestet …", "Testing key login …", "چوونەژوورەوە بە کلیل تاقی دەکرێتەوە …") }
            val verified = runCatching {
                val test = SshKeys.client(fingerprint)
                try {
                    test.connect(host, port)
                    SshKeys.authWithKey(test, user, key.privatePkcs8, key.publicX509)
                    check(test.isAuthenticated)
                    if (!oldWire.isNullOrBlank() && oldWire != key.wireBase64) {
                        runCatching { ServerInventoryScanner.exec(test, SshKeys.removeCommand(oldWire)) }
                    }
                } finally {
                    runCatching { test.disconnect() }
                }
            }
            if (verified.isFailure) {
                // Eingetragenen Schlüssel wieder entfernen, damit nichts Ungenutztes liegen bleibt.
                runCatching {
                    val c = passwordClient()
                    try { ServerInventoryScanner.exec(c, SshKeys.removeCommand(key.wireBase64)) }
                    finally { runCatching { c.disconnect() } }
                }
                throw IllegalStateException(
                    t(
                        "Der Server hat den Schlüssel nicht angenommen (eventuell ist PubkeyAuthentication abgeschaltet). Der Eintrag wurde wieder entfernt.",
                        "The server did not accept the key (PubkeyAuthentication may be disabled). The entry was removed again."
                    , "سێرڤەرەکە کلیلەکەی قبووڵ نەکرد (لەوانەیە PubkeyAuthentication کوژاوە بێت). بڕگەکە دووبارە لابرایەوە."), verified.exceptionOrNull()
                )
            }
            SshCredentialVault.save(this, host, port, user, "", fingerprint, key.privatePkcs8, key.publicX509)
            password = ""
            ui {
                onAccessStored()
                runScan()
            }
        }
    }

    // ---------- Schritt 4: Scan ----------

    private fun runScan() {
        val status = busy(t("Server wird durchsucht", "Scanning server", "سێرڤەر دەپشکنرێت"), t("Verbinden …", "Connecting …", "پەیوەندی دەکرێت …"))
        val stored = SshCredentialVault.load(this)
        if (stored == null) {
            showAccessForm(null)
            return
        }
        background({ e -> showError(t("Scan fehlgeschlagen", "Scan failed", "پشکنین سەرکەوتوو نەبوو"), e) { runScan() } }) {
            val ssh = SshKeys.client(stored.hostFingerprint, timeoutMs = 30000)
            val snapshot = try {
                ssh.connect(SshRoutes.pickHost(this, stored), stored.port)
                SshCredentialVault.authenticate(ssh, stored)
                val snap = ServerInventoryScanner.scan(ssh, ::t) { msg -> ui { status.text = msg } }
                ui { status.text = t("Fernzugriff (Tailscale, VPN …) wird gesucht …", "Looking for remote access (Tailscale, VPN …) …", "بەدوای دەستگەیشتن لە دوورەوەدا دەگەڕێت (Tailscale، VPN …) …") }
                runCatching { RemoteAccessDetector.save(this, RemoteAccessDetector.detect(ssh)) }
                snap
            } finally {
                runCatching { ssh.disconnect() }
            }
            val previous = MonitorTargets.load(this, stored.host)?.targets
            val merged = snapshot.copy(targets = MonitorTargets.merge(previous, snapshot.targets))
            ui { showSelection(stored.host, merged) }
        }
    }

    // ---------- Schritt 5: Auswahl ----------

    private fun sectionTitle(type: Type) = when (type) {
        Type.WEBSITE -> t("Webseiten", "Websites", "ماڵپەڕەکان")
        Type.CONTAINER -> t("Programme (Docker-Container)", "Apps (Docker containers)", "ئەپەکان (کۆنتەینەرەکانی Docker)")
        Type.DISK -> t("Festplatten", "Disks", "دیسکەکان")
        Type.SERVICE -> t("Systemdienste", "System services", "خزمەتگوزارییەکانی سیستەم")
        Type.FOLDER -> t("Ordner", "Folders", "فۆڵدەرەکان")
        Type.HOST -> t("Geräte / Hosts", "Devices / hosts", "ئامێرەکان / هۆستەکان")
    }

    private fun showSelection(serverHost: String, snapshot: MonitorTargets.Snapshot) {
        pendingSnapshot = snapshot
        rows.clear()
        snapshot.targets.forEach { rows[it.key] = Row(it) }

        reset(
            t("Was soll beobachtet werden?", "What should be watched?", "چی چاودێری بکرێت؟"),
            listOf(snapshot.hostname, snapshot.os).filter { it.isNotBlank() }.joinToString(" · ")
        )

        val always = card()
        always.addView(label(t("Immer überwacht (ohne Nachfrage)", "Always watched (no need to ask)", "هەمیشە چاودێری دەکرێت (پێویست بە پرسیار ناکات)"), GREEN, 14f, bold = true))
        always.addView(label(t(
            "• Server erreichbar\n• CPU-Auslastung und -Temperatur\n• Arbeitsspeicher\n• Fehlgeschlagene Systemdienste",
            "• Server reachable\n• CPU usage and temperature\n• Memory\n• Failed system services"
        , "• بەردەستبوونی سێرڤەر\n• بەکارهێنانی CPU و پلەی گەرمی\n• بیرگە\n• خزمەتگوزارییە شکستخواردووەکانی سیستەم"), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(always)

        if (snapshot.notes.isNotEmpty()) {
            val notes = card(Color.parseColor("#5A4A1A"))
            notes.addView(label(t("Hinweise", "Notes", "تێبینییەکان"), YELLOW, 14f, bold = true))
            snapshot.notes.forEach { notes.addView(label("• $it", MUTED, 13f).apply { setPadding(0, dp(4), 0, 0) }) }
            content.addView(notes)
        }

        val radios = mutableListOf<RadioButton>()
        content.addView(button(t("+ Webseite oder Host selbst hinzufügen", "+ Add website or host yourself", "+ ماڵپەڕ یان هۆست خۆت زیاد بکە"), primary = false) {
            ManualTargetDialog.show(this) { target ->
                if (rows.containsKey(target.key)) {
                    Toast.makeText(this, t("Ist schon in der Liste", "Already in the list", "پێشتر لە لیستەکەدایە"), Toast.LENGTH_SHORT).show()
                    return@show
                }
                val current = rows.values.map { it.target } + target
                showSelection(serverHost, snapshot.copy(targets = current))
            }
        })
        listOf(Type.WEBSITE, Type.HOST, Type.CONTAINER, Type.DISK, Type.SERVICE, Type.FOLDER).forEach { type ->
            val items = rows.values.filter { it.target.type == type }
            if (items.isEmpty()) return@forEach
            addSection(type, items, radios)
        }
        if (rows.isEmpty()) {
            content.addView(card().apply {
                addView(label(t("Es wurde nichts Zusätzliches gefunden.", "Nothing additional was found.", "هیچ شتێکی زیاتر نەدۆزرایەوە."), MUTED, 14f))
            })
        }

        content.addView(button(t("Speichern", "Save", "پاشەکەوتکردن")) {
            val snap = pendingSnapshot ?: return@button
            MonitorTargets.save(this, serverHost, snap.copy(targets = rows.values.map { it.target }))
            Toast.makeText(this, t("Auswahl gespeichert", "Selection saved", "هەڵبژاردن پاشەکەوت کرا"), Toast.LENGTH_SHORT).show()
            if (intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_SELECTION) { finish(); return@button }
            SshCredentialVault.load(this)?.let { if (localMode) showLocalOverview(it) else showOverview(it) } ?: finish()
        })
    }

    private fun addSection(type: Type, items: List<Row>, radios: MutableList<RadioButton>) {
        val section = card()
        val collapsedByDefault = type == Type.FOLDER && items.size > 6
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = label("${sectionTitle(type)} (${items.size})", TEXT, 16f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggle = label(if (collapsedByDefault) "▾" else "▴", MUTED, 18f)
        header.addView(title)
        header.addView(toggle)
        section.addView(header)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (collapsedByDefault) View.GONE else View.VISIBLE
        }
        val switches = mutableListOf<Pair<Switch, Switch>>()

        val bulk = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(4))
        }
        fun bulkButton(text: String, on: Boolean) = label(text, ACCENT, 13f).apply {
            setPadding(0, dp(4), dp(20), dp(4))
            setOnClickListener { switches.forEach { (m, _) -> m.isChecked = on } }
        }
        bulk.addView(bulkButton(t("Alle beobachten", "Watch all", "چاودێریی هەمووی"), true))
        bulk.addView(bulkButton(t("Keine", "None", "هیچ"), false))
        body.addView(bulk)

        items.forEach { row -> body.addView(itemView(row, switches, radios)) }
        section.addView(body)
        header.setOnClickListener {
            val show = body.visibility != View.VISIBLE
            body.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "▴" else "▾"
        }
        content.addView(section)
    }

    private fun itemView(row: Row, switches: MutableList<Pair<Switch, Switch>>, radios: MutableList<RadioButton>): View {
        val t0 = row.target
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(6))
        }
        box.addView(View(this).apply {
            setBackgroundColor(STROKE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                .apply { bottomMargin = dp(10) }
        })
        box.addView(label(t0.name, TEXT, 15f))
        if (t0.detail.isNotBlank()) box.addView(label(t0.detail, MUTED, 12f))
        if (!t0.present) box.addView(label(t("Beim letzten Scan nicht gefunden", "Not found in last scan", "لە دوایین پشکنیندا نەدۆزرایەوە"), YELLOW, 12f))
        if (t0.manual) box.addView(label(t("Selbst hinzugefügt · Entfernen", "Added manually · Remove", "بە دەست زیادکراوە · لابردن"), ACCENT, 12f).apply {
            setPadding(0, dp(4), 0, 0)
            setOnClickListener {
                val snap = pendingSnapshot ?: return@setOnClickListener
                val serverHost = SshCredentialVault.load(this@ServerSetupActivity)?.host ?: return@setOnClickListener
                showSelection(serverHost, snap.copy(targets = rows.values.map { it.target }.filter { it.key != t0.key }))
            }
        })

        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val monitor = Switch(this).apply {
            text = t("Beobachten", "Watch", "چاودێری")
            setTextColor(TEXT)
            textSize = 13f
            isChecked = t0.monitor
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val notify = Switch(this).apply {
            text = t("Melden", "Notify", "ئاگادارکردنەوە")
            setTextColor(TEXT)
            textSize = 13f
            isChecked = t0.notify && t0.monitor
            isEnabled = t0.monitor
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(16) }
        }
        monitor.setOnCheckedChangeListener { _, checked ->
            notify.isEnabled = checked
            if (!checked) notify.isChecked = false
            else if (!row.target.monitor) notify.isChecked = true
            row.target = row.target.copy(monitor = checked, notify = notify.isChecked)
        }
        notify.setOnCheckedChangeListener { _, checked ->
            row.target = row.target.copy(notify = checked && monitor.isChecked)
        }
        line.addView(monitor)
        line.addView(notify)
        box.addView(line)
        switches += monitor to notify

        if (t0.type == Type.WEBSITE) {
            val radio = RadioButton(this).apply {
                text = t("Hauptseite", "Main website", "ماڵپەڕی سەرەکی")
                setTextColor(TEXT)
                textSize = 13f
                isChecked = t0.main
            }
            radio.setOnClickListener {
                radios.forEach { it.isChecked = it === radio }
                rows.values.filter { it.target.type == Type.WEBSITE }.forEach { r ->
                    r.target = r.target.copy(main = r === row)
                }
            }
            radios += radio
            box.addView(radio)
        }
        return box
    }

    // ---------- Übersicht (bei jedem weiteren Klick auf Internet) ----------

    private fun showOverview(stored: SshCredentialVault.Stored) {
        val snap = MonitorTargets.load(this, stored.host)
        reset(t("Internet-Zugang", "Internet access", "دەستگەیشتن لە ڕێگەی ئینتەرنێت"))

        val access = card()
        access.addView(label(t("Verbunden mit", "Connected to", "پەیوەستە بە"), MUTED, 13f))
        access.addView(label("${stored.user}@${stored.host}:${stored.port}", TEXT, 17f, bold = true))
        if (snap != null) {
            val server = listOf(snap.hostname, snap.os).filter { it.isNotBlank() }.joinToString(" · ")
            if (server.isNotBlank()) access.addView(label(server, MUTED, 13f))
        }
        access.addView(label(
            if (stored.usesKey) t("● Anmeldung mit App-Schlüssel", "● Login with app key", "● چوونەژوورەوە بە کلیلی ئەپ")
            else t("● Anmeldung mit gespeichertem Passwort", "● Login with stored password", "● چوونەژوورەوە بە وشەی نهێنیی پاشەکەوتکراو"),
            if (stored.usesKey) GREEN else YELLOW, 14f
        ).apply { setPadding(0, dp(8), 0, 0) })
        access.addView(label(
            if (stored.localHost.isNotBlank()) t("Heimnetz-Weg: ", "Home network route: ", "ڕێگەی تۆڕی ماڵەوە: ") + stored.localHost
            else t("Heimnetz-Weg: nicht eingerichtet (Kachel „Lokal“)", "Home network route: not set up (\"Local\" tile)", "ڕێگەی تۆڕی ماڵەوە: دانەمەزراوە (کاشی «ناوخۆیی»)"),
            MUTED, 13f
        ).apply { setPadding(0, dp(4), 0, 0) })
        if (stored.host == stored.localHost) access.addView(label(t(
            "Nur im Heimnetz eingerichtet. Für den Zugriff von unterwegs unten einen Fernzugriff (z. B. Tailscale) einrichten.",
            "Set up for the home network only. For access away from home, set up remote access (e.g. Tailscale) below."
        , "تەنها بۆ تۆڕی ماڵەوە دامەزراوە. بۆ دەستگەیشتن لە دەرەوەی ماڵ، لە خوارەوە دەستگەیشتن لە دوورەوە دابمەزرێنە (بۆ نموونە Tailscale)."), YELLOW, 13f).apply { setPadding(0, dp(4), 0, 0) })
        access.addView(label(stored.hostFingerprint, MUTED, 11f).apply { typeface = Typeface.MONOSPACE })
        content.addView(access)

        if (snap != null) addWatchedSummary(snap)

        addRemoteAccessCard(stored)
        content.addView(button(t("Neu scannen", "Scan again", "دووبارە پشکنین")) { runScan() })
        if (snap != null) {
            content.addView(button(t("Auswahl bearbeiten", "Edit selection", "دەستکاریکردنی هەڵبژاردن"), primary = false) {
                showSelection(stored.host, snap)
            })
        }
        content.addView(button(t("Zugang ändern", "Change access", "گۆڕینی دەستگەیشتن"), primary = false) {
            host = stored.host; port = stored.port; user = stored.user
            showAccessForm(null)
        })
        content.addView(label(t("Zugang auf diesem Handy löschen", "Delete access on this phone", "سڕینەوەی دەستگەیشتن لەسەر ئەم مۆبایلە"), RED, 14f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(8))
            setOnClickListener { confirmDelete(stored) }
        })
    }

    private fun addWatchedSummary(snap: MonitorTargets.Snapshot) {
        val sum = card()
        sum.addView(label(t("Beobachtet", "Watched", "چاودێریکراو"), TEXT, 16f, bold = true))
        val watched = snap.targets.filter { it.monitor }
        listOf(Type.WEBSITE, Type.HOST, Type.CONTAINER, Type.DISK, Type.SERVICE, Type.FOLDER).forEach { type ->
            val all = snap.targets.count { it.type == type }
            if (all == 0) return@forEach
            val w = watched.count { it.type == type }
            val n = watched.count { it.type == type && it.notify }
            sum.addView(label(
                "${sectionTitle(type)}: $w / $all" + if (n > 0) t(" · $n mit Meldung", " · $n notify", " · $n ئاگادارکردنەوە") else "",
                MUTED, 14f
            ).apply { setPadding(0, dp(4), 0, 0) })
        }
        snap.targets.firstOrNull { it.type == Type.WEBSITE && it.main }?.let {
            sum.addView(label(t("Hauptseite: ", "Main website: ", "ماڵپەڕی سەرەکی: ") + it.name, ACCENT, 14f).apply { setPadding(0, dp(8), 0, 0) })
        }
        if (snap.scannedAt > 0) {
            sum.addView(label(
                t("Letzter Scan: ", "Last scan: ", "دوایین پشکنین: ") +
                    Lang.dateTime(this, snap.scannedAt, DateFormat.MEDIUM),
                MUTED, 12f
            ).apply { setPadding(0, dp(8), 0, 0) })
        }
        sum.addView(label(t(
            "Gilt für beide Wege (Internet und Heimnetz) – es ist derselbe Server. Die Hintergrundprüfung prüft genau diese Auswahl; Details im Monitor.",
            "Applies to both routes (internet and home network) – it's the same server. Background checks watch exactly this selection; details in Monitor."
        , "بۆ هەردوو ڕێگە (ئینتەرنێت و تۆڕی ماڵەوە) دەگونجێت – هەمان سێرڤەرە. پشکنینەکانی پاشبنەما ڕێک ئەم هەڵبژاردنە چاودێری دەکەن؛ وردەکاری لە چاودێری."), MUTED, 12f).apply { setPadding(0, dp(10), 0, 0) })
        content.addView(sum)
    }

    private fun confirmDelete(stored: SshCredentialVault.Stored) {
        AlertDialog.Builder(this)
            .setTitle(t("Zugang löschen?", "Delete access?", "دەستگەیشتن بسڕدرێتەوە؟"))
            .setMessage(t(
                "Zugang und Auswahl werden auf diesem Handy gelöscht. Das kann nicht rückgängig gemacht werden." +
                    if (stored.usesKey) " Der App-Schlüssel bleibt auf dem Server in ~/.ssh/authorized_keys (Zeile mit „zana-server-monitor“), bis du ihn dort entfernst." else "",
                "Access and selection are deleted on this phone. This cannot be undone." +
                    if (stored.usesKey) " The app key stays on the server in ~/.ssh/authorized_keys (line containing \"zana-server-monitor\") until you remove it there." else ""
            , "دەستگەیشتن و هەڵبژاردن لەسەر ئەم مۆبایلە دەسڕدرێنەوە. ئەمە ناگەڕێتەوە." + if (stored.usesKey) " کلیلی ئەپەکە لەسەر سێرڤەرەکە لە ~/.ssh/authorized_keys دا دەمێنێتەوە (ئەو هێڵەی «zana-server-monitor» ی تێدایە) تا لەوێ لای دەبەیت." else ""))
            .setPositiveButton(t("Löschen", "Delete", "سڕینەوە")) { _, _ ->
                MonitorTargets.delete(this, stored.host)
                SshCredentialVault.delete(this)
                host = ""
                if (localMode) showLocalEntry(null) else showAccessForm(null)
            }
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .show()
    }

    // ---------- Lokal: zweiter Weg zum selben Server (ZANA_LOCAL_ROUTE_V1) ----------

    private enum class LocalCheck { SAME_SERVER, UNREACHABLE, NOT_RESOLVED, OTHER_SERVER }
    private class LocalCandidate(
        val address: String, val iface: String, var check: LocalCheck? = null, val isName: Boolean = false
    )

    private fun isIpv4(a: String) = Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(a)

    /** Namen, unter denen der Server sich selbst kennt: kurzer Name, voller Name, Name.local. */
    private fun parseHostNames(out: String): List<LocalCandidate> {
        val names = out.substringAfter("__ZANA_HOST__", "").lines().map { it.trim().trimEnd('.') }
            .filter { it.isNotBlank() && !isIpv4(it) && ServerSettings.isValidHost(it) && it != "localhost" }
        val result = linkedSetOf<String>()
        names.filter { it.contains('.') }.forEach { result += it }
        names.filter { !it.contains('.') }.forEach { result += it; result += "$it.local" }
        return result.map { LocalCandidate(it, "", isName = true) }
    }

    private val ignoredInterfaces = listOf(
        "lo", "docker", "br-", "veth", "tailscale", "virbr", "cni", "flannel", "cali", "wg", "zt",
        "tun", "kube", "lxc", "podman", "vnet"
    )

    private fun isPrivateIpv4(a: String): Boolean {
        val p = a.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
    }

    private fun parseLocalAddresses(out: String): List<LocalCandidate> {
        val parts = out.split("__ZANA_SPLIT__")
        val ipLine = Regex("""^\d+:\s+(\S+)\s+inet\s+(\d+\.\d+\.\d+\.\d+)/""")
        val fromIp = parts.getOrElse(0) { "" }.lineSequence().mapNotNull { line ->
            val m = ipLine.find(line.trim()) ?: return@mapNotNull null
            val iface = m.groupValues[1].substringBefore('@')
            val addr = m.groupValues[2]
            if (ignoredInterfaces.any { iface.startsWith(it) } || !isPrivateIpv4(addr)) null
            else LocalCandidate(addr, iface)
        }.toList()
        val list = fromIp.ifEmpty {
            parts.getOrElse(1) { "" }.split(Regex("\\s+"))
                .filter { isPrivateIpv4(it) }
                .map { LocalCandidate(it, "") }
        }
        return list.distinctBy { it.address }
    }

    /** Nur im Hintergrund aufrufen. Prüft Erreichbarkeit UND denselben Host-Fingerprint. */
    private fun checkLocal(address: String, stored: SshCredentialVault.Stored): LocalCheck {
        if (!isIpv4(address) && runCatching { InetAddress.getByName(address) }.isFailure) return LocalCheck.NOT_RESOLVED
        if (!SshRoutes.tcpReachable(address, stored.port)) return LocalCheck.UNREACHABLE
        var seen: String? = null
        val ssh = SshKeys.client(stored.hostFingerprint, { fp, _ -> seen = fp }, timeoutMs = 6000)
        return try {
            ssh.connect(address, stored.port)
            LocalCheck.SAME_SERVER
        } catch (e: Exception) {
            when (seen) {
                null -> LocalCheck.UNREACHABLE
                stored.hostFingerprint -> LocalCheck.SAME_SERVER
                else -> LocalCheck.OTHER_SERVER
            }
        } finally {
            runCatching { ssh.disconnect() }
        }
    }

    private fun showLocalEntry(stored: SshCredentialVault.Stored?) {
        when {
            !SshRoutes.hasLocalNetworkPermission(this) -> showLocalPermission()
            stored == null -> showAccessForm(null)
            stored.localHost.isBlank() -> discoverLocal(stored)
            else -> showLocalOverview(stored)
        }
    }

    private fun showLocalPermission() {
        reset(t("Heimnetz-Zugang", "Home network access", "دەستگەیشتن لە تۆڕی ماڵەوە"))
        val box = card()
        box.addView(label(t(
            "Damit die App deinen Server im Heimnetz erreicht, braucht sie die Android-Erlaubnis „Geräte im lokalen Netzwerk“.",
            "To reach your server in the home network, the app needs the Android permission \"devices on the local network\"."
        , "بۆ گەیشتن بە سێرڤەرەکەت لە تۆڕی ماڵەوەدا، ئەپەکە پێویستی بە مۆڵەتی ئەندرۆیدی «ئامێرەکانی تۆڕی ناوخۆیی» هەیە."), TEXT, 14f))
        val result = label("", YELLOW, 13f).apply { setPadding(0, dp(8), 0, 0) }
        box.addView(result)
        content.addView(box)
        content.addView(button(t("Erlauben", "Allow", "ڕێگەدان")) {
            if (Build.VERSION.SDK_INT >= 37) {
                afterLocalPermission = { granted ->
                    if (granted) showLocalEntry(SshCredentialVault.load(this))
                    else result.text = t(
                        "Ohne diese Erlaubnis kann die App den Heimnetz-Weg nicht nutzen. Du kannst sie später in den Android-Einstellungen der App erteilen.",
                        "Without this permission the app cannot use the home network route. You can grant it later in the app's Android settings."
                    , "بەبێ ئەم مۆڵەتە ئەپەکە ناتوانێت ڕێگەی تۆڕی ماڵەوە بەکاربهێنێت. دواتر دەتوانیت لە ڕێکخستنەکانی ئەندرۆیدی ئەپەکەدا بیدەیت.")
                }
                localPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else showLocalEntry(SshCredentialVault.load(this))
        })
    }

    private fun discoverLocal(stored: SshCredentialVault.Stored) {
        val status = busy(
            t("Heimnetz-Adresse suchen", "Finding home network address", "دۆزینەوەی ناونیشانی تۆڕی ماڵەوە"),
            t("Server wird nach seinen Netzwerk-Adressen gefragt …", "Asking the server for its network addresses …", "لە سێرڤەرەکە ناونیشانەکانی تۆڕەکەی دەپرسرێت …")
        )
        background({ e -> showLocalCandidates(stored, emptyList(), friendlyError(e)) }) {
            val route = SshRoutes.pick(this, stored) ?: throw IllegalStateException(
                t("Der Server ist gerade über keinen Weg erreichbar. Gib die Heimnetz-Adresse unten selbst ein.",
                    "The server is not reachable right now. Enter the home network address below yourself.", "سێرڤەر لە ئێستادا بەردەست نییە. ناونیشانی تۆڕی ماڵەوە لە خوارەوە خۆت بنووسە.")
            )
            val ssh = SshKeys.client(stored.hostFingerprint)
            val out = try {
                ssh.connect(route.second, stored.port)
                SshCredentialVault.authenticate(ssh, stored)
                val addr = ServerInventoryScanner.exec(ssh, "ip -4 -o addr show 2>/dev/null; echo __ZANA_SPLIT__; hostname -I 2>/dev/null; echo __ZANA_HOST__; hostname 2>/dev/null; hostname -f 2>/dev/null")
                ui { status.text = t("Fernzugriff (Tailscale, VPN …) wird gesucht …", "Looking for remote access (Tailscale, VPN …) …", "بەدوای دەستگەیشتن لە دوورەوەدا دەگەڕێت (Tailscale، VPN …) …") }
                runCatching { RemoteAccessDetector.save(this, RemoteAccessDetector.detect(ssh)) }
                addr
            } finally {
                runCatching { ssh.disconnect() }
            }
            val candidates = (parseHostNames(out) + parseLocalAddresses(out.substringBefore("__ZANA_HOST__")))
                .distinctBy { it.address.lowercase() }
                .filter { !it.address.equals(stored.host, ignoreCase = true) }
            ui { status.text = t("Erreichbarkeit vom Handy aus wird geprüft …", "Checking reachability from this phone …", "بەردەستبوون لەم مۆبایلەوە دەپشکنرێت …") }
            candidates.forEach { it.check = checkLocal(it.address, stored) }
            ui { showLocalCandidates(stored, candidates, null) }
        }
    }

    private fun showLocalCandidates(stored: SshCredentialVault.Stored, list: List<LocalCandidate>, message: String?) {
        reset(
            t("Heimnetz-Adresse", "Home network address", "ناونیشانی تۆڕی ماڵەوە"),
            t("Über diese Adresse erreicht die App deinen Server, wenn du zu Hause im WLAN bist.",
                "The app uses this address to reach your server when you are on your home Wi-Fi.", "ئەپەکە ئەم ناونیشانە بەکاردەهێنێت بۆ گەیشتن بە سێرڤەرەکەت کاتێک لەسەر Wi-Fi ی ماڵەوەیت.")
        )
        if (message != null) content.addView(card(Color.parseColor("#5A4A1A")).apply { addView(label(message, YELLOW, 13f)) })
        if (list.isEmpty() && message == null) {
            content.addView(card().apply {
                addView(label(t("Der Server hat keine Heimnetz-Adresse gemeldet.", "The server reported no home network address.", "سێرڤەرەکە هیچ ناونیشانێکی تۆڕی ماڵەوەی ڕانەگەیاند."), MUTED, 14f))
            })
        }
        var lastGroup: Boolean? = null
        list.sortedBy { if (it.isName) 0 else 1 }.forEach { c ->
            if (lastGroup != c.isName) {
                lastGroup = c.isName
                content.addView(label(
                    if (c.isName) t("Per Name – bleibt gültig, wenn sich die IP ändert", "By name – stays valid if the IP changes", "بە ناو – ئەگەر IP بگۆڕێت هەر دروست دەمێنێتەوە")
                    else t("Per IP-Adresse – funktioniert immer, IP im Router fest reservieren", "By IP address – always works, reserve the IP in the router", "بە ناونیشانی IP – هەمیشە کار دەکات، IP ەکە لە ڕاوتەردا تەرخان بکە"),
                    MUTED, 13f, bold = true
                ).apply { setPadding(dp(4), dp(18), 0, 0) })
            }
            val check = c.check ?: LocalCheck.UNREACHABLE
            val (color, text) = when (check) {
                LocalCheck.SAME_SERVER -> GREEN to t("● Erreichbar – derselbe Server (Fingerabdruck stimmt)", "● Reachable – same server (fingerprint matches)", "● بەردەستە – هەمان سێرڤەرە (پەنجەمۆر یەک دەگرێتەوە)")
                LocalCheck.UNREACHABLE -> YELLOW to t("● Von diesem Handy gerade nicht erreichbar", "● Not reachable from this phone right now", "● لە ئێستادا لەم مۆبایلەوە بەردەست نییە")
                LocalCheck.NOT_RESOLVED -> YELLOW to t("● Name wird von diesem Handy nicht gefunden (Router kennt ihn nicht, oder du bist nicht im Heimnetz)", "● This phone cannot resolve the name (router doesn't know it, or you're not at home)", "● ئەم مۆبایلە ناتوانێت ناوەکە بدۆزێتەوە (ڕاوتەر نایناسێت، یان لە ماڵەوە نیت)")
                LocalCheck.OTHER_SERVER -> RED to t("● Hier antwortet ein anderes Gerät – nicht verwendbar", "● A different device answers here – not usable", "● ئامێرێکی تر لێرە وەڵام دەداتەوە – بەکارنایەت")
            }
            val box = card(if (check == LocalCheck.SAME_SERVER) ACCENT else STROKE)
            box.addView(label(c.address, TEXT, 17f, bold = true))
            if (c.iface.isNotBlank()) box.addView(label(t("Netzwerkkarte: ", "Interface: ", "ڕووکار: ") + c.iface, MUTED, 12f))
            box.addView(label(text, color, 13f).apply { setPadding(0, dp(6), 0, 0) })
            if (check != LocalCheck.OTHER_SERVER) {
                box.addView(button(t("Diese Adresse verwenden", "Use this address", "ئەم ناونیشانە بەکاربهێنە"), primary = check == LocalCheck.SAME_SERVER) {
                    saveLocal(c.address, check == LocalCheck.SAME_SERVER)
                })
            }
            content.addView(box)
        }
        if (list.isNotEmpty() && list.none { it.check == LocalCheck.SAME_SERVER }) {
            content.addView(card().apply {
                addView(label(t(
                    "Bist du gerade zu Hause im WLAN? Unterwegs ist die Heimnetz-Adresse nicht erreichbar. Du kannst sie trotzdem speichern: Die App prüft bei jeder Verbindung den Fingerabdruck und spricht nie mit einem fremden Gerät.",
                    "Are you on your home Wi-Fi right now? Away from home the address is not reachable. You can still save it: the app checks the fingerprint on every connection and never talks to a different device."
                , "ئایا لە ئێستادا لەسەر Wi-Fi ی ماڵەوەیت؟ لە دەرەوەی ماڵ ناونیشانەکە بەردەست نییە. هێشتا دەتوانیت پاشەکەوتی بکەیت: ئەپەکە لە هەموو پەیوەندییەکدا پەنجەمۆرەکە دەپشکنێت و هەرگیز قسە لەگەڵ ئامێرێکی تر ناکات."), MUTED, 13f))
            })
        }

        val manual = card()
        manual.addView(label(t("Andere Adresse eingeben", "Enter a different address", "ناونیشانێکی تر بنووسە"), TEXT, 15f, bold = true))
        val input = input("debian.fritz.box / 192.168.1.20", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        manual.addView(input)
        manual.addView(button(t("Prüfen", "Check", "پشکنین"), primary = false) {
            val addr = ServerSettings.normalizeHost(input.text.toString())
            if (addr.isBlank() || !ServerSettings.isValidHost(addr)) {
                input.error = t("Bitte gültige Adresse eingeben", "Please enter a valid address", "تکایە ناونیشانێکی دروست بنووسە")
                return@button
            }
            busy(t("Adresse prüfen", "Checking address", "ناونیشان دەپشکنرێت"), addr)
            background({ e -> showLocalCandidates(stored, list, friendlyError(e)) }) {
                val result = checkLocal(addr, stored)
                ui {
                    val others = list.filter { it.address != addr }
                    showLocalCandidates(stored, others + LocalCandidate(addr, "", result, isName = !isIpv4(addr)), null)
                }
            }
        })
        content.addView(manual)
    }

    private fun saveLocal(address: String, verified: Boolean) {
        if (!SshCredentialVault.setLocalHost(this, address)) {
            showLocalEntry(null)
            return
        }
        SshRoutes.remember(this, SshRoutes.Route.LOCAL, verified)
        Toast.makeText(this, t("Heimnetz-Weg gespeichert", "Home network route saved", "ڕێگەی تۆڕی ماڵەوە پاشەکەوت کرا"), Toast.LENGTH_SHORT).show()
        val s = SshCredentialVault.load(this) ?: return
        if (MonitorTargets.isConfigured(this, s.host)) showLocalOverview(s) else runScan()
    }

    private fun showLocalOverview(stored: SshCredentialVault.Stored) {
        val onlyLocal = stored.host == stored.localHost
        val snap = MonitorTargets.load(this, stored.host)
        reset(t("Heimnetz-Zugang", "Home network access", "دەستگەیشتن لە تۆڕی ماڵەوە"))
        val box = card()
        box.addView(label("${stored.user}@${stored.localHost}:${stored.port}", TEXT, 17f, bold = true))
        if (snap != null) {
            val server = listOf(snap.hostname, snap.os).filter { it.isNotBlank() }.joinToString(" · ")
            if (server.isNotBlank()) box.addView(label(server, MUTED, 13f))
        }
        box.addView(label(
            if (stored.usesKey) t("● Anmeldung mit App-Schlüssel", "● Login with app key", "● چوونەژوورەوە بە کلیلی ئەپ")
            else t("● Anmeldung mit gespeichertem Passwort", "● Login with stored password", "● چوونەژوورەوە بە وشەی نهێنیی پاشەکەوتکراو"),
            if (stored.usesKey) GREEN else YELLOW, 14f
        ).apply { setPadding(0, dp(6), 0, dp(4)) })
        fun routeRow(name: String, address: String): TextView {
            box.addView(label("$name  ·  $address", MUTED, 13f).apply { setPadding(0, dp(10), 0, 0) })
            val state = label(t("● wird geprüft …", "● checking …", "● دەپشکنرێت …"), MUTED, 14f)
            box.addView(state)
            return state
        }
        val internetState = routeRow(t("Internet", "Internet", "ئینتەرنێت"),
            if (onlyLocal) t("nicht eingerichtet", "not set up", "دانەمەزراوە") else stored.host)
        val localState = routeRow(t("Heimnetz", "Home network", "تۆڕی ماڵەوە"), stored.localHost)
        box.addView(label(t(
            "Die App nutzt automatisch den Weg, der gerade erreichbar ist – auch für die Hintergrundprüfung. Bei jedem Weg wird der Fingerabdruck des Servers geprüft.",
            "The app automatically uses whichever route is reachable – including background checks. The server's fingerprint is verified on every route."
        , "ئەپەکە خۆکارانە هەر ڕێگەیەک بەردەست بێت بەکاری دەهێنێت – پشکنینەکانی پاشبنەماش. پەنجەمۆری سێرڤەر لە هەموو ڕێگەیەکدا پشتڕاست دەکرێتەوە."), MUTED, 12f).apply { setPadding(0, dp(12), 0, 0) })
        content.addView(box)

        fun show(view: TextView, ok: Boolean) {
            view.text = if (ok) t("● Erreichbar", "● Reachable", "● بەردەستە") else t("● Nicht erreichbar", "● Not reachable", "● بەردەست نییە")
            view.setTextColor(if (ok) GREEN else RED)
        }
        if (onlyLocal) {
            internetState.text = t("● Für unterwegs unten einen Fernzugriff einrichten", "● Set up remote access below for use away from home", "● بۆ بەکارهێنان لە دەرەوەی ماڵ، لە خوارەوە دەستگەیشتن لە دوورەوە دابمەزرێنە")
            internetState.setTextColor(YELLOW)
        }
        background({ _ -> }) {
            if (!onlyLocal) {
                val inet = SshRoutes.tcpReachable(stored.host, stored.port)
                SshRoutes.remember(this, SshRoutes.Route.INTERNET, inet)
                ui { show(internetState, inet) }
            }
            val local = SshRoutes.tcpReachable(stored.localHost, stored.port)
            SshRoutes.remember(this, SshRoutes.Route.LOCAL, local)
            ui { show(localState, local) }
        }

        if (snap != null) addWatchedSummary(snap)
        addRemoteAccessCard(stored)
        content.addView(button(t("Neu scannen", "Scan again", "دووبارە پشکنین")) { runScan() })
        if (snap != null) {
            content.addView(button(t("Auswahl bearbeiten", "Edit selection", "دەستکاریکردنی هەڵبژاردن"), primary = false) {
                showSelection(stored.host, snap)
            })
        }
        content.addView(button(t("Erreichbarkeit erneut prüfen", "Check reachability again", "دووبارە پشکنینی بەردەستبوون"), primary = false) {
            SshCredentialVault.load(this)?.let { showLocalOverview(it) }
        })
        content.addView(button(t("Andere Adresse wählen (Name oder IP)", "Choose another address (name or IP)", "ناونیشانێکی تر هەڵبژێرە (ناو یان IP)"), primary = false) {
            discoverLocal(stored)
        })
        if (onlyLocal) {
            content.addView(label(t("Zugang auf diesem Handy löschen", "Delete access on this phone", "سڕینەوەی دەستگەیشتن لەسەر ئەم مۆبایلە"), RED, 14f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(20), 0, dp(8))
                setOnClickListener { confirmDelete(stored) }
            })
            return
        }
        content.addView(label(t("Heimnetz-Weg entfernen", "Remove home network route", "لابردنی ڕێگەی تۆڕی ماڵەوە"), RED, 14f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(8))
            setOnClickListener {
                AlertDialog.Builder(this@ServerSetupActivity)
                    .setTitle(t("Heimnetz-Weg entfernen?", "Remove home network route?", "ڕێگەی تۆڕی ماڵەوە لاببرێت؟"))
                    .setMessage(t("Die App erreicht den Server dann nur noch über das Internet.",
                        "The app will then reach the server only via the internet.", "ئەوکات ئەپەکە تەنها لە ڕێگەی ئینتەرنێتەوە دەگاتە سێرڤەرەکە."))
                    .setPositiveButton(t("Entfernen", "Remove", "لابردن")) { _, _ ->
                        SshCredentialVault.setLocalHost(this@ServerSetupActivity, "")
                        showLocalEntry(SshCredentialVault.load(this@ServerSetupActivity))
                    }
                    .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
                    .show()
            }
        })
    }

    // ---------- Fernzugriff: gefundene Programme + Handy-Anleitung (ZANA_REMOTE_ACCESS_V1) ----------

    private fun isAppInstalled(pkg: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    private fun openStore(pkg: String) {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
        runCatching { startActivity(market) }.onFailure {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
            }
        }
    }

    private fun openApp(pkg: String) {
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) } ?: openStore(pkg)
    }

    private fun copy(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("zana", text))
        Toast.makeText(this, t("Kopiert", "Copied", "کۆپی کرا"), Toast.LENGTH_SHORT).show()
    }

    private fun addRemoteAccessCard(stored: SshCredentialVault.Stored) {
        val found = RemoteAccessDetector.load(this)
        val box = card()
        box.addView(label(t("Fernzugriff auf dem Server", "Remote access on the server", "دەستگەیشتن لە دوورەوە لەسەر سێرڤەر"), TEXT, 16f, bold = true))
        if (found.isEmpty()) {
            box.addView(label(t(
                "Kein Programm für den Fernzugriff gefunden (Tailscale, ZeroTier, NetBird, WireGuard). Ohne so ein Programm ist der Server unterwegs meist nicht erreichbar.",
                "No remote access program found (Tailscale, ZeroTier, NetBird, WireGuard). Without one, the server is usually not reachable away from home."
            , "هیچ بەرنامەیەکی دەستگەیشتن لە دوورەوە نەدۆزرایەوە (Tailscale، ZeroTier، NetBird، WireGuard). بەبێ ئەوە سێرڤەرەکە زۆرجار لە دەرەوەی ماڵ بەردەست نییە."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
        }
        found.forEach { f ->
            val phoneOk = f.kind.phonePackage?.let { isAppInstalled(it) }
            val line = buildString {
                append("● ").append(f.kind.label)
                if (f.ip.isNotBlank()) append("  ·  ").append(f.ip)
            }
            box.addView(label(line, if (f.running) GREEN else YELLOW, 15f).apply { setPadding(0, dp(10), 0, 0) })
            val sub = when {
                f.kind == RemoteAccessDetector.Kind.CLOUDFLARE -> t("Nur für Webseiten, nicht für diese App", "Websites only, not for this app", "تەنها بۆ ماڵپەڕەکان، نەک بۆ ئەم ئەپە")
                phoneOk == true -> t("App auf diesem Handy installiert", "App installed on this phone", "ئەپەکە لەسەر ئەم مۆبایلە دامەزراوە")
                phoneOk == false -> t("App auf diesem Handy fehlt", "App missing on this phone", "ئەپەکە لەسەر ئەم مۆبایلە نییە")
                else -> ""
            }
            if (sub.isNotBlank()) box.addView(label(sub, MUTED, 12f))
            box.addView(label(t("Anleitung anzeigen ›", "Show guide ›", "پیشاندانی ڕێنمایی ›"), ACCENT, 14f).apply {
                setPadding(0, dp(6), 0, dp(2))
                setOnClickListener { showRemoteGuide(f) }
            })
        }
        box.addView(label(t("Neu suchen", "Search again", "دووبارە گەڕان"), ACCENT, 13f).apply {
            setPadding(0, dp(12), 0, 0)
            setOnClickListener { refreshRemoteAccess(stored) }
        })
        content.addView(box)
    }

    private fun refreshRemoteAccess(stored: SshCredentialVault.Stored) {
        busy(t("Fernzugriff suchen", "Finding remote access", "دۆزینەوەی دەستگەیشتن لە دوورەوە"), t("Server wird durchsucht …", "Scanning server …", "سێرڤەر دەپشکنرێت …"))
        background({ e -> showError(t("Suche fehlgeschlagen", "Search failed", "گەڕان سەرکەوتوو نەبوو"), e) { refreshRemoteAccess(stored) } }) {
            val ssh = SshKeys.client(stored.hostFingerprint)
            try {
                ssh.connect(SshRoutes.pickHost(this, stored), stored.port)
                SshCredentialVault.authenticate(ssh, stored)
                RemoteAccessDetector.save(this, RemoteAccessDetector.detect(ssh))
            } finally {
                runCatching { ssh.disconnect() }
            }
            ui {
                val s = SshCredentialVault.load(this) ?: return@ui
                if (intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_LOCAL) showLocalOverview(s) else showOverview(s)
            }
        }
    }

    private fun step(box: LinearLayout, number: Int, title: String, text: String) {
        box.addView(label("$number.  $title", TEXT, 15f, bold = true).apply { setPadding(0, dp(14), 0, 0) })
        box.addView(label(text, MUTED, 13f).apply { setPadding(dp(22), dp(4), 0, 0) })
    }

    private fun showRemoteGuide(f: RemoteAccessDetector.Found) {
        val stored = SshCredentialVault.load(this) ?: return showAccessForm(null)
        val pkg = f.kind.phonePackage
        reset(
            f.kind.label + t(" auf dem Handy", " on this phone", " لەسەر ئەم مۆبایلە"),
            t("Auf deinem Server gefunden", "Found on your server", "لەسەر سێرڤەرەکەت دۆزرایەوە") +
                (if (f.ip.isNotBlank()) "  ·  ${f.ip}" else "") +
                (if (f.name.isNotBlank()) "  ·  ${f.name}" else "")
        )
        if (!f.running) {
            content.addView(card(Color.parseColor("#5A4A1A")).apply {
                addView(label(t(
                    "Auf dem Server ist ${f.kind.label} installiert, aber gerade nicht verbunden. Erst dort starten bzw. anmelden.",
                    "${f.kind.label} is installed on the server but not connected right now. Start or log it in there first."
                , "${f.kind.label} لەسەر سێرڤەرەکە دامەزراوە بەڵام لە ئێستادا پەیوەست نییە. سەرەتا لەوێ دەستی پێ بکە یان بچۆ ژوورەوە."), YELLOW, 13f))
            })
        }

        val box = card()
        var n = 0
        if (pkg != null) {
            val installed = isAppInstalled(pkg)
            step(box, ++n, t("App installieren", "Install the app", "ئەپەکە دابمەزرێنە"),
                if (installed) t("✓ ${f.kind.label} ist auf diesem Handy installiert.", "✓ ${f.kind.label} is installed on this phone.", "✓ ${f.kind.label} لەسەر ئەم مۆبایلە دامەزراوە.")
                else t("Installiere die offizielle ${f.kind.label}-App aus dem Play Store.", "Install the official ${f.kind.label} app from the Play Store.", "ئەپی فەرمیی ${f.kind.label} لە Play Store ەوە دابمەزرێنە."))
            if (!installed) box.addView(button(t("Im Play Store öffnen", "Open in Play Store", "کردنەوە لە Play Store")) { openStore(pkg) })
            else box.addView(button(t("${f.kind.label} öffnen", "Open ${f.kind.label}", "کردنەوەی ${f.kind.label}"), primary = false) { openApp(pkg) })
            box.addView(button(t("Android-VPN-Einstellungen", "Android VPN settings", "ڕێکخستنەکانی VPN ی ئەندرۆید"), primary = false) {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_VPN_SETTINGS)) }
                    .onFailure { runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } }
            })
        }

        when (f.kind) {
            RemoteAccessDetector.Kind.TAILSCALE -> {
                if (f.controlUrl.isNotBlank()) {
                    step(box, ++n, t("Eigenen Server eintragen (Headscale)", "Enter your own server (Headscale)", "سێرڤەری خۆت بنووسە (Headscale)"), t(
                        "Dein Server nutzt einen eigenen Koordinationsserver. In der Tailscale-App vor dem Anmelden im Menü „Change server“ / „Alternativen Server verwenden“ wählen und diese Adresse eintragen:\n${f.controlUrl}",
                        "Your server uses its own coordination server. In the Tailscale app, before logging in, choose \"Change server\" / \"Use alternate server\" in the menu and enter:\n${f.controlUrl}"
                    , "سێرڤەرەکەت سێرڤەرێکی ڕێکخستنی تایبەت بە خۆی بەکاردەهێنێت. لە ئەپی Tailscale، پێش چوونەژوورەوە، لە مێنیوەکەدا «گۆڕینی سێرڤەر» / «بەکارهێنانی سێرڤەری جێگرەوە» هەڵبژێرە و ئەمە بنووسە:\n${f.controlUrl}"))
                    box.addView(label(t("Adresse kopieren", "Copy address", "کۆپیکردنی ناونیشان"), ACCENT, 13f).apply {
                        setPadding(dp(22), dp(4), 0, 0); setOnClickListener { copy(f.controlUrl) }
                    })
                }
                step(box, ++n, t("Mit demselben Konto anmelden", "Log in with the same account", "بە هەمان هەژمار بچۆ ژوورەوە"), t(
                    "Melde dich in der Tailscale-App mit dem Konto an, mit dem auch der Server angemeldet ist" +
                        (if (f.network.isNotBlank()) " (Tailnet: ${f.network})." else "."),
                    "Log in to the Tailscale app with the account the server uses" +
                        (if (f.network.isNotBlank()) " (tailnet: ${f.network})." else ".")
                , "بەو هەژمارەی سێرڤەرەکە بەکاریدەهێنێت بچۆ ناو ئەپی Tailscale" + (if (f.network.isNotBlank()) " (tailnet: ${f.network})." else ".")))
                step(box, ++n, t("Verbinden", "Connect", "پەیوەندیکردن"), t(
                    "Schalter auf „Verbunden“ stellen. Android fragt nach einer VPN-Verbindung – erlauben.",
                    "Switch to \"Connected\". Android asks to allow a VPN connection – allow it."
                , "بیگۆڕە بۆ «پەیوەستە». ئەندرۆید داوای ڕێگەدان بە پەیوەندیی VPN دەکات – ڕێگەی پێ بدە."))
            }
            RemoteAccessDetector.Kind.ZEROTIER -> {
                step(box, ++n, t("Netzwerk beitreten", "Join the network", "بچۆ ناو تۆڕەکەوە"), t(
                    "In der ZeroTier-App auf „+“ tippen und diese Netzwerk-ID eintragen:\n${f.network.ifBlank { "?" }}",
                    "In the ZeroTier app tap \"+\" and enter this network ID:\n${f.network.ifBlank { "?" }}"
                , "لە ئەپی ZeroTier دەست لە «+» بدە و ئەم ناسنامەی تۆڕە بنووسە:\n${f.network.ifBlank { "?" }}"))
                if (f.network.isNotBlank()) box.addView(label(t("Netzwerk-ID kopieren", "Copy network ID", "کۆپیکردنی ناسنامەی تۆڕ"), ACCENT, 13f).apply {
                    setPadding(dp(22), dp(4), 0, 0); setOnClickListener { copy(f.network) }
                })
                step(box, ++n, t("Handy freigeben", "Authorize the phone", "ڕێگەدان بە مۆبایلەکە"), t(
                    "Im ZeroTier-Webportal (my.zerotier.com) beim Netzwerk das neue Gerät mit dem Haken „Auth“ freigeben. Ohne Freigabe bekommt das Handy keine Verbindung.",
                    "In the ZeroTier web portal (my.zerotier.com) tick \"Auth\" for the new device in your network. Without it the phone gets no connection."
                , "لە پۆرتاڵی وێبی ZeroTier (my.zerotier.com) بۆ ئامێرە نوێیەکە لە تۆڕەکەتدا «Auth» نیشانە بکە. بەبێ ئەوە مۆبایلەکە هیچ پەیوەندییەک وەرناگرێت."))
            }
            RemoteAccessDetector.Kind.NETBIRD -> {
                step(box, ++n, t("Mit demselben Konto anmelden", "Log in with the same account", "بە هەمان هەژمار بچۆ ژوورەوە"), t(
                    "In der NetBird-App mit dem Konto anmelden, mit dem auch der Server verbunden ist, dann „Connect“ tippen und die VPN-Anfrage von Android erlauben.",
                    "Log in to the NetBird app with the account the server uses, tap \"Connect\" and allow Android's VPN request."
                , "بەو هەژمارەی سێرڤەرەکە بەکاریدەهێنێت بچۆ ناو ئەپی NetBird، دەست لە «Connect» بدە و ڕێگە بە داواکاریی VPN ی ئەندرۆید بدە."))
            }
            RemoteAccessDetector.Kind.WIREGUARD -> {
                step(box, ++n, t("Zugang für das Handy anlegen", "Create access for the phone", "دروستکردنی دەستگەیشتن بۆ مۆبایلەکە"),
                    if (f.viaWgEasy) t(
                        "Dein Server nutzt wg-easy. Öffne dessen Weboberfläche im Browser, lege einen neuen Client an (z. B. „Handy“) und lass dir den QR-Code anzeigen.",
                        "Your server runs wg-easy. Open its web interface, create a new client (e.g. \"Phone\") and show its QR code."
                    , "سێرڤەرەکەت wg-easy بەکاردەهێنێت. ڕووکاری وێبەکەی بکەرەوە، کڕیارێکی نوێ دروست بکە (بۆ نموونە «مۆبایل») و کۆدی QR ەکەی پیشان بدە.") else t(
                        "WireGuard braucht für jedes Gerät eine eigene Konfiguration vom Server. Die kann diese App nicht automatisch erstellen – lege auf dem Server einen neuen Peer für das Handy an.",
                        "WireGuard needs a separate configuration from the server for each device. This app cannot create it automatically – add a new peer for the phone on the server."
                    , "WireGuard بۆ هەر ئامێرێک پێویستی بە ڕێکخستنێکی جیا لە سێرڤەرەوە هەیە. ئەم ئەپە ناتوانێت خۆکارانە دروستی بکات – لەسەر سێرڤەرەکە peer ێکی نوێ بۆ مۆبایلەکە زیاد بکە."))
                step(box, ++n, t("In der App importieren", "Import in the app", "هێنانە ناو ئەپەکە"), t(
                    "In der WireGuard-App auf „+“ → „QR-Code scannen“ bzw. Datei importieren, dann den Tunnel einschalten.",
                    "In the WireGuard app tap \"+\" → \"Scan from QR code\" or import the file, then switch the tunnel on."
                , "لە ئەپی WireGuard دەست لە «+» بدە ← «سکانکردن لە کۆدی QR» یان فایلەکە بهێنە ناوەوە، دواتر تونێلەکە هەڵبکە."))
            }
            RemoteAccessDetector.Kind.CLOUDFLARE -> {
                step(box, ++n, t("Was das bedeutet", "What this means", "ئەمە مانای چییە"), t(
                    "Ein Cloudflare Tunnel macht deine Webseiten öffentlich erreichbar, ohne Port-Freigabe. Für diese App (SSH) taugt er nicht ohne Zusatzsoftware – für den Zugriff von unterwegs besser Tailscale verwenden.",
                    "A Cloudflare Tunnel makes your websites publicly reachable without port forwarding. It is not suitable for this app (SSH) without extra software – use Tailscale for remote access instead."
                , "Cloudflare Tunnel ماڵپەڕەکانت بەبێ کردنەوەی پۆرت بۆ هەمووان بەردەست دەکات. بەبێ نەرمەکاڵای زیادە بۆ ئەم ئەپە (SSH) نابێت – بۆ دەستگەیشتن لە دوورەوە باشترە Tailscale بەکاربهێنیت."))
            }
        }

        // Adresse: wird nicht in der VPN-App eingetragen, sondern hier.
        if (f.ip.isNotBlank() && f.kind != RemoteAccessDetector.Kind.CLOUDFLARE) {
            val already = stored.host == f.ip
            step(box, ++n, t("Adresse eintragen", "Enter the address", "ناونیشانەکە بنووسە"),
                if (already) t(
                    "✓ Erledigt. In der ${f.kind.label}-App musst du keine IP eintragen. Diese App nutzt ${f.ip} bereits als Internet-Weg.",
                    "✓ Done. You don't enter an IP in the ${f.kind.label} app. This app already uses ${f.ip} as the internet route."
                , "✓ تەواو. لە ئەپی ${f.kind.label} دا IP نانووسیت. ئەم ئەپە پێشتر ${f.ip} وەک ڕێگەی ئینتەرنێت بەکاردەهێنێت.") else t(
                    "In der ${f.kind.label}-App musst du keine IP eintragen. Die IP ${f.ip} gehört in diese App als Internet-Weg – das geht mit einem Tipp:",
                    "You don't enter an IP in the ${f.kind.label} app. The IP ${f.ip} belongs in this app as the internet route – one tap:"
                , "لە ئەپی ${f.kind.label} دا IP نانووسیت. IP ی ${f.ip} وەک ڕێگەی ئینتەرنێت دەچێتە ناو ئەم ئەپەوە – بە یەک دەستلێدان:"))
            if (!already) box.addView(button(t("${f.ip} als Internet-Weg übernehmen", "Use ${f.ip} as internet route", "${f.ip} وەک ڕێگەی ئینتەرنێت بەکاربهێنە")) {
                confirmInternetRoute(stored, f.ip)
            })
        }
        content.addView(box)

        // Damit das Handy weiter Internet hat.
        if (f.kind == RemoteAccessDetector.Kind.TAILSCALE) {
            val risky = RemoteAccessDetector.tailnetDnsOnTailnetDevice(f)
            val dns = card(if (risky) RED else Color.parseColor("#5A4A1A"))
            dns.addView(label(t("Damit dein Handy weiter Internet hat", "So your phone keeps internet access", "بۆ ئەوەی مۆبایلەکەت ئینتەرنێتی بمێنێت"), if (risky) RED else YELLOW, 15f, bold = true))
            dns.addView(label(
                if (risky) t(
                    "Dein Tailnet schickt alle DNS-Anfragen an ${f.tailnetResolvers.filter { it.startsWith("100.") }.joinToString()} – vermutlich einen Werbefilter wie Pi-hole auf deinem Server. Ist der Server aus oder nicht erreichbar, findet dein Handy keine Webseiten mehr und es wirkt, als hättest du kein Internet.",
                    "Your tailnet sends all DNS requests to ${f.tailnetResolvers.filter { it.startsWith("100.") }.joinToString()} – probably an ad blocker like Pi-hole on your server. If the server is off or unreachable, your phone cannot resolve websites and it looks like you have no internet."
                , "tailnet ەکەت هەموو داواکارییەکانی DNS دەنێرێت بۆ ${f.tailnetResolvers.filter { it.startsWith("100.") }.joinToString()} – لەوانەیە ڕێگرێکی ڕیکلام وەک Pi-hole لەسەر سێرڤەرەکەت بێت. ئەگەر سێرڤەرەکە کوژاوە بێت یان بەردەست نەبێت، مۆبایلەکەت ناتوانێت ماڵپەڕەکان بدۆزێتەوە و وا دەردەکەوێت کە ئینتەرنێتت نییە.") else if (f.dnsKnown) t(
                    "Dein Tailnet gibt keinen eigenen DNS-Server im Tailnet vor. Das ist unkritisch. Falls du später einen Pi-hole o. Ä. als DNS im Tailnet einträgst, gilt der Hinweis unten.",
                    "Your tailnet doesn't force a DNS server inside the tailnet. That's fine. If you later set a Pi-hole or similar as tailnet DNS, the note below applies."
                , "tailnet ەکەت سێرڤەرێکی DNS ی ناو tailnet ناسەپێنێت. ئەمە کێشە نییە. ئەگەر دواتر Pi-hole یان شتێکی هاوشێوە وەک DNS ی tailnet دابنێیت، تێبینییەکەی خوارەوە دەگونجێت.") else t(
                    "Ob dein Tailnet einen eigenen DNS-Server vorgibt, ließ sich nicht prüfen (ältere Tailscale-Version auf dem Server).",
                    "Could not check whether your tailnet forces its own DNS server (older Tailscale version on the server)."
                , "نەتوانرا بپشکنرێت ئایا tailnet ەکەت سێرڤەرێکی DNS ی تایبەت دەسەپێنێت یان نا (وەشانێکی کۆنی Tailscale لەسەر سێرڤەرەکە)."), MUTED, 13f
            ).apply { setPadding(0, dp(6), 0, 0) })
            dns.addView(label(t(
                "• In der Tailscale-App unter Einstellungen „Use Tailscale DNS“ ausschalten – dann nutzt das Handy wieder den normalen DNS. Nachteil: Der Werbefilter wirkt unterwegs nicht mehr.\n• Keinen Exit-Node auswählen – sonst läuft der gesamte Handy-Verkehr über den Server und ohne Server geht gar nichts.\n• Diese App erreicht den Server über die IP und braucht Tailscale-DNS nicht.",
                "• In the Tailscale app settings, turn off \"Use Tailscale DNS\" – the phone then uses normal DNS again. Downside: the ad blocker no longer works away from home.\n• Don't select an exit node – otherwise all phone traffic goes through the server and nothing works without it.\n• This app reaches the server by IP and doesn't need Tailscale DNS."
            , "• لە ڕێکخستنەکانی ئەپی Tailscale دا «Use Tailscale DNS» بکوژێنەوە – ئەوکات مۆبایلەکە دووبارە DNS ی ئاسایی بەکاردەهێنێت. لایەنی خراپ: ڕێگری ڕیکلام لە دەرەوەی ماڵ چیتر کار ناکات.\n• هیچ exit node ێک هەڵمەبژێرە – ئەگەر نا هەموو هاتوچۆی مۆبایلەکە بە سێرڤەرەکەدا دەڕوات و بەبێ ئەو هیچ کار ناکات.\n• ئەم ئەپە بە IP دەگاتە سێرڤەرەکە و پێویستی بە Tailscale DNS نییە."), TEXT, 13f).apply { setPadding(0, dp(8), 0, 0) })
            content.addView(dns)
        }
        if (f.kind == RemoteAccessDetector.Kind.WIREGUARD) {
            content.addView(card(Color.parseColor("#5A4A1A")).apply {
                addView(label(t("Damit dein Handy weiter Internet hat", "So your phone keeps internet access", "بۆ ئەوەی مۆبایلەکەت ئینتەرنێتی بمێنێت"), YELLOW, 15f, bold = true))
                addView(label(t(
                    "Steht in der Tunnel-Konfiguration bei „Erlaubte IPs“ 0.0.0.0/0, läuft der gesamte Handy-Verkehr über den Server. Für diese App reicht das VPN-Netz (z. B. 10.8.0.0/24). Steht bei DNS die Adresse deines Servers, hat das Handy ohne Server kein funktionierendes Internet.",
                    "If the tunnel's \"Allowed IPs\" is 0.0.0.0/0, all phone traffic goes through the server. This app only needs the VPN network (e.g. 10.8.0.0/24). If DNS points to your server, the phone has no working internet without the server."
                , "ئەگەر «Allowed IPs» ی تونێلەکە 0.0.0.0/0 بێت، هەموو هاتوچۆی مۆبایلەکە بە سێرڤەرەکەدا دەڕوات. ئەم ئەپە تەنها پێویستی بە تۆڕی VPN ەکە هەیە (بۆ نموونە 10.8.0.0/24). ئەگەر DNS ئاماژە بە سێرڤەرەکەت بکات، مۆبایلەکە بەبێ سێرڤەرەکە ئینتەرنێتی کارا نابێت."), MUTED, 13f).apply { setPadding(0, dp(6), 0, 0) })
            })
        }

        if (pkg != null && isAppInstalled(pkg)) {
            content.addView(button(t("${f.kind.label}-App öffnen", "Open ${f.kind.label} app", "کردنەوەی ئەپی ${f.kind.label}"), primary = false) { openApp(pkg) })
        }
        content.addView(button(t("Fertig", "Done", "تەواو"), primary = false) {
            val s = SshCredentialVault.load(this) ?: return@button
            if (intent.getStringExtra(EXTRA_SETUP_MODE) == SETUP_MODE_LOCAL) showLocalEntry(s) else showOverview(s)
        })
    }

    private fun confirmInternetRoute(stored: SshCredentialVault.Stored, ip: String) {
        val keepAsLocal = stored.localHost.isBlank() && isPrivateIpv4(stored.host)
        AlertDialog.Builder(this)
            .setTitle(t("Internet-Weg ändern?", "Change internet route?", "ڕێگەی ئینتەرنێت بگۆڕدرێت؟"))
            .setMessage(t(
                "Bisher: ${stored.host}\nNeu: $ip\n\n" +
                    (if (keepAsLocal) "Die bisherige Adresse wird als Heimnetz-Weg behalten. " else "") +
                    "Zugang, Schlüssel und Auswahl bleiben gleich. Bei jeder Verbindung wird weiter der Fingerabdruck des Servers geprüft.",
                "Before: ${stored.host}\nNew: $ip\n\n" +
                    (if (keepAsLocal) "The previous address is kept as home network route. " else "") +
                    "Access, key and selection stay the same. The server's fingerprint is still checked on every connection."
            , "پێشتر: ${stored.host}\nنوێ: $ip\n\n" + (if (keepAsLocal) "ناونیشانی پێشوو وەک ڕێگەی تۆڕی ماڵەوە دەمێنێتەوە. " else "") + "دەستگەیشتن، کلیل و هەڵبژاردن وەک خۆیان دەمێننەوە. پەنجەمۆری سێرڤەر هێشتا لە هەموو پەیوەندییەکدا دەپشکنرێت."))
            .setPositiveButton(t("Übernehmen", "Apply", "جێبەجێکردن")) { _, _ ->
                val local = if (keepAsLocal) stored.host else stored.localHost
                SshCredentialVault.save(this, ip, stored.port, stored.user, stored.password, stored.hostFingerprint,
                    stored.privateKey, stored.publicKey, local)
                MonitorTargets.move(this, stored.host, ip)
                Toast.makeText(this, t("Internet-Weg: $ip", "Internet route: $ip", "ڕێگەی ئینتەرنێت: $ip"), Toast.LENGTH_SHORT).show()
                RemoteAccessDetector.load(this).firstOrNull { it.ip == ip }?.let { showRemoteGuide(it) }
            }
            .setNegativeButton(t("Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .show()
    }
}
