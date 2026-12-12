package com.example.zanaservermonitor

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ZANA_SSH_VAULT_V1
 * Speichert SSH-Zugang (Host, Port, Benutzer, Passwort, Host-Fingerprint)
 * AES-GCM-verschluesselt. Der AES-Schluessel liegt im Android-Keystore.
 * Gespeichert wird NUR nach Zustimmung und NUR nach erfolgreichem,
 * fingerprint-geprueftem Login.
 */
object SshCredentialVault {
    private const val ALIAS = "zana_ssh_vault_aes_v1"
    private const val PREF = "zana_ssh_vault_v1"

    data class Stored(val host: String, val port: Int, val user: String,
                      val password: String, val hostFingerprint: String, val savedAt: Long,
                      /** ZANA_SSH_KEYS_V1: eigener App-Schlüssel; leer = Passwort-Login. */
                      val privateKey: String = "", val publicKey: String = "",
                      /** ZANA_LOCAL_ROUTE_V1: Heimnetz-Adresse desselben Servers; leer = nicht eingerichtet. */
                      val localHost: String = "") {
        val usesKey: Boolean get() = privateKey.isNotBlank() && publicKey.isNotBlank()
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun tr(c: Context, de: String, en: String, ckb: String) =
        when (AppLanguageSettings.getSelectedLanguage(c)) {
            AppLanguageSettings.ENGLISH -> en
            AppLanguageSettings.SORANI -> ckb
            else -> de
        }

    private fun aesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return gen.generateKey()
    }

    fun save(c: Context, host: String, port: Int, user: String, password: String, fingerprint: String,
             privateKey: String = "", publicKey: String = "", localHost: String? = null) {
        // null = vorhandene Heimnetz-Adresse behalten, solange es derselbe Server ist
        // (gleicher Host-Fingerprint) – auch wenn sich die Internet-Adresse ändert.
        val local = localHost ?: load(c)?.takeIf { it.hostFingerprint == fingerprint && it.port == port }
            ?.localHost?.takeIf { it != host }.orEmpty()
        val plain = JSONObject().put("host", host).put("port", port).put("user", user)
            .put("password", password).put("fp", fingerprint)
            .put("key", privateKey).put("pub", publicKey).put("local", local)
            .put("savedAt", System.currentTimeMillis()).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey())
        val data = cipher.iv + cipher.doFinal(plain)
        prefs(c).edit().putString("blob", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }

    fun load(c: Context): Stored? = runCatching {
        val data = Base64.decode(prefs(c).getString("blob", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aesKey(), GCMParameterSpec(128, data, 0, 12))
        val o = JSONObject(String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8))
        Stored(o.getString("host"), o.getInt("port"), o.getString("user"),
            o.optString("password", ""), o.getString("fp"), o.optLong("savedAt", 0L),
            o.optString("key", ""), o.optString("pub", ""), o.optString("local", ""))
    }.getOrNull()

    fun delete(c: Context) { prefs(c).edit().clear().apply() }

    /** Heimnetz-Adresse setzen oder mit "" entfernen. */
    fun setLocalHost(c: Context, value: String): Boolean {
        val s = load(c) ?: return false
        save(c, s.host, s.port, s.user, s.password, s.hostFingerprint, s.privateKey, s.publicKey, value.trim())
        return true
    }

    /** Anmeldung mit App-Schlüssel, falls vorhanden, sonst mit gespeichertem Passwort. */
    fun authenticate(ssh: net.schmizz.sshj.SSHClient, s: Stored) {
        if (s.usesKey) SshKeys.authWithKey(ssh, s.user, s.privateKey, s.publicKey)
        else ssh.authPassword(s.user, s.password)
    }

