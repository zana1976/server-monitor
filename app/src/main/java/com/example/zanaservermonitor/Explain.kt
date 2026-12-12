package com.example.zanaservermonitor

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.zanaservermonitor.TargetChecker.Category
import com.example.zanaservermonitor.TargetChecker.Level
import com.example.zanaservermonitor.TargetChecker.Status

/**
 * ZANA_EXPLAIN_V1: Erklärung zu jedem roten/gelben Eintrag – warum, wie wichtig, was tun.
 * Immer in der gewählten App-Sprache.
 */
object Explain {
    const val MARK = "ⓘ"

    enum class Weight { CRITICAL, IMPORTANT, NOTE }
    data class Info(val weight: Weight, val why: String, val todo: String)

    private fun t(c: Context, de: String, en: String, ckb: String) = Lang.pick(c, de, en, ckb)

    /** ZANA_BACKUP_V1 */
    private fun backup(c: Context, reason: String): Info = if (reason == "BACKUP_WARN") Info(Weight.NOTE,
        t(c, "Die Sicherung ist gelaufen, aber etwas ist auffällig – zum Beispiel viel weniger Dateien als sonst oder ein alter Immich-Datenbank-Abzug. Alte Sicherungsstände werden dann absichtlich nicht gelöscht.",
            "The backup ran, but something looks odd – for example far fewer files than usual or an old Immich database dump. Old backup versions are then deliberately not deleted.",
            "پاشەکەوتی یەدەگ کاری کرد، بەڵام شتێک نائاساییە – بۆ نموونە ژمارەی فایلەکان زۆر کەمترە لە جاران یان دەرهێنانی بنکەدراوەی Immich کۆنە. ئەوکات وەشانە کۆنەکانی یەدەگ بە ئەنقەست ناسڕدرێنەوە."),
        t(c, "Auf dem Server: zana-backup.sh --status zeigt, welcher Bereich betroffen ist. War das Löschen gewollt: zana-backup.sh --akzeptieren.",
            "On the server: zana-backup.sh --status shows which part is affected. If the deletion was intended: zana-backup.sh --akzeptieren.",
            "لەسەر سێرڤەر: zana-backup.sh --status پیشان دەدات کام بەش کاریگەر بووە. ئەگەر سڕینەوەکە بە مەبەست بوو: zana-backup.sh --akzeptieren."))
    else Info(Weight.IMPORTANT,
        t(c, "Die nächtliche Sicherung ist fehlgeschlagen oder seit über 2 Tagen nicht erfolgreich gelaufen. Fällt jetzt eine Festplatte aus, fehlen die neuesten Fotos und Dateien.",
            "The nightly backup failed or has not succeeded for more than 2 days. If a disk fails now, the newest photos and files are missing.",
            "پاشەکەوتی یەدەگی شەوانە شکستی هێناوە یان زیاتر لە ٢ ڕۆژە بە سەرکەوتوویی کاری نەکردووە. ئەگەر ئێستا دیسکێک تێکبچێت، نوێترین وێنە و فایلەکان ون دەبن."),
        t(c, "Auf dem Server: zana-backup.sh --status zeigt den Bereich, Details stehen in /var/log/zana-backup.log. Häufigster Grund: eine Festplatte ist nicht eingehängt.",
            "On the server: zana-backup.sh --status shows the part, details are in /var/log/zana-backup.log. Most common cause: a disk is not mounted.",
            "لەسەر سێرڤەر: zana-backup.sh --status بەشەکە پیشان دەدات، وردەکارییەکان لە /var/log/zana-backup.log دان. زۆرترین هۆکار: دیسکێک نەبەستراوە."))

