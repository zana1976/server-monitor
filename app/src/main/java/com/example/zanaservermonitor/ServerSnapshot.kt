package com.example.zanaservermonitor

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * ZANA_SERVER_SNAPSHOT_V1: Server-Steckbrief für die Wiederherstellung nach Absturz
 * oder Neuinstallation.
 *
 * Liest den Server NUR (keine Änderung): System, IPs, Festplatten (UUID/Label/Seriennr.),
 * Mounts, /etc/fstab (Passwörter maskiert), Docker-Container mit Compose-Ordner und Volumes,
 * aktivierte und fehlgeschlagene Dienste, offene Ports.
 * Speichert die letzten [KEEP] Steckbriefe auf dem Handy und vergleicht sie.
 */
object ServerSnapshot {
    private const val TAG = "ZanaSnapshot"
    private const val FILE = "server_snapshots_v1.json"
    private const val KEEP = 20
    private const val AUTO_EVERY_MS = 7L * 24 * 60 * 60 * 1000

    data class Disk(
        val name: String, val path: String, val size: Long, val type: String, val fstype: String,
        val label: String, val uuid: String, val mount: String, val model: String, val serial: String
    ) {
        /** Stabile Kennung: UUID (Partition/Dateisystem), sonst Seriennummer (Platte), sonst Pfad. */
        val key: String get() = when {
            uuid.isNotBlank() -> "uuid:$uuid"
            serial.isNotBlank() -> "serial:$serial"
            else -> "path:$path"
        }
        val title: String get() = buildString {
            append(path.ifBlank { name })
            if (label.isNotBlank()) append(" „$label“")
            if (size > 0) append(" · ${human(size)}")
            if (fstype.isNotBlank()) append(" · $fstype")
        }
    }

    data class Mount(val target: String, val source: String, val fstype: String)

    data class Container(
        val name: String, val image: String, val state: String,
        val project: String, val workdir: String, val mounts: List<String>
    ) {
        val running: Boolean get() = state.equals("running", ignoreCase = true)
    }

    data class Snapshot(
        val takenAt: Long,
        val auto: Boolean,
        val host: String,
        val hostname: String,
        val os: String,
        val kernel: String,
        val arch: String,
        val uptime: String,
        val ips: List<String>,
        val gateway: String,
        val disks: List<Disk>,
        val mounts: List<Mount>,
        val fstab: List<String>,
        val dockerAvailable: Boolean,
        val containers: List<Container>,
        val services: List<String>,
        val failed: List<String>,
        val ports: List<String>
    )

    enum class Severity { PROBLEM, CHANGE, NEW }
    data class Diff(val severity: Severity, val area: String, val text: String)

    private fun tr(c: Context, de: String, en: String, ckb: String) = Lang.pick(c, de, en, ckb)

