package com.bubble.screentools.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Lightweight Wi-Fi / Cellular internet availability check used for Smart Network-Aware
 * Translation Routing (Online BYOR priority when connected, instant Offline skip when disconnected).
 */
object NetworkStatusHelper {

    fun isNetworkConnected(context: Context?): Boolean {
        val ctx = context?.applicationContext ?: return false
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            hasTransport && hasInternet
        }.getOrDefault(false)
    }
}