    /** Erklärung zu einer Statuszeile, oder null, wenn sie nicht rot/gelb ist. */
    fun forStatus(c: Context, s: Status): Info? {
        if (s.level != Level.PROBLEM && s.level != Level.WARN) return null
        if (s.key == "BACKUP") return backup(c, s.reason)
        return when (s.category) {
            Category.SERVER -> when (s.reason) {
                "HOSTKEY" -> hostKey(c)
                "AUTH" -> Info(Weight.IMPORTANT,
                    t(c, "Der Server antwortet, aber er lässt die App nicht mehr hinein. Meist wurde der App-Schlüssel auf dem Server gelöscht, das Passwort geändert oder der Server neu installiert.",
                        "The server answers but no longer lets the app in. Usually the app key was deleted on the server, the password changed or the server was reinstalled.",
                        "سێرڤەرەکە وەڵام دەداتەوە، بەڵام چیتر ڕێگە بە ئەپەکە نادات بچێتە ژوورەوە. زۆرجار کلیلی ئەپ لەسەر سێرڤەر سڕاوەتەوە، وشەی نهێنی گۆڕاوە یان سێرڤەر دووبارە دامەزرێنراوەتەوە."),
                    t(c, "Kachel „Internet“ öffnen → „Zugang ändern“ und neu anmelden. Bis dahin sieht die App keine Werte vom Server.",
                        "Open the \"Internet\" tile → \"Change access\" and log in again. Until then the app sees no values from the server.",
                        "کاشی «ئینتەرنێت» بکەرەوە ← «گۆڕینی دەستگەیشتن» و دووبارە بچۆ ژوورەوە. تا ئەوکات ئەپەکە هیچ زانیارییەک لە سێرڤەرەوە نابینێت."))
                else -> offline(c)
            }
            Category.HEALTH -> when (s.key) {
                "CPU" -> Info(Weight.IMPORTANT,
                    t(c, "Der Prozessor ist fast voll ausgelastet (ab 95 %). Dann reagieren Webseiten und Programme langsam.",
                        "The processor is almost fully loaded (from 95 %). Websites and apps then respond slowly.",
                        "پرۆسێسەرەکە نزیکەی بە تەواوی بەکاردێت (لە ٩٥ % بەرەو سەر). ئەوکات ماڵپەڕ و ئەپەکان بە هێواشی وەڵام دەدەنەوە."),
                    t(c, "Kurz ist das normal (z. B. Updates, Backup). Bleibt es lange so: im Monitor nachsehen, welcher Container oder Dienst die Last erzeugt.",
                        "Briefly this is normal (e.g. updates, backup). If it stays: check in Monitor which container or service causes the load.",
                        "بۆ ماوەیەکی کورت ئاساییە (بۆ نموونە نوێکردنەوە، پاشەکەوتی یەدەگ). ئەگەر بمێنێتەوە: لە چاودێری بپشکنە کام کۆنتەینەر یان خزمەتگوزاری بارەکە دروست دەکات."))
                "RAM" -> Info(Weight.IMPORTANT,
                    t(c, "Der Arbeitsspeicher ist fast voll (ab 95 %). Linux beendet dann im Notfall Programme.",
                        "Memory is almost full (from 95 %). Linux then kills programs in an emergency.",
                        "بیرگە نزیکەی پڕە (لە ٩٥ % بەرەو سەر). لینوکس ئەوکات لە کاتی ناچاریدا بەرنامەکان دادەخات."),
                    t(c, "Nicht benötigte Container stoppen oder dem Server mehr Speicher geben. Kurzzeitig ist es unkritisch.",
                        "Stop containers you don't need or give the server more memory. Briefly it is not critical.",
                        "ئەو کۆنتەینەرانەی پێویستت پێیان نییە ڕابگرە یان بیرگەی زیاتر بدە بە سێرڤەرەکە. بۆ ماوەیەکی کورت مەترسیدار نییە."))
                "TEMP" -> Info(Weight.IMPORTANT,
                    t(c, "Der Prozessor ist heißer als deine Warngrenze. Dauerhafte Hitze verkürzt die Lebensdauer und kann den Server bremsen oder abschalten.",
                        "The processor is hotter than your warning limit. Constant heat shortens its life and can slow down or shut down the server.",
                        "پرۆسێسەرەکە گەرمترە لە سنووری ئاگادارییەکەت. گەرمیی بەردەوام تەمەنی کورت دەکاتەوە و دەتوانێت سێرڤەرەکە هێواش بکات یان بیکوژێنێتەوە."),
                    t(c, "Lüfter und Staub prüfen, für Luft um das Gerät sorgen. Die Grenze stellst du im Monitor unter Benachrichtigungen ein.",
                        "Check fan and dust, make sure there is air around the device. You set the limit in Monitor under Notifications.",
                        "پانکە و تۆز بپشکنە، دڵنیابە هەوا بە دەوری ئامێرەکەدا هەیە. سنوورەکە لە چاودێری لە ژێر ئاگادارکردنەوەکان دادەنێیت."))
                else -> Info(Weight.IMPORTANT,
                    t(c, "Mindestens ein Systemdienst ist abgestürzt oder konnte nicht starten. Das betrifft oft eine Funktion des Servers.",
                        "At least one system service crashed or could not start. This often affects a function of the server.",
                        "لانیکەم یەک خزمەتگوزاریی سیستەم کەوتووە یان نەیتوانیوە دەست پێ بکات. ئەمە زۆرجار کار لە ئەرکێکی سێرڤەرەکە دەکات."),
                    t(c, "Auf dem Server: systemctl status <Name> zeigt den Grund. Mit sudo systemctl restart <Name> neu starten.",
                        "On the server: systemctl status <name> shows the reason. Restart with sudo systemctl restart <name>.",
                        "لەسەر سێرڤەر: systemctl status <ناو> هۆکارەکە پیشان دەدات. بە sudo systemctl restart <ناو> دووبارە دەستی پێ بکەرەوە."))
            }
            Category.SECURITY -> if (s.key == "BANS") Info(Weight.NOTE,
                t(c, "Fail2ban hat Adressen gesperrt, die falsche Passwörter probiert haben. Das ist ein Zeichen, dass Schutz funktioniert – nicht, dass etwas kaputt ist.",
                    "Fail2ban has banned addresses that tried wrong passwords. This shows protection works – not that something is broken.",
                    "Fail2ban ئەو ناونیشانانەی قەدەغە کردووە کە وشەی نهێنیی هەڵەیان تاقی کردووەتەوە. ئەمە نیشانەی ئەوەیە پاراستن کار دەکات – نەک شتێک تێکچووبێت."),
                t(c, "Nichts zu tun. Viele Sperren bedeuten, dass SSH offen im Internet steht – besser nur über Tailscale/VPN erreichbar machen.",
                    "Nothing to do. Many bans mean SSH is open on the internet – better make it reachable only via Tailscale/VPN.",
                    "پێویست بە هیچ ناکات. قەدەغەی زۆر مانای ئەوەیە SSH بە کراوەیی لەسەر ئینتەرنێتە – باشترە تەنها لە ڕێگەی Tailscale/VPN بەردەست بێت."))
            else Info(Weight.CRITICAL,
                t(c, "Fail2ban ist installiert, läuft aber nicht. Damit werden Angreifer, die Passwörter durchprobieren, nicht mehr gesperrt.",
                    "Fail2ban is installed but not running. Attackers trying passwords are no longer banned.",
                    "Fail2ban دامەزراوە بەڵام کار ناکات. ئیتر ئەو هێرشبەرانەی وشەی نهێنی تاقی دەکەنەوە قەدەغە ناکرێن."),
                t(c, "Auf dem Server: sudo systemctl restart fail2ban, danach sudo systemctl status fail2ban prüfen.",
                    "On the server: sudo systemctl restart fail2ban, then check sudo systemctl status fail2ban.",
                    "لەسەر سێرڤەر: sudo systemctl restart fail2ban، دواتر sudo systemctl status fail2ban بپشکنە."))
            Category.CONTAINER -> when (s.reason) {
                "MISSING" -> Info(Weight.IMPORTANT,
                    t(c, "Docker kennt diesen Container nicht mehr. Er wurde gelöscht oder umbenannt – das Programm darin läuft nicht.",
                        "Docker no longer knows this container. It was deleted or renamed – the program inside is not running.",
                        "Docker ئیتر ئەم کۆنتەینەرە ناناسێت. سڕاوەتەوە یان ناوی گۆڕاوە – بەرنامەکەی ناوی کار ناکات."),
                    t(c, "Im Compose-Ordner docker compose up -d ausführen. Wurde er nur umbenannt: in der Auswahl neu scannen.",
                        "Run docker compose up -d in its compose folder. If it was only renamed: scan again in the selection.",
                        "لە فۆڵدەری compose ەکەیدا docker compose up -d جێبەجێ بکە. ئەگەر تەنها ناوی گۆڕاوە: لە هەڵبژاردندا دووبارە بپشکنە."))
                "UNHEALTHY" -> Info(Weight.IMPORTANT,
                    t(c, "Der Container läuft, aber sein eigener Gesundheitstest schlägt fehl. Das Programm darin funktioniert vermutlich nicht richtig.",
                        "The container runs, but its own health check fails. The program inside probably does not work properly.",
                        "کۆنتەینەرەکە کار دەکات، بەڵام پشکنینی تەندروستیی خۆی شکست دەهێنێت. لەوانەیە بەرنامەکەی ناوی بە دروستی کار نەکات."),
                    t(c, "Auf dem Server: docker logs <Name> zeigt Fehler. Oft hilft docker restart <Name>.",
                        "On the server: docker logs <name> shows errors. Often docker restart <name> helps.",
                        "لەسەر سێرڤەر: docker logs <ناو> هەڵەکان پیشان دەدات. زۆرجار docker restart <ناو> یارمەتی دەدات."))
                else -> Info(Weight.IMPORTANT,
                    t(c, "Der Container ist gestoppt oder abgestürzt. Das Programm darin ist nicht erreichbar.",
                        "The container is stopped or crashed. The program inside is not reachable.",
                        "کۆنتەینەرەکە وەستاوە یان کەوتووە. بەرنامەکەی ناوی بەردەست نییە."),
                    t(c, "Auf dem Server: docker start <Name>. Stürzt er wieder ab: docker logs <Name> ansehen.",
                        "On the server: docker start <name>. If it crashes again: look at docker logs <name>.",
                        "لەسەر سێرڤەر: docker start <ناو>. ئەگەر دووبارە کەوت: سەیری docker logs <ناو> بکە."))
            }
            Category.SERVICE -> Info(Weight.IMPORTANT,
                t(c, "Dieser Systemdienst läuft nicht. Die Funktion, die er bereitstellt, fehlt gerade.",
                    "This system service is not running. The function it provides is missing right now.",
                    "ئەم خزمەتگوزارییەی سیستەم کار ناکات. ئەو ئەرکەی پێشکەشی دەکات لە ئێستادا نییە."),
                t(c, "Auf dem Server: sudo systemctl restart <Name>, Grund mit systemctl status <Name>.",
                    "On the server: sudo systemctl restart <name>, reason with systemctl status <name>.",
                    "لەسەر سێرڤەر: sudo systemctl restart <ناو>، هۆکارەکە بە systemctl status <ناو>."))
            Category.DISK -> if (s.reason == "NOT_MOUNTED") Info(Weight.CRITICAL,
                t(c, "Diese Festplatte ist nicht eingehängt. Programme, die dort speichern, schreiben dann ins Leere oder auf die Systemplatte – Daten können fehlen oder die Systemplatte volllaufen.",
                    "This disk is not mounted. Programs storing there then write into nothing or onto the system disk – data can be missing or the system disk can fill up.",
                    "ئەم دیسکە نەبەستراوە. ئەو بەرنامانەی لەوێ پاشەکەوت دەکەن ئەوکات بۆ هیچ شوێنێک یان سەر دیسکی سیستەم دەنووسن – لەوانەیە زانیاری کەم بێت یان دیسکی سیستەم پڕ بێت."),
                t(c, "Kabel/Strom der Platte prüfen, dann sudo mount -a. Niemals formatieren. Hilfe: Kachel „Wiederherstellung“ → Steckbrief vergleichen.",
                    "Check the disk's cable/power, then sudo mount -a. Never format. Help: \"Recovery\" tile → compare profile.",
                    "کێبڵ/کارەبای دیسکەکە بپشکنە، دواتر sudo mount -a. هەرگیز فۆرماتی مەکە. یارمەتی: کاشی «گەڕاندنەوە» ← بەراوردی ناسنامە."))
            else Info(if (s.level == Level.PROBLEM) Weight.CRITICAL else Weight.IMPORTANT,
                t(c, "Die Festplatte ist fast voll. Ist sie ganz voll, können Programme und Datenbanken nichts mehr speichern und Fehler machen.",
                    "The disk is almost full. When completely full, programs and databases can no longer save and fail.",
                    "دیسکەکە نزیکەی پڕە. کاتێک بە تەواوی پڕ بێت، بەرنامە و داتابەیسەکان ناتوانن هیچ پاشەکەوت بکەن و هەڵە دەکەن."),
                t(c, "Alte Backups, Logs oder ungenutzte Docker-Images löschen (docker image prune). Grenzen stellst du im Monitor ein.",
                    "Delete old backups, logs or unused Docker images (docker image prune). You set the limits in Monitor.",
                    "پاشەکەوتە کۆنەکان، تۆمارەکان یان وێنە بەکارنەهاتووەکانی Docker بسڕەوە (docker image prune). سنوورەکان لە چاودێری دادەنێیت."))
            Category.FOLDER -> Info(Weight.IMPORTANT,
                t(c, "Dieser Ordner existiert nicht mehr. Oft fehlt die Festplatte, auf der er liegt.",
                    "This folder no longer exists. Often the disk it is on is missing.",
                    "ئەم فۆڵدەرە ئیتر بوونی نییە. زۆرجار ئەو دیسکەی لەسەری بوو نییە."),
                t(c, "Prüfen, ob die zugehörige Festplatte eingehängt ist. Nichts neu anlegen, bevor klar ist, wo die Daten sind.",
                    "Check whether the related disk is mounted. Don't create anything new before you know where the data is.",
                    "بپشکنە ئایا دیسکە پەیوەندیدارەکە بەستراوە. هیچ شتێکی نوێ دروست مەکە پێش ئەوەی بزانیت زانیارییەکان لە کوێن."))
            Category.WEBSITE -> when (s.reason) {
                "TLS" -> Info(Weight.CRITICAL,
                    t(c, "Das Sicherheitszertifikat der Webseite ist ungültig. Browser zeigen Besuchern eine Warnung und viele gehen wieder.",
                        "The website's security certificate is invalid. Browsers show visitors a warning and many leave.",
                        "بڕوانامەی ئاسایشی ماڵپەڕەکە نادروستە. وێبگەڕەکان ئاگاداری پیشانی سەردانکەران دەدەن و زۆریان دەڕۆن."),
                    t(c, "Den Webserver (z. B. Caddy) neu laden; er holt das Zertifikat automatisch. Prüfen, ob die Domain noch auf deinen Server zeigt.",
                        "Reload the web server (e.g. Caddy); it fetches the certificate automatically. Check that the domain still points to your server.",
                        "وێب سێرڤەرەکە دووبارە بار بکەرەوە (بۆ نموونە Caddy)؛ خۆکارانە بڕوانامەکە وەردەگرێت. بپشکنە ئایا دۆمەینەکە هێشتا ئاماژە بە سێرڤەرەکەت دەکات."))
                "HTTP5" -> Info(Weight.CRITICAL,
                    t(c, "Die Webseite antwortet mit einem Serverfehler (5xx). Besucher sehen eine Fehlerseite statt deiner Seite.",
                        "The website answers with a server error (5xx). Visitors see an error page instead of your site.",
                        "ماڵپەڕەکە بە هەڵەیەکی سێرڤەر وەڵام دەداتەوە (5xx). سەردانکەران لەبری ماڵپەڕەکەت پەڕەیەکی هەڵە دەبینن."),
                    t(c, "Meist ist das Programm hinter dem Webserver aus (Container gestoppt). Im Monitor die Container prüfen.",
                        "Usually the program behind the web server is down (container stopped). Check the containers in Monitor.",
                        "زۆرجار ئەو بەرنامەیەی لە پشت وێب سێرڤەرەکەیە کوژاوەتەوە (کۆنتەینەر وەستاوە). لە چاودێری کۆنتەینەرەکان بپشکنە."))
                else -> Info(if (s.main) Weight.CRITICAL else Weight.IMPORTANT,
                    t(c, "Die Webseite ist weder vom Handy noch vom Server aus erreichbar. Besucher können sie gerade nicht öffnen.",
                        "The website is reachable neither from the phone nor from the server. Visitors cannot open it right now.",
                        "ماڵپەڕەکە نە لە مۆبایلەوە و نە لە سێرڤەرەوە بەردەست نییە. سەردانکەران لە ئێستادا ناتوانن بیکەنەوە."),
                    t(c, "Prüfen: läuft der Webserver-Container, stimmt die Domain (DuckDNS/DNS), ist der Router-Port offen?",
                        "Check: is the web server container running, is the domain correct (DuckDNS/DNS), is the router port open?",
                        "بپشکنە: ئایا کۆنتەینەری وێب سێرڤەر کار دەکات، دۆمەینەکە دروستە (DuckDNS/DNS)، پۆرتی ڕاوتەر کراوەیە؟"))
            }
            Category.CERT -> if (s.level == Level.PROBLEM) Info(Weight.CRITICAL,
                t(c, "Das Zertifikat ist abgelaufen. Browser blockieren die Seite mit einer Sicherheitswarnung.",
                    "The certificate has expired. Browsers block the site with a security warning.",
                    "بڕوانامەکە بەسەرچووە. وێبگەڕەکان ماڵپەڕەکە بە ئاگادارییەکی ئاسایش دادەخەن."),
                t(c, "Webserver neu laden, damit er ein neues Zertifikat holt. Klappt das nicht: Logs des Webservers ansehen.",
                    "Reload the web server so it fetches a new certificate. If that fails: look at the web server's logs.",
                    "وێب سێرڤەرەکە دووبارە بار بکەرەوە بۆ ئەوەی بڕوانامەیەکی نوێ وەربگرێت. ئەگەر سەرکەوتوو نەبوو: سەیری تۆمارەکانی وێب سێرڤەرەکە بکە."))
            else Info(Weight.IMPORTANT,
                t(c, "Das Zertifikat läuft bald ab. Normalerweise erneuert der Webserver es selbst – passiert das nicht, ist die Seite danach gesperrt.",
                    "The certificate expires soon. Normally the web server renews it itself – if not, the site is blocked afterwards.",
                    "بڕوانامەکە بەم زووانە بەسەر دەچێت. بە شێوەی ئاسایی وێب سێرڤەرەکە خۆی نوێی دەکاتەوە – ئەگەر نا، دواتر ماڵپەڕەکە دادەخرێت."),
                t(c, "Ein paar Tage beobachten. Bleibt die Zahl gleich oder sinkt weiter: Webserver neu laden und seine Logs prüfen.",
                    "Watch it for a few days. If the number stays or keeps falling: reload the web server and check its logs.",
                    "چەند ڕۆژێک چاودێری بکە. ئەگەر ژمارەکە وەک خۆی ما یان کەمتر بووەوە: وێب سێرڤەرەکە دووبارە بار بکەرەوە و تۆمارەکانی بپشکنە."))
            Category.HOST -> Info(Weight.IMPORTANT,
                t(c, "Dieses Gerät antwortet weder dem Handy noch dem Server. Es ist aus, hat kein Netz oder der Port ist zu.",
                    "This device answers neither the phone nor the server. It is off, has no network or the port is closed.",
                    "ئەم ئامێرە وەڵامی نە مۆبایل و نە سێرڤەر ناداتەوە. کوژاوەتەوە، تۆڕی نییە یان پۆرتەکە داخراوە."),
                t(c, "Strom und Netzwerkkabel/WLAN des Geräts prüfen. Manche Geräte antworten absichtlich nicht auf Ping – dann mit Port eintragen (z. B. name:80).",
                    "Check the device's power and network cable/Wi-Fi. Some devices deliberately ignore ping – then add it with a port (e.g. name:80).",
                    "کارەبا و کێبڵی تۆڕ/Wi-Fi ی ئامێرەکە بپشکنە. هەندێک ئامێر بە ئەنقەست وەڵامی پینگ نادەنەوە – ئەوکات بە پۆرتەوە زیادی بکە (بۆ نموونە name:80)."))
        }
    }

