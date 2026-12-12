package com.example.zanaservermonitor

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.util.Base64
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import net.schmizz.sshj.AndroidConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.json.JSONObject
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Security
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * ZANA_SSH_PARALLEL_V1
 * ZANA_SSH_PARALLEL_V2: jeder Abbruchgrund wird protokolliert + Testknopf.
 * ZANA_SSH_PARALLEL_V3: SSH nicht erreichbar (z. B. unterwegs) = kein Fehler, keine Warnung.
 * ZANA_SSH_PARALLEL_V4: Vergleichsansicht der SSH-Werte (Schritt 4), weiterhin ohne Warnungen.
 * Nur lesende Befehle. Keine Warnungen, keine Serveraenderung.
 */
object SshParallelMonitor {
    private const val TAG = "ZANA_SSH_PARALLEL"
    private const val PREF = "zana_ssh_parallel_v1"

    /** Liefert eine kurze Ergebnismeldung (ohne Passwort). */
    fun run(context: Context): String {
        Log.i(TAG, "SSH-Snapshot gestartet")
        val stored = SshCredentialVault.load(context)
        if (stored == null) {
            Log.w(TAG, "Abbruch: kein gespeicherter SSH-Zugang")
            return "SKIP: kein gespeicherter SSH-Zugang"
        }
        // Bewusst KEIN Abbruch mehr bei abweichender Monitor-Adresse:
        // SSH nutzt genau die Adresse, deren Fingerprint gespeichert wurde.
        Log.i(TAG, "Ziel: ${stored.user}@${stored.host}:${stored.port}")
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        // Universell: Ist der SSH-Port gerade nicht erreichbar (anderes Netz, SSH nur im LAN),
        // wird der Lauf still uebersprungen. Das ist KEIN Serverausfall und loest keine Warnung aus.
        // ZANA_LOCAL_ROUTE_V1: Internet- oder Heimnetz-Weg, je nachdem was erreichbar ist.
        val route = SshRoutes.pick(context, stored)
        if (route == null) {
            prefs.edit().putString("state_${stored.host}", "ssh_not_reachable")
                .putLong("last_skip_${stored.host}", now).apply()
            Log.i(TAG, "SKIP: SSH-Port nicht erreichbar (z. B. unterwegs). Keine Warnung.")
            return "SKIP: SSH nur im lokalen Netz erreichbar"
        }
        var ssh: SSHClient? = null
        return try {
            synchronized(SshParallelMonitor::class.java) {
                if (Security.getProvider("BC") !is BouncyCastleProvider) {
                    Security.removeProvider("BC")
                    Security.insertProviderAt(BouncyCastleProvider(), 1)
                }
            }
            ssh = SSHClient(AndroidConfig()).apply {
                connectTimeout = 5000
                timeout = 30000
                addHostKeyVerifier(object : HostKeyVerifier {
                    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                        val wire = Buffer.PlainBuffer().putPublicKey(key).compactData
                        val fp = "SHA256:" + Base64.encodeToString(
                            MessageDigest.getInstance("SHA-256").digest(wire),
                            Base64.NO_WRAP or Base64.NO_PADDING)
                        val ok = fp == stored.hostFingerprint
                        if (!ok) {
                            Log.w(TAG, "Abbruch: Host-Fingerprint passt nicht")
                            // ZANA_HOSTKEY_CHANGED_V1: für Hinweis „Server neu installiert?“ merken
                            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                                .putString("fp_mismatch_${stored.host}", fp).apply()
                        }
                        return ok
                    }
                    override fun findExistingAlgorithms(hostname: String, port: Int): MutableList<String> = mutableListOf()
                })
                Log.i(TAG, "Weg: ${route.first} (${route.second})")
                connect(route.second, stored.port)
                SshCredentialVault.authenticate(this, stored)
            }
            val commands = linkedMapOf(
                "hostname" to "hostname",
                "uptime" to "uptime -p 2>/dev/null || uptime",
                "load" to "cat /proc/loadavg",
                // Two read-only /proc/stat samples; true CPU utilization, not load average.
                "cpu_samples" to "head -n 1 /proc/stat; sleep 1; head -n 1 /proc/stat",
                // Only CPU-labelled sensors. Do not mislabel arbitrary thermal zones.
                "cpu_temperature" to "for f in /sys/class/hwmon/hwmon*/temp*_label; do [ -r \"${'$'}f\" ] || continue; IFS= read -r label < \"${'$'}f\"; case \"${'$'}label\" in *Package*|*Tctl*|*Tdie*|*CPU*|*Core*) v=${'$'}{f%_label}_input; [ -r \"${'$'}v\" ] && { IFS= read -r n < \"${'$'}v\"; printf '%s\\n' \"${'$'}n\"; break; } ;; esac; done",

                "memory" to "cat /proc/meminfo 2>/dev/null || LC_ALL=C free -b",
                "disks" to "df -P -k 2>/dev/null",
                "lsblk" to "lsblk -J -o NAME,LABEL,MODEL,TYPE,UUID 2>/dev/null || true",
                "docker" to "docker ps -a --format '{{.Names}}|{{.Status}}' 2>/dev/null || true",
                "systemd" to "systemctl --failed --no-legend --no-pager 2>/dev/null || true",
                "tailscale" to "command -v tailscale >/dev/null 2>&1 && tailscale status --json 2>/dev/null || true"
            )
            // ZANA_TARGET_CHECK_V1: Zusatzbefehle für die Auswahl aus dem Scan.
            commands.putAll(TargetChecker.sshCommands(context, stored.host))
            val result = JSONObject()
            for ((name, command) in commands) {
                val session = ssh!!.startSession()
                try {
                    val p = session.exec(command)
                    result.put(name, p.inputStream.bufferedReader().readText().take(20000))
                    p.join(12, TimeUnit.SECONDS)
                } finally { runCatching { session.close() } }
            }
            prefs.edit().putString("status_${stored.host}", result.toString())
                .putString("state_${stored.host}", "ok")
                .putLong("last_success_${stored.host}", now)
                .remove("fp_mismatch_${stored.host}")
                .putString("last_error_${stored.host}", "").apply()
            val summary = summarize(result)
            Log.i(TAG, "Read-only SSH snapshot succeeded (${summary.lines().firstOrNull()})")
            summary
        } catch (e: Exception) {
            prefs.edit().putString("last_error_${stored.host}", e.javaClass.simpleName)
                .putString("state_${stored.host}", "ssh_error")
                .putLong("last_failure_${stored.host}", now).apply()
            Log.w(TAG, "Read-only SSH snapshot failed: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
            "FEHLER: ${e.javaClass.simpleName}"
        } finally {
            runCatching { ssh?.disconnect() }
            runCatching { ssh?.close() }
        }
    }

