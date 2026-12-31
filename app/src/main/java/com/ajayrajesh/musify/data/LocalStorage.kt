package com.ajayrajesh.musify.data

import android.content.Context
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionQualityLevel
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

    private val appContext = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences("musify_local_store_v1", Context.MODE_PRIVATE)
    private val lyricsPrefs = appContext.getSharedPreferences("musify_lyrics_vault_v1", Context.MODE_PRIVATE)
    private val historyShadowFile = java.io.File(appContext.filesDir, "musify_history_shadow_v1.json")
    @Volatile private var lastHistoryDecryptFailed: Boolean = false

    /**
     * Gson cannot call Kotlin constructors that have required parameters, so it falls back to
     * Unsafe allocation and silently leaves every field missing from old JSON as null (ignoring the
     * Kotlin default values). A Song saved before `localUri` existed then crashed the app with an
     * NPE the moment it was played. These creators hand Gson a fully-defaulted instance to fill in,
     * so fields absent from old saves keep their Kotlin defaults.
     */
    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(Song::class.java, InstanceCreator<Song> { blankSong() })
        .registerTypeAdapter(LibraryBackupPayload::class.java, InstanceCreator<LibraryBackupPayload> { LibraryBackupPayload() })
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
        // An authentication failure must never crash app start-up (callers treat null as "use defaults"),
        // but the undecryptable blob is preserved once so a transient Keystore failure can't destroy
        // a recoverable library when defaults are written back.
        return MusifyVaultCrypto.decryptStringStrict(raw).fold(
            onSuccess = { it.takeIf { v -> v.isNotBlank() } },
            onFailure = {
                val backupKey = "unreadable_backup_$key"
                if (!prefs.contains(backupKey)) prefs.edit().putString(backupKey, raw).apply()
                null
            }
        )
    }

    private fun writeEncrypted(key: String, plainJson: String, syncCommit: Boolean = false): Boolean {
        val enc = MusifyVaultCrypto.encryptStringStrict(plainJson).getOrNull() ?: return false
        val editor = prefs.edit().putString(key, enc)
        if (syncCommit) editor.commit() else editor.apply()
        return true
    }

    private fun writeShadowFileAtomic(file: java.io.File, json: String) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun readShadowFile(file: java.io.File): String? {
        return runCatching {
            if (file.exists() && file.length() in 2L..(4L * 1024L * 1024L)) {
                file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
    }

    private fun migratePlaintextEntriesIfNeeded() {
        val keys = listOf(KEY_LIKED, KEY_DOWNLOADS, KEY_PLAYLISTS, KEY_HISTORY, KEY_SEARCHES, KEY_SETTINGS, KEY_ONBOARDING)
        val editor = prefs.edit()
        var changed = false
        for (k in keys) {
            val raw = prefs.getString(k, null)
            if (!raw.isNullOrBlank() && !MusifyVaultCrypto.isEncryptedPayload(raw)) {
                val enc = MusifyVaultCrypto.encryptStringStrict(raw).getOrNull()
                if (enc != null) {
                    editor.putString(k, enc)
                    changed = true
                }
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

    @Synchronized
    fun saveLikedSongs(songs: List<Song>) {
        writeEncrypted(KEY_LIKED, gson.toJson(songs.distinctBy { it.id }))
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

    @Synchronized
    fun savePlaylists(playlists: List<Playlist>) {
        val deduped = playlists.distinctBy { it.id }.map { pl -> pl.copy(songs = pl.songs.distinctBy { it.id }) }
        writeEncrypted(KEY_PLAYLISTS, gson.toJson(deduped))
    }

    @Synchronized
    fun getHistory(): List<ListeningRecord> {
        val rawStored = prefs.getString(KEY_HISTORY, null)
        val decrypted = readDecrypted(KEY_HISTORY)
        if (rawStored != null && decrypted == null) {
            lastHistoryDecryptFailed = true
        } else if (decrypted != null) {
            lastHistoryDecryptFailed = false
        }
        val json = decrypted ?: readShadowFile(historyShadowFile) ?: return emptyList()
        val parsed = runCatching {
            val type = object : TypeToken<List<ListeningRecord>>() {}.type
            (gson.fromJson<List<ListeningRecord>>(json, type) ?: emptyList())
                .filter { it.song.id.isNotBlank() }
                .map { rec -> rec.copy(song = rec.song.withUpgradedArt()) }
        }.getOrDefault(emptyList())
        // Keep shadow file warm whenever encrypted vault reads cleanly
        if (decrypted != null && parsed.isNotEmpty() && !historyShadowFile.exists()) {
            writeShadowFileAtomic(historyShadowFile, json)
        }
        return parsed
    }

    @Synchronized
    fun saveHistory(records: List<ListeningRecord>) {
        // Guard: if Keystore transiently failed on startup, merge with shadow history so we NEVER wipe past taste data!
        val base = if (lastHistoryDecryptFailed) {
            val recovered = readShadowFile(historyShadowFile)?.let { json ->
                runCatching {
                    val type = object : TypeToken<List<ListeningRecord>>() {}.type
                    gson.fromJson<List<ListeningRecord>>(json, type) ?: emptyList()
                }.getOrDefault(emptyList())
            }.orEmpty()
            (records + recovered)
                .sortedByDescending { it.playedAt }
                .distinctBy { "${it.song.id}_${it.playedAt / 5_000L}" }
        } else {
            records
        }
        val trimmed = base.take(600)
        val json = gson.toJson(trimmed)
        // Always write private app-sandbox shadow file first, then commit to encrypted SharedPreferences
        writeShadowFileAtomic(historyShadowFile, json)
        if (writeEncrypted(KEY_HISTORY, json, syncCommit = true)) {
            lastHistoryDecryptFailed = false
        }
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
        val json = MusifyVaultCrypto.decryptStringStrict(raw).getOrNull() ?: return null // cache: miss, not crash
        if (json.isBlank()) return null
        return runCatching { gson.fromJson(json, LyricsData::class.java) }.getOrNull()
    }

    fun saveCachedLyrics(songId: String, lyrics: LyricsData) {
        if (songId.isBlank()) return
        val enc = MusifyVaultCrypto.encryptStringStrict(gson.toJson(lyrics)).getOrNull() ?: return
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
                crossfadeSeconds = intVal("crossfadeSeconds", 5).coerceIn(0, 10),
                encryptedVaultDownloads = bool("encryptedVaultDownloads", true),
                vaultPinHash = str("vaultPinHash", ""),
                reconstructionQuality = runCatching {
                    ReconstructionQualityLevel.valueOf(str("reconstructionQuality", ""))
                }.getOrDefault(ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS)
            )
        }.getOrDefault(UserSettings())
    }

    fun saveSettings(settings: UserSettings) {
        writeEncrypted(KEY_SETTINGS, gson.toJson(settings), syncCommit = true)
    }

    fun clearHistoryAndAiData() {
        lastHistoryDecryptFailed = false
        runCatching { historyShadowFile.delete() }
        prefs.edit()
            .remove(KEY_HISTORY)
            .remove(KEY_SEARCHES)
            .commit()
    }

    enum class BackupImportStrategy {
        REPLACE,
        MERGE
    }

    data class LibraryBackupPayload(
        val backupId: String = java.util.UUID.randomUUID().toString(),
        val schemaVersion: Int = 2,
        val createdAt: Long = System.currentTimeMillis(),
        val likedSongs: List<Song> = emptyList(),
        val playlists: List<Playlist> = emptyList(),
        val history: List<ListeningRecord> = emptyList(),
        val recentSearches: List<String> = emptyList(),
        val deletedLikedSongIds: Set<String> = emptySet(),
        val deletedPlaylistIds: Set<String> = emptySet()
    )

    fun recordLikedSongDeletion(songId: String) {
        if (songId.isBlank()) return
        val updated = getDeletedLikedSongIds() + songId
        writeEncrypted(KEY_DELETED_LIKED, gson.toJson(updated))
    }

    fun recordPlaylistDeletion(playlistId: String) {
        if (playlistId.isBlank()) return
        val updated = getDeletedPlaylistIds() + playlistId
        writeEncrypted(KEY_DELETED_PLAYLISTS, gson.toJson(updated))
    }

    fun getDeletedLikedSongIds(): Set<String> {
        val json = readDecrypted(KEY_DELETED_LIKED) ?: return emptySet()
        return runCatching {
            val type = object : TypeToken<Set<String>>() {}.type
            gson.fromJson<Set<String>>(json, type) ?: emptySet()
        }.getOrDefault(emptySet())
    }

    fun getDeletedPlaylistIds(): Set<String> {
        val json = readDecrypted(KEY_DELETED_PLAYLISTS) ?: return emptySet()
        return runCatching {
            val type = object : TypeToken<Set<String>>() {}.type
            gson.fromJson<Set<String>>(json, type) ?: emptySet()
        }.getOrDefault(emptySet())
    }

    fun exportLibraryBackupJson(): String {
        val payload = LibraryBackupPayload(
            backupId = java.util.UUID.randomUUID().toString(),
            schemaVersion = 2,
            createdAt = System.currentTimeMillis(),
            likedSongs = getLikedSongs(),
            playlists = getPlaylists(),
            history = getHistory(),
            recentSearches = getRecentSearches(),
            deletedLikedSongIds = getDeletedLikedSongIds(),
            deletedPlaylistIds = getDeletedPlaylistIds()
        )
        return gson.toJson(payload)
    }

    fun importLibraryBackupJson(
        plainJson: String,
        strategy: BackupImportStrategy = BackupImportStrategy.MERGE
    ): Boolean {
        return runCatching {
            val payload = gson.fromJson(plainJson, LibraryBackupPayload::class.java) ?: return false
            val incomingDelLikes = payload.deletedLikedSongIds
            val incomingDelPlaylists = payload.deletedPlaylistIds

            when (strategy) {
                BackupImportStrategy.REPLACE -> {
                    // Explicit replacement: honors empty collections & deletions accurately
                    saveLikedSongs(payload.likedSongs.map { it.withUpgradedArt() })
                    savePlaylists(payload.playlists.map { pl -> pl.copy(songs = pl.songs.map { it.withUpgradedArt() }) })
                    saveHistory(payload.history.map { rec -> rec.copy(song = rec.song.withUpgradedArt()) }.take(600))
                    saveRecentSearches(payload.recentSearches.take(15))
                    writeEncrypted(KEY_DELETED_LIKED, gson.toJson(incomingDelLikes))
                    writeEncrypted(KEY_DELETED_PLAYLISTS, gson.toJson(incomingDelPlaylists))
                }
                BackupImportStrategy.MERGE -> {
                    val allDelLikes = getDeletedLikedSongIds() + incomingDelLikes
                    val allDelPlaylists = getDeletedPlaylistIds() + incomingDelPlaylists
                    writeEncrypted(KEY_DELETED_LIKED, gson.toJson(allDelLikes))
                    writeEncrypted(KEY_DELETED_PLAYLISTS, gson.toJson(allDelPlaylists))

                    val mergedLikes = (payload.likedSongs + getLikedSongs())
                        .distinctBy { it.id }
                        .filterNot { it.id in allDelLikes }
                        .map { it.withUpgradedArt() }
                    saveLikedSongs(mergedLikes)

                    val existingById = getPlaylists().associateBy { it.id }
                    val mergedPlaylists = (payload.playlists + getPlaylists())
                        .distinctBy { it.id }
                        .filterNot { it.id in allDelPlaylists }
                        .map { pl ->
                            val existingSongs = existingById[pl.id]?.songs.orEmpty()
                            val combinedSongs = (pl.songs + existingSongs)
                                .distinctBy { it.id }
                                .map { it.withUpgradedArt() }
                            pl.copy(songs = combinedSongs)
                        }
                    savePlaylists(mergedPlaylists)

                    val mergedHistory = (payload.history + getHistory())
                        .sortedByDescending { it.playedAt }
                        .distinctBy { "${it.song.id}_${it.playedAt}" }
                        .take(600)
                        .map { rec -> rec.copy(song = rec.song.withUpgradedArt()) }
                    saveHistory(mergedHistory)

                    val mergedSearches = (payload.recentSearches + getRecentSearches()).distinct().take(15)
                    saveRecentSearches(mergedSearches)
                }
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
        private const val KEY_DELETED_LIKED = "deleted_liked_ids_v1"
        private const val KEY_DELETED_PLAYLISTS = "deleted_playlist_ids_v1"
    }
}
