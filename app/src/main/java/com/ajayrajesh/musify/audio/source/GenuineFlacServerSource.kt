package com.ajayrajesh.musify.audio.source

import android.content.Context
import com.ajayrajesh.musify.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Genuine FLAC streaming from the user's own Subsonic/OpenSubsonic server (Navidrome, Gonic, ...).
 *
 * This is the only path in Musify that streams a real FLAC file: the server's original file is
 * requested untranscoded (format=raw) and ExoPlayer plays it progressively. Nothing is reconstructed
 * or relabelled; the displayed bit depth / sample rate come only from what the server reports.
 *
 * Credentials: only the Subsonic salt + token are stored (never the password), in app-private
 * SharedPreferences.
 */
class GenuineFlacServerSource(context: Context) {

    data class Status(
        val configured: Boolean = false,
        val summary: String = "No FLAC server configured"
    )

    private val prefs = context.applicationContext
        .getSharedPreferences("musify_flac_server", Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var client: SubsonicFlacClient? = null
    @Volatile private var configLabel: String = ""

    /** songId -> time of a "no genuine FLAC on server" answer (avoids re-searching constantly). */
    private val missCache = ConcurrentHashMap<String, Long>()
    private val hitCache = ConcurrentHashMap<String, Pair<Long, SubsonicFlacClient.Match>>()
    /** songIds whose server FLAC recently failed; cooled down for 5 minutes instead of permanently blacklisted. */
    private val failedCooldown: ConcurrentHashMap<String, Long> = ConcurrentHashMap()

    init {
        loadFromPrefs()
    }

    fun isConfigured(): Boolean = client != null

    private fun loadFromPrefs() {
        val cfg = SubsonicFlacClient.Config(
            prefs.getString(KEY_URL, "").orEmpty(),
            prefs.getString(KEY_USER, "").orEmpty(),
            prefs.getString(KEY_SALT, "").orEmpty(),
            prefs.getString(KEY_TOKEN, "").orEmpty()
        )
        if (cfg.isComplete) {
            client = SubsonicFlacClient(cfg)
            configLabel = "${cfg.baseUrl} (${cfg.username})"
            _status.value = Status(true, "Configured: $configLabel")
        } else {
            client = null
            configLabel = ""
            _status.value = Status(false, "No FLAC server configured")
        }
    }

    /** Verifies credentials with the server and stores them only on success. Returns an error message or null. */
    suspend fun saveAndVerify(url: String, user: String, password: String): String? = withContext(Dispatchers.IO) {
        if (url.isBlank() || user.isBlank() || password.isEmpty()) {
            return@withContext "Enter server URL, username and password"
        }
        val cfg = SubsonicFlacClient.configFromPassword(url, user, password)
        val err = SubsonicFlacClient(cfg).ping()
        if (err != null) return@withContext err
        prefs.edit()
            .putString(KEY_URL, cfg.baseUrl)
            .putString(KEY_USER, cfg.username)
            .putString(KEY_SALT, cfg.salt)
            .putString(KEY_TOKEN, cfg.token)
            .apply()
        missCache.clear()
        hitCache.clear()
        failedCooldown.clear()
        loadFromPrefs()
        null
    }

    fun clear() {
        prefs.edit().clear().apply()
        missCache.clear()
        hitCache.clear()
        failedCooldown.clear()
        loadFromPrefs()
    }

    fun markPlaybackFailed(songId: String) {
        failedCooldown[songId] = System.currentTimeMillis()
        hitCache.remove(songId)
    }

    /** Genuine-FLAC match for [song] on the server, or null (never throws, never returns a lossy file). */
    suspend fun findFor(song: Song): SubsonicFlacClient.Match? {
        val c = client ?: return null
        val failedAt = failedCooldown[song.id]
        if (failedAt != null && (System.currentTimeMillis() - failedAt) < 300_000L) return null
        val now = System.currentTimeMillis()
        missCache[song.id]?.let { if (now - it < MISS_TTL_MS) return null }
        hitCache[song.id]?.let { (t, m) -> if (now - t < HIT_TTL_MS) return m }
        val match = withContext(Dispatchers.IO) {
            c.findFlac(song.title, song.artist, song.durationSec.toInt())
        }
        if (match == null) {
            missCache[song.id] = now
        } else {
            hitCache[song.id] = now to match
        }
        return match
    }

    companion object {
        private const val KEY_URL = "url"
        private const val KEY_USER = "user"
        private const val KEY_SALT = "salt"
        private const val KEY_TOKEN = "token"
        private const val MISS_TTL_MS = 10 * 60 * 1000L
        private const val HIT_TTL_MS = 30 * 60 * 1000L
    }
}
