package com.ajayrajesh.musify.data

import android.content.Context
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.UserSettings
import com.ajayrajesh.musify.model.upgradeArtworkUrl
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.InstanceCreator
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken

/**
 * Hardware-backed AES-256-GCM encrypted local vault for all Musify data.
 * Transparently migrates legacy v1.3.x plaintext entries to AES-256-GCM on first launch.
 */
class LocalStorage(context: Context) {

    private val prefs = context.getSharedPreferences("musify_local_store_v1", Context.MODE_PRIVATE)
    private val lyricsPrefs = context.getSharedPreferences("musify_lyrics_vault_v1", Context.MODE_PRIVATE)

    /**
     * Gson cannot call Kotlin constructors that have required parameters, so it falls back to
     * Unsafe allocation and silently leaves every field missing from old JSON as null (ignoring the
     * Kotlin default values). A Song saved before `localUri` existed then crashed the app with an
     * NPE the moment it was played. These creators hand Gson a fully-defaulted instance to fill in,
     * so fields absent from old saves keep their Kotlin defaults.
     */
    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(Song::class.java, InstanceCreator<Song> { blankSong() })
        .registerTypeAdapter(
            ListeningRecord::class.java,
            InstanceCreator<ListeningRecord> { ListeningRecord(song = blankSong()) }
        )
        .registerTypeAdapter(
            Playlist::class.java,
            InstanceCreator<Playlist> { Playlist(name = "") }
        )
        .registerTypeAdapter(
            DownloadedTrack::class.java,
            InstanceCreator<DownloadedTrack> {
                DownloadedTrack(
                    song = blankSong(),
                    quality = AudioQuality.HIGH,
                    qualityLabel = "",
                    audioCodec = "",
                    bitrateKbps = 0,
                    fileSizeBytes = 0L,
                    mediaStoreUri = "",
                    fileName = ""
                )
            }
        )
        .create()

    init {
        migratePlaintextEntriesIfNeeded()
    }

    private fun readDecrypted(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        return MusifyVaultCrypto.decryptString(raw).takeIf { it.isNotBlank() }
    }

    private fun writeEncrypted(key: String, plainJson: String) {
        val enc = MusifyVaultCrypto.encryptString(plainJson)
        prefs.edit().putString(key, enc).apply()
    }

    private fun migratePlaintextEntriesIfNeeded() {
        val keys = listOf(KEY_LIKED, KEY_DOWNLOADS, KEY_PLAYLISTS, KEY_HISTORY, KEY_SEARCHES, KEY_SETTINGS, KEY_ONBOARDING)
        val editor = prefs.edit()
        var changed = false
        for (k in keys) {
            val raw = prefs.getString(k, null)
            if (!raw.isNullOrBlank() && !MusifyVaultCrypto.isEncryptedPayload(raw)) {
                editor.putString(k, MusifyVaultCrypto.encryptString(raw))
                changed = true
            }
        }
        if (changed) editor.apply()
    }

    fun isVaultEncrypted(): Boolean {
        val sample = prefs.getString(KEY_SETTINGS, null)
            ?: prefs.getString(KEY_HISTORY, null)
            ?: prefs.getString(KEY_PLAYLISTS, null)
        return sample == null || MusifyVaultCrypto.isEncryptedPayload(sample)
    }

    private fun Song.withUpgradedArt(): Song {
        val upgraded = upgradeArtworkUrl(thumbnailUrl, 1200)
        return if (upgraded == thumbnailUrl) this else copy(thumbnailUrl = upgraded)
    }

