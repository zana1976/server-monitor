package com.example.zanaservermonitor

import android.content.Context
import java.util.Locale

/**
 * ZANA_LANG_V1: Ein Text in genau der gewählten App-Sprache (de / en / ckb).
 * Jeder sichtbare Text im Code geht hierüber – Sorani fällt nie auf Englisch oder Deutsch zurück.
 */
object Lang {
    fun pick(c: Context, de: String, en: String, ckb: String): String =
        when (AppLanguageSettings.getSelectedLanguage(c)) {
            AppLanguageSettings.ENGLISH -> en
            AppLanguageSettings.SORANI -> ckb
            else -> de
        }

    /** Fehler verständlich in der gewählten Sprache – nie die englische Systemmeldung. */
    fun error(c: Context, e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.toList()
        return when {
            chain.any { it is net.schmizz.sshj.transport.TransportException && it.message?.contains("verif", true) == true } ->
                errorName(c, "HostKeyChanged")
            else -> errorName(c, chain.firstOrNull { errorName(c, it.javaClass.simpleName, null) != null }?.javaClass?.simpleName ?: e.javaClass.simpleName)
        }
    }

    /** Übersetzt einen gespeicherten Fehlernamen (Klassenname); unbekannt → allgemeiner Text. */
    fun errorName(c: Context, name: String): String = errorName(c, name, null) ?: pick(c,
        "Unerwarteter Fehler. Bitte erneut versuchen.",
        "Unexpected error. Please try again.",
        "هەڵەیەکی چاوەڕواننەکراو. تکایە دووبارە هەوڵ بدەرەوە.")

    private fun errorName(c: Context, name: String, fallback: String?): String? = when (name) {
        "HostKeyChanged" -> pick(c, "Der Fingerabdruck des Servers hat sich geändert.", "The server fingerprint has changed.", "پەنجەمۆری سێرڤەر گۆڕاوە.")
        "UserAuthException" -> pick(c, "Anmeldung abgelehnt.", "Login rejected.", "چوونەژوورەوە ڕەتکرایەوە.")
        "UnknownHostException" -> pick(c, "Adresse nicht gefunden.", "Address not found.", "ناونیشان نەدۆزرایەوە.")
        "SocketTimeoutException", "TimeoutException", "InterruptedIOException" ->
            pick(c, "Zeitüberschreitung – keine Antwort.", "Timed out – no answer.", "کات بەسەرچوو – هیچ وەڵامێک نەهات.")
        "ConnectException", "NoRouteToHostException", "PortUnreachableException" ->
            pick(c, "Server nicht erreichbar.", "Server not reachable.", "سێرڤەر بەردەست نییە.")
        "SSLHandshakeException", "SSLException", "CertificateException" ->
            pick(c, "Sichere Verbindung fehlgeschlagen (Zertifikat).", "Secure connection failed (certificate).", "پەیوەندیی پارێزراو سەرکەوتوو نەبوو (بڕوانامە).")
        "ConnectionException", "TransportException", "SocketException", "EOFException" ->
            pick(c, "Verbindung unterbrochen.", "Connection interrupted.", "پەیوەندی پچڕا.")
        else -> fallback
    }

    fun dateTime(c: Context, ms: Long, dateStyle: Int = java.text.DateFormat.SHORT): String =
        java.text.DateFormat.getDateTimeInstance(dateStyle, java.text.DateFormat.SHORT, locale(c)).format(java.util.Date(ms))

    fun timeOnly(c: Context, ms: Long): String =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale(c)).format(java.util.Date(ms))

    fun ok(c: Context) = pick(c, "OK", "OK", "باشە")

    /** Zahlenformat der gewählten Sprache (Dezimalzeichen); Ziffern bleiben 0–9. */
    fun locale(c: Context): Locale = when (AppLanguageSettings.getSelectedLanguage(c)) {
        AppLanguageSettings.ENGLISH -> Locale.UK
        AppLanguageSettings.SORANI -> Locale.Builder().setLanguage("ckb").setExtension('u', "nu-latn").build()
        else -> Locale.GERMANY
    }
}
