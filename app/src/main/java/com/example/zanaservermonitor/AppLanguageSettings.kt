package com.example.zanaservermonitor

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * Zentrale App-Sprache. Technische Serverdaten werden nicht uebersetzt.
 *
 * Benutzt die AppCompat-Sprachverwaltung. Damit diese Klasse wirkt, muss
 * die App AppCompat verwenden und alle sichtbaren Texte als Android-
 * String-Ressourcen in de, en und ckb bereitstellen.
 */
object AppLanguageSettings {

    const val GERMAN = "de"
    const val ENGLISH = "en"
    const val SORANI = "ckb"

    private const val PREFS_NAME = "zana_app_language"
    private const val KEY_LANGUAGE = "selected_language"
    private const val DEFAULT_LANGUAGE = GERMAN

    val supportedLanguages: List<String> = listOf(GERMAN, ENGLISH, SORANI)

    /** Liefert die gespeicherte Auswahl, unabhaengig von der Systemsprache. */
    fun getSelectedLanguage(context: Context): String {
        val stored = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, DEFAULT_LANGUAGE)
        return normalize(stored)
    }

    /**
     * Speichert die Auswahl und wendet sie auf AppCompat-Activities an.
     * Muss auf dem Main-Thread aufgerufen werden.
     */
    fun setSelectedLanguage(context: Context, languageCode: String) {
        require(languageCode in supportedLanguages) {
            "Unsupported app language code: $languageCode"
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, languageCode)
            .apply()
        applySelectedLanguage(context)
    }

    /**
     * Einmal beim App-Start anwenden, bevor die Oberflaeche gezeigt wird.
     * Nicht bei jedem Activity-onResume erneut aufrufen.
     */
    fun applySelectedLanguage(context: Context) {
        val language = getSelectedLanguage(context)
        val desired = LocaleListCompat.forLanguageTags(language)
        if (AppCompatDelegate.getApplicationLocales() != desired) {
            AppCompatDelegate.setApplicationLocales(desired)
        }
    }

    /**
     * Fuer Hintergrunddienste: Liefert den gewaehlten Sprachcode.
     * Worker muessen ihre lokalisierten Resources separat mit einem
     * passenden Locale-Kontext laden; diese Funktion aendert keinen
     * globalen System-Locale.
     */
    fun getLanguageForNotifications(context: Context): String =
        getSelectedLanguage(context)

    private fun normalize(languageCode: String?): String =
        languageCode?.takeIf { it in supportedLanguages } ?: DEFAULT_LANGUAGE
}