    fun getLikedSongs(): List<Song> {
        val json = readDecrypted(KEY_LIKED) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<Song>>() {}.type
            (gson.fromJson<List<Song>>(json, type) ?: emptyList()).map { it.withUpgradedArt() }
        }.getOrDefault(emptyList())
    }

    fun saveLikedSongs(songs: List<Song>) {
        writeEncrypted(KEY_LIKED, gson.toJson(songs))
    }

    fun getDownloadedTracks(): List<DownloadedTrack> {
        val json = readDecrypted(KEY_DOWNLOADS) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<DownloadedTrack>>() {}.type
            (gson.fromJson<List<DownloadedTrack>>(json, type) ?: emptyList()).map { it.copy(song = it.song.withUpgradedArt()) }
        }.getOrDefault(emptyList())
    }

    fun saveDownloadedTracks(tracks: List<DownloadedTrack>) {
        writeEncrypted(KEY_DOWNLOADS, gson.toJson(tracks))
    }

    fun getPlaylists(): List<Playlist> {
        val json = readDecrypted(KEY_PLAYLISTS) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<Playlist>>() {}.type
            (gson.fromJson<List<Playlist>>(json, type) ?: emptyList()).map { pl -> pl.copy(songs = pl.songs.map { it.withUpgradedArt() }) }
        }.getOrDefault(emptyList())
    }

    fun savePlaylists(playlists: List<Playlist>) {
        writeEncrypted(KEY_PLAYLISTS, gson.toJson(playlists))
    }

    fun getHistory(): List<ListeningRecord> {
        val json = readDecrypted(KEY_HISTORY) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<ListeningRecord>>() {}.type
            (gson.fromJson<List<ListeningRecord>>(json, type) ?: emptyList()).map { rec -> rec.copy(song = rec.song.withUpgradedArt()) }
        }.getOrDefault(emptyList())
    }

    fun saveHistory(records: List<ListeningRecord>) {
        val trimmed = records.take(600)
        writeEncrypted(KEY_HISTORY, gson.toJson(trimmed))
    }

    fun getRecentSearches(): List<String> {
        val json = readDecrypted(KEY_SEARCHES) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson<List<String>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun saveRecentSearches(searches: List<String>) {
        writeEncrypted(KEY_SEARCHES, gson.toJson(searches.take(15)))
    }

    fun getCachedLyrics(songId: String): LyricsData? {
        if (songId.isBlank()) return null
        val raw = lyricsPrefs.getString("lyr_$songId", null) ?: return null
        val json = MusifyVaultCrypto.decryptString(raw)
        if (json.isBlank()) return null
        return runCatching { gson.fromJson(json, LyricsData::class.java) }.getOrNull()
    }

    fun saveCachedLyrics(songId: String, lyrics: LyricsData) {
        if (songId.isBlank()) return
        val enc = MusifyVaultCrypto.encryptString(gson.toJson(lyrics))
        lyricsPrefs.edit().putString("lyr_$songId", enc).apply()
    }

    fun getOnboardingPreferences(): OnboardingPreferences {
        val json = readDecrypted(KEY_ONBOARDING)
        if (json == null) {
            val isExistingUser = getHistory().isNotEmpty() || getLikedSongs().isNotEmpty()
            return OnboardingPreferences(completed = isExistingUser)
        }
        return runCatching {
            gson.fromJson(json, OnboardingPreferences::class.java) ?: OnboardingPreferences()
        }.getOrDefault(OnboardingPreferences())
    }

    fun saveOnboardingPreferences(onboarding: OnboardingPreferences) {
        writeEncrypted(KEY_ONBOARDING, gson.toJson(onboarding))
    }

    fun getSettings(): UserSettings {
        val json = readDecrypted(KEY_SETTINGS) ?: return UserSettings()
        return runCatching {
            val obj = JsonParser.parseString(json).asJsonObject
            fun str(key: String, def: String) = obj.get(key)?.takeIf { !it.isJsonNull }?.asString ?: def
            fun bool(key: String, def: Boolean) = obj.get(key)?.takeIf { !it.isJsonNull }?.asBoolean ?: def
            fun intVal(key: String, def: Int) = obj.get(key)?.takeIf { !it.isJsonNull }?.asInt ?: def

            val wifiQ = runCatching { AudioQuality.valueOf(str("wifiQuality", "")) }
                .getOrDefault(AudioQuality.LOSSLESS_DAC)
            val cellQ = runCatching { AudioQuality.valueOf(str("cellularQuality", "")) }
                .getOrDefault(AudioQuality.HIGH)
            val dspMode = runCatching { SpatialAudioMode.valueOf(str("spatialAudioMode", "")) }
                .getOrDefault(SpatialAudioMode.MUSIFY_AI)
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
                enhancerLevel = enhancer,
                crossfadeSeconds = intVal("crossfadeSeconds", 3).coerceIn(0, 10),
                encryptedVaultDownloads = bool("encryptedVaultDownloads", true),
                vaultPinHash = str("vaultPinHash", "")
            )
        }.getOrDefault(UserSettings())
    }

    fun saveSettings(settings: UserSettings) {
        writeEncrypted(KEY_SETTINGS, gson.toJson(settings))
    }

    fun clearHistoryAndAiData() {
        prefs.edit()
            .remove(KEY_HISTORY)
            .remove(KEY_SEARCHES)
            .apply()
    }

    data class LibraryBackupPayload(
        val likedSongs: List<Song> = emptyList(),
        val playlists: List<Playlist> = emptyList(),
        val history: List<ListeningRecord> = emptyList(),
        val recentSearches: List<String> = emptyList()
    )

    fun exportLibraryBackupJson(): String {
        val payload = LibraryBackupPayload(
            likedSongs = getLikedSongs(),
            playlists = getPlaylists(),
            history = getHistory(),
            recentSearches = getRecentSearches()
        )
        return gson.toJson(payload)
    }

    fun importLibraryBackupJson(plainJson: String): Boolean {
        return runCatching {
            val payload = gson.fromJson(plainJson, LibraryBackupPayload::class.java) ?: return false
            if (payload.likedSongs.isNotEmpty()) {
                val merged = (payload.likedSongs + getLikedSongs()).distinctBy { it.id }
                saveLikedSongs(merged)
            }
            if (payload.playlists.isNotEmpty()) {
                val merged = (payload.playlists + getPlaylists()).distinctBy { it.id }
                savePlaylists(merged)
            }
            if (payload.history.isNotEmpty()) {
                val merged = (payload.history + getHistory()).sortedByDescending { it.playedAt }.take(600)
                saveHistory(merged)
            }
            if (payload.recentSearches.isNotEmpty()) {
                val merged = (payload.recentSearches + getRecentSearches()).distinct().take(15)
                saveRecentSearches(merged)
            }
            true
        }.getOrDefault(false)
    }

    companion object {
        private fun blankSong() = Song(id = "", title = "", artist = "")

        private const val KEY_LIKED = "liked_songs"
        private const val KEY_DOWNLOADS = "downloaded_tracks_v1"
        private const val KEY_PLAYLISTS = "playlists"
        private const val KEY_HISTORY = "listening_history"
        private const val KEY_SEARCHES = "recent_searches"
        private const val KEY_SETTINGS = "user_settings"
        private const val KEY_ONBOARDING = "user_onboarding_v1"
    }
}
