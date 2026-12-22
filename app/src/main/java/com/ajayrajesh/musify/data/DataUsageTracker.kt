package com.ajayrajesh.musify.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Process
import com.ajayrajesh.musify.model.DataUsageSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DataUsageTracker(private val context: Context) {

    private val prefs = context.getSharedPreferences("musify_data_usage_v1", Context.MODE_PRIVATE)
    private val uid = Process.myUid()

    private var lastUidTotalBytes: Long = readCurrentUidBytes()
    private val sessionStartUidBytes: Long = lastUidTotalBytes

    @Synchronized
    fun sampleAndGetSnapshot(): DataUsageSnapshot {
        val nowUidBytes = readCurrentUidBytes()
        val delta = if (nowUidBytes > 0L && lastUidTotalBytes > 0L) {
            (nowUidBytes - lastUidTotalBytes).coerceAtLeast(0L)
        } else {
            0L
        }
        if (nowUidBytes > 0L) {
            lastUidTotalBytes = nowUidBytes
        }

        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val monthKey = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())

        val storedTodayKey = prefs.getString(KEY_TODAY_DATE, todayKey) ?: todayKey
        val storedMonthKey = prefs.getString(KEY_MONTH_DATE, monthKey) ?: monthKey

        var todayBytes = if (storedTodayKey == todayKey) prefs.getLong(KEY_TODAY_BYTES, 0L) else 0L
        var monthBytes = if (storedMonthKey == monthKey) prefs.getLong(KEY_MONTH_BYTES, 0L) else 0L
        var totalBytes = prefs.getLong(KEY_TOTAL_BYTES, 0L)
        var wifiBytes = prefs.getLong(KEY_WIFI_BYTES, 0L)
        var cellularBytes = prefs.getLong(KEY_CELLULAR_BYTES, 0L)
        val lastReset = prefs.getLong(KEY_LAST_RESET, System.currentTimeMillis())

        if (delta > 0L) {
            todayBytes += delta
            monthBytes += delta
            totalBytes += delta
            if (isOnWifi()) {
                wifiBytes += delta
            } else {
                cellularBytes += delta
            }

            prefs.edit()
                .putString(KEY_TODAY_DATE, todayKey)
                .putString(KEY_MONTH_DATE, monthKey)
                .putLong(KEY_TODAY_BYTES, todayBytes)
                .putLong(KEY_MONTH_BYTES, monthBytes)
                .putLong(KEY_TOTAL_BYTES, totalBytes)
                .putLong(KEY_WIFI_BYTES, wifiBytes)
                .putLong(KEY_CELLULAR_BYTES, cellularBytes)
                .putLong(KEY_LAST_RESET, lastReset)
                .apply()
        }

        val sessionBytes = (nowUidBytes - sessionStartUidBytes).coerceAtLeast(0L)
        return DataUsageSnapshot(
            todayBytes = todayBytes,
            monthBytes = monthBytes,
            totalBytes = totalBytes,
            wifiBytes = wifiBytes,
            cellularBytes = cellularBytes,
            sessionBytes = sessionBytes,
            lastResetEpochMs = lastReset
        )
    }

    fun resetCounters(): DataUsageSnapshot {
        lastUidTotalBytes = readCurrentUidBytes()
        val now = System.currentTimeMillis()
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val monthKey = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
        prefs.edit()
            .putString(KEY_TODAY_DATE, todayKey)
            .putString(KEY_MONTH_DATE, monthKey)
            .putLong(KEY_TODAY_BYTES, 0L)
            .putLong(KEY_MONTH_BYTES, 0L)
            .putLong(KEY_TOTAL_BYTES, 0L)
            .putLong(KEY_WIFI_BYTES, 0L)
            .putLong(KEY_CELLULAR_BYTES, 0L)
            .putLong(KEY_LAST_RESET, now)
            .apply()
        return DataUsageSnapshot(lastResetEpochMs = now)
    }

    fun isOnWifi(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(false)
    }

    private fun readCurrentUidBytes(): Long {
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        val safeRx = if (rx == TrafficStats.UNSUPPORTED.toLong()) 0L else rx.coerceAtLeast(0L)
        val safeTx = if (tx == TrafficStats.UNSUPPORTED.toLong()) 0L else tx.coerceAtLeast(0L)
        return safeRx + safeTx
    }

    companion object {
        private const val KEY_TODAY_DATE = "today_date"
        private const val KEY_MONTH_DATE = "month_date"
        private const val KEY_TODAY_BYTES = "today_bytes"
        private const val KEY_MONTH_BYTES = "month_bytes"
        private const val KEY_TOTAL_BYTES = "total_bytes"
        private const val KEY_WIFI_BYTES = "wifi_bytes"
        private const val KEY_CELLULAR_BYTES = "cellular_bytes"
        private const val KEY_LAST_RESET = "last_reset"

        fun formatBytes(bytes: Long): String {
            return when {
                bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
                bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }
    }
}