    fun offline(c: Context) = Info(Weight.CRITICAL,
        t(c, "Der Server ist über keinen Weg (Internet, Heimnetz) erreichbar, obwohl das Handy Internet hat. Er ist aus, abgestürzt, ohne Netz oder der Fernzugriff (z. B. Tailscale) ist getrennt.",
            "The server is reachable on no route (internet, home network) although the phone has internet. It is off, crashed, without network, or remote access (e.g. Tailscale) is disconnected.",
            "سێرڤەرەکە لە هیچ ڕێگەیەکەوە (ئینتەرنێت، تۆڕی ماڵەوە) بەردەست نییە، هەرچەندە مۆبایلەکە ئینتەرنێتی هەیە. کوژاوەتەوە، کەوتووە، تۆڕی نییە یان دەستگەیشتن لە دوورەوە (بۆ نموونە Tailscale) پچڕاوە."),
        t(c, "Prüfen, ob der Server Strom hat und das Lämpchen am Router leuchtet. Ist Tailscale auf dem Handy verbunden? Nach einem Neustart des Servers „Jetzt aktualisieren“ tippen.",
            "Check that the server has power and the router light is on. Is Tailscale connected on the phone? After restarting the server tap \"Refresh now\".",
            "بپشکنە ئایا سێرڤەرەکە کارەبای هەیە و گڵۆپی ڕاوتەرەکە داگیرساوە. ئایا Tailscale لەسەر مۆبایلەکە پەیوەستە؟ دوای دەستپێکردنەوەی سێرڤەر دەست لە «ئێستا نوێ بکەرەوە» بدە."))