    fun human(bytes: Long): String {
        if (bytes <= 0) return "–"
        val units = listOf("B", "KB", "MB", "GB", "TB", "PB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1000 && i < units.size - 1) { v /= 1000; i++ }
        return if (v >= 100 || i == 0) "${v.toInt()} ${units[i]}" else String.format(java.util.Locale.ROOT, "%.1f %s", v, units[i])
    }

    // ---------- Sammeln (nur lesen) ----------

    /** Reines Lesen. Jede Zeile ist ein eigener Befehl, Fehler werden ignoriert. */
    val script: String = """
        export LC_ALL=C
        D=docker; command -v docker >/dev/null 2>&1 && { docker info >/dev/null 2>&1 || D="sudo -n docker"; }
        echo '### HOSTNAME'; hostname 2>/dev/null
        echo '### OS'; . /etc/os-release 2>/dev/null && echo "${'$'}PRETTY_NAME"
        echo '### KERNEL'; uname -r 2>/dev/null
        echo '### ARCH'; uname -m 2>/dev/null
        echo '### UPTIME'; uptime -p 2>/dev/null
        echo '### IPS'; ip -4 -o addr show scope global 2>/dev/null | awk '{print ${'$'}2" "${'$'}4}'
        echo '### GATEWAY'; ip route show default 2>/dev/null | awk '{print ${'$'}3; exit}'
        echo '### LSBLK'; lsblk -J -b -o NAME,PATH,SIZE,TYPE,FSTYPE,LABEL,UUID,MOUNTPOINT,MODEL,SERIAL 2>/dev/null
        echo '### MOUNTS'; findmnt -rn -o TARGET,SOURCE,FSTYPE 2>/dev/null
        echo '### FSTAB'; grep -vE '^[[:space:]]*(#|${'$'})' /etc/fstab 2>/dev/null | sed -E 's/(pass(word)?=)[^,[:space:]]*/\1***/g'
        echo '### DOCKER'; command -v docker >/dev/null 2>&1 && echo yes
        echo '### CONTAINERS'; ids=${'$'}(${'$'}D ps -aq 2>/dev/null); [ -n "${'$'}ids" ] && ${'$'}D inspect --format '{{.Name}}|{{.Config.Image}}|{{.State.Status}}|{{index .Config.Labels "com.docker.compose.project"}}|{{index .Config.Labels "com.docker.compose.project.working_dir"}}|{{range .Mounts}}{{.Source}}>{{.Destination}};{{end}}' ${'$'}ids 2>/dev/null
        echo '### SERVICES'; systemctl list-unit-files --type=service --state=enabled --no-legend --no-pager 2>/dev/null | awk '{print ${'$'}1}'
        echo '### FAILED'; systemctl --failed --no-legend --plain --no-pager 2>/dev/null | awk '{print ${'$'}1}'
        echo '### PORTS'; ss -tlnH 2>/dev/null | awk '{print ${'$'}4}' | sed -E 's/.*:([0-9]+)${'$'}/\1/' | sort -un
        echo '### END'
    """.trimIndent()

    /** Erstellt einen Steckbrief über den gespeicherten Zugang. Wirft bei Verbindungsfehlern. */
    fun take(c: Context, auto: Boolean = false): Snapshot {
        val s = SshCredentialVault.load(c) ?: error(tr(c, "Kein Server eingerichtet.", "No server set up.", "هیچ سێرڤەرێک دانەمەزراوە."))
        val target = SshRoutes.pickHost(c, s)
        val ssh = SshKeys.client(s.hostFingerprint, timeoutMs = 60000)
        val out = try {
            ssh.connect(target, s.port)
            SshCredentialVault.authenticate(ssh, s)
            ServerInventoryScanner.exec(ssh, script, 90)
        } finally {
            runCatching { ssh.disconnect() }
        }
        if (!out.contains("### END")) error(tr(c, "Unvollständige Antwort vom Server.", "Incomplete answer from server.", "وەڵامی ناتەواو لە سێرڤەرەوە."))
        val snap = parse(out, s.host, System.currentTimeMillis(), auto)
        save(c, snap)
        return snap
    }

    /** Vom Hintergrund-Prüflauf aufgerufen: höchstens einmal pro Woche. */
    fun autoIfDue(c: Context) {
        val last = list(c).firstOrNull()?.takenAt ?: 0L
        if (System.currentTimeMillis() - last < AUTO_EVERY_MS) return
        runCatching { take(c, auto = true) }.onFailure { Log.w(TAG, "auto snapshot failed: ${it.message?.take(120)}") }
    }

    fun parse(out: String, host: String, takenAt: Long, auto: Boolean): Snapshot {
        val sec = linkedMapOf<String, MutableList<String>>()
        var cur = ""
        out.lines().forEach { line ->
            if (line.startsWith("### ")) { cur = line.removePrefix("### ").trim(); sec.getOrPut(cur) { mutableListOf() } }
            else if (cur.isNotEmpty() && line.isNotBlank()) sec.getOrPut(cur) { mutableListOf() }.add(line.trimEnd())
        }
        fun one(k: String) = sec[k]?.firstOrNull()?.trim().orEmpty()
        fun all(k: String) = sec[k].orEmpty().map { it.trim() }.filter { it.isNotEmpty() }

        val disks = mutableListOf<Disk>()
        runCatching {
            fun walk(arr: JSONArray) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val type = o.optString("type")
                    if (type == "loop" || type == "rom" || o.optString("name").startsWith("zram")) continue
                    fun str(k: String) = if (o.isNull(k)) "" else o.optString(k).trim()
                    disks += Disk(str("name"), str("path"), o.optLong("size", 0L), type, str("fstype"),
                        str("label"), str("uuid"), str("mountpoint"), str("model"), str("serial"))
                    o.optJSONArray("children")?.let { walk(it) }
                }
            }
            walk(JSONObject(sec["LSBLK"].orEmpty().joinToString("\n")).getJSONArray("blockdevices"))
        }

