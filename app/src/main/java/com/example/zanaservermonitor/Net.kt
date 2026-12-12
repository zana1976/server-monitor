package com.example.zanaservermonitor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** ZANA_PHONE_NET_V1: Hat das Handy gerade überhaupt ein Netz? Sonst kein „Server offline“-Fehlalarm. */
object Net {
    fun phoneOnline(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}
