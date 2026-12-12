package com.example.zanaservermonitor

import net.schmizz.sshj.SSHClient
import java.util.Locale
import java.util.concurrent.TimeUnit
import com.example.zanaservermonitor.MonitorTargets.Target
import com.example.zanaservermonitor.MonitorTargets.Type

/**
 * ZANA_INVENTORY_SCAN_V1
 * Universeller, rein lesender Scan eines Linux-Servers per SSH.
 * Keine festen Namen, Pfade oder Programme: Alles wird erkannt.
 * Fehlende Werkzeuge (kein Docker, kein systemd, BusyBox) werden übersprungen.
 */
object ServerInventoryScanner {

    private const val MAX_FOLDERS = 200
    private const val MAX_WEBSITES = 30

    /** Bekannte Programme: Teil von Image- oder Containername → Anzeigename. Reihenfolge zählt. */
    private val knownApps = listOf(
        "immich" to "Immich", "pihole" to "Pi-hole", "nextcloud" to "Nextcloud",
        "jellyfin" to "Jellyfin", "plex" to "Plex", "homeassistant" to "Home Assistant",
        "home-assistant" to "Home Assistant", "vaultwarden" to "Vaultwarden",
        "paperless" to "Paperless-ngx", "portainer" to "Portainer",
        "nginx-proxy-manager" to "Nginx Proxy Manager", "jc21" to "Nginx Proxy Manager",
        "traefik" to "Traefik", "caddy" to "Caddy", "adguard" to "AdGuard Home",
        "grafana" to "Grafana", "prometheus" to "Prometheus", "uptime-kuma" to "Uptime Kuma",
        "gitea" to "Gitea", "forgejo" to "Forgejo", "photoprism" to "PhotoPrism",
        "navidrome" to "Navidrome", "audiobookshelf" to "Audiobookshelf", "frigate" to "Frigate",
        "mosquitto" to "Mosquitto (MQTT)", "node-red" to "Node-RED", "zigbee2mqtt" to "Zigbee2MQTT",
        "syncthing" to "Syncthing", "wg-easy" to "WireGuard", "wireguard" to "WireGuard",
        "watchtower" to "Watchtower", "postgres" to "PostgreSQL", "mariadb" to "MariaDB",
        "mysql" to "MySQL", "redis" to "Redis", "valkey" to "Valkey", "mongo" to "MongoDB",
        "minio" to "MinIO", "transmission" to "Transmission", "qbittorrent" to "qBittorrent",
        "sonarr" to "Sonarr", "radarr" to "Radarr", "prowlarr" to "Prowlarr",
        "overseerr" to "Overseerr", "tailscale" to "Tailscale", "nginx" to "Nginx",
        "httpd" to "Apache", "apache" to "Apache", "wordpress" to "WordPress"
    )

    /** Wichtige Systemdienste: Präfix der Unit → Anzeigename. */
    private val knownServices = listOf(
        "sshd" to "SSH", "ssh" to "SSH", "docker" to "Docker", "nginx" to "Nginx",
        "apache2" to "Apache", "httpd" to "Apache", "caddy" to "Caddy", "traefik" to "Traefik",
        "lighttpd" to "lighttpd", "fail2ban" to "Fail2ban", "tailscaled" to "Tailscale",
        "smbd" to "Samba", "nfs-server" to "NFS", "pihole-FTL" to "Pi-hole",
        "mariadb" to "MariaDB", "mysql" to "MySQL", "postgresql" to "PostgreSQL",
        "redis" to "Redis", "jellyfin" to "Jellyfin", "plexmediaserver" to "Plex",
        "home-assistant" to "Home Assistant", "zfs-zed" to "ZFS", "smartd" to "SMART",
        "smartmontools" to "SMART", "wg-quick" to "WireGuard", "syncthing" to "Syncthing",
        "mosquitto" to "Mosquitto (MQTT)", "netdata" to "Netdata", "cron" to "Cron", "crond" to "Cron"
    )

