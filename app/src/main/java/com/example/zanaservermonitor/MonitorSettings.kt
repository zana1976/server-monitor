package com.example.zanaservermonitor

import android.content.Context

/**
 * ZANA_MONITOR_SETTINGS_V1
 * Warnwerte und welche Meldungen kommen. Ersetzt WarningSettings/NotificationSettings.
 * Ob ein ausgewählter Container, Dienst, Ordner, eine Festplatte oder Webseite meldet,
 * steht direkt in der Auswahl (MonitorTargets.notify).
 */
data class MonitorSettings(
    val notificationsEnabled: Boolean = true,
    val diskWarn: Int = 85,
    val diskCritical: Int = 95,
    val tempWarn: Int = 80,
    val offlineAfter: Int = 3,
    val certDays: Int = 14,
    val notifyServer: Boolean = true,
    val notifySystem: Boolean = true,
    val notifySecurity: Boolean = true,
    val notifyBans: Boolean = false,
    val notifyCertificates: Boolean = true
) {
    companion object {
        private const val PREF = "zana_monitor_settings_v1"

        fun load(c: Context): MonitorSettings {
            val p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val d = MonitorSettings()
            return MonitorSettings(
                notificationsEnabled = p.getBoolean("enabled", d.notificationsEnabled),
                diskWarn = p.getInt("diskWarn", d.diskWarn).coerceIn(50, 99),
                diskCritical = p.getInt("diskCritical", d.diskCritical).coerceIn(51, 100),
                tempWarn = p.getInt("tempWarn", d.tempWarn).coerceIn(40, 110),
                offlineAfter = p.getInt("offlineAfter", d.offlineAfter).coerceIn(1, 10),
                certDays = p.getInt("certDays", d.certDays).coerceIn(1, 60),
                notifyServer = p.getBoolean("server", d.notifyServer),
                notifySystem = p.getBoolean("system", d.notifySystem),
                notifySecurity = p.getBoolean("security", d.notifySecurity),
                notifyBans = p.getBoolean("bans", d.notifyBans),
                notifyCertificates = p.getBoolean("certs", d.notifyCertificates)
            )
        }

        fun save(c: Context, s: MonitorSettings) {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", s.notificationsEnabled)
                .putInt("diskWarn", s.diskWarn).putInt("diskCritical", maxOf(s.diskCritical, s.diskWarn + 1))
                .putInt("tempWarn", s.tempWarn).putInt("offlineAfter", s.offlineAfter)
                .putInt("certDays", s.certDays)
                .putBoolean("server", s.notifyServer).putBoolean("system", s.notifySystem)
                .putBoolean("security", s.notifySecurity).putBoolean("bans", s.notifyBans)
                .putBoolean("certs", s.notifyCertificates)
                .apply()
        }
    }
}
