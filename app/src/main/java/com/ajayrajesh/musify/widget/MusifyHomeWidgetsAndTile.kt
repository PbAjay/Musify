package com.ajayrajesh.musify.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/**
 * Clean-room Home-Screen Widgets & Song Recognizer Quick Settings Tile for Musify v1.6.0.
 *
 * - Uses built-in Android SDK `AppWidgetProvider` + `TileService` so zero extra Gradle
 *   dependencies or Glance version pins are required.
 * - Uses Android's built-in `android.R.layout.simple_list_item_2` fallback layout so this file
 *   compiles cleanly even before custom XML widget layouts are added to `res/layout/`.
 * - 100% local SharedPreferences state; zero network calls or personal telemetry.
 */
data class MusifyWidgetSnapshot(
    val trackTitle: String = "Nothing Playing",
    val artistName: String = "Tap to open Musify",
    val isPlaying: Boolean = false,
    val weeklyMinutes: Long = 0L,
    val streakDays: Int = 0,
    val topArtist: String = "Musify"
)

object MusifyWidgetStateStore {
    private const val PREFS = "musify_widget_snapshot_v1"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_PLAYING = "playing"
    private const val KEY_WEEK_MIN = "week_min"
    private const val KEY_STREAK = "streak"
    private const val KEY_TOP_ARTIST = "top_artist"

    const val ACTION_OPEN_RECOGNIZER = "com.ajayrajesh.musify.ACTION_OPEN_RECOGNIZER"
    const val ACTION_OPEN_NOW_PLAYING = "com.ajayrajesh.musify.ACTION_OPEN_NOW_PLAYING"

    fun saveAndRefresh(context: Context, snapshot: MusifyWidgetSnapshot) {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        sp.edit()
            .putString(KEY_TITLE, snapshot.trackTitle)
            .putString(KEY_ARTIST, snapshot.artistName)
            .putBoolean(KEY_PLAYING, snapshot.isPlaying)
            .putLong(KEY_WEEK_MIN, snapshot.weeklyMinutes.coerceAtLeast(0L))
            .putInt(KEY_STREAK, snapshot.streakDays.coerceAtLeast(0))
            .putString(KEY_TOP_ARTIST, snapshot.topArtist)
            .apply()
        requestAllWidgetsUpdate(context.applicationContext)
    }

    fun read(context: Context): MusifyWidgetSnapshot {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return MusifyWidgetSnapshot(
            trackTitle = sp.getString(KEY_TITLE, "Nothing Playing") ?: "Nothing Playing",
            artistName = sp.getString(KEY_ARTIST, "Tap to open Musify") ?: "Tap to open Musify",
            isPlaying = sp.getBoolean(KEY_PLAYING, false),
            weeklyMinutes = sp.getLong(KEY_WEEK_MIN, 0L),
            streakDays = sp.getInt(KEY_STREAK, 0),
            topArtist = sp.getString(KEY_TOP_ARTIST, "Musify") ?: "Musify"
        )
    }

    fun requestAllWidgetsUpdate(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        for (cls in listOf(MusifyNowPlayingWidgetProvider::class.java, MusifyInsightsWidgetProvider::class.java)) {
            val ids = mgr.getAppWidgetIds(ComponentName(context, cls))
            if (ids.isNotEmpty()) {
                val intent = Intent(context, cls).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(intent)
            }
        }
    }

    internal fun launchAppPendingIntent(context: Context, actionName: String, requestCode: Int): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            action = actionName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } ?: return null
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, requestCode, launch, flags)
    }
}

class MusifyNowPlayingWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val snap = MusifyWidgetStateStore.read(context)
        val statusIcon = if (snap.isPlaying) "▶ " else "⏸ "
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, android.R.layout.simple_list_item_2)
            views.setTextViewText(android.R.id.text1, "$statusIcon${snap.trackTitle}")
            views.setTextViewText(android.R.id.text2, snap.artistName)
            MusifyWidgetStateStore.launchAppPendingIntent(context, MusifyWidgetStateStore.ACTION_OPEN_NOW_PLAYING, 401)?.let { pi ->
                views.setOnClickPendingIntent(android.R.id.text1, pi)
                views.setOnClickPendingIntent(android.R.id.text2, pi)
            }
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}

class MusifyInsightsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val snap = MusifyWidgetStateStore.read(context)
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, android.R.layout.simple_list_item_2)
            views.setTextViewText(android.R.id.text1, "Musify • ${snap.weeklyMinutes} min this week")
            views.setTextViewText(android.R.id.text2, "Top: ${snap.topArtist} • Streak: ${snap.streakDays}d")
            MusifyWidgetStateStore.launchAppPendingIntent(context, MusifyWidgetStateStore.ACTION_OPEN_NOW_PLAYING, 402)?.let { pi ->
                views.setOnClickPendingIntent(android.R.id.text1, pi)
                views.setOnClickPendingIntent(android.R.id.text2, pi)
            }
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}

/**
 * Android Quick Settings Tile ("Recognize Song") that launches Musify directly into
 * Song Recognizer mode without any background listening.
 */
class MusifyRecognizerTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Recognize Song"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Musify"
            }
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            action = MusifyWidgetStateStore.ACTION_OPEN_RECOGNIZER
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                403,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(launch)
        }
    }
}