        val realFs = setOf("ext2", "ext3", "ext4", "xfs", "btrfs", "zfs", "vfat", "exfat", "ntfs", "ntfs3", "fuseblk",
            "nfs", "nfs4", "cifs", "smb3", "f2fs", "bcachefs", "mergerfs", "fuse.mergerfs", "fuse.sshfs")
        val mounts = all("MOUNTS").mapNotNull { l ->
            val p = l.split(Regex("\\s+"))
            if (p.size < 3) return@mapNotNull null
            val target = p[0].replace("\\x20", " ")
            if (p[2] !in realFs) return@mapNotNull null
            if (p[1].contains("[")) return@mapNotNull null // Bind-Mount
            if (target.startsWith("/var/lib/docker") || target.startsWith("/snap/")) return@mapNotNull null
            Mount(target, p[1], p[2])
        }.distinctBy { it.target }

        val containers = all("CONTAINERS").mapNotNull { l ->
            val p = l.split("|")
            if (p.size < 6) return@mapNotNull null
            Container(p[0].removePrefix("/"), p[1], p[2], p[3].takeUnless { it == "<no value>" }.orEmpty(),
                p[4].takeUnless { it == "<no value>" }.orEmpty(),
                p[5].split(";").map { it.trim() }.filter { it.isNotEmpty() })
        }.sortedBy { it.name.lowercase() }