    private val pseudoFsTypes = setOf(
        "tmpfs", "devtmpfs", "overlay", "squashfs", "efivarfs", "ramfs", "proc", "sysfs", "devpts",
        "cgroup", "cgroup2", "nsfs", "tracefs", "debugfs", "securityfs", "fuse.lxcfs", "autofs",
        "mqueue", "hugetlbfs", "fusectl", "configfs", "pstore", "bpf", "binfmt_misc", "shm",
        "rpc_pipefs", "nfsd", "fuse.gvfsd-fuse", "fuse.portal", "udev", "none"
    )
    private val ignoredMountPrefixes = listOf(
        "/proc", "/sys", "/dev", "/run", "/snap", "/var/snap", "/var/lib/docker",
        "/var/lib/containerd", "/var/lib/kubelet", "/boot/efi", "/tmp"
    )

    fun exec(ssh: SSHClient, command: String, timeoutSec: Long = 25): String {
        val session = ssh.startSession()
        try {
            val cmd = session.exec(command)
            val out = cmd.inputStream.bufferedReader().use { it.readText() }
            cmd.join(timeoutSec, TimeUnit.SECONDS)
            return out.take(300_000)
        } finally {
            runCatching { session.close() }
        }
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun human(kb: Long): String {
        val gb = kb / 1024.0 / 1024.0
        return when {
            gb >= 1024 -> String.format(Locale.ROOT, "%.1f TB", gb / 1024)
            gb >= 10 -> String.format(Locale.ROOT, "%.0f GB", gb)
            else -> String.format(Locale.ROOT, "%.1f GB", gb)
        }
    }

    data class Disk(val fs: String, val type: String, val sizeKb: Long, val usedPercent: String, val mount: String)

    fun parseDf(output: String, withType: Boolean): List<Disk> {
        val seenDevices = mutableSetOf<String>()
        val result = mutableListOf<Disk>()
        output.lineSequence().drop(1).forEach { line ->
            val p = line.trim().split(Regex("\\s+"))
            val minCols = if (withType) 7 else 6
            if (p.size < minCols) return@forEach
            val fs = p[0]
            val type = if (withType) p[1] else ""
            val base = if (withType) 2 else 1
            val size = p[base].toLongOrNull() ?: return@forEach
            val cap = p[base + 3]
            val mount = p.drop(base + 4).joinToString(" ")
            if (size <= 0 || !mount.startsWith("/")) return@forEach
            if (type in pseudoFsTypes || fs in pseudoFsTypes) return@forEach
            if (ignoredMountPrefixes.any { mount == it || mount.startsWith("$it/") }) return@forEach
            // Bind-Mounts desselben Geräts nur einmal zeigen.
            if (fs.startsWith("/dev/") && !seenDevices.add(fs)) return@forEach
            result += Disk(fs, type, size, cap, mount)
        }
        return result
    }

    fun parseDocker(output: String): List<Target> = output.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("__DOCKER") }
        .mapNotNull { line ->
            val p = line.split('|')
            if (p.size < 4) return@mapNotNull null
            val name = p[0].trim()
            val image = p[1].trim()
            val state = p[2].trim().lowercase()
            val status = p[3].trim()
            if (name.isEmpty()) return@mapNotNull null
            val probe = "$image $name".lowercase()
            val app = knownApps.firstOrNull { probe.contains(it.first) }?.second
            val running = state == "running"
            Target(
                type = Type.CONTAINER, id = name, name = name,
                detail = listOfNotNull(app, image.takeIf { app == null }, status).joinToString(" · "),
                monitor = running, notify = running
            )
        }.toList()

    fun parseServices(output: String): List<Target> = output.lineSequence()
        .map { it.trim().substringBefore(' ') }
        .filter { it.endsWith(".service") }
        .mapNotNull { unit ->
            val base = unit.removeSuffix(".service")
            val label = knownServices.firstOrNull { (prefix, _) ->
                base == prefix || base.startsWith("$prefix@") || base.startsWith("$prefix-") ||
                    (prefix == "postgresql" && base.startsWith("postgresql"))
            }?.second ?: return@mapNotNull null
            Target(Type.SERVICE, unit, label, unit, monitor = true, notify = true)
        }
        .distinctBy { it.id }
        .toList()

