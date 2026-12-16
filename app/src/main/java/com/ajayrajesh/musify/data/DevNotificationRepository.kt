package com.ajayrajesh.musify.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.model.DevNotification
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Developer Broadcast Notification Center.
 *
 * To send a notification to all Musify users, simply edit `notifications.json` in the root
 * of `https://github.com/PbAjay/Musify` and add a new entry with a unique `id`.
 */
class DevNotificationRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("musify_dev_notifs", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun fetchNotifications(): List<DevNotification> = withContext(Dispatchers.IO) {
        val remote = runCatching {
            val req = Request.Builder()
                .url(NOTIFICATIONS_URL)
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string() ?: return@runCatching null
                val type = object : TypeToken<List<DevNotification>>() {}.type
                gson.fromJson<List<DevNotification>>(body, type)
            }
        }.getOrNull()

        if (!remote.isNullOrEmpty()) {
            prefs.edit().putString(KEY_CACHED, gson.toJson(remote)).apply()
            val latest = remote.first()
            val lastNotified = prefs.getString(KEY_LAST_NOTIFIED_ID, null)
            if (lastNotified != latest.id) {
                prefs.edit().putString(KEY_LAST_NOTIFIED_ID, latest.id).apply()
                postSystemNotification(latest)
            }
            remote
        } else {
            getCachedNotifications()
        }
    }

    fun getCachedNotifications(): List<DevNotification> {
        val json = prefs.getString(KEY_CACHED, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<DevNotification>>() {}.type
            gson.fromJson<List<DevNotification>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun hasUnread(list: List<DevNotification>): Boolean {
        val latest = list.firstOrNull() ?: return false
        return prefs.getString(KEY_LAST_SEEN_ID, null) != latest.id
    }

    fun markAllSeen(list: List<DevNotification>) {
        val latest = list.firstOrNull() ?: return
        prefs.edit().putString(KEY_LAST_SEEN_ID, latest.id).apply()
    }

    private fun postSystemNotification(item: DevNotification) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Musify Announcements",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Updates and messages from Musify by Ajay Rajesh"
                }
                nm.createNotificationChannel(channel)
            }
            val largeIcon = runCatching {
                BitmapFactory.decodeResource(context.resources, R.drawable.ic_musify_brand_logo)
            }.getOrNull()
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_musify_notification)
                .setColor(0xFF9327FF.toInt())
                .apply { if (largeIcon != null) setLargeIcon(largeIcon) }
                .setContentTitle(item.title)
                .setContentText(item.message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(item.message))
                .setAutoCancel(true)
                .build()
            nm.notify(item.id.hashCode(), notif)
        }
    }

    private companion object {
        const val NOTIFICATIONS_URL = "https://raw.githubusercontent.com/PbAjay/Musify/main/notifications.json"
        const val CHANNEL_ID = "musify_dev_broadcast"
        const val KEY_CACHED = "cached_notifs_json"
        const val KEY_LAST_SEEN_ID = "last_seen_notif_id"
        const val KEY_LAST_NOTIFIED_ID = "last_notified_id"
    }
}
