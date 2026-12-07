package com.ajayrajesh.musify.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ajayrajesh.musify.ai.TasteEngine
import com.ajayrajesh.musify.data.LocalStorage
import com.ajayrajesh.musify.data.LyricsRepository
import com.ajayrajesh.musify.data.YouTubeMusicRepository
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.HomeSection
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.PlayerUiState
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TasteProfile
import com.ajayrajesh.musify.model.UserSettings
import com.ajayrajesh.musify.player.PlayerController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MusifyViewModel(application: Application) : AndroidViewModel(application) {

    private val storage = LocalStorage(application)
    private val ytRepo = YouTubeMusicRepository()
    private val lyricsRepo = LyricsRepository()
    private val tasteEngine = TasteEngine()

    private val _playerState = MutableStateFlow(PlayerUiState())
    val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

    private val _homeSections = MutableStateFlow<List<HomeSection>>(emptyList())
    val homeSections: StateFlow<List<HomeSection>> = _homeSections.asStateFlow()

    private val _isLoadingHome = MutableStateFlow(true)
    val isLoadingHome: StateFlow<Boolean> = _isLoadingHome.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Song>>(emptyList())
    val searchResults: StateFlow<List<Song>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _recentSearches = MutableStateFlow(storage.getRecentSearches())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _likedSongs = MutableStateFlow(storage.getLikedSongs())
    val likedSongs: StateFlow<List<Song>> = _likedSongs.asStateFlow()

    private val _playlists = MutableStateFlow(storage.getPlaylists())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _history = MutableStateFlow(storage.getHistory())
    val history: StateFlow<List<ListeningRecord>> = _history.asStateFlow()

    private val _tasteProfile = MutableStateFlow(TasteProfile())
    val tasteProfile: StateFlow<TasteProfile> = _tasteProfile.asStateFlow()

    private val _lyrics = MutableStateFlow<LyricsData?>(null)
    val lyrics: StateFlow<LyricsData?> = _lyrics.asStateFlow()

    private val _isLoadingLyrics = MutableStateFlow(false)
    val isLoadingLyrics: StateFlow<Boolean> = _isLoadingLyrics.asStateFlow()

    private val _settings = MutableStateFlow(storage.getSettings())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var playJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var trackStartPositionMs: Long = 0L

    private val playerController = PlayerController(application) { isPlaying, ended ->
        _playerState.update { it.copy(isPlaying = isPlaying) }
        if (ended) {
            onTrackCompleted()
        }
    }

    init {
        playerController.connect()
        recomputeTasteProfile()
        loadPersonalizedHome()
        startProgressTicker()
    }

    private fun startProgressTicker() {
        viewModelScope.launch {
            while (true) {
                delay(500L)
                val state = _playerState.value
                if (state.currentSong != null) {
                    val pos = playerController.currentPositionMs()
                    val dur = playerController.durationMs().takeIf { it > 0L }
                        ?: (state.currentSong.durationSec * 1000L)
                    _playerState.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            isPlaying = playerController.isPlaying()
                        )
                    }
                }
            }
        }
    }

    fun loadPersonalizedHome(moodFilter: String? = null) {
        viewModelScope.launch {
            _isLoadingHome.value = true
            val profile = _tasteProfile.value
            val sections = mutableListOf<HomeSection>()
            val apiKey = _settings.value.youtubeApiKey

            val heavyRotation = tasteEngine.getHeavyRotation(_history.value, _likedSongs.value)
            if (heavyRotation.isNotEmpty() && moodFilter == null) {
                sections.add(
                    HomeSection(
                        title = "Your Heavy Rotation",
                        subtitle = "Songs you keep coming back to",
                        songs = heavyRotation
                    )
                )
            }

            if (moodFilter != null) {
                val moodSongs = ytRepo.searchMusicOnly("$moodFilter music songs", apiKey)
                if (moodSongs.isNotEmpty()) {
                    sections.add(
                        HomeSection(
                            title = "$moodFilter Mix",
                            subtitle = "Curated audio-only picks for your vibe",
                            songs = moodSongs
                        )
                    )
                }
            } else {
                // Personalized AI sections driven by listening history
                val primaryQuery = profile.recommendedQueries.firstOrNull() ?: "Top Trending Songs 2026"
                val madeForYou = ytRepo.searchMusicOnly(primaryQuery, apiKey)
                if (madeForYou.isNotEmpty()) {
                    val firstName = _settings.value.listenerName.substringBefore(" ").ifBlank { "You" }
                    sections.add(
                        HomeSection(
                            title = "Made For $firstName",
                            subtitle = if (profile.topArtists.isNotEmpty())
                                "Personalized AI mix from your taste"
                            else
                                "Fresh hits to train your personal AI",
                            songs = madeForYou
                        )
                    )
                }

                val topArtist = profile.topArtists.firstOrNull()?.first
                if (topArtist != null) {
                    val artistMix = ytRepo.searchMusicOnly("$topArtist songs mix", apiKey)
                    if (artistMix.isNotEmpty()) {
                        sections.add(
                            HomeSection(
                                title = "Because You Listened To $topArtist",
                                subtitle = "Similar sound & artist radio",
                                songs = artistMix
                            )
                        )
                    }
                }

                val secondaryQuery = profile.recommendedQueries.getOrNull(1) ?: "Malayalam Hit Songs"
                val discoverSongs = ytRepo.searchMusicOnly(secondaryQuery, apiKey)
                if (discoverSongs.isNotEmpty()) {
                    sections.add(
                        HomeSection(
                            title = "Discover Weekly AI",
                            subtitle = "Handpicked songs matching your vibe",
                            songs = discoverSongs
                        )
                    )
                }
            }

            _homeSections.value = sections
            _isLoadingHome.value = false
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun executeSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _searchQuery.value).trim()
        if (q.isBlank()) return
        _searchQuery.value = q

        val updatedSearches = (listOf(q) + _recentSearches.value.filterNot { it.equals(q, true) }).take(12)
        _recentSearches.value = updatedSearches
        storage.saveRecentSearches(updatedSearches)
        recomputeTasteProfile()

        viewModelScope.launch {
            _isSearching.value = true
            val results = ytRepo.searchMusicOnly(q, _settings.value.youtubeApiKey)
            _searchResults.value = results
            _isSearching.value = false
            if (results.isEmpty()) {
                _snackbarMessage.value = "No music tracks found. Try another song or artist name."
            }
        }
    }

    fun playSong(song: Song, queueContext: List<Song> = emptyList()) {
        // Record previous track's listen session (detect early skips vs listens)
        recordCurrentTrackEngagement(completed = false)

        val newQueue = if (queueContext.isNotEmpty()) {
            if (queueContext.any { it.id == song.id }) queueContext else listOf(song) + queueContext
        } else {
            val existing = _playerState.value.queue
            if (existing.any { it.id == song.id }) existing else listOf(song)
        }
        val idx = newQueue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)

        _playerState.update {
            it.copy(
                currentSong = song,
                queue = newQueue,
                currentIndex = idx,
                isLoadingStream = true,
                positionMs = 0L,
                durationMs = song.durationSec * 1000L,
                currentCredits = null
            )
        }
        _lyrics.value = null
        trackStartPositionMs = 0L

        playJob?.cancel()
        playJob = viewModelScope.launch {
            val resolved = ytRepo.extractAudioStream(song, _settings.value.audioQuality)
            if (resolved == null) {
                _playerState.update { it.copy(isLoadingStream = false, isPlaying = false) }
                _snackbarMessage.value = "Couldn't extract audio for '${song.title}'. Trying next track..."
                return@launch
            }

            // Merge related music tracks into queue automatically if queue is short
            val mergedQueue = if (_settings.value.autoQueueRecommendations && newQueue.size <= 2 && resolved.relatedSongs.isNotEmpty()) {
                (newQueue + resolved.relatedSongs).distinctBy { it.id }
            } else {
                newQueue
            }

            _playerState.update { state ->
                val updatedQueue = mergedQueue.map { if (it.id == resolved.song.id) resolved.song else it }
                state.copy(
                    currentSong = resolved.song,
                    queue = updatedQueue,
                    currentCredits = resolved.credits,
                    isLoadingStream = false,
                    durationMs = resolved.song.durationSec * 1000L
                )
            }

            playerController.playAudioStream(resolved.song, resolved.streamUrl)
            fetchLyricsForSong(resolved.song)
        }
    }

    private fun fetchLyricsForSong(song: Song) {
        viewModelScope.launch {
            _isLoadingLyrics.value = true
            _lyrics.value = lyricsRepo.fetchLyrics(song.title, song.artist, song.durationSec)
            _isLoadingLyrics.value = false
        }
    }

    fun togglePlayPause() {
        playerController.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playerController.seekTo(positionMs)
        _playerState.update { it.copy(positionMs = positionMs) }
    }

    fun skipForward10s() {
        val target = (_playerState.value.positionMs + 10_000L).coerceAtMost(_playerState.value.durationMs)
        seekTo(target)
    }

    fun rewind10s() {
        val target = (_playerState.value.positionMs - 10_000L).coerceAtLeast(0L)
        seekTo(target)
    }

    fun skipNext() {
        val state = _playerState.value
        val queue = state.queue
        if (queue.isEmpty()) return

        val nextIndex = when {
            state.shuffleEnabled && queue.size > 1 -> {
                val candidates = queue.indices.filter { it != state.currentIndex }
                candidates.random()
            }
            state.currentIndex + 1 < queue.size -> state.currentIndex + 1
            state.repeatMode == RepeatModeState.ALL -> 0
            else -> return
        }
        playSong(queue[nextIndex], queue)
    }

    fun skipPrevious() {
        val state = _playerState.value
        if (state.positionMs > 4000L) {
            seekTo(0L)
            return
        }
        val queue = state.queue
        if (queue.isEmpty()) return
        val prevIndex = if (state.currentIndex > 0) state.currentIndex - 1 else queue.lastIndex
        playSong(queue[prevIndex], queue)
    }

    fun toggleShuffle() {
        _playerState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    fun cycleRepeatMode() {
        _playerState.update { state ->
            val next = when (state.repeatMode) {
                RepeatModeState.OFF -> RepeatModeState.ALL
                RepeatModeState.ALL -> RepeatModeState.ONE
                RepeatModeState.ONE -> RepeatModeState.OFF
            }
            state.copy(repeatMode = next)
        }
    }

    private fun onTrackCompleted() {
        recordCurrentTrackEngagement(completed = true)
        val state = _playerState.value
        if (state.sleepAfterCurrentTrack) {
            _playerState.update { it.copy(sleepAfterCurrentTrack = false) }
            playerController.pause()
            _snackbarMessage.value = "Sleep timer paused playback at end of track."
            return
        }

        if (state.repeatMode == RepeatModeState.ONE && state.currentSong != null) {
            seekTo(0L)
            playerController.play()
        } else {
            skipNext()
        }
    }

    private fun recordCurrentTrackEngagement(completed: Boolean) {
        val current = _playerState.value.currentSong ?: return
        val listenedMs = (playerController.currentPositionMs() - trackStartPositionMs).coerceAtLeast(0L)
        val totalMs = (_playerState.value.durationMs).coerceAtLeast(1L)
        val skippedEarly = !completed && listenedMs in 1_000L..25_000L && (listenedMs.toFloat() / totalMs) < 0.20f

        if (!completed && listenedMs < 5_000L) return

        val record = ListeningRecord(
            song = current,
            playedAt = System.currentTimeMillis(),
            listenedMs = if (completed) totalMs else listenedMs,
            completed = completed || (listenedMs.toFloat() / totalMs) >= 0.75f,
            skippedEarly = skippedEarly
        )

        val updated = listOf(record) + _history.value
        _history.value = updated
        storage.saveHistory(updated)
        recomputeTasteProfile()
    }

    private fun recomputeTasteProfile() {
        _tasteProfile.value = tasteEngine.analyze(
            history = _history.value,
            likedSongs = _likedSongs.value,
            recentSearches = _recentSearches.value
        )
    }

    fun toggleLike(song: Song) {
        val current = _likedSongs.value
        val exists = current.any { it.id == song.id }
        val updated = if (exists) current.filterNot { it.id == song.id } else listOf(song) + current
        _likedSongs.value = updated
        storage.saveLikedSongs(updated)
        recomputeTasteProfile()
        _snackbarMessage.value = if (exists) "Removed from Liked Songs" else "Added to Liked Songs"
    }

    fun isLiked(songId: String): Boolean = _likedSongs.value.any { it.id == songId }

    fun createPlaylist(name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        val updated = listOf(Playlist(name = clean)) + _playlists.value
        _playlists.value = updated
        storage.savePlaylists(updated)
        _snackbarMessage.value = "Playlist '$clean' created"
    }

    fun deletePlaylist(playlistId: String) {
        val updated = _playlists.value.filterNot { it.id == playlistId }
        _playlists.value = updated
        storage.savePlaylists(updated)
    }

    fun addSongToPlaylist(playlistId: String, song: Song) {
        val updated = _playlists.value.map { pl ->
            if (pl.id == playlistId && pl.songs.none { it.id == song.id }) {
                pl.copy(songs = pl.songs + song)
            } else pl
        }
        _playlists.value = updated
        storage.savePlaylists(updated)
        _snackbarMessage.value = "Added '${song.title}' to playlist"
    }

    fun removeSongFromPlaylist(playlistId: String, songId: String) {
        val updated = _playlists.value.map { pl ->
            if (pl.id == playlistId) pl.copy(songs = pl.songs.filterNot { it.id == songId }) else pl
        }
        _playlists.value = updated
        storage.savePlaylists(updated)
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _playerState.update { it.copy(sleepTimerRemainingSec = null, sleepAfterCurrentTrack = false) }
            _snackbarMessage.value = "Sleep timer cancelled"
            return
        }
        _playerState.update { it.copy(sleepAfterCurrentTrack = false) }
        val totalSec = minutes * 60L
        _snackbarMessage.value = "Sleep timer set for $minutes min"
        sleepTimerJob = viewModelScope.launch {
            var remaining = totalSec
            while (remaining > 0) {
                _playerState.update { it.copy(sleepTimerRemainingSec = remaining) }
                delay(1000L)
                remaining--
            }
            _playerState.update { it.copy(sleepTimerRemainingSec = null) }
            playerController.pause()
            _snackbarMessage.value = "Sleep timer finished. Goodnight!"
        }
    }

    fun setSleepEndOfTrack() {
        sleepTimerJob?.cancel()
        _playerState.update { it.copy(sleepTimerRemainingSec = null, sleepAfterCurrentTrack = true) }
        _snackbarMessage.value = "Playback will pause after this track"
    }

    fun updateSettings(
        listenerName: String = _settings.value.listenerName,
        gmailProfile: String = _settings.value.gmailProfile,
        youtubeApiKey: String = _settings.value.youtubeApiKey,
        audioQuality: AudioQuality = _settings.value.audioQuality,
        autoQueue: Boolean = _settings.value.autoQueueRecommendations
    ) {
        val updated = UserSettings(
            listenerName = listenerName.ifBlank { "Ajay Rajesh" },
            gmailProfile = gmailProfile.trim(),
            youtubeApiKey = youtubeApiKey.trim(),
            audioQuality = audioQuality,
            autoQueueRecommendations = autoQueue
        )
        _settings.value = updated
        storage.saveSettings(updated)
        _snackbarMessage.value = "Settings saved"
    }

    fun resetPersonalAiData() {
        storage.clearHistoryAndAiData()
        _history.value = emptyList()
        _recentSearches.value = emptyList()
        recomputeTasteProfile()
        loadPersonalizedHome()
        _snackbarMessage.value = "AI listening history reset"
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        playerController.release()
    }
}
