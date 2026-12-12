package com.example.zanaservermonitor

import android.os.Build
import android.util.Base64
import net.schmizz.sshj.AndroidConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.keyprovider.KeyPairWrapper
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Security
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ZANA_SSH_KEYS_V1
 * Gemeinsame SSH-Hilfen: Client mit Fingerprint-Prüfung, eigener App-Schlüssel.
 *
 * Der App-Schlüssel ist RSA-3072, weil SSHJ ihn auf allen Android-Versionen
 * ohne Zusatzbibliothek signieren kann und praktisch jeder OpenSSH-Server
 * ihn (mit rsa-sha2-256/512) akzeptiert.
 */
object SshKeys {
    const val COMMENT_PREFIX = "zana-server-monitor"

    data class Generated(
        val privatePkcs8: String,
        val publicX509: String,
        /** Zeile für ~/.ssh/authorized_keys */
        val authorizedLine: String,
        /** Base64-Teil der Zeile, eindeutig für diesen Schlüssel */
        val wireBase64: String
    )

    fun ensureBouncyCastle() {
        synchronized(SshKeys::class.java) {
            if (Security.getProvider("BC") !is BouncyCastleProvider) {
                Security.removeProvider("BC")
                Security.insertProviderAt(BouncyCastleProvider(), 1)
            }
        }
    }

    fun fingerprint(key: PublicKey): String {
        val wire = Buffer.PlainBuffer().putPublicKey(key).compactData
        return "SHA256:" + Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(wire),
            Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    fun wireBase64(key: PublicKey): String =
        Base64.encodeToString(Buffer.PlainBuffer().putPublicKey(key).compactData, Base64.NO_WRAP)

    /**
     * Neuer SSH-Client. [expectedFingerprint] == null: jeder Host-Key wird
     * abgelehnt, aber in [seen] gemeldet (zum Anzeigen und Bestätigen).
     */
    fun client(
        expectedFingerprint: String?,
        seen: ((fingerprint: String, algorithm: String) -> Unit)? = null,
        timeoutMs: Int = 15000
    ): SSHClient {
        ensureBouncyCastle()
        return SSHClient(AndroidConfig()).apply {
            connectTimeout = 8000
            timeout = timeoutMs
            addHostKeyVerifier(object : HostKeyVerifier {
                override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                    val fp = fingerprint(key)
                    seen?.invoke(fp, key.algorithm ?: "?")
                    return expectedFingerprint != null && fp == expectedFingerprint
                }
                override fun findExistingAlgorithms(hostname: String, port: Int): MutableList<String> =
                    mutableListOf()
            })
        }
    }

    fun generate(): Generated {
        ensureBouncyCastle()
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
        val wire = wireBase64(kp.public)
        val device = (Build.MODEL ?: "android").replace(Regex("[^A-Za-z0-9._-]"), "_").take(30)
        val date = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())
        return Generated(
            privatePkcs8 = Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP),
            publicX509 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP),
            authorizedLine = "ssh-rsa $wire $COMMENT_PREFIX-$device-$date",
            wireBase64 = wire
        )
    }

    fun keyPair(privatePkcs8: String, publicX509: String): KeyPair {
        ensureBouncyCastle()
        val kf = KeyFactory.getInstance("RSA")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privatePkcs8, Base64.NO_WRAP)))
        val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(publicX509, Base64.NO_WRAP)))
        return KeyPair(pub, priv)
    }

    fun authWithKey(ssh: SSHClient, user: String, privatePkcs8: String, publicX509: String) {
        ssh.authPublickey(user, KeyPairWrapper(keyPair(privatePkcs8, publicX509)))
    }

    /**
     * Fügt den Schlüssel hinzu (idempotent). [oldWireBase64] wird hier bewusst meist null übergeben:
     * Ein alter Schlüssel wird erst nach erfolgreichem Test des neuen per [removeCommand] entfernt.
     */
    fun installCommand(key: Generated, oldWireBase64: String?): String {
        // Nur Base64-Zeichen, Leerzeichen und [A-Za-z0-9._-] – sicher in einfachen Anführungszeichen.
        val removeOld = if (!oldWireBase64.isNullOrBlank() && oldWireBase64 != key.wireBase64)
            "grep -vF '$oldWireBase64' \"${'$'}f\" > \"${'$'}f.zana.tmp\" 2>/dev/null; " +
                "cat \"${'$'}f.zana.tmp\" > \"${'$'}f\"; rm -f \"${'$'}f.zana.tmp\"; "
        else ""
        return "umask 077; mkdir -p ~/.ssh && chmod 700 ~/.ssh && f=~/.ssh/authorized_keys && touch \"${'$'}f\" && " +
            removeOld +
            "(grep -qF '${key.wireBase64}' \"${'$'}f\" || printf '%s\\n' '${key.authorizedLine}' >> \"${'$'}f\") && " +
            "chmod 600 \"${'$'}f\" && echo ZANA_KEY_OK"
    }

    fun removeCommand(wireBase64: String): String =
        "f=~/.ssh/authorized_keys; [ -f \"${'$'}f\" ] || exit 0; " +
            "grep -vF '$wireBase64' \"${'$'}f\" > \"${'$'}f.zana.tmp\" 2>/dev/null; " +
            "cat \"${'$'}f.zana.tmp\" > \"${'$'}f\"; rm -f \"${'$'}f.zana.tmp\"; echo ZANA_KEY_REMOVED"
}
