package com.example.zanaservermonitor

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.zanaservermonitor.TargetChecker.Category
import com.example.zanaservermonitor.TargetChecker.Level
import com.example.zanaservermonitor.TargetChecker.Status

/**
 * ZANA_MONITOR_ALERTS_V1
 * Gebündelte Push-Nachrichten: eine Nachricht für alle neuen Probleme eines
 * Prüflaufs und eine Entwarnung, wenn sie wieder in Ordnung sind.
 * Ein Problem muss mehrere Läufe hintereinander bestehen (gegen Fehlalarme).
 */
object MonitorAlerts {
    const val CHANNEL_ID = "serverwarnungen"
    private const val PREF = "zana_monitor_alerts_v1"
    private const val ID_PROBLEM = 4101
    private const val ID_RECOVERED = 4102

    private fun tr(c: Context, de: String, en: String, ckb: String) = Lang.pick(c, de, en, ckb)

    fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, tr(c, "Serverwarnungen", "Server alerts", "ئاگادارییەکانی سێرڤەر"), NotificationManager.IMPORTANCE_HIGH).apply {
                description = tr(c, "Warnungen über den Zustand des Servers", "Alerts about the state of the server", "ئاگاداری دەربارەی دۆخی سێرڤەر")
                enableVibration(true)
            }
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun confirmationsNeeded(s: Status, settings: MonitorSettings) = when (s.category) {
        Category.SERVER -> settings.offlineAfter
        Category.CERT -> 1
        else -> 2
    }

    fun process(c: Context, statuses: List<Status>, settings: MonitorSettings, serverName: String) {
        val p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val e = p.edit()
        val newProblems = mutableListOf<Status>()
        val recovered = mutableListOf<Status>()
        statuses.forEach { s ->
            val streakKey = "streak_${s.key}"
            val alertedKey = "alerted_${s.key}"
            when (s.level) {
                Level.UNKNOWN -> Unit // nichts ändern
                Level.OK -> {
                    e.putInt(streakKey, 0)
                    if (p.getBoolean(alertedKey, false)) {
                        e.putBoolean(alertedKey, false)
                        recovered += s
                    }
                }
                Level.WARN, Level.PROBLEM -> {
                    val streak = p.getInt(streakKey, 0) + 1
                    e.putInt(streakKey, streak)
                    if (s.notify && !p.getBoolean(alertedKey, false) && streak >= confirmationsNeeded(s, settings)) {
                        e.putBoolean(alertedKey, true)
                        newProblems += s
                    }
                }
            }
        }
        e.apply()
        if (!settings.notificationsEnabled) return
        if (newProblems.isNotEmpty()) {
            post(c, ID_PROBLEM,
                if (newProblems.size == 1) "⚠ ${newProblems[0].title}"
                else tr(c, "⚠ ${newProblems.size} Probleme auf $serverName", "⚠ ${newProblems.size} problems on $serverName", "⚠ ${newProblems.size} کێشە لە $serverName"),
                newProblems.map { "${it.title}: ${it.detail}" })
        }
        if (recovered.isNotEmpty()) {
            post(c, ID_RECOVERED,
                if (recovered.size == 1) tr(c, "✓ ${recovered[0].title} wieder in Ordnung", "✓ ${recovered[0].title} OK again", "✓ ${recovered[0].title} دووبارە باشە")
                else tr(c, "✓ ${recovered.size} Probleme behoben", "✓ ${recovered.size} problems resolved", "✓ ${recovered.size} کێشە چارەسەر بوون"),
                recovered.map { "${it.title}: ${it.detail}" })
        }
    }

    fun sendTest(c: Context) {
        post(c, 4199, tr(c, "Test-Benachrichtigung", "Test notification", "ئاگادارکردنەوەی تاقیکاری"),
            listOf(tr(c, "So sehen Meldungen des Server Monitors aus.", "This is how Server Monitor alerts look.", "ئاگادارکردنەوەکانی Server Monitor بەم شێوەیەن.")))
    }

    private fun post(c: Context, id: Int, title: String, lines: List<String>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(c)
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, MonitorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val style = NotificationCompat.InboxStyle()
        lines.take(6).forEach { style.addLine(it) }
        if (lines.size > 6) style.setSummaryText("+${lines.size - 6}")
        val n = NotificationCompat.Builder(c, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull().orEmpty())
            .setStyle(style)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { NotificationManagerCompat.from(c).notify(id, n) }
    }
}
