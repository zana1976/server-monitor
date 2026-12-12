package com.example.zanaservermonitor

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.example.zanaservermonitor.MonitorTargets.Target
import com.example.zanaservermonitor.MonitorTargets.Type
import java.net.URI

/**
 * ZANA_MANUAL_TARGETS_V1
 * Webseite oder Gerät/Host selbst hinzufügen – für alles, was der Scan nicht findet.
 */
object ManualTargetDialog {

    private fun t(a: Activity, de: String, en: String, ckb: String) = Lang.pick(a, de, en, ckb)

    /** Liefert ein gültiges Ziel oder eine Fehlermeldung. */
    fun parse(a: Activity, raw: String, asWebsite: Boolean, name: String, notify: Boolean): Pair<Target?, String?> {
        val input = raw.trim()
        if (input.isEmpty()) return null to t(a, "Bitte Adresse eingeben", "Please enter an address", "تکایە ناونیشانێک بنووسە")
        return if (asWebsite) {
            val url = if (input.startsWith("http://", true) || input.startsWith("https://", true)) input else "https://$input"
            val uri = runCatching { URI(url) }.getOrNull()
            val host = uri?.host.orEmpty()
            if (host.isBlank() || !ServerSettings.isValidHost(host))
                return null to t(a, "Keine gültige Webadresse", "Not a valid web address", "ناونیشانی وێبی دروست نییە")
            Target(
                type = Type.WEBSITE, id = url, name = name.ifBlank { url.substringAfter("://").trimEnd('/') },
                detail = if (url.startsWith("https", true)) "HTTPS" else "HTTP",
                monitor = true, notify = notify, manual = true
            )  to null
        } else {
            val cleaned = input.substringAfter("://").substringBefore('/')
            val host = cleaned.substringBeforeLast(':', cleaned).takeIf { cleaned.count { it == ':' } == 1 } ?: cleaned
            val port = if (cleaned.count { it == ':' } == 1) cleaned.substringAfterLast(':').toIntOrNull() else null
            if (cleaned.count { it == ':' } == 1 && (port == null || port !in 1..65535))
                return null to t(a, "Port 1–65535", "Port 1–65535", "پۆرت ١–٦٥٥٣٥")
            if (host.isBlank() || !ServerSettings.isValidHost(host))
                return null to t(a, "Kein gültiger Name oder IP", "Not a valid name or IP", "ناو یان IP ی دروست نییە")
            val id = if (port != null) "$host:$port" else host
            Target(
                type = Type.HOST, id = id, name = name.ifBlank { id },
                detail = if (port != null) t(a, "Port $port", "Port $port", "پۆرت $port") else t(a, "Ping", "Ping", "پینگ"),
                monitor = true, notify = notify, manual = true
            ) to null
        }
    }

    fun show(a: Activity, onAdd: (Target) -> Unit) {
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val group = RadioGroup(a).apply { orientation = RadioGroup.VERTICAL }
        val web = RadioButton(a).apply { id = 1; text = t(a, "Webseite (wird per HTTP/HTTPS geprüft)", "Website (checked via HTTP/HTTPS)", "ماڵپەڕ (لە ڕێگەی HTTP/HTTPS دەپشکنرێت)") }
        val dev = RadioButton(a).apply { id = 2; text = t(a, "Gerät / Host (online oder offline)", "Device / host (online or offline)", "ئامێر / هۆست (سەرهێڵ یان دەرهێڵ)") }
        group.addView(web); group.addView(dev); group.check(1)
        box.addView(group)
        val address = EditText(a).apply {
            hint = "meine-seite.de / 192.168.1.1 / nas.fritz.box:443"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
        }
        box.addView(address)
        val name = EditText(a).apply {
            hint = t(a, "Name (optional), z. B. „Router“", "Name (optional), e.g. \"Router\"", "ناو (ئارەزوومەندانە)، بۆ نموونە «ڕاوتەر»")
            isSingleLine = true
        }
        box.addView(name)
        val notify = CheckBox(a).apply { text = t(a, "Melden, wenn nicht erreichbar", "Notify when unreachable", "ئاگادارم بکەرەوە کاتێک بەردەست نییە"); isChecked = true }
        box.addView(notify)
        val hint = TextView(a).apply { textSize = 12f; setPadding(0, pad / 2, 0, 0) }
        fun updateHint() {
            hint.text = if (group.checkedRadioButtonId == 1) t(a,
                "Ohne http(s):// wird https:// angenommen. Geprüft wird vom Handy aus, ersatzweise vom Server.",
                "Without http(s):// https:// is assumed. Checked from the phone, otherwise from the server.", "بەبێ http(s):// وا دادەنرێت https:// بێت. لە مۆبایلەوە دەپشکنرێت، ئەگەر نا لە سێرڤەرەوە.")
            else t(a,
                "Ohne Port: Ping vom Server aus. Mit Port (name:443): Verbindung auf diesen Port.",
                "Without port: ping from the server. With port (name:443): connection to that port.", "بەبێ پۆرت: پینگ لە سێرڤەرەوە. بە پۆرتەوە (name:443): پەیوەندی بەو پۆرتەوە.")
        }
        group.setOnCheckedChangeListener { _, _ -> updateHint() }
        updateHint()
        box.addView(hint)

        val dialog = AlertDialog.Builder(a)
            .setTitle(t(a, "Webseite oder Host hinzufügen", "Add website or host", "زیادکردنی ماڵپەڕ یان هۆست"))
            .setView(box)
            .setPositiveButton(t(a, "Hinzufügen", "Add", "زیادکردن"), null)
            .setNegativeButton(t(a, "Abbrechen", "Cancel", "هەڵوەشاندنەوە"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val (target, error) = parse(a, address.text.toString(), group.checkedRadioButtonId == 1,
                    name.text.toString().trim(), notify.isChecked)
                if (target == null) { address.error = error; return@setOnClickListener }
                dialog.dismiss()
                onAdd(target)
            }
        }
        dialog.show()
    }
}
