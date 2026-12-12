package com.example.zanaservermonitor

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * ZANA_CADDY_LOG_ENABLE_V1
 * Führt assets/caddy_log_enable.py per SSH aus.
 * „check“ ändert nichts. „apply“ nur nach Bestätigung durch den Nutzer.
 */
object CaddyLogEnabler {

    /** Nur im Hintergrund aufrufen. Liefert das Ergebnis des Skripts oder wirft eine Ausnahme. */
    fun run(c: Context, mode: String, host: String): JSONObject {
        require(mode == "check" || mode == "apply")
        require(host.matches(Regex("[a-z0-9.-]{1,253}")))
        val stored = SshCredentialVault.load(c) ?: error("no server")
        val script = Base64.encodeToString(c.assets.open("caddy_log_enable.py").readBytes(), Base64.NO_WRAP)
        val command = "command -v python3 >/dev/null 2>&1 || { echo ZANA_NO_PYTHON; exit 0; }; " +
            "if [ \"${'$'}(id -u)\" != 0 ] && sudo -n true 2>/dev/null; then PY='sudo -n python3'; else PY=python3; fi; " +
            "f=${'$'}(mktemp) && echo '$script' | base64 -d > \"${'$'}f\" && timeout 180 ${'$'}PY \"${'$'}f\" $mode '$host'; rm -f \"${'$'}f\""
        val ssh = SshKeys.client(stored.hostFingerprint, timeoutMs = 120000)
        try {
            ssh.connect(SshRoutes.pickHost(c, stored), stored.port)
            SshCredentialVault.authenticate(ssh, stored)
            val session = ssh.startSession()
            val text = try {
                val cmd = session.exec(command)
                val t = cmd.inputStream.bufferedReader().readText()
                cmd.join(200, TimeUnit.SECONDS)
                t
            } finally {
                runCatching { session.close() }
            }
            if (text.contains("ZANA_NO_PYTHON")) error("python3 missing")
            val line = text.lineSequence().firstOrNull { it.startsWith("ZANA_CADDYLOG:") } ?: error("no answer")
            return JSONObject(line.removePrefix("ZANA_CADDYLOG:"))
        } finally {
            runCatching { ssh.disconnect() }
        }
    }
}
