package com.example.zanaservermonitor

import android.content.Context
import org.json.JSONObject

/**
 * ZANA_APP_BACKUP_V1: App-Einstellungen sichern und auf ein anderes Handy übertragen.
 *
 * Enthält Serveradresse, Port, Benutzer, Host-Fingerabdruck, Heimnetz-Adresse,
 * Auswahl (was beobachtet wird) und Warn-Einstellungen.
 * Enthält NIE Passwort oder privaten Schlüssel: Auf dem neuen Handy wird das Passwort
 * einmal eingegeben und ein neuer App-Schlüssel erzeugt.
 */
object AppBackup {
    const val FORMAT = "zana-server-monitor-settings"
    private const val VERSION = 1
    private val PREFS = listOf("zana_monitor_targets_v1", "zana_monitor_settings_v1")

    data class Server(val host: String, val port: Int, val user: String, val fingerprint: String, val localHost: String)
    data class Parsed(val server: Server, val exportedAt: Long, val root: JSONObject)

    fun export(c: Context): String {
        val s = SshCredentialVault.load(c) ?: error("no server")
        val prefs = JSONObject()
        PREFS.forEach { name ->
            val o = JSONObject()
            c.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                val e = when (v) {
                    is String -> JSONObject().put("t", "s").put("v", v)
                    is Boolean -> JSONObject().put("t", "b").put("v", v)
                    is Int -> JSONObject().put("t", "i").put("v", v)
                    is Long -> JSONObject().put("t", "l").put("v", v)
                    is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                    else -> null
                }
                if (e != null) o.put(k, e)
            }
            prefs.put(name, o)
        }
        return JSONObject()
            .put("format", FORMAT).put("version", VERSION).put("exportedAt", System.currentTimeMillis())
            .put("server", JSONObject().put("host", s.host).put("port", s.port).put("user", s.user)
                .put("fingerprint", s.hostFingerprint).put("localHost", s.localHost))
            .put("prefs", prefs)
            .toString(2)
    }

    /** Wirft, wenn die Datei keine Sicherung dieser App ist. */
    fun parse(text: String): Parsed {
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not a Server Monitor backup" }
        require(o.optInt("version") in 1..VERSION) { "unsupported version" }
        val s = o.getJSONObject("server")
        val server = Server(s.getString("host"), s.optInt("port", 22), s.getString("user"),
            s.optString("fingerprint"), s.optString("localHost"))
        require(server.host.matches(Regex("[A-Za-z0-9.:_\\[\\]-]{1,253}"))) { "invalid host" }
        require(server.user.matches(Regex("[A-Za-z0-9._-]{1,64}"))) { "invalid user" }
        return Parsed(server, o.optLong("exportedAt"), o)
    }

    /** Schreibt Auswahl und Einstellungen. Den Zugang richtet danach der Internet-Assistent ein. */
    fun applyPrefs(c: Context, p: Parsed) {
        val prefs = p.root.optJSONObject("prefs") ?: return
        PREFS.forEach { name ->
            val o = prefs.optJSONObject(name) ?: return@forEach
            val e = c.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            o.keys().forEach { k ->
                val v = o.getJSONObject(k)
                when (v.optString("t")) {
                    "s" -> e.putString(k, v.optString("v"))
                    "b" -> e.putBoolean(k, v.optBoolean("v"))
                    "i" -> e.putInt(k, v.optInt("v"))
                    "l" -> e.putLong(k, v.optLong("v"))
                    "f" -> e.putFloat(k, v.optDouble("v").toFloat())
                }
            }
            e.commit()
        }
    }
}
