package com.example.zanaservermonitor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * ZANA_MONITOR_TARGETS_V1
 * Universelle, serverbezogene Liste aller Dinge, die der Nutzer beobachten
 * lassen kann. Ersetzt schrittweise die festen Kategorien aus MonitoredAreas
 * und die fest eingebauten Container-/Festplattennamen.
 *
 * Der Server selbst ist kein Eintrag: Er wird immer überwacht.
 */
object MonitorTargets {
    private const val PREF = "zana_monitor_targets_v1"

    enum class Type { WEBSITE, CONTAINER, DISK, FOLDER, SERVICE, HOST }

    data class Target(
        val type: Type,
        /** Stabile Kennung innerhalb des Typs: URL, Containername, Mountpoint, Pfad, Unit. */
        val id: String,
        val name: String,
        val detail: String,
        val monitor: Boolean,
        val notify: Boolean,
        /** Nur für Webseiten: die Hauptseite des Servers. */
        val main: Boolean = false,
        /** false, wenn ein früher beobachteter Eintrag beim letzten Scan fehlte. */
        val present: Boolean = true,
        /** Vom Nutzer selbst hinzugefügt (bleibt bei jedem Scan erhalten). */
        val manual: Boolean = false
    ) {
        val key: String get() = "${type.name}:$id"
    }

    data class Snapshot(
        val targets: List<Target>,
        val hostname: String,
        val os: String,
        val scannedAt: Long,
        val notes: List<String>
    )

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun slot(host: String) = "server_" + host.trim().lowercase()

    fun load(c: Context, host: String): Snapshot? = runCatching {
        val raw = prefs(c).getString(slot(host), null) ?: return null
        val o = JSONObject(raw)
        val arr = o.optJSONArray("targets") ?: JSONArray()
        val list = (0 until arr.length()).mapNotNull { i ->
            val t = arr.optJSONObject(i) ?: return@mapNotNull null
            val type = runCatching { Type.valueOf(t.optString("type")) }.getOrNull()
                ?: return@mapNotNull null
            Target(
                type = type,
                id = t.optString("id"),
                name = t.optString("name"),
                detail = t.optString("detail"),
                monitor = t.optBoolean("monitor"),
                notify = t.optBoolean("notify"),
                main = t.optBoolean("main"),
                present = t.optBoolean("present", true),
                manual = t.optBoolean("manual", false)
            )
        }.filter { it.id.isNotBlank() }
        val notes = o.optJSONArray("notes")?.let { n -> (0 until n.length()).map { n.optString(it) } }
            ?: emptyList()
        Snapshot(list, o.optString("hostname"), o.optString("os"), o.optLong("scannedAt"), notes)
    }.getOrNull()

    fun save(c: Context, host: String, snapshot: Snapshot) {
        val arr = JSONArray()
        snapshot.targets.forEach { t ->
            arr.put(
                JSONObject()
                    .put("type", t.type.name).put("id", t.id).put("name", t.name)
                    .put("detail", t.detail).put("monitor", t.monitor).put("notify", t.notify && t.monitor)
                    .put("main", t.main && t.type == Type.WEBSITE).put("present", t.present)
                    .put("manual", t.manual)
            )
        }
        val o = JSONObject()
            .put("targets", arr)
            .put("hostname", snapshot.hostname)
            .put("os", snapshot.os)
            .put("scannedAt", snapshot.scannedAt)
            .put("notes", JSONArray(snapshot.notes))
        prefs(c).edit().putString(slot(host), o.toString()).apply()
    }

    fun delete(c: Context, host: String) {
        prefs(c).edit().remove(slot(host)).apply()
    }

    /** Auswahl auf eine neue Server-Adresse umziehen (z. B. beim Wechsel auf die Tailscale-IP). */
    fun move(c: Context, from: String, to: String) {
        if (from.equals(to, ignoreCase = true)) return
        val snap = load(c, from) ?: return
        save(c, to, snap)
        delete(c, from)
    }

    fun isConfigured(c: Context, host: String): Boolean =
        host.isNotBlank() && load(c, host) != null

    /** Hauptwebseite des Servers, falls markiert. */
    fun mainWebsite(c: Context, host: String): Target? =
        load(c, host)?.targets?.firstOrNull { it.type == Type.WEBSITE && it.main }

    /**
     * Neuen Scan mit der bisherigen Auswahl zusammenführen:
     * - bekannte Einträge behalten die Schalter des Nutzers
     * - neue Einträge bekommen die Vorauswahl des Scanners
     * - früher beobachtete, jetzt fehlende Einträge bleiben sichtbar (present=false)
     */
    fun merge(previous: List<Target>?, scanned: List<Target>): List<Target> {
        if (previous.isNullOrEmpty()) return ensureSingleMain(scanned)
        val old = previous.associateBy { it.key }
        val merged = scanned.map { s ->
            val o = old[s.key] ?: return@map s
            s.copy(monitor = o.monitor, notify = o.notify, main = o.main, manual = o.manual)
        }
        val scannedKeys = scanned.map { it.key }.toSet()
        // Selbst hinzugefügte Einträge bleiben immer, unabhängig vom Scan.
        val manual = previous.filter { it.manual && it.key !in scannedKeys }
        val missing = previous.filter { !it.manual && it.monitor && it.key !in scannedKeys }
            .map { it.copy(present = false) }
        return ensureSingleMain(merged + manual + missing)
    }

    /** Selbst hinzugefügten Eintrag speichern (legt die Liste an, falls noch kein Scan lief). */
    fun addManual(c: Context, host: String, target: Target): Boolean {
        val snap = load(c, host) ?: Snapshot(emptyList(), "", "", 0L, emptyList())
        if (snap.targets.any { it.key == target.key }) return false
        save(c, host, snap.copy(targets = ensureSingleMain(snap.targets + target.copy(manual = true, present = true))))
        return true
    }

    fun remove(c: Context, host: String, key: String) {
        val snap = load(c, host) ?: return
        save(c, host, snap.copy(targets = ensureSingleMain(snap.targets.filter { it.key != key })))
    }

    private fun ensureSingleMain(list: List<Target>): List<Target> {
        val websites = list.filter { it.type == Type.WEBSITE }
        if (websites.isEmpty()) return list
        val chosen = websites.firstOrNull { it.main }?.key ?: websites.first().key
        return list.map { if (it.type == Type.WEBSITE) it.copy(main = it.key == chosen) else it }
    }
}