    fun scan(
        ssh: SSHClient,
        t: (de: String, en: String, ckb: String) -> String,
        progress: (String) -> Unit
    ): MonitorTargets.Snapshot {
        val notes = mutableListOf<String>()

        progress(t("Server wird erkannt …", "Identifying server …", "سێرڤەر دەناسرێتەوە …"))
        val ident = exec(ssh, "uname -s 2>/dev/null; hostname 2>/dev/null; cat /etc/os-release 2>/dev/null")
        val identLines = ident.lines()
        val kernel = identLines.getOrNull(0)?.trim().orEmpty()
        val hostname = identLines.getOrNull(1)?.trim().orEmpty()
        val os = identLines.firstOrNull { it.startsWith("PRETTY_NAME=") }
            ?.substringAfter('=')?.trim('"', ' ')
            ?: kernel
        if (!kernel.equals("Linux", ignoreCase = true)) {
            notes += t(
                "Kein Linux erkannt ($kernel). Ergebnisse können unvollständig sein.",
                "Not Linux ($kernel). Results may be incomplete."
            , "لینوکس نییە ($kernel). لەوانەیە ئەنجامەکان ناتەواو بن.")
        }

        progress(t("Festplatten werden gesucht …", "Looking for disks …", "بەدوای دیسکەکاندا دەگەڕێت …"))
        var dfOut = exec(ssh, "LC_ALL=C df -P -k -T 2>/dev/null")
        val withType = dfOut.lineSequence().firstOrNull()?.contains("Type") == true
        if (!withType) {
            dfOut = exec(ssh, "LC_ALL=C df -P -k 2>/dev/null")
        }
        val disks = parseDf(dfOut, withType)
        val diskTargets = disks.map { d ->
            Target(
                type = Type.DISK, id = d.mount,
                name = if (d.mount == "/") t("System (/)", "System (/)", "سیستەم (/)") else d.mount,
                detail = listOf(d.fs, d.type, human(d.sizeKb), t("${d.usedPercent} belegt", "${d.usedPercent} used", "${d.usedPercent} بەکارهاتووە"))
                    .filter { it.isNotBlank() }.joinToString(" · "),
                monitor = true, notify = true
            )
        }

        progress(t("Ordner werden gesucht …", "Looking for folders …", "بەدوای فۆڵدەرەکاندا دەگەڕێت …"))
        val mounts = disks.map { it.mount }.toSet()
        val roots = (disks.map { it.mount }.filter { it != "/" && it != "/boot" } + listOf("/home", "/srv"))
            .distinct()
        val folderTargets = if (roots.isEmpty()) emptyList() else {
            val cmd = "for d in ${roots.joinToString(" ") { quote(it) }}; do [ -d \"${'$'}d\" ] || continue; " +
                "find \"${'$'}d\" -mindepth 1 -maxdepth 1 -type d ! -name '.*' ! -name 'lost+found' 2>/dev/null " +
                "| LC_ALL=C sort | head -40; done"
            exec(ssh, cmd).lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("/") && it !in mounts }
                .distinct()
                .take(MAX_FOLDERS)
                .map { path ->
                    Target(
                        type = Type.FOLDER, id = path, name = path.substringAfterLast('/'),
                        detail = path.substringBeforeLast('/').ifEmpty { "/" },
                        monitor = false, notify = false
                    )
                }.toList()
        }