    fun hostKey(c: Context) = Info(Weight.CRITICAL,
        t(c, "Der Server meldet sich mit einem anderen Erkennungsschlüssel als bei der Einrichtung. Das passiert nach einer Neuinstallation – kann aber auch heißen, dass sich jemand dazwischenschaltet. Die App verbindet sich deshalb nicht mehr.",
            "The server identifies itself with a different key than at setup. This happens after a reinstall – but can also mean someone is intercepting. The app therefore no longer connects.",
            "سێرڤەرەکە بە کلیلێکی ناسینەوەی جیاواز لە کاتی دامەزراندن خۆی دەناسێنێت. ئەمە دوای دامەزراندنەوە ڕوودەدات – بەڵام دەشکرێت مانای ئەوە بێت کە کەسێک خۆی خستۆتە نێوانەوە. بۆیە ئەپەکە چیتر پەیوەندی ناکات."),
        t(c, "Kachel „Wiederherstellung“ öffnen → „Fingerabdruck prüfen“. Nur bestätigen, wenn du den Server wirklich neu installiert hast.",
            "Open the \"Recovery\" tile → \"Check fingerprint\". Only confirm if you really reinstalled the server.",
            "کاشی «گەڕاندنەوە» بکەرەوە ← «پشکنینی پەنجەمۆر». تەنها پشتڕاستی بکەرەوە ئەگەر بەڕاستی سێرڤەرەکەت دووبارە دامەزراندبێتەوە."))

