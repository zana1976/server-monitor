package com.example.zanaservermonitor

/**
 * ZANA_URL_PARSER_V5
 * Read-only bounded detection of Nginx, Apache, Caddy and Docker proxy labels.
 * Never infers URLs from directory names or container ports.
 */
object UniversalWebsiteDiscovery {
    val commands: List<String> = listOf(
        """
        timeout 8s sh <<'ZANA_WEB'
        for root in /etc/nginx /etc/apache2 /etc/httpd /etc/caddy /usr/local/etc/caddy; do
          [ -d "${'$'}root" ] || continue
          find "${'$'}root" -maxdepth 4 -type f \( -name '*.conf' -o -name Caddyfile -o -name '*.caddy' -o -name '*.vhost' \) -print 2>/dev/null | head -60 | while IFS= read -r file; do
            grep -E '^[[:space:]]*(server_name|ServerName|ServerAlias)[[:space:]]|^[[:space:]]*([[:alnum:]_./:-]+)(,[[:space:]]*[[:alnum:]_./:-]+)*[[:space:]]*\{' "${'$'}file" 2>/dev/null | head -30
          done
        done
        ZANA_WEB
        """.trimIndent(),
        """
        timeout 8s sh <<'ZANA_DOCKER'
        command -v docker >/dev/null 2>&1 || exit 0
        ids=${'$'}(docker ps -aq 2>/dev/null | head -40)
        [ -n "${'$'}ids" ] || exit 0
        printf '%s\n' "${'$'}ids" | xargs -r docker inspect --format '{{range .Mounts}}{{println .Source}}{{end}}' 2>/dev/null | sort -u | head -60 | while IFS= read -r root; do
          [ -d "${'$'}root" ] || continue
          case "${'$'}root" in /|/proc*|/sys*|/dev*|/run*|/tmp*|/var/lib/docker*|/var/lib/containerd*) continue ;; esac
          find "${'$'}root" -maxdepth 3 -type f \( -name '*.conf' -o -name Caddyfile -o -name '*.caddy' -o -name '*.vhost' \) -print 2>/dev/null | head -35 | while IFS= read -r file; do
            grep -E '^[[:space:]]*(server_name|ServerName|ServerAlias)[[:space:]]|^[[:space:]]*([[:alnum:]_./:-]+)(,[[:space:]]*[[:alnum:]_./:-]+)*[[:space:]]*\{' "${'$'}file" 2>/dev/null | head -25
          done
        done
        printf '%s\n' "${'$'}ids" | xargs -r docker inspect --format '{{range ${'$'}k,${'$'}v := .Config.Labels}}{{println ${'$'}k "=" ${'$'}v}}{{end}}' 2>/dev/null | grep -Ei '^(traefik\.http\.routers\.[^.]+\.rule|caddy(_[0-9]+)?|nginx\.server_name)[[:space:]]*=' | head -80
        ZANA_DOCKER
        """.trimIndent()
    )

    private val domain = Regex("(?i)^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+$")
    private val traefikHost = Regex("(?i)Host(?:SNI)?\\s*\\(\\s*`([^`]+)`\\s*\\)")

    // ZANA_LOCAL_WEBSITE_HOSTS_V1
    private fun normalize(value: String, allowSingleLabel: Boolean): String? {
        val token = value.trim().trim(',', ';', '\'', '"', '`')
        if (token.isEmpty() || token.any { it.isWhitespace() } ||
            token.any { it in "*{}@\\" || it.code == 36 }) return null
        val explicit = token.contains("://")
        val uri = runCatching { java.net.URI(if (explicit) token else "http://$token") }.getOrNull()
            ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in setOf("http", "https") || uri.rawUserInfo != null || uri.rawQuery != null ||
            uri.rawFragment != null || (uri.port != -1 && uri.port !in 1..65535)) return null
        val host = uri.host?.lowercase()?.removeSuffix(".") ?: return null
        if (host in setOf("localhost", "0.0.0.0", "[::]", "[::1]") ||
            host.endsWith(".localhost") || host.startsWith("127.") || host.endsWith(".example")) return null
        val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        val ipv4 = host.split('.').let { parts ->
            parts.size == 4 && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
        }
        if (!ipv4 && (host.length > 253 || host.split('.').any { !label.matches(it) })) return null
        if ('.' !in host && !allowSingleLabel) return null
        if (!explicit && !uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return null
        val local = ipv4 || '.' !in host || host.endsWith(".local") ||
            host.endsWith(".internal") || host.endsWith(".lan") || host.endsWith(".home.arpa")
        // Missing scheme means candidate only, not a confirmed endpoint.
        val candidateScheme = if (explicit) scheme else if (uri.port == 443 || (!local && uri.port == -1)) "https" else "http"
        val port = if (uri.port == -1) "" else ":${uri.port}"
        return "$candidateScheme://$host$port${uri.rawPath.orEmpty()}"
    }

    /** Extract only literal configured domains; never turn a port or local name into a website. */
    fun candidates(output: String): String {
        val found = linkedSetOf<String>()
        fun add(token: String, allowSingleLabel: Boolean = true) {
            val candidate = token.trim().trimEnd(',', ';', '{')
            normalize(candidate, allowSingleLabel)?.let { if (found.size < 80) found.add(it) }
        }
        output.lineSequence().take(600).forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) return@forEach
            val parts = line.split(Regex("\\s+"))
            when {
                parts.firstOrNull()?.lowercase() in setOf("server_name", "servername", "serveralias") ->
                    parts.drop(1).takeWhile { !it.startsWith("#") }.forEach { add(it) }
                line.contains("traefik.http.routers.", ignoreCase = true) && line.contains(".rule") ->
                    traefikHost.findAll(line).forEach { add(it.groupValues[1]) }
                line.startsWith("caddy", ignoreCase = true) && '=' in line ->
                    line.substringAfter('=').split(',', ' ').forEach { add(it) }
                line.endsWith('{') -> {
                    val header = line.removeSuffix("{").trim()
                    // Caddy site blocks can be "example.com, www.example.com {".
                    // Do not treat route/handle/reverse_proxy blocks as hosts.
                    val reserved = setOf("route", "handle", "handle_path", "reverse_proxy", "tls", "log", "header", "encode", "respond", "redir", "@matcher")
                    val first = header.substringBefore(' ').lowercase()
                    if (first !in reserved && !first.startsWith('@')) {
                        header.split(',').forEach { chunk -> chunk.trim().split(Regex("\\s+")).forEach { add(it, allowSingleLabel = false) } }
                    }
                }
            }
        }
        return found.joinToString("\n")
    }
}