        progress(t("Programme (Docker) werden gesucht …", "Looking for apps (Docker) …", "بەدوای ئەپەکاندا دەگەڕێت (Docker) …"))
        val fmt = "'{{.Names}}|{{.Image}}|{{.State}}|{{.Status}}'"
        val dockerOut = exec(
            ssh,
            "if command -v docker >/dev/null 2>&1; then " +
                "o=${'$'}(docker ps -a --format $fmt 2>/dev/null) && { echo __DOCKER_OK__; printf '%s\\n' \"${'$'}o\"; exit 0; }; " +
                "o=${'$'}(sudo -n docker ps -a --format $fmt 2>/dev/null) && { echo __DOCKER_OK__; printf '%s\\n' \"${'$'}o\"; exit 0; }; " +
                "echo __DOCKER_NOPERM__; else echo __DOCKER_MISSING__; fi"
        )
        val containerTargets = when {
            dockerOut.contains("__DOCKER_OK__") -> parseDocker(dockerOut)
            dockerOut.contains("__DOCKER_NOPERM__") -> {
                notes += t(
                    "Docker ist installiert, aber dieser Benutzer darf es nicht abfragen. Lösung: Benutzer zur Gruppe „docker“ hinzufügen oder als root verbinden.",
                    "Docker is installed, but this user may not query it. Fix: add the user to the \"docker\" group or connect as root."
                , "Docker دامەزراوە، بەڵام لەوانەیە ئەم بەکارهێنەرە مۆڵەتی پرسیارکردنی نەبێت. چارەسەر: بەکارهێنەرەکە بخە ناو گرووپی «docker» یان وەک root پەیوەندی بکە.")
                emptyList()
            }
            else -> emptyList()
        }

        progress(t("Systemdienste werden gesucht …", "Looking for system services …", "بەدوای خزمەتگوزارییەکانی سیستەمدا دەگەڕێت …"))
        val svcOut = exec(
            ssh,
            "command -v systemctl >/dev/null 2>&1 || { echo __NO_SYSTEMD__; exit 0; }; " +
                "LC_ALL=C systemctl list-units --type=service --state=running --no-legend --no-pager --plain 2>/dev/null"
        )
        val serviceTargets = if (svcOut.contains("__NO_SYSTEMD__")) {
            notes += t(
                "Kein systemd gefunden: Systemdienste werden nicht erkannt.",
                "No systemd found: system services are not detected."
            , "systemd نەدۆزرایەوە: خزمەتگوزارییەکانی سیستەم نادۆزرێنەوە.")
            emptyList()
        } else parseServices(svcOut)

        progress(t("Webseiten werden gesucht …", "Looking for websites …", "بەدوای ماڵپەڕەکاندا دەگەڕێت …"))
        val urls = linkedSetOf<String>()
        UniversalWebsiteDiscovery.commands.forEach { command ->
            runCatching {
                UniversalWebsiteDiscovery.candidates(exec(ssh, command)).lineSequence()
                    .map { it.trim() }
                    .filter { it.startsWith("https://") || it.startsWith("http://") }
                    .forEach { urls += it }
            }
        }
        val websiteTargets = urls
            .sortedWith(compareBy({ !it.startsWith("https://") }, { it.length }))
            .take(MAX_WEBSITES)
            .map { url ->
                Target(
                    type = Type.WEBSITE, id = url, name = url.substringAfter("://").trimEnd('/'),
                    detail = if (url.startsWith("https://")) "HTTPS" else "HTTP",
                    monitor = true, notify = true
                )
            }
        if (websiteTargets.isEmpty()) {
            notes += t(
                "Keine Webseiten in Nginx-, Apache-, Caddy- oder Traefik-Konfigurationen gefunden.",
                "No websites found in Nginx, Apache, Caddy or Traefik configuration."
            , "هیچ ماڵپەڕێک لە ڕێکخستنەکانی Nginx، Apache، Caddy یان Traefik دا نەدۆزرایەوە.")
        }

        return MonitorTargets.Snapshot(
            targets = websiteTargets + containerTargets + diskTargets + serviceTargets + folderTargets,
            hostname = hostname,
            os = os,
            scannedAt = System.currentTimeMillis(),
            notes = notes
        )
    }
}
