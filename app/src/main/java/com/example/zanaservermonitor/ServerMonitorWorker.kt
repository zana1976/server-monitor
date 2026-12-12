package com.example.zanaservermonitor

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Periodische Hintergrundprüfung (alle 15 Minuten, siehe ZanaMonitorApplication).
 * ZANA_MONITOR_RUNNER_V1: universell per SSH, Zana-API nur optional.
 */
class ServerMonitorWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        return try {
            MonitorRunner.runOnce(applicationContext, background = true)
            Result.success()
        } catch (e: Exception) {
            Log.w("ZanaMonitor", "Prüflauf fehlgeschlagen: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
            // Periodischer Auftrag bleibt bestehen.
            Result.success()
        }
    }
}