    /** Kompakte, universelle Auswertung der Rohdaten (keine festen Namen). */
    fun summarize(r: JSONObject): String {
        val sb = StringBuilder()
        val host = r.optString("hostname").trim().ifBlank { "--" }
        sb.append("OK: ").append(host).append('\n')
        r.optString("load").trim().split(Regex("\\s+")).firstOrNull()?.let {
            sb.append("Load (1 min): ").append(it).append('\n')
        }
        MemInfo.parse(r.optString("memory"))?.let { (total, used) ->
            run {
                val gib = 1024.0 * 1024 * 1024
                sb.append(String.format(java.util.Locale.GERMANY, "RAM: %.1f %% (%.1f / %.1f GiB)\n",
                    used / total * 100, used / gib, total / gib))
            }
        }
        sb.append("Speicher:\n")
        r.optString("disks").lines().drop(1).forEach { line ->
            val f = line.trim().split(Regex("\\s+"))
            if (f.size < 6) return@forEach
            val fs = f[0]; val mount = f[5]
            if (!fs.startsWith("/dev/") || fs.startsWith("/dev/loop")) return@forEach
            val sizeKb = f[1].toDoubleOrNull() ?: return@forEach
            sb.append(String.format(java.util.Locale.GERMANY, "  %s  %s  %.0f GB\n",
                mount, f[4], sizeKb / 1024 / 1024))
        }
        val containers = r.optString("docker").lines().filter { it.isNotBlank() }
        if (containers.isNotEmpty()) {
            val up = containers.count { it.substringAfter('|').startsWith("Up") }
            sb.append("Docker: ").append(up).append(" / ").append(containers.size).append(" aktiv\n")
        }
        val failed = r.optString("systemd").lines().count { it.isNotBlank() }
        sb.append("systemd Fehler: ").append(failed).append('\n')
        if (r.optString("tailscale").isNotBlank()) sb.append("Tailscale: vorhanden\n")
        return sb.toString().trimEnd()
    }

    /** Testknopf in der Server-Wiederherstellung. */
    fun showTestButton(activity: Activity, anchor: View) {
        val parent = anchor.parent as? LinearLayout ?: return
        parent.findViewWithTag<View>("zana_ssh_parallel_test")?.let { parent.removeView(it) }
        val lang = AppLanguageSettings.getSelectedLanguage(activity)
        fun tr(de: String, en: String, ckb: String) = when (lang) {
            AppLanguageSettings.ENGLISH -> en
            AppLanguageSettings.SORANI -> ckb
            else -> de
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; tag = "zana_ssh_parallel_test"
            setBackgroundColor(Color.rgb(23, 33, 43)); setPadding(40, 20, 40, 30)
        }
        val result = TextView(activity).apply {
            setTextColor(Color.WHITE); textSize = 13f
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val button = Button(activity).apply {
            text = tr("SSH-HINTERGRUNDTEST JETZT", "RUN SSH BACKGROUND TEST", "تاقیکردنەوەی SSH ـی پاشبنەما")
            setOnClickListener {
                isEnabled = false
                result.text = tr("Läuft …", "Running …", "بەردەوامە …")
                Thread {
                    val r = run(activity.applicationContext)
                    activity.runOnUiThread { result.text = r; isEnabled = true }
                }.start()
            }
        }
        box.addView(button); box.addView(result)
        parent.addView(box, parent.indexOfChild(anchor))
    }
}
