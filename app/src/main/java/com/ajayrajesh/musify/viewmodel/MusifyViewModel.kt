package com.ajayrajesh.musify.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ajayrajesh.musify.ai.TasteEngine
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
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
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.TasteProfile
import com.ajayrajesh.musify.model.UpdateInfo
import com.ajayrajesh.musify.model.UserSettings
import com.ajayrajesh.musify.player.MediaActionBridge
import com.ajayrajesh.musify.player.PlayerController
import com.ajayrajesh.musify.update.AppUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    private val appUpdater = AppUpdater(application)

    private val _playerState = MutableStateFlow(PlayerUiState())
    val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

    private val _homeSections = MutableStateFlow<List<HomeSection>>(emptyList())
    val homeSections: StateFlow<List<HomeSection>> = _homeSections.asStateFlow()

    private val _isLoadingHome = MutableStateFlow(true)
    val isLoadingHome: StateFlow<Boolean> = _isLoadingHome.asStateFlow()

    private val _isLoadingMoreHome = MutableStateFlow(false)
    val isLoadingMoreHome: StateFlow<Boolean> = _isLoadingMoreHome.asStateFlow()

    private val _hasMoreHomeMixes = MutableStateFlow(true)
    val hasMoreHomeMixes: StateFlow<Boolean> = _hasMoreHomeMixes.asStateFlow()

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

    private val _availableUpdate = MutableStateFlow<UpdateInfo?>(null)
    val availableUpdate: StateFlow<UpdateInfo?> = _availableUpdate.asStateFlow()

    private val _isDownloadingUpdate = MutableStateFlow(false)
    val isDownloadingUpdate: StateFlow<Boolean> = _isDownloadingUpdate.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow(0f)
    val updateDownloadProgress: StateFlow<Float> = _updateDownloadProgress.asStateFlow()

    private data class MixSpec(val title: String, val subtitle: String, val query: String)

    // 22 Spotify-Style Curated & Regional Mix Categories
    private val editorialMixCatalog: List<MixSpec> = listOf(
        MixSpec("Anirudh Ravichander Hits", "Kollywood chartbusters & mass themes", "Anirudh Ravichander hit songs"),
        MixSpec("Swag & Mass Bangers", "High-energy South & Indian hype anthems", "Tamil Malayalam swag mass banger songs 2026"),
        MixSpec("Malayalam Movie Hits 2026", "Fresh Mollywood cinema soundtracks", "Malayalam new movie hit songs 2026"),
        MixSpec("Tamil Movie Hits 2026", "Latest Kollywood movie tracks", "Tamil new movie hit songs 2026"),
        MixSpec("Top 2026 Chart Hits", "Biggest viral songs streaming right now", "Top trending hit songs 2026 official audio"),
        MixSpec("Malayalam Soul & Melodies", "Warm vocals & timeless Mollywood melodies", "Malayalam melody romantic hit songs"),
        MixSpec("A.R. Rahman Classics & Hits", "Iconic orchestral & modern masterpieces", "AR Rahman Tamil Malayalam hit songs"),
        MixSpec("Sushin Shyam & Indie Kerala", "Modern Malayalam alt-cinema soundscapes", "Sushin Shyam Jakes Bejoy hit songs"),
        MixSpec("Late Night Drive", "Atmospheric synth, R&B & cruising beats", "Late night drive chill songs playlist"),
        MixSpec("Gym & Phonk Beast Mode", "Heavy bass phonk & workout adrenaline", "Phonk gym workout bass boosted songs"),
        MixSpec("Tamil Love & Breeze", "Soothing Kollywood romantic favorites", "Tamil romantic melody hit songs"),
        MixSpec("Bollywood & Hindi 2026 Hits", "Top trending Hindi movie chartbusters", "Hindi new movie hit songs 2026"),
        MixSpec("Global Pop & Viral", "International chart-toppers", "Global pop hits 2026 official audio"),
        MixSpec("Hip-Hop & Rap Mix", "Hard-hitting verses & trap beats", "Indian global hip hop rap hit songs"),
        MixSpec("Malayalam Rap & Underground", "Kerala street rap & independent wave", "Malayalam rap hip hop hit songs"),
        MixSpec("Chill Lo-Fi & Focus", "Relaxing beats for studying & late nights", "Chill lofi study beats music"),
        MixSpec("Yuvan Shankar Raja Vibes", "Emotional & energetic Yuvan classics", "Yuvan Shankar Raja hit songs"),
        MixSpec("Acoustic & Unplugged", "Raw guitar & stripped-back live sessions", "Acoustic unplugged Indian songs"),
        MixSpec("90s & 2000s Retro Nostalgia", "Golden era Malayalam & Tamil evergreens", "Malayalam Tamil 90s 2000s hit songs"),
        MixSpec("EDM & Festival Energy", "Euphoric drops & electronic anthems", "EDM electronic dance hit songs"),
        MixSpec("Rainy Day Acoustics", "Soft melodies for monsoon evenings", "Malayalam rain melody chill songs"),
        MixSpec("Party & Club Mix 2026", "Non-stop weekend dance floor tracks", "Indian dance party hit songs 2026")
    )

    private var activeMixQueue: List<MixSpec> = emptyList()
    private var loadedMixCursor: Int = 0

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
        MusifyAudioEnhancer.setMode(application, _settings.value.spatialAudioMode)
        wireNotificationActions()
        recomputeTasteProfile()
        loadPersonalizedHome()
        startProgressTicker()
        checkForAppUpdates(silent = true)
    }

    private fun wireNotificationActions() {
        MediaActionBridge.onSkipNext = { skipNext() }
        MediaActionBridge.onSkipPrevious = { skipPrevious() }
        MediaActionBridge.onToggleShuffle = { toggleShuffle() }
        MediaActionBridge.onToggleLike = {
            _playerState.value.currentSong?.let { toggleLike(it) }
        }
    }

    private fun syncNotificationButtons() {
        val currentId = _playerState.value.currentSong?.id
        val liked = currentId != null && _likedSongs.value.any { it.id == currentId }
        MediaActionBridge.notifyStateChanged(
            liked = liked,
            shuffle = _playerState.value.shuffleEnabled
        )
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

    fun checkForAppUpdates(silent: Boolean = false) {
        viewModelScope.launch {
            if (!silent) {
                _snackbarMessage.value = "Checking for Musify updates..."
            }
            val update = appUpdater.checkForUpdate()
            if (update != null) {
                _availableUpdate.value = update
            } else if (!silent) {
                _snackbarMessage.value = "You are on the latest version of Musify!"
            }
        }
    }

    fun dismissUpdateDialog() {
        if (!_isDownloadingUpdate.value) {
            _availableUpdate.value = null
        }
    }

    fun startUpdateDownload() {
        val info = _availableUpdate.value ?: return
        if (_isDownloadingUpdate.value) return

        viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _updateDownloadProgress.value = 0f
            val res = appUpdater.downloadAndInstallApk(info.apkUrl) { progress ->
                _updateDownloadProgress.value = progress
            }
            _isDownloadingUpdate.value = false
            res.onSuccess {
                _availableUpdate.value = null
                _snackbarMessage.value = "Update downloaded! Tap Install on the Android prompt."
            }.onFailure { err ->
                _snackbarMessage.value = "Update failed: ${err.message ?: "Check internet connection"}"
            }
        }
    }

    fun setSpatialAudioMode(mode: SpatialAudioMode) {
        MusifyAudioEnhancer.setMode(getApplication(), mode)
        updateSettings(spatialAudioMode = mode)
        _snackbarMessage.value = "Audio Engine: ${mode.label}"
    }

    fun loadPersonalizedHome(moodFilter: String? = null) {
        viewModelScope.launch {
            _isLoadingHome.value = true
            val apiKey = _settings.value.youtubeApiKey

            if (moodFilter != null) {
                val queryMap = when (moodFilter) {
                    "Anirudh" -> "Anirudh Ravichander top hit songs"
                    "Swag Bangers" -> "Tamil Malayalam swag mass banger songs 2026"
                    "Malayalam 2026" -> "Malayalam new movie hit songs 2026"
                    "Tamil 2026" -> "Tamil new movie hit songs 2026"
                    "Top 2026" -> "Top trending hit songs 2026 official audio"
                    "Melody" -> "Malayalam Tamil romantic melody hit songs"
                    "Phonk & Gym" -> "Phonk gym workout bass music"
                    "Chill Lo-Fi" -> "Chill lofi study beats music"
                    "Hindi Hits" -> "Hindi new movie hit songs 2026"
                    else -> "$moodFilter hit songs"
                }
                val moodSongs = ytRepo.searchMusicOnly(queryMap, apiKey)
                _homeSections.value = if (moodSongs.isNotEmpty()) {
                    listOf(HomeSection("$moodFilter Mix", "Curated audio tracks", moodSongs))
                } else emptyList()
                _hasMoreHomeMixes.value = false
                _isLoadingHome.value = false
                return@launch
            }

            val aiEnabled = _settings.value.personalAiEnabled
            val profile = _tasteProfile.value
            val initialSections = mutableListOf<HomeSection>()

            // Build personalized AI mix specs + 22 editorial mixes
            val aiSpecs = mutableListOf<MixSpec>()
            if (aiEnabled) {
                val heavyRotation = tasteEngine.getHeavyRotation(_history.value, _likedSongs.value)
                if (heavyRotation.isNotEmpty()) {
                    initialSections.add(
                        HomeSection(
                            title = "Your Heavy Rotation",
                            subtitle = "Tracks you replay the most",
                            songs = heavyRotation
                        )
                    )
                }
                profile.topArtists.take(3).forEachIndexed { idx, (artist, _) ->
                    aiSpecs.add(
                        MixSpec(
                            title = "AI Mix ${idx + 1} • $artist",
                            subtitle = "Tailored to your listening taste",
                            query = "$artist best hit songs mix"
                        )
                    )
                }
            }

            activeMixQueue = aiSpecs + editorialMixCatalog
            loadedMixCursor = 0

            // Load first 6 mixes concurrently so Home opens fast with rich artwork
            val firstBatch = fetchNextMixBatch(batchSize = 6, apiKey = apiKey)
            _homeSections.value = initialSections + firstBatch
            _hasMoreHomeMixes.value = loadedMixCursor < activeMixQueue.size
            _isLoadingHome.value = false
        }
    }

    fun loadMoreHomeMixes() {
        if (_isLoadingMoreHome.value || loadedMixCursor >= activeMixQueue.size) return
        viewModelScope.launch {
            _isLoadingMoreHome.value = true
            val batch = fetchNextMixBatch(batchSize = 5, apiKey = _settings.value.youtubeApiKey)
            _homeSections.value = _homeSections.value + batch
            _hasMoreHomeMixes.value = loadedMixCursor < activeMixQueue.size
            _isLoadingMoreHome.value = false
        }
    }

    private suspend fun fetchNextMixBatch(batchSize: Int, apiKey: String): List<HomeSection> = coroutineScope {
        val slice = activeMixQueue.drop(loadedMixCursor).take(batchSize)
        loadedMixCursor += slice.size
        slice.map { spec ->
            async {
                val songs = ytRepo.searchMusicOnly(spec.query, apiKey)
                if (songs.isNotEmpty()) HomeSection(spec.title, spec.subtitle, songs) else null
            }
        }.awaitAll().filterNotNull()
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun executeSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _searchQuery.value).trim()
        if (q.isBlank()) return
        _searchQuery.value = q

        if (_settings.value.personalAiEnabled) {
            val updatedSearches = (listOf(q) + _recentSearches.value.filterNot { it.equals(q, true) }).take(12)
            _recentSearches.value = updatedSearches
            storage.saveRecentSearches(updatedSearches)
            recomputeTasteProfile()
        }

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
        syncNotificationButtons()
        _lyrics.value = null
        trackStartPositionMs = 0L

        playJob?.cancel()
        playJob = viewModelScope.launch {
            val resolved = ytRepo.extractAudioStream(song, _settings.value.audioQuality)
            if (resolved == null) {
                _playerState.update { it.copy(isLoadingStream = false, isPlaying = false) }
                _snackbarMessage.value = "Couldn't extract audio for '${song.title}'."
                return@launch
            }

            MusifyAudioEnhancer.adaptToTrack(getApplication(), resolved.song)

            val shouldAutoQueue = _settings.value.personalAiEnabled && _settings.value.autoQueueRecommendations
            val mergedQueue = if (shouldAutoQueue && newQueue.size <= 2 && resolved.relatedSongs.isNotEmpty()) {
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
            syncNotificationButtons()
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
        syncNotificationButtons()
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
        if (!_settings.value.personalAiEnabled) return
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
        syncNotificationButtons()
        _snackbarMessage.value = if (exists) "Removed from Liked Songs" else "Added to Liked Songs"
    }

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
        autoQueue: Boolean = _settings.value.autoQueueRecommendations,
        personalAiEnabled: Boolean = _settings.value.personalAiEnabled,
        spatialAudioMode: SpatialAudioMode = _settings.value.spatialAudioMode
    ) {
        val aiChanged = personalAiEnabled != _settings.value.personalAiEnabled
        val updated = UserSettings(
            listenerName = listenerName.ifBlank { "Listener" },
            gmailProfile = gmailProfile.trim(),
            youtubeApiKey = youtubeApiKey.trim(),
            audioQuality = audioQuality,
            autoQueueRecommendations = autoQueue,
            personalAiEnabled = personalAiEnabled,
            spatialAudioMode = spatialAudioMode
        )
        _settings.value = updated
        storage.saveSettings(updated)
        if (aiChanged) {
            loadPersonalizedHome()
        }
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
        MediaActionBridge.onSkipNext = null
        MediaActionBridge.onSkipPrevious = null
        MediaActionBridge.onToggleLike = null
        MediaActionBridge.onToggleShuffle = null
        playerController.release()
    }
}
