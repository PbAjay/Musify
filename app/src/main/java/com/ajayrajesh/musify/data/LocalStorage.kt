package com.ajayrajesh.musify.data

import android.content.Context
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.UserSettings
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken

class LocalStorage(context: Context) {

    private val prefs = context.getSharedPreferences("musify_local_store_v1", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun getLikedSongs(): List<Song> {
        val json = prefs.getString(KEY_LIKED, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<Song>>() {}.type
            gson.fromJson<List<Song>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveLikedSongs(songs: List<Song>) {
        prefs.edit().putString(KEY_LIKED, gson.toJson(songs)).apply()
    }

    fun getDownloadedTracks(): List<DownloadedTrack> {
        val json = prefs.getString(KEY_DOWNLOADS, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<DownloadedTrack>>() {}.type
            gson.fromJson<List<DownloadedTrack>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveDownloadedTracks(tracks: List<DownloadedTrack>) {
        prefs.edit().putString(KEY_DOWNLOADS, gson.toJson(tracks)).apply()
    }

    fun getPlaylists(): List<Playlist> {
        val json = prefs.getString(KEY_PLAYLISTS, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<Playlist>>() {}.type
            gson.fromJson<List<Playlist>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun savePlaylists(playlists: List<Playlist>) {
        prefs.edit().putString(KEY_PLAYLISTS, gson.toJson(playlists)).apply()
    }

    fun getHistory(): List<ListeningRecord> {
        val json = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<ListeningRecord>>() {}.type
            gson.fromJson<List<ListeningRecord>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveHistory(records: List<ListeningRecord>) {
        val trimmed = records.take(600)
        prefs.edit().putString(KEY_HISTORY, gson.toJson(trimmed)).apply()
    }

    fun getRecentSearches(): List<String> {
        val json = prefs.getString(KEY_SEARCHES, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson<List<String>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveRecentSearches(searches: List<String>) {
        prefs.edit().putString(KEY_SEARCHES, gson.toJson(searches.take(15))).apply()
    }

    fun getOnboardingPreferences(): OnboardingPreferences {
        val json = prefs.getString(KEY_ONBOARDING, null)
        if (json == null) {
            val isExistingUser = getHistory().isNotEmpty() || getLikedSongs().isNotEmpty()
            return OnboardingPreferences(completed = isExistingUser)
        }
        return runCatching {
            gson.fromJson(json, OnboardingPreferences::class.java) ?: OnboardingPreferences()
        }.getOrDefault(OnboardingPreferences())
    }

    fun saveOnboardingPreferences(onboarding: OnboardingPreferences) {
        prefs.edit().putString(KEY_ONBOARDING, gson.toJson(onboarding)).apply()
    }

    fun getSettings(): UserSettings {
        val json = prefs.getString(KEY_SETTINGS, null) ?: return UserSettings()
        return runCatching {
            val obj = JsonParser.parseString(json).asJsonObject
            fun str(key: String, def: String) = obj.get(key)?.takeIf { !it.isJsonNull }?.asString ?: def
            fun bool(key: String, def: Boolean) = obj.get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: def

            val wifiQ = runCatching { AudioQuality.valueOf(str("wifiQuality", "")) }
                .getOrDefault(AudioQuality.LOSSLESS_DAC)
            val cellQ = runCatching { AudioQuality.valueOf(str("cellularQuality", "")) }
                .getOrDefault(AudioQuality.HIGH)
            val dspMode = runCatching { SpatialAudioMode.valueOf(str("spatialAudioMode", "")) }
                .getOrDefault(SpatialAudioMode.FLAC_DAC_24BIT)
            val enhancer = runCatching { EnhancerLevel.valueOf(str("enhancerLevel", "")) }
                .getOrDefault(EnhancerLevel.X10)

            UserSettings(
                listenerName = str("listenerName", "Listener"),
                gmailProfile = str("gmailProfile", ""),
                youtubeApiKey = str("youtubeApiKey", ""),
                wifiQuality = wifiQ,
                cellularQuality = cellQ,
                autoAdjustQuality = bool("autoAdjustQuality", true),
                dataSaverMode = bool("dataSaverMode", false),
                privateSession = bool("privateSession", false),
                normalizeVolume = bool("normalizeVolume", true),
                gaplessPlayback = bool("gaplessPlayback", true),
                autoQueueRecommendations = bool("autoQueueRecommendations", true),
                personalAiEnabled = bool("personalAiEnabled", true),
                spatialAudioMode = dspMode,
                dacHighRes24BitEnabled = bool("dacHighRes24BitEnabled", true),
                enhancerLevel = enhancer
            )
        }.getOrDefault(UserSettings())
    }

    fun saveSettings(settings: UserSettings) {
        prefs.edit().putString(KEY_SETTINGS, gson.toJson(settings)).apply()
    }

    fun clearHistoryAndAiData() {
        prefs.edit()
            .remove(KEY_HISTORY)
            .remove(KEY_SEARCHES)
            .apply()
    }

    companion object {
        private const val KEY_LIKED = "liked_songs"
        private const val KEY_DOWNLOADS = "downloaded_tracks_v1"
        private const val KEY_PLAYLISTS = "playlists"
        private const val KEY_HISTORY = "listening_history"
        private const val KEY_SEARCHES = "recent_searches"
        private const val KEY_SETTINGS = "user_settings"
        private const val KEY_ONBOARDING = "user_onboarding_v1"
    }
}
