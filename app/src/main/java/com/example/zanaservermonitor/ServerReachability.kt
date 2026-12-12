package com.example.zanaservermonitor

import android.content.Context

/**
 * ZANA_REACHABILITY_V1
 * Universelle Online-Prüfung. Der Server gilt als erreichbar, wenn
 * - die optionale Zana-API antwortet (nur auf Servern, die sie haben), ODER
 * - einer der SSH-Wege (Internet/Heimnetz) erreichbar ist.
 * Netzwerkzugriffe: nur im Hintergrund aufrufen.
 */
object ServerReachability {

    /** Mögliche Adressen der optionalen Zana-API, wichtigste zuerst. */
    fun apiCandidates(c: Context): List<String> {
        val stored = SshCredentialVault.load(c)
        val tailscale = RemoteAccessDetector.load(c)
            .firstOrNull { it.kind == RemoteAccessDetector.Kind.TAILSCALE }?.ip
        return listOfNotNull(
            ServerSettings.getHost(c),
            tailscale,
            stored?.host,
            stored?.localHost
        ).map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }

    /**
     * Status-URL der Zana-API, unter der gerade etwas lauscht.
     * Findet sich eine andere Adresse als die gespeicherte, wird sie übernommen.
     * Null, wenn keine Adresse antwortet.
     */
    fun workingStatusUrl(c: Context): String? {
        val port = ServerSettings.getPort(c)
        val current = ServerSettings.getHost(c)
        for (host in apiCandidates(c)) {
            if (!SshRoutes.tcpReachable(host, port, 2500)) continue
            if (host != current) runCatching { ServerSettings.save(c, host, port) }
            return ServerSettings.getStatusUrl(c)
        }
        return null
    }

    /** Erreichbarer SSH-Weg zum eingerichteten Server oder null. */
    fun sshRoute(c: Context): Pair<SshRoutes.Route, String>? =
        SshCredentialVault.load(c)?.let { SshRoutes.pick(c, it) }

    fun displayName(c: Context): String {
        val stored = SshCredentialVault.load(c) ?: return ServerSettings.getHost(c)
        return MonitorTargets.load(c, stored.host)?.hostname?.takeIf { it.isNotBlank() } ?: stored.host
    }
}