        return Snapshot(takenAt, auto, host, one("HOSTNAME"), one("OS"), one("KERNEL"), one("ARCH"), one("UPTIME"),
            all("IPS"), one("GATEWAY"), disks, mounts, all("FSTAB"), one("DOCKER") == "yes", containers,
            all("SERVICES").sorted(), all("FAILED").sorted(), all("PORTS"))
    }

    // ---------- Speichern ----------

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun toJson(s: Snapshot) = JSONObject()
        .put("takenAt", s.takenAt).put("auto", s.auto).put("host", s.host).put("hostname", s.hostname)
        .put("os", s.os).put("kernel", s.kernel).put("arch", s.arch).put("uptime", s.uptime)
        .put("ips", JSONArray(s.ips)).put("gateway", s.gateway)
        .put("disks", JSONArray(s.disks.map {
            JSONObject().put("name", it.name).put("path", it.path).put("size", it.size).put("type", it.type)
                .put("fstype", it.fstype).put("label", it.label).put("uuid", it.uuid).put("mount", it.mount)
                .put("model", it.model).put("serial", it.serial)
        }))
        .put("mounts", JSONArray(s.mounts.map { JSONObject().put("target", it.target).put("source", it.source).put("fstype", it.fstype) }))
        .put("fstab", JSONArray(s.fstab)).put("docker", s.dockerAvailable)
        .put("containers", JSONArray(s.containers.map {
            JSONObject().put("name", it.name).put("image", it.image).put("state", it.state).put("project", it.project)
                .put("workdir", it.workdir).put("mounts", JSONArray(it.mounts))
        }))
        .put("services", JSONArray(s.services)).put("failed", JSONArray(s.failed)).put("ports", JSONArray(s.ports))

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    private fun fromJson(o: JSONObject) = Snapshot(
        o.optLong("takenAt"), o.optBoolean("auto"), o.optString("host"), o.optString("hostname"), o.optString("os"),
        o.optString("kernel"), o.optString("arch"), o.optString("uptime"), strings(o.optJSONArray("ips")), o.optString("gateway"),
        o.optJSONArray("disks")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
            Disk(it.optString("name"), it.optString("path"), it.optLong("size"), it.optString("type"), it.optString("fstype"),
                it.optString("label"), it.optString("uuid"), it.optString("mount"), it.optString("model"), it.optString("serial"))
        } }.orEmpty(),
        o.optJSONArray("mounts")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
            Mount(it.optString("target"), it.optString("source"), it.optString("fstype"))
        } }.orEmpty(),
        strings(o.optJSONArray("fstab")), o.optBoolean("docker"),
        o.optJSONArray("containers")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
            Container(it.optString("name"), it.optString("image"), it.optString("state"), it.optString("project"),
                it.optString("workdir"), strings(it.optJSONArray("mounts")))
        } }.orEmpty(),
        strings(o.optJSONArray("services")), strings(o.optJSONArray("failed")), strings(o.optJSONArray("ports"))
    )

    /** Neueste zuerst. */
    @Synchronized
    fun list(c: Context): List<Snapshot> = runCatching {
        val arr = JSONArray(file(c).takeIf { it.exists() }?.readText() ?: "[]")
        (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }.sortedByDescending { it.takenAt }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(c: Context, s: Snapshot) {
        val all = (listOf(s) + list(c)).sortedByDescending { it.takenAt }.take(KEEP)
        val tmp = File(c.filesDir, "$FILE.tmp")
        tmp.writeText(JSONArray(all.map { toJson(it) }).toString())
        tmp.renameTo(file(c))
    }

    @Synchronized
    fun delete(c: Context, takenAt: Long) {
        val all = list(c).filter { it.takenAt != takenAt }
        file(c).writeText(JSONArray(all.map { toJson(it) }).toString())
    }

    // ---------- Vergleich ----------

    /** Was hat sich von [old] (vorher, z. B. vor dem Absturz) zu [now] geändert? */
    fun compare(c: Context, old: Snapshot, now: Snapshot): List<Diff> {
        val out = mutableListOf<Diff>()
        fun t(de: String, en: String, ckb: String) = tr(c, de, en, ckb)
        val sys = t("System", "System", "سیستەم")
        if (old.hostname != now.hostname) out += Diff(Severity.CHANGE, sys, t("Hostname: ${old.hostname} → ${now.hostname}", "Hostname: ${old.hostname} → ${now.hostname}", "ناوی هۆست: ${old.hostname} ← ${now.hostname}"))
        if (old.os != now.os) out += Diff(Severity.CHANGE, sys, t("Betriebssystem: ${old.os} → ${now.os}", "Operating system: ${old.os} → ${now.os}", "سیستەمی کارپێکردن: ${old.os} ← ${now.os}"))
        if (old.arch.isNotBlank() && old.arch != now.arch) out += Diff(Severity.CHANGE, sys, t("Architektur: ${old.arch} → ${now.arch}", "Architecture: ${old.arch} → ${now.arch}", "ئەندازیاری: ${old.arch} ← ${now.arch}"))
        val oldIps = old.ips.map { it.substringAfter(' ').substringBefore('/') }.toSet()
        val newIps = now.ips.map { it.substringAfter(' ').substringBefore('/') }.toSet()
        (oldIps - newIps).forEach { out += Diff(Severity.CHANGE, sys, t("IP-Adresse fehlt: $it", "IP address missing: $it", "ناونیشانی IP کەمە: $it")) }
        (newIps - oldIps).forEach { out += Diff(Severity.NEW, sys, t("Neue IP-Adresse: $it", "New IP address: $it", "ناونیشانی IP ی نوێ: $it")) }

        val dk = t("Festplatten", "Disks", "دیسکەکان")
        val oldD = old.disks.associateBy { it.key }
        val newD = now.disks.associateBy { it.key }
        oldD.filterKeys { it !in newD }.values.forEach {
            out += Diff(Severity.PROBLEM, dk, t("Fehlt: ${it.title}", "Missing: ${it.title}", "کەمە: ${it.title}") + diskHint(c, it))
        }
        newD.filterKeys { it !in oldD }.values.forEach { out += Diff(Severity.NEW, dk, t("Neu: ${it.title}", "New: ${it.title}", "نوێ: ${it.title}")) }
        oldD.forEach { (k, o) ->
            val n = newD[k] ?: return@forEach
            if (o.mount.isNotBlank() && o.mount != n.mount) out += Diff(Severity.PROBLEM, dk,
                t("${o.title}: war unter ${o.mount} eingehängt, jetzt ${n.mount.ifBlank { "nicht eingehängt" }}",
                    "${o.title}: was mounted at ${o.mount}, now ${n.mount.ifBlank { "not mounted" }}", "${o.title}: لە ${o.mount} بەسترابوو، ئێستا ${n.mount.ifBlank { "نەبەستراوە" }}"))
        }

        val mt = t("Einhängepunkte", "Mount points", "خاڵەکانی بەستنەوە")
        val oldM = old.mounts.associateBy { it.target }
        val newM = now.mounts.associateBy { it.target }
        oldM.filterKeys { it !in newM }.values.forEach {
            out += Diff(Severity.PROBLEM, mt, t("Fehlt: ${it.target} (${it.source}, ${it.fstype})", "Missing: ${it.target} (${it.source}, ${it.fstype})", "کەمە: ${it.target} (${it.source}، ${it.fstype})"))
        }
        newM.filterKeys { it !in oldM }.values.forEach { out += Diff(Severity.NEW, mt, t("Neu: ${it.target} (${it.source})", "New: ${it.target} (${it.source})", "نوێ: ${it.target} (${it.source})")) }

        val fs = "/etc/fstab"
        (old.fstab.toSet() - now.fstab.toSet()).forEach { out += Diff(Severity.PROBLEM, fs, t("Zeile fehlt: $it", "Line missing: $it", "هێڵ کەمە: $it")) }
        (now.fstab.toSet() - old.fstab.toSet()).forEach { out += Diff(Severity.NEW, fs, t("Neue Zeile: $it", "New line: $it", "هێڵی نوێ: $it")) }

        val ct = "Docker"
        if (old.dockerAvailable && !now.dockerAvailable) out += Diff(Severity.PROBLEM, ct, t("Docker ist nicht mehr installiert.", "Docker is no longer installed.", "Docker چیتر دانەمەزراوە."))
        val oldC = old.containers.associateBy { it.name }
        val newC = now.containers.associateBy { it.name }
        oldC.filterKeys { it !in newC }.values.forEach {
            out += Diff(Severity.PROBLEM, ct, t("Container fehlt: ${it.name} (${it.image})", "Container missing: ${it.name} (${it.image})", "کۆنتەینەر کەمە: ${it.name} (${it.image})") +
                (if (it.workdir.isNotBlank()) t("\n   Compose-Ordner: ${it.workdir}", "\n   Compose folder: ${it.workdir}", "\n   فۆڵدەری compose: ${it.workdir}") else ""))
        }
        newC.filterKeys { it !in oldC }.values.forEach { out += Diff(Severity.NEW, ct, t("Neuer Container: ${it.name}", "New container: ${it.name}", "کۆنتەینەری نوێ: ${it.name}")) }
        oldC.forEach { (k, o) ->
            val n = newC[k] ?: return@forEach
            if (o.running && !n.running) out += Diff(Severity.PROBLEM, ct, t("${o.name} lief, jetzt: ${n.state}", "${o.name} was running, now: ${n.state}", "${o.name} کاری دەکرد، ئێستا: ${n.state}"))
            if (o.image != n.image) out += Diff(Severity.CHANGE, ct, t("${o.name}: Image ${o.image} → ${n.image}", "${o.name}: image ${o.image} → ${n.image}", "${o.name}: وێنە ${o.image} ← ${n.image}"))
            val lost = o.mounts.toSet() - n.mounts.toSet()
            if (lost.isNotEmpty()) out += Diff(Severity.CHANGE, ct, t("${o.name}: Ordner nicht mehr eingebunden: ${lost.joinToString()}",
                "${o.name}: folders no longer mounted: ${lost.joinToString()}", "${o.name}: فۆڵدەرەکان چیتر نەبەستراون: ${lost.joinToString()}"))
        }

        val sv = t("Dienste", "Services", "خزمەتگوزارییەکان")
        (old.services.toSet() - now.services.toSet()).forEach { out += Diff(Severity.PROBLEM, sv, t("Nicht mehr aktiviert: $it", "No longer enabled: $it", "چیتر چالاک نییە: $it")) }
        (now.services.toSet() - old.services.toSet()).forEach { out += Diff(Severity.NEW, sv, t("Neu aktiviert: $it", "Newly enabled: $it", "تازە چالاککراو: $it")) }
        (now.failed.toSet() - old.failed.toSet()).forEach { out += Diff(Severity.PROBLEM, sv, t("Fehlgeschlagen: $it", "Failed: $it", "شکستی هێنا: $it")) }

        val pt = t("Offene Ports", "Open ports", "پۆرتە کراوەکان")
        val gone = old.ports.toSet() - now.ports.toSet()
        if (gone.isNotEmpty()) out += Diff(Severity.PROBLEM, pt, t("Nicht mehr offen: ${gone.joinToString()}", "No longer open: ${gone.joinToString()}", "چیتر کراوە نین: ${gone.joinToString()}"))
        val added = now.ports.toSet() - old.ports.toSet()
        if (added.isNotEmpty()) out += Diff(Severity.NEW, pt, t("Neu offen: ${added.joinToString()}", "Newly open: ${added.joinToString()}", "تازە کراوە: ${added.joinToString()}"))

        return out.sortedBy { it.severity.ordinal }
    }

    private fun diskHint(c: Context, d: Disk) = buildString {
        if (d.model.isNotBlank() || d.serial.isNotBlank()) append(tr(c, "\n   Modell/Seriennr.: ", "\n   Model/serial: ", "\n   مۆدێل/ژمارەی زنجیرە: ") +
            listOf(d.model, d.serial).filter { it.isNotBlank() }.joinToString(" / "))
        if (d.mount.isNotBlank()) append(tr(c, "\n   War eingehängt unter: ${d.mount}", "\n   Was mounted at: ${d.mount}", "\n   لێرە بەسترابوو: ${d.mount}"))
    }

    // ---------- Text zum Teilen ----------

    fun time(c: Context, ms: Long): String = Lang.dateTime(c, ms)

    fun asText(c: Context, s: Snapshot, diffs: List<Diff>? = null, base: Snapshot? = null): String = buildString {
        fun t(de: String, en: String, ckb: String) = tr(c, de, en, ckb)
        appendLine(t("SERVER-STECKBRIEF", "SERVER PROFILE", "ناسنامەی سێرڤەر") + " – ${s.hostname.ifBlank { s.host }} – ${time(c, s.takenAt)}")
        appendLine(t("Nur gelesen, auf dem Server wurde nichts verändert.", "Read only, nothing was changed on the server.", "تەنها خوێندراوەتەوە، هیچ شتێک لەسەر سێرڤەر نەگۆڕدراوە."))
        appendLine()
        appendLine(t("== System ==", "== System ==", "== سیستەم =="))
        appendLine(t("Adresse: ${s.host} · Hostname: ${s.hostname}", "Address: ${s.host} · Hostname: ${s.hostname}", "ناونیشان: ${s.host} · ناوی هۆست: ${s.hostname}"))
        appendLine("${s.os} · " + t("Kernel", "Kernel", "کەرنەڵ") + " ${s.kernel} · ${s.arch}")
        if (s.ips.isNotEmpty()) appendLine("IP: ${s.ips.joinToString()}" + if (s.gateway.isNotBlank()) " · " + t("Gateway", "Gateway", "دەروازە") + " ${s.gateway}" else "")
        if (diffs != null && base != null) {
            appendLine()
            appendLine(t("== Vergleich mit ${time(c, base.takenAt)} ==", "== Compared with ${time(c, base.takenAt)} ==", "== بەراورد لەگەڵ ${time(c, base.takenAt)} =="))
            if (diffs.isEmpty()) appendLine(t("Keine Unterschiede.", "No differences.", "هیچ جیاوازییەک نییە."))
            diffs.forEach { appendLine("${mark(it.severity)} [${it.area}] ${it.text}") }
        }
        appendLine()
        appendLine(t("== Festplatten ==", "== Disks ==", "== دیسکەکان =="))
        s.disks.forEach { d ->
            append("${if (d.type == "disk") "" else "  "}${d.title}")
            if (d.mount.isNotBlank()) append(" → ${d.mount}")
            if (d.uuid.isNotBlank()) append(" · UUID=${d.uuid}")
            if (d.model.isNotBlank() || d.serial.isNotBlank()) append(" · ${listOf(d.model, d.serial).filter { it.isNotBlank() }.joinToString(" / ")}")
            appendLine()
        }
        if (s.fstab.isNotEmpty()) {
            appendLine()
            appendLine("== /etc/fstab ==")
            s.fstab.forEach { appendLine(it) }
        }
        appendLine()
        appendLine(t("== Einhängepunkte ==", "== Mount points ==", "== خاڵەکانی بەستنەوە =="))
        s.mounts.forEach { appendLine("${it.target}  ←  ${it.source} (${it.fstype})") }
        appendLine()
        appendLine("== Docker ==")
        if (!s.dockerAvailable) appendLine(t("Nicht installiert.", "Not installed.", "دانەمەزراوە."))
        s.containers.forEach { ct ->
            appendLine("${ct.name} · ${ct.image} · ${ct.state}")
            if (ct.workdir.isNotBlank()) appendLine(t("   Compose-Ordner: ${ct.workdir}", "   Compose folder: ${ct.workdir}", "   فۆڵدەری compose: ${ct.workdir}"))
            ct.mounts.forEach { appendLine("   $it") }
        }
        appendLine()
        appendLine(t("== Aktivierte Dienste ==", "== Enabled services ==", "== خزمەتگوزارییە چالاکەکان =="))
        appendLine(s.services.joinToString())
        if (s.failed.isNotEmpty()) appendLine(t("Fehlgeschlagen: ", "Failed: ", "شکستیان هێنا: ") + s.failed.joinToString())
        appendLine()
        appendLine(t("== Offene Ports ==", "== Open ports ==", "== پۆرتە کراوەکان =="))
        appendLine(s.ports.joinToString())
    }

    fun mark(s: Severity) = when (s) { Severity.PROBLEM -> "❌"; Severity.CHANGE -> "⚠️"; Severity.NEW -> "➕" }
}