    fun routeDown(c: Context, local: Boolean) = if (local) Info(Weight.NOTE,
        t(c, "Die Heimnetz-Adresse antwortet nicht. Das ist normal, wenn du nicht zu Hause im WLAN bist.",
            "The home network address does not answer. This is normal when you are not on your home Wi-Fi.",
            "ناونیشانی تۆڕی ماڵەوە وەڵام ناداتەوە. ئەمە ئاساییە کاتێک لەسەر Wi-Fi ی ماڵەوە نیت."),
        t(c, "Zu Hause: WLAN am Handy prüfen und ob der Server im Router eine neue IP bekommen hat (Kachel „Lokal“ → andere Adresse wählen).",
            "At home: check Wi-Fi on the phone and whether the server got a new IP in the router (\"Local\" tile → choose another address).",
            "لە ماڵەوە: Wi-Fi ی مۆبایلەکە بپشکنە و ئایا سێرڤەرەکە IP ێکی نوێی لە ڕاوتەرەکەوە وەرگرتووە (کاشی «ناوخۆیی» ← ناونیشانێکی تر هەڵبژێرە)."))
    else Info(Weight.IMPORTANT,
        t(c, "Die Internet-Adresse des Servers antwortet nicht. Unterwegs erreichst du den Server dann nicht.",
            "The server's internet address does not answer. Away from home you then cannot reach the server.",
            "ناونیشانی ئینتەرنێتی سێرڤەرەکە وەڵام ناداتەوە. لە دەرەوەی ماڵ ئەوکات ناگەیتە سێرڤەرەکە."),
        t(c, "Ist Tailscale/VPN auf dem Handy eingeschaltet? Läuft es auch auf dem Server? Hat sich die Adresse geändert (Kachel „Internet“)?",
            "Is Tailscale/VPN switched on on the phone? Is it running on the server too? Did the address change (\"Internet\" tile)?",
            "ئایا Tailscale/VPN لەسەر مۆبایلەکە هەڵکراوە؟ لەسەر سێرڤەرەکەش کار دەکات؟ ئایا ناونیشانەکە گۆڕاوە (کاشی «ئینتەرنێت»)؟"))

