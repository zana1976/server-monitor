package com.example.zanaservermonitor

import android.app.Application
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class ZanaMonitorApplication : Application() {

    companion object {

        private const val LOG_TAG =
            "ZANA_APP"

        private const val PERIODIC_WORK_NAME =
            "zana_server_background_monitor"
    }

    override fun onCreate() {
        super.onCreate()

        Log.i(
            LOG_TAG,
            "Application gestartet"
        )

        /*
         * Nur EINEN dauerhaften Hintergrundmonitor
         * registrieren.
         *
         * MainActivity prüft den Server beim Öffnen
         * bereits selbst sofort.
         */
        schedulePeriodicMonitoring()
    }

    private fun schedulePeriodicMonitoring() {

        Log.i(
            LOG_TAG,
            "Pruefe periodischen ServerMonitorWorker"
        )

        val periodicRequest =
            PeriodicWorkRequestBuilder<ServerMonitorWorker>(
                15,
                TimeUnit.MINUTES
            )
                .build()

        WorkManager
            .getInstance(this)
            .enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,

                /*
                 * KEEP ist hier bewusst gewählt.
                 *
                 * Existiert der periodische Monitor bereits,
                 * bleibt exakt dieser Auftrag erhalten.
                 * Ein erneuter App-Start ersetzt oder
                 * aktualisiert ihn nicht.
                 */
                ExistingPeriodicWorkPolicy.KEEP,

                periodicRequest
            )

        Log.i(
            LOG_TAG,
            "Periodischer ServerMonitorWorker vorhanden"
        )
    }
}