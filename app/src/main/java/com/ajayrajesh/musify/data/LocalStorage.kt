package com.ajayrajesh.musify.data

import android.content.Context
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.UserSettings
import com.google.gson.Gson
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
        // Keep last 400 listening events for responsive on-device AI analysis
        val trimmed = records.take(400)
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

    fun getSettings(): UserSettings {
        val json = prefs.getString(KEY_SETTINGS, null) ?: return UserSettings()
        return runCatching {
            gson.fromJson(json, UserSettings::class.java) ?: UserSettings()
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
        private const val KEY_PLAYLISTS = "playlists"
        private const val KEY_HISTORY = "listening_history"
        private const val KEY_SEARCHES = "recent_searches"
        private const val KEY_SETTINGS = "user_settings"
    }
}