    enum class Tone { OK, WARN, BAD, GREY }
    data class Headline(val text: String, val tone: Tone, val info: Info?)

    /** Gemeinsame Kopfzeile „Server …“ für Startseite und Monitor. */
    fun serverHeadline(c: Context, r: TargetChecker.Result?, name: String): Headline {
        if (r == null || !r.configured) return Headline(t(c, "● Noch nicht geprüft", "● Not checked yet", "● هێشتا نەپشکنراوە"), Tone.GREY, null)
        val server = r.statuses.firstOrNull { it.key == "SERVER" }
        return when {
            server?.reason == "PHONE_OFFLINE" -> Headline(t(c, "● Handy ohne Internet", "● Phone has no internet", "● مۆبایل ئینتەرنێتی نییە"), Tone.GREY, null)
            server?.reason == "HOSTKEY" -> Headline(t(c, "● Fingerabdruck geändert", "● Fingerprint changed", "● پەنجەمۆر گۆڕاوە"), Tone.BAD, hostKey(c))
            server?.reason == "AUTH" -> Headline(t(c, "● Anmeldung abgelehnt", "● Login rejected", "● چوونەژوورەوە ڕەتکرایەوە"), Tone.WARN, forStatus(c, server))
            r.online -> Headline(t(c, "● $name online", "● $name online", "● $name سەرهێڵە"), Tone.OK, null)
            r.failures < MonitorSettings.load(c).offlineAfter -> Headline(t(c, "● Verbindungsproblem", "● Connection problem", "● کێشەی پەیوەندی"), Tone.WARN,
                Info(Weight.NOTE,
                    t(c, "Die letzte Prüfung hat den Server nicht erreicht. Erst wenn das mehrmals hintereinander passiert, gilt er als offline – kurze Aussetzer (Neustart, WLAN-Wechsel) sind normal.",
                        "The last check did not reach the server. Only if this happens several times in a row is it considered offline – short dropouts (restart, Wi-Fi change) are normal.",
                        "دوایین پشکنین نەگەیشتە سێرڤەرەکە. تەنها ئەگەر چەند جار لەدوای یەک ڕووبدات وەک دەرهێڵ دادەنرێت – پچڕانی کورت (دەستپێکردنەوە، گۆڕینی Wi-Fi) ئاساییە."),
                    t(c, "Abwarten oder „Jetzt aktualisieren“ tippen.", "Wait or tap \"Refresh now\".", "چاوەڕێ بکە یان دەست لە «ئێستا نوێ بکەرەوە» بدە.")))
            else -> Headline(t(c, "● $name offline", "● $name offline", "● $name دەرهێڵە"), Tone.BAD, offline(c))
        }
    }

