package com.example.zanaservermonitor

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * ZANA_INFO_V1: Info & Anleitung – Installation, Einrichtung, jede Kachel, Farben, Hilfe.
 * Vollständig in Deutsch, Englisch und Sorani.
 */
class InfoActivity : AppCompatActivity() {

    private companion object {
        val BG = Color.parseColor("#0F1B28")
        val CARD = Color.parseColor("#172636")
        val STROKE = Color.parseColor("#24384E")
        val ACCENT = Color.parseColor("#3FD3F0")
        val TEXT = Color.parseColor("#EAF3FF")
        val MUTED = Color.parseColor("#8FA3B8")
    }

    private lateinit var content: LinearLayout
    private val open = mutableSetOf(0)

    private fun t(de: String, en: String, ckb: String) = Lang.pick(this, de, en, ckb)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguageSettings.applySelectedLanguage(this)
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(48))
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); addView(content) }
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        render()
    }

    private fun label(text: String, color: Int = TEXT, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); setLineSpacing(0f, 1.22f)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setTextIsSelectable(false)
    }

    private fun render() {
        content.removeAllViews()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
        }
        header.addView(TextView(this).apply {
            text = "←"; textSize = 24f; setTextColor(TEXT); setPadding(dp(4), 0, dp(16), 0)
            contentDescription = t("Zurück", "Back", "گەڕانەوە"); setOnClickListener { finish() }
        })
        header.addView(label(t("Info & Anleitung", "Info & guide", "زانیاری و ڕێنمایی"), TEXT, 21f, bold = true))
        content.addView(header)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        content.addView(label(t("Version $version · Tippe auf ein Thema, um es zu öffnen.",
            "Version $version · Tap a topic to open it.",
            "وەشانی $version · دەست لە بابەتێک بدە بۆ کردنەوەی."), MUTED, 13f).apply { setPadding(0, 0, 0, dp(4)) })
        sections().forEachIndexed { i, (title, body) -> section(i, title, body) }
    }

    private fun section(i: Int, title: String, body: String) {
        val expanded = i in open
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(CARD); setStroke(dp(1), if (expanded) ACCENT else STROKE) }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            isClickable = true
            setOnClickListener { if (expanded) open.remove(i) else open.add(i); render() }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(title, TEXT, 16f, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(label(if (expanded) "−" else "+", ACCENT, 22f, bold = true))
        box.addView(head)
        if (expanded) box.addView(label(body, TEXT, 15f).apply { setPadding(0, dp(10), 0, 0); setTextIsSelectable(true) })
        content.addView(box)
    }

    private fun sections(): List<Pair<String, String>> = listOf(
        t("1. Was macht diese App?", "1. What does this app do?", "١. ئەم ئەپە چی دەکات؟") to t(
            "Server Monitor überwacht deinen eigenen Linux-Server vom Handy aus: ob er erreichbar ist, CPU, Arbeitsspeicher, Temperatur, Festplatten, Docker-Container, Systemdienste, Webseiten mit Zertifikaten und weitere Geräte im Netz.\n\nAlle 15 Minuten prüft die App im Hintergrund und meldet Probleme als Benachrichtigung – auch wenn die App geschlossen ist.\n\nDie App verbindet sich per SSH, liest nur und installiert nichts auf dem Server. Einzige Änderungen auf dem Server: der eigene App-Schlüssel (wenn du ihn wählst) und – nur nach deiner Bestätigung – das Einschalten der Besucher-Protokollierung in Caddy.",
            "Server Monitor watches your own Linux server from your phone: whether it is reachable, CPU, memory, temperature, disks, Docker containers, system services, websites with certificates and other devices on the network.\n\nEvery 15 minutes the app checks in the background and reports problems as notifications – even when the app is closed.\n\nThe app connects via SSH, only reads and installs nothing on the server. The only changes on the server: its own app key (if you choose it) and – only after your confirmation – turning on visitor logging in Caddy.",
            "Server Monitor سێرڤەری لینوکسی خۆت لە مۆبایلەوە چاودێری دەکات: ئایا بەردەستە، CPU، بیرگە، پلەی گەرمی، دیسکەکان، کۆنتەینەرەکانی Docker، خزمەتگوزارییەکانی سیستەم، ماڵپەڕەکان لەگەڵ بڕوانامەکانیان و ئامێرەکانی تری ناو تۆڕ.\n\nهەموو ١٥ خولەک جارێک ئەپەکە لە پاشبنەمادا دەپشکنێت و کێشەکان وەک ئاگادارکردنەوە ڕادەگەیەنێت – تەنانەت کاتێک ئەپەکە داخراوە.\n\nئەپەکە لە ڕێگەی SSH ەوە پەیوەندی دەکات، تەنها دەخوێنێتەوە و هیچ شتێک لەسەر سێرڤەر دانامەزرێنێت. تاکە گۆڕانکارییەکان لەسەر سێرڤەر: کلیلی ئەپەکە خۆی (ئەگەر هەڵیبژێریت) و – تەنها دوای پشتڕاستکردنەوەی تۆ – هەڵکردنی تۆمارکردنی سەردانکەران لە Caddy."),

        t("2. App installieren (ohne Play Store)", "2. Install the app (without Play Store)", "٢. دامەزراندنی ئەپ (بەبێ Play Store)") to t(
            "1. Die Datei „ZanaServerMonitor-…apk“ aufs Handy holen: per E-Mail-Anhang, Messenger, Cloud oder Download von der GitHub-Release-Seite.\n2. Auf die Datei tippen (z. B. in „Eigene Dateien“ → „Downloads“).\n3. Android fragt: „Apps aus dieser Quelle installieren?“ → „Einstellungen“ → Schalter für die App einschalten, mit der du die Datei geöffnet hast (z. B. Gmail oder Eigene Dateien) → zurück.\n4. „Installieren“ tippen.\n5. Erscheint „Von Play Protect blockiert“ oder „Unbekannte App“: „Details“ → „Trotzdem installieren“. Die Warnung kommt, weil die App nicht aus dem Play Store stammt.\n6. „Öffnen“ – die Ersteinrichtung startet automatisch.\n\nUpdate: Die neue APK genauso öffnen und „Aktualisieren“ tippen. Deine Einstellungen bleiben erhalten. Das klappt nur, wenn beide Versionen mit demselben Schlüssel signiert sind (bei den offiziellen Releases immer der Fall).\n\nBenötigt: Android 7.0 oder neuer.",
            "1. Get the file \"ZanaServerMonitor-…apk\" onto the phone: as e-mail attachment, messenger, cloud or download from the GitHub release page.\n2. Tap the file (e.g. in \"My Files\" → \"Downloads\").\n3. Android asks: \"Install apps from this source?\" → \"Settings\" → switch on the app you opened the file with (e.g. Gmail or My Files) → back.\n4. Tap \"Install\".\n5. If \"Blocked by Play Protect\" or \"Unknown app\" appears: \"Details\" → \"Install anyway\". The warning appears because the app is not from the Play Store.\n6. \"Open\" – the first setup starts automatically.\n\nUpdate: open the new APK the same way and tap \"Update\". Your settings are kept. This only works if both versions are signed with the same key (always the case for the official releases).\n\nRequires: Android 7.0 or newer.",
            "١. فایلی «ZanaServerMonitor-…apk» بهێنە سەر مۆبایلەکە: وەک هاوپێچی ئیمەیڵ، نامەنێر، هەور یان داگرتن لە پەڕەی Release ی GitHub.\n٢. دەست لە فایلەکە بدە (بۆ نموونە لە «فایلەکانم» ← «داگیراوەکان»).\n٣. ئەندرۆید دەپرسێت: «ئەپ لەم سەرچاوەیەوە دابمەزرێت؟» ← «ڕێکخستنەکان» ← سویچی ئەو ئەپەی فایلەکەت پێ کردەوە هەڵبکە (بۆ نموونە Gmail یان فایلەکانم) ← گەڕانەوە.\n٤. دەست لە «دامەزراندن» بدە.\n٥. ئەگەر «لەلایەن Play Protect ەوە ڕێگری لێکرا» یان «ئەپی نەناسراو» دەرکەوت: «وردەکاری» ← «هەر دابمەزرێنە». ئاگادارییەکە دێت چونکە ئەپەکە لە Play Store ەوە نییە.\n٦. «کردنەوە» – دامەزراندنی سەرەتایی خۆکارانە دەست پێ دەکات.\n\nنوێکردنەوە: APK ە نوێیەکە بە هەمان شێوە بکەرەوە و دەست لە «نوێکردنەوە» بدە. ڕێکخستنەکانت دەمێننەوە. ئەمە تەنها کار دەکات ئەگەر هەردوو وەشان بە هەمان کلیل واژۆ کرابن (بۆ Release ە فەرمییەکان هەمیشە وایە).\n\nپێویستە: ئەندرۆید ٧.٠ یان نوێتر."),

        t("3. Was der Server braucht", "3. What the server needs", "٣. سێرڤەرەکە پێویستی بە چییە") to t(
            "• Linux (z. B. Debian, Ubuntu, Raspberry Pi OS) mit laufendem SSH.\n• Ein Benutzer mit Passwort – am besten root oder ein Benutzer mit sudo. Ohne Root-Rechte sieht die App manche Werte nicht (z. B. Docker, Fail2ban).\n• Für die Besucherstatistik: Python 3 und ein Webserver, der Zugriffe protokolliert (Caddy, Nginx, Apache, Traefik, Nginx Proxy Manager).\n• Für unterwegs: ein Fernzugriff wie Tailscale. SSH sollte nicht offen im Internet stehen.\n\nNichts davon wird von der App installiert.",
            "• Linux (e.g. Debian, Ubuntu, Raspberry Pi OS) with SSH running.\n• A user with password – ideally root or a user with sudo. Without root rights the app cannot see some values (e.g. Docker, Fail2ban).\n• For visitor statistics: Python 3 and a web server that logs requests (Caddy, Nginx, Apache, Traefik, Nginx Proxy Manager).\n• For away from home: remote access like Tailscale. SSH should not be open on the internet.\n\nThe app installs none of this.",
            "• لینوکس (بۆ نموونە Debian، Ubuntu، Raspberry Pi OS) لەگەڵ SSH ی کارا.\n• بەکارهێنەرێک بە وشەی نهێنی – باشترین root یان بەکارهێنەرێک بە sudo. بەبێ مافی root ئەپەکە هەندێک زانیاری نابینێت (بۆ نموونە Docker، Fail2ban).\n• بۆ ئاماری سەردانکەران: Python 3 و وێب سێرڤەرێک کە داواکارییەکان تۆمار دەکات (Caddy، Nginx، Apache، Traefik، Nginx Proxy Manager).\n• بۆ دەرەوەی ماڵ: دەستگەیشتن لە دوورەوە وەک Tailscale. SSH نابێت بە کراوەیی لەسەر ئینتەرنێت بێت.\n\nئەپەکە هیچ کام لەمانە دانامەزرێنێت."),

        t("4. Erste Einrichtung Schritt für Schritt", "4. First setup step by step", "٤. دامەزراندنی سەرەتایی هەنگاو بە هەنگاو") to t(
            "Die Kachel „Ersteinrichtung“ führt dich durch eine Liste (✅ erledigt, ⚪ offen):\n\n1. Zugang (Internet): Adresse (Tailscale-IP, Name oder Domain), SSH-Port (meist 22), Benutzer, Passwort. Die App zeigt den Fingerabdruck des Servers – bestätigen. Danach „App-Schlüssel einrichten“ wählen (empfohlen): Das Passwort wird dann nicht gespeichert.\n2. Heimnetz (optional): dieselbe Maschine über die Adresse im WLAN – schneller zu Hause.\n3. Fernzugriff: findet die App Tailscale & Co. auf dem Server, zeigt sie, wie du die Handy-App einrichtest.\n4. Was beobachten: Die App scannt Webseiten, Container, Platten, Ordner und Dienste. Haken setzen für „Beobachten“ und 🔔 „Benachrichtigen“.\n5. Benachrichtigungen erlauben und Akku auf „Nicht eingeschränkt“ – sonst stoppt Android die Prüfung im Hintergrund.\n6. Probelauf: prüft alles einmal und schickt eine Test-Benachrichtigung.\n7. Besucherstatistik (optional).",
            "The \"First setup\" tile guides you through a list (✅ done, ⚪ open):\n\n1. Access (internet): address (Tailscale IP, name or domain), SSH port (usually 22), user, password. The app shows the server's fingerprint – confirm it. Then choose \"Set up app key\" (recommended): the password is then not stored.\n2. Home network (optional): the same machine via its Wi-Fi address – faster at home.\n3. Remote access: if the app finds Tailscale & co. on the server, it shows how to set up the phone app.\n4. What to watch: the app scans websites, containers, disks, folders and services. Tick \"Watch\" and 🔔 \"Notify\".\n5. Allow notifications and set battery to \"Unrestricted\" – otherwise Android stops the background check.\n6. Test run: checks everything once and sends a test notification.\n7. Visitor statistics (optional).",
            "کاشی «دامەزراندنی سەرەتایی» بە لیستێکدا ڕێنماییت دەکات (✅ تەواو، ⚪ ماوە):\n\n١. دەستگەیشتن (ئینتەرنێت): ناونیشان (IP ی Tailscale، ناو یان دۆمەین)، پۆرتی SSH (زۆرجار 22)، بەکارهێنەر، وشەی نهێنی. ئەپەکە پەنجەمۆری سێرڤەرەکە پیشان دەدات – پشتڕاستی بکەرەوە. دواتر «دامەزراندنی کلیل» هەڵبژێرە (پێشنیارکراو): ئەوکات وشەی نهێنی پاشەکەوت ناکرێت.\n٢. تۆڕی ماڵەوە (ئارەزوومەندانە): هەمان ئامێر لە ڕێگەی ناونیشانی Wi-Fi ەکەیەوە – لە ماڵەوە خێراترە.\n٣. دەستگەیشتن لە دوورەوە: ئەگەر ئەپەکە Tailscale و هاوشێوەکانی لەسەر سێرڤەر بدۆزێتەوە، پیشانت دەدات چۆن ئەپی مۆبایل ڕێکبخەیت.\n٤. چی چاودێری بکرێت: ئەپەکە ماڵپەڕ، کۆنتەینەر، دیسک، فۆڵدەر و خزمەتگوزارییەکان دەپشکنێت. «چاودێری» و 🔔 «ئاگادارکردنەوە» نیشانە بکە.\n٥. ڕێگە بە ئاگادارکردنەوە بدە و پاتری بخە سەر «بێ سنووردارکردن» – ئەگەر نا ئەندرۆید پشکنینی پاشبنەما ڕادەگرێت.\n٦. تاقیکردنەوە: هەموو شتێک یەک جار دەپشکنێت و ئاگادارکردنەوەیەکی تاقیکاری دەنێرێت.\n٧. ئاماری سەردانکەران (ئارەزوومەندانە)."),

        t("5. Die Kacheln der Startseite", "5. The tiles on the home screen", "٥. کاشییەکانی پەڕەی سەرەکی") to t(
            "• Internet: Zugang zum Server einrichten oder ändern; zeigt, ob die Internet-Adresse erreichbar ist.\n• Lokal: derselbe Server über das Heimnetz; zeigt, ob die Heimnetz-Adresse erreichbar ist.\n• CPU / RAM: Auslastung, Temperatur und Arbeitsspeicher der letzten Prüfung.\n• Webseiten: wie viele deiner Webseiten und Geräte erreichbar sind.\n• Monitor: alle Werte im Detail, Benachrichtigungen, Grenzwerte, Auswahl ändern, Webseite/Gerät selbst hinzufügen.\n• Besucherstatistik: Besucher pro Tag, Woche, Monat, Jahr mit Diagramm und Vergleich.\n• Sprache: Deutsch, English, کوردی.\n• Wartung: öffnet derzeit den Monitor.\n• Ersteinrichtung: Checkliste; unten „Alles zurücksetzen“.\n• Wiederherstellung: Hilfe nach Server-Absturz oder Neuinstallation (Fingerabdruck, Steckbrief, Schlüssel, Sicherung).\n• Info & Anleitung: diese Seite.\n• Jetzt aktualisieren: sofort prüfen statt auf die nächste 15-Minuten-Prüfung zu warten.",
            "• Internet: set up or change access to the server; shows whether the internet address is reachable.\n• Local: the same server via the home network; shows whether the home network address is reachable.\n• CPU / RAM: load, temperature and memory from the last check.\n• Websites: how many of your websites and devices are reachable.\n• Monitor: all values in detail, notifications, thresholds, change selection, add a website/device yourself.\n• Visitor statistics: visitors per day, week, month, year with chart and comparison.\n• Language: Deutsch, English, کوردی.\n• Maintenance: currently opens Monitor.\n• First setup: checklist; at the bottom \"Reset everything\".\n• Recovery: help after a server crash or reinstall (fingerprint, profile, keys, backup).\n• Info & guide: this page.\n• Refresh now: check immediately instead of waiting for the next 15-minute check.",
            "• ئینتەرنێت: دامەزراندن یان گۆڕینی دەستگەیشتن بە سێرڤەر؛ پیشان دەدات ئایا ناونیشانی ئینتەرنێت بەردەستە.\n• ناوخۆیی: هەمان سێرڤەر لە ڕێگەی تۆڕی ماڵەوە؛ پیشان دەدات ئایا ناونیشانی تۆڕی ماڵەوە بەردەستە.\n• CPU / RAM: بار، پلەی گەرمی و بیرگەی دوایین پشکنین.\n• ماڵپەڕەکان: چەند لە ماڵپەڕ و ئامێرەکانت بەردەستن.\n• چاودێری: هەموو زانیارییەکان بە وردی، ئاگادارکردنەوەکان، سنوورەکان، گۆڕینی هەڵبژاردن، زیادکردنی ماڵپەڕ/ئامێر بە خۆت.\n• ئاماری سەردانکەران: سەردانکەران بۆ هەر ڕۆژ، هەفتە، مانگ، ساڵ لەگەڵ هێڵکاری و بەراورد.\n• زمان: Deutsch، English، کوردی.\n• چاکسازی: لە ئێستادا چاودێری دەکاتەوە.\n• دامەزراندنی سەرەتایی: لیستی پشکنین؛ لە خوارەوە «گەڕاندنەوەی هەموو شتێک بۆ سەرەتا».\n• گەڕاندنەوە: یارمەتی دوای وەستان یان دامەزراندنەوەی سێرڤەر (پەنجەمۆر، ناسنامە، کلیلەکان، پاشەکەوتی یەدەگ).\n• زانیاری و ڕێنمایی: ئەم پەڕەیە.\n• ئێستا نوێ بکەرەوە: دەستبەجێ بپشکنە لەبری چاوەڕوانکردنی پشکنینی ١٥ خولەکی داهاتوو."),

        t("6. Farben und das Zeichen ⓘ", "6. Colours and the ⓘ sign", "٦. ڕەنگەکان و نیشانەی ⓘ") to t(
            "🟢 Grün: alles in Ordnung.\n🟡 Gelb: Hinweis oder Warnung – ansehen, wenn Zeit ist.\n🔴 Rot: Fehler – etwas funktioniert nicht.\n⚪ Grau: unbekannt oder noch nicht geprüft (z. B. Handy ohne Internet).\n\nNeben jedem roten oder gelben Eintrag steht ⓘ. Tippe auf den Eintrag: Du siehst, warum er rot ist, wie wichtig es ist (Kritisch / Wichtig / Hinweis) und was du tun kannst.",
            "🟢 Green: everything is fine.\n🟡 Yellow: note or warning – look at it when you have time.\n🔴 Red: error – something does not work.\n⚪ Grey: unknown or not checked yet (e.g. phone without internet).\n\nNext to every red or yellow entry there is ⓘ. Tap the entry: you see why it is red, how important it is (Critical / Important / Note) and what you can do.",
            "🟢 سەوز: هەموو شتێک باشە.\n🟡 زەرد: تێبینی یان ئاگاداری – کاتێک کاتت هەبوو سەیری بکە.\n🔴 سوور: هەڵە – شتێک کار ناکات.\n⚪ خۆڵەمێشی: نەزانراو یان هێشتا نەپشکنراوە (بۆ نموونە مۆبایل بەبێ ئینتەرنێت).\n\nلە تەنیشت هەر بڕگەیەکی سوور یان زەرددا ⓘ هەیە. دەست لە بڕگەکە بدە: دەبینیت بۆچی سوورە، چەند گرنگە (مەترسیدار / گرنگ / تێبینی) و چی دەتوانیت بکەیت."),

        t("7. Hintergrund und Benachrichtigungen", "7. Background and notifications", "٧. پاشبنەما و ئاگادارکردنەوەکان") to t(
            "• Die App prüft etwa alle 15 Minuten – Android legt den genauen Zeitpunkt fest.\n• Eine Warnung kommt erst, wenn ein Problem mehrmals hintereinander auftritt (Server: einstellbar). So gibt es keine Fehlalarme bei kurzen Aussetzern.\n• Ist alles wieder gut, kommt eine Entwarnung.\n• Hat das Handy selbst kein Internet, meldet die App keinen Serverausfall.\n• Wichtig auf Samsung & Co.: Einstellungen → Apps → Server Monitor → Akku → „Nicht eingeschränkt“. Sonst schläft die App.\n• Grenzwerte (Speicher, Temperatur, Zertifikat) und welche Meldungen kommen: Monitor → Benachrichtigungen.",
            "• The app checks about every 15 minutes – Android decides the exact time.\n• An alert only comes when a problem occurs several times in a row (server: adjustable). This avoids false alarms on short dropouts.\n• When everything is fine again, an all-clear follows.\n• If the phone itself has no internet, the app reports no server outage.\n• Important on Samsung & co.: Settings → Apps → Server Monitor → Battery → \"Unrestricted\". Otherwise the app sleeps.\n• Thresholds (storage, temperature, certificate) and which alerts come: Monitor → Notifications.",
            "• ئەپەکە نزیکەی هەموو ١٥ خولەک جارێک دەپشکنێت – ئەندرۆید کاتی ورد دیاری دەکات.\n• ئاگاداری تەنها دێت کاتێک کێشەیەک چەند جار لەدوای یەک ڕووبدات (سێرڤەر: دەگۆڕدرێت). بەم شێوەیە بۆ پچڕانی کورت ئاگاداریی هەڵە نییە.\n• کاتێک هەموو شتێک دووبارە باش بوو، نامەی ئاسوودەیی دێت.\n• ئەگەر مۆبایلەکە خۆی ئینتەرنێتی نەبێت، ئەپەکە وەستانی سێرڤەر ڕاناگەیەنێت.\n• گرنگ لە Samsung و هاوشێوەکانی: ڕێکخستنەکان ← ئەپەکان ← Server Monitor ← پاتری ← «بێ سنووردارکردن». ئەگەر نا ئەپەکە دەخەوێت.\n• سنوورەکان (شوێنی هەڵگرتن، پلەی گەرمی، بڕوانامە) و کام ئاگادارکردنەوە بێت: چاودێری ← ئاگادارکردنەوەکان."),

        t("8. Unterwegs: Tailscale und DNS", "8. Away from home: Tailscale and DNS", "٨. لە دەرەوەی ماڵ: Tailscale و DNS") to t(
            "• Tailscale auf Server und Handy installieren und mit demselben Konto anmelden.\n• In dieser App die Tailscale-IP des Servers (100.x.y.z) als Internet-Adresse verwenden – die Kachel „Lokal“ zeigt sie dir mit einem Tipp an.\n• Läuft auf dem Server ein Werbefilter (Pi-hole/AdGuard) als DNS fürs Tailnet: In der Tailscale-App „Use Tailscale DNS“ ausschalten. Sonst hat das Handy kein Internet, wenn der Server aus ist.\n• Kein „Exit Node“ wählen, außer du willst bewusst allen Verkehr über den Server leiten.",
            "• Install Tailscale on server and phone and log in with the same account.\n• In this app use the server's Tailscale IP (100.x.y.z) as internet address – the \"Local\" tile offers it with one tap.\n• If an ad blocker (Pi-hole/AdGuard) runs on the server as DNS for the tailnet: switch off \"Use Tailscale DNS\" in the Tailscale app. Otherwise the phone has no internet when the server is off.\n• Don't choose an \"exit node\" unless you deliberately want all traffic to go through the server.",
            "• Tailscale لەسەر سێرڤەر و مۆبایل دابمەزرێنە و بە هەمان هەژمار بچۆ ژوورەوە.\n• لەم ئەپەدا IP ی Tailscale ی سێرڤەرەکە (100.x.y.z) وەک ناونیشانی ئینتەرنێت بەکاربهێنە – کاشی «ناوخۆیی» بە یەک دەستلێدان پێشکەشی دەکات.\n• ئەگەر ڕێگرێکی ڕیکلام (Pi-hole/AdGuard) لەسەر سێرڤەر وەک DNS بۆ tailnet کار دەکات: لە ئەپی Tailscale دا «Use Tailscale DNS» بکوژێنەوە. ئەگەر نا کاتێک سێرڤەر کوژاوە مۆبایلەکە ئینتەرنێتی نابێت.\n• هیچ «exit node» ێک هەڵمەبژێرە مەگەر بە ئەنقەست بتەوێت هەموو هاتوچۆ بە سێرڤەرەکەدا بڕوات."),

        t("9. Besucherstatistik", "9. Visitor statistics", "٩. ئاماری سەردانکەران") to t(
            "• Die App liest einmal am Tag die Zugriffs-Logs deines Webservers und speichert nur Zahlen pro Tag – keine IP-Adressen.\n• Besucher = verschiedene Besucher pro Tag, ohne Bots. Seitenaufrufe = alle aufgerufenen Seiten.\n• Server löschen alte Logs nach einigen Wochen; die App behält ihre Zahlen dauerhaft, so wachsen Monats- und Jahresvergleich mit der Zeit.\n• Zeigt eine Webseite 0: Die Statistik-Seite erklärt den Grund (z. B. Caddy ohne „log“) und bietet bei Caddy an, die Protokollierung mit Sicherung und automatischem Rückbau einzuschalten.",
            "• Once a day the app reads your web server's access logs and stores only numbers per day – no IP addresses.\n• Visitors = different visitors per day, without bots. Page views = all pages requested.\n• Servers delete old logs after a few weeks; the app keeps its numbers permanently, so month and year comparisons grow over time.\n• If a website shows 0: the statistics page explains why (e.g. Caddy without \"log\") and, for Caddy, offers to turn on logging with backup and automatic rollback.",
            "• ئەپەکە ڕۆژی جارێک تۆمارەکانی دەستگەیشتنی وێب سێرڤەرەکەت دەخوێنێتەوە و تەنها ژمارە بۆ هەر ڕۆژێک پاشەکەوت دەکات – هیچ ناونیشانێکی IP نا.\n• سەردانکەران = سەردانکەری جیاواز لە هەر ڕۆژێکدا، بەبێ بۆت. بینینی پەڕە = هەموو ئەو پەڕانەی داواکراون.\n• سێرڤەرەکان تۆمارە کۆنەکان دوای چەند هەفتەیەک دەسڕنەوە؛ ئەپەکە ژمارەکانی بۆ هەمیشە دەهێڵێتەوە، بۆیە بەراوردی مانگ و ساڵ بە تێپەڕبوونی کات زیاد دەبێت.\n• ئەگەر ماڵپەڕێک 0 پیشان بدات: پەڕەی ئامار هۆکارەکە ڕوون دەکاتەوە (بۆ نموونە Caddy بەبێ «log») و بۆ Caddy پێشنیاری هەڵکردنی تۆمارکردن دەکات لەگەڵ پاشەکەوتی یەدەگ و گەڕاندنەوەی خۆکار."),

        t("10. Sicherheit und Datenschutz", "10. Security and privacy", "١٠. ئاسایش و تایبەتمەندی") to t(
            "• Zugangsdaten liegen verschlüsselt auf dem Handy (Android Keystore). Mit App-Schlüssel wird kein Passwort gespeichert.\n• Jede Verbindung prüft den Fingerabdruck des Servers. Ändert er sich, verbindet sich die App nicht und warnt.\n• Die App sendet keine Daten an Dritte. Sie spricht nur mit deinem Server und deinen Webseiten.\n• Keine automatische Cloud-Sicherung der App-Daten. Für einen Handywechsel: Wiederherstellung → „Sicherung speichern“ (ohne Passwort und Schlüssel).\n• Handy verloren? Am Server die Zeile mit „zana-server-monitor“ aus ~/.ssh/authorized_keys löschen – oder auf einem anderen Handy: Wiederherstellung → App-Schlüssel → Entfernen.",
            "• Access data is stored encrypted on the phone (Android Keystore). With an app key no password is stored.\n• Every connection checks the server's fingerprint. If it changes, the app does not connect and warns.\n• The app sends no data to third parties. It only talks to your server and your websites.\n• No automatic cloud backup of app data. To change phones: Recovery → \"Save backup\" (without password and key).\n• Lost your phone? On the server delete the line with \"zana-server-monitor\" from ~/.ssh/authorized_keys – or on another phone: Recovery → App keys → Remove.",
            "• زانیارییەکانی دەستگەیشتن بە شێوەی کۆدکراو لەسەر مۆبایلەکەن (Android Keystore). بە کلیلی ئەپ هیچ وشەیەکی نهێنی پاشەکەوت ناکرێت.\n• هەموو پەیوەندییەک پەنجەمۆری سێرڤەرەکە دەپشکنێت. ئەگەر بگۆڕێت، ئەپەکە پەیوەندی ناکات و ئاگادارت دەکاتەوە.\n• ئەپەکە هیچ زانیارییەک بۆ لایەنی سێیەم نانێرێت. تەنها لەگەڵ سێرڤەر و ماڵپەڕەکانت قسە دەکات.\n• هیچ پاشەکەوتی یەدەگی هەوری خۆکار بۆ زانیارییەکانی ئەپ نییە. بۆ گۆڕینی مۆبایل: گەڕاندنەوە ← «پاشەکەوتکردنی یەدەگ» (بەبێ وشەی نهێنی و کلیل).\n• مۆبایلەکەت ون بوو؟ لەسەر سێرڤەر ئەو هێڵەی «zana-server-monitor» ی تێدایە لە ~/.ssh/authorized_keys بسڕەوە – یان لەسەر مۆبایلێکی تر: گەڕاندنەوە ← کلیلەکانی ئەپ ← لابردن."),

        t("11. Häufige Probleme", "11. Common problems", "١١. کێشە باوەکان") to t(
            "• „Server offline“, obwohl er läuft: Ist Tailscale/VPN auf dem Handy an? Stimmt die Adresse (Kachel Internet)? ⓘ antippen.\n• „Anmeldung abgelehnt“: App-Schlüssel wurde am Server gelöscht → Internet → Zugang ändern.\n• „Fingerabdruck geändert“: Server neu installiert? → Wiederherstellung. Sonst NICHT bestätigen.\n• Keine Benachrichtigungen: Erlaubnis und Akku-Einstellung prüfen (Ersteinrichtung, Schritt 5), dann Monitor → „Test-Benachrichtigung senden“.\n• RAM oder Docker zeigt nichts: Benutzer ohne Rechte – root verwenden oder Benutzer zur Gruppe „docker“ hinzufügen.\n• Besucher 0: siehe Hinweise auf der Statistik-Seite.\n• Alles durcheinander: Ersteinrichtung → „Alles zurücksetzen“ und neu einrichten.",
            "• \"Server offline\" although it is running: is Tailscale/VPN on on the phone? Is the address correct (Internet tile)? Tap ⓘ.\n• \"Login rejected\": the app key was deleted on the server → Internet → Change access.\n• \"Fingerprint changed\": server reinstalled? → Recovery. Otherwise do NOT confirm.\n• No notifications: check permission and battery setting (First setup, step 5), then Monitor → \"Send test notification\".\n• RAM or Docker shows nothing: user without rights – use root or add the user to the \"docker\" group.\n• Visitors 0: see the notes on the statistics page.\n• Everything mixed up: First setup → \"Reset everything\" and set up again.",
            "• «سێرڤەر دەرهێڵە» هەرچەندە کار دەکات: ئایا Tailscale/VPN لەسەر مۆبایلەکە هەڵکراوە؟ ناونیشانەکە دروستە (کاشی ئینتەرنێت)؟ دەست لە ⓘ بدە.\n• «چوونەژوورەوە ڕەتکرایەوە»: کلیلی ئەپ لەسەر سێرڤەر سڕاوەتەوە ← ئینتەرنێت ← گۆڕینی دەستگەیشتن.\n• «پەنجەمۆر گۆڕاوە»: سێرڤەر دووبارە دامەزرێنراوەتەوە؟ ← گەڕاندنەوە. ئەگەر نا پشتڕاستی مەکەرەوە.\n• هیچ ئاگادارکردنەوەیەک نایەت: مۆڵەت و ڕێکخستنی پاتری بپشکنە (دامەزراندنی سەرەتایی، هەنگاوی ٥)، دواتر چاودێری ← «ناردنی ئاگادارکردنەوەی تاقیکاری».\n• RAM یان Docker هیچ پیشان نادات: بەکارهێنەر مافی نییە – root بەکاربهێنە یان بەکارهێنەرەکە بخە ناو گرووپی «docker».\n• سەردانکەران 0: تێبینییەکانی پەڕەی ئامار ببینە.\n• هەموو شتێک تێکچووە: دامەزراندنی سەرەتایی ← «گەڕاندنەوەی هەموو شتێک بۆ سەرەتا» و دووبارە دایبمەزرێنەوە."),
    )
}