    /** Im Scan direkt nach erfolgreichem authPassword aufgerufen. */
    fun afterLogin(activity: Activity, host: String, port: Int, user: String,
                   password: String, fingerprint: String) {
        if (!prefs(activity).getBoolean("pending_save", false)) return
        prefs(activity).edit().remove("pending_save").apply()
        // Einen vorhandenen App-Schlüssel für denselben Zugang nicht verwerfen.
        val prev = load(activity)?.takeIf { it.host == host && it.port == port && it.user == user && it.usesKey }
        val ok = runCatching {
            save(activity, host, port, user, password, fingerprint, prev?.privateKey ?: "", prev?.publicKey ?: "")
        }.isSuccess
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(tr(activity, "Hintergrund-Zugang", "Background access", "دەستگەیشتنی پاشبنەما"))
                .setMessage(if (ok) tr(activity,
                    "✅ Zugang für $user@$host verschlüsselt gespeichert.",
                    "✅ Access for $user@$host stored encrypted.",
                    "✅ دەستگەیشتن بۆ $user@$host بە شێوەی کۆدکراو پاشەکەوتکرا.")
                    else tr(activity, "⚠️ Speichern fehlgeschlagen.", "⚠️ Saving failed.", "⚠️ پاشەکەوتکردن سەرکەوتوو نەبوو."))
                .setPositiveButton(Lang.ok(activity), null).show()
        }
    }

    fun showSection(activity: Activity, anchor: View) {
        val parent = anchor.parent as? LinearLayout ?: return
        parent.findViewWithTag<View>("zana_ssh_vault")?.let { parent.removeView(it) }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; tag = "zana_ssh_vault"
            setBackgroundColor(Color.rgb(23, 33, 43)); setPadding(40, 30, 40, 30)
        }
        val title = TextView(activity).apply {
            text = tr(activity, "ZUGANG FÜR HINTERGRUNDMONITOR", "BACKGROUND MONITOR ACCESS", "دەستگەیشتن بۆ چاودێری پاشبنەما")
            setTextColor(Color.rgb(141, 155, 168)); textSize = 14f
        }
        val status = TextView(activity).apply { setTextColor(Color.WHITE); textSize = 13f; setPadding(0, 10, 0, 10) }
        val save = Button(activity); val del = Button(activity)
        fun refresh() {
            val s = load(activity)
            status.text = when {
                prefs(activity).getBoolean("pending_save", false) -> tr(activity,
                    "Wird beim nächsten erfolgreichen Scan gespeichert.",
                    "Will be saved on next successful scan.",
                    "لە پشکنینی سەرکەوتووی داهاتوو پاشەکەوت دەکرێت.")
                s != null -> tr(activity, "Gespeichert: ", "Stored: ", "پاشەکەوتکراو: ") + "${s.user}@${s.host}:${s.port}"
                else -> tr(activity, "Nicht gespeichert.", "Not stored.", "پاشەکەوت نەکراوە.")
            }
            save.text = tr(activity, "BEIM NÄCHSTEN SCAN SPEICHERN", "SAVE ON NEXT SCAN", "لە پشکنینی داهاتوو پاشەکەوت بکە")
            del.text = tr(activity, "GESPEICHERTEN ZUGANG LÖSCHEN", "DELETE STORED ACCESS", "سڕینەوەی دەستگەیشتنی پاشەکەوتکراو")
            del.isEnabled = s != null
        }
        save.setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle(tr(activity, "Zugang speichern?", "Store access?", "دەستگەیشتن پاشەکەوت بکرێت؟"))
                .setMessage(tr(activity,
                    "Benutzer und Passwort des nächsten erfolgreichen Scans werden verschlüsselt auf diesem Gerät gespeichert, damit der Hintergrundmonitor per SSH prüfen kann. Am Server wird nichts geändert.",
                    "User and password of the next successful scan are stored encrypted on this device so the background monitor can check via SSH. Nothing is changed on the server.",
                    "بەکارهێنەر و وشەی نهێنی پشکنینی سەرکەوتووی داهاتوو بە کۆدکراوی لەسەر ئەم ئامێرە پاشەکەوت دەکرێن. هیچ شتێک لەسەر سێرڤەر ناگۆڕدرێت."))
                .setNegativeButton(tr(activity, "ABBRECHEN", "CANCEL", "هەڵوەشاندنەوە"), null)
                .setPositiveButton(tr(activity, "JA", "YES", "بەڵێ")) { _, _ ->
                    prefs(activity).edit().putBoolean("pending_save", true).apply(); refresh()
                }.show()
        }
        del.setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle(tr(activity, "Zugang löschen?", "Delete access?", "دەستگەیشتن بسڕدرێتەوە؟"))
                .setNegativeButton(tr(activity, "ABBRECHEN", "CANCEL", "هەڵوەشاندنەوە"), null)
                .setPositiveButton(tr(activity, "LÖSCHEN", "DELETE", "سڕینەوە")) { _, _ -> delete(activity); refresh() }
                .show()
        }
        refresh()
        box.addView(title); box.addView(status); box.addView(save); box.addView(del)
        parent.addView(box, parent.indexOfChild(anchor))
    }
}