    fun weightText(c: Context, w: Weight) = when (w) {
        Weight.CRITICAL -> t(c, "🔴 Kritisch – bald handeln", "🔴 Critical – act soon", "🔴 مەترسیدار – زوو کار بکە")
        Weight.IMPORTANT -> t(c, "🟠 Wichtig – ansehen, wenn Zeit ist", "🟠 Important – look at it when you have time", "🟠 گرنگ – کاتێک کاتت هەبوو سەیری بکە")
        Weight.NOTE -> t(c, "🟡 Hinweis – meist harmlos", "🟡 Note – usually harmless", "🟡 تێبینی – زۆرجار بێ زیانە")
    }

    /** Dialog mit Erklärung. */
    fun show(a: Activity, title: String, info: Info) {
        val d = a.resources.displayMetrics.density
        fun tv(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
            this.text = text; textSize = size; setTextColor(color); setLineSpacing(0f, 1.2f)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        }
        box.addView(tv(weightText(a, info.weight), 15f, when (info.weight) {
            Weight.CRITICAL -> Color.rgb(220, 60, 60); Weight.IMPORTANT -> Color.rgb(230, 140, 20); Weight.NOTE -> Color.rgb(180, 150, 0)
        }, bold = true))
        box.addView(tv(t(a, "Warum?", "Why?", "بۆچی؟"), 14f, Color.GRAY, bold = true))
        box.addView(tv(info.why, 15f, Color.DKGRAY))
        box.addView(tv(t(a, "Was tun?", "What to do?", "چی بکەیت؟"), 14f, Color.GRAY, bold = true))
        box.addView(tv(info.todo, 15f, Color.DKGRAY))
        AlertDialog.Builder(a)
            .setTitle(title)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(Lang.ok(a), null)
            .show()
    }
}
