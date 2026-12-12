package com.ajayrajesh.musify.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ajayrajesh.musify.ai.TasteEngine
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.data.LocalStorage
import com.ajayrajesh.musify.data.LyricsRepository
import com.ajayrajesh.musify.data.SongAudioDownloader
import com.ajayrajesh.musify.data.YouTubeMusicRepository
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DataUsageSnapshot
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.TrackCredits
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.HomeSection
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.ListeningStatsSummary
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.PastWeekSummary
import com.ajayrajesh.musify.model.PlayerUiState
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.SearchArtistMix
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.TasteProfile
import com.ajayrajesh.musify.model.UpdateInfo
import com.ajayrajesh.musify.model.UserSettings
import com.ajayrajesh.musify.model.WrappedArchiveSnapshot
import com.ajayrajesh.musify.player.MusifyPlaybackBridge
import com.ajayrajesh.musify.player.PlayerController
import com.ajayrajesh.musify.update.AppUpdater
import com.ajayrajesh.musify.wrapped.WrappedStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MusifyViewModel(application: Application) : AndroidViewModel(application) {

    private val storage = LocalStorage(application)
    private val ytRepo = YouTubeMusicRepository()
    private val lyricsRepo = LyricsRepository()
    private val tasteEngine = TasteEngine()
    private val appUpdater = AppUpdater(application)
    private val dataTracker = DataUsageTracker(application)
    private val wrappedStore = WrappedStore(application)
    private val songDownloader = SongAudioDownloader(application, ytRepo)

    private var wrappedPreviewTrackId: String? = null

    private val _playerState = MutableStateFlow(PlayerUiState())
    val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

    private val _homeSections = MutableStateFlow<List<HomeSection>>(emptyList())
    val homeSections: StateFlow<List<HomeSection>> = _homeSections.asStateFlow()

    private val _isLoadingHome = MutableStateFlow(true)
    val isLoadingHome: StateFlow<Boolean> = _isLoadingHome.asStateFlow()

    private val _mixCoverMap = MutableStateFlow(mapOf("" to "").minus(""))
    val mixCoverMap = _mixCoverMap.asStateFlow()

    private val _personalMixes = MutableStateFlow<List<MixPreset>>(emptyList())
    val personalMixes: StateFlow<List<MixPreset>> = _personalMixes.asStateFlow()

    private val _artistRadios = MutableStateFlow<List<MixPreset>>(emptyList())
    val artistRadios: StateFlow<List<MixPreset>> = _artistRadios.asStateFlow()

    private val _artistImageMap = MutableStateFlow(mapOf("" to "").minus(""))
    val artistImageMap = _artistImageMap.asStateFlow()

    private val _searchArtistMix = MutableStateFlow<SearchArtistMix?>(null)
    val searchArtistMix: StateFlow<SearchArtistMix?> = _searchArtistMix.asStateFlow()

    private val _liveSearchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val liveSearchSuggestions: StateFlow<List<String>> = _liveSearchSuggestions.asStateFlow()

    private val _instantLibraryMatches = MutableStateFlow<List<Song>>(emptyList())
    val instantLibraryMatches: StateFlow<List<Song>> = _instantLibraryMatches.asStateFlow()

    private var lockedArtistRadioName: String? = null
    private var suggestJob: Job? = null

    val moodPresets: List<MixPreset> = tasteEngine.buildMoodPresets()

    private val _openedStation = MutableStateFlow<MixPreset?>(null)
    val openedStation: StateFlow<MixPreset?> = _openedStation.asStateFlow()

    private val _stationSongs = MutableStateFlow<List<Song>>(emptyList())
    val stationSongs: StateFlow<List<Song>> = _stationSongs.asStateFlow()

    private val _isLoadingStation = MutableStateFlow(false)
    val isLoadingStation: StateFlow<Boolean> = _isLoadingStation.asStateFlow()

    private val _aiUpcomingMode = MutableStateFlow(true)
    val aiUpcomingMode: StateFlow<Boolean> = _aiUpcomingMode.asStateFlow()

    private var isQueueLockedToPlaylist: Boolean = false
    private var baseUnrankedQueue: List<Song> = emptyList()
    private var isExpandingQueue: Boolean = false

    private val _onboarding = MutableStateFlow(storage.getOnboardingPreferences())
    val onboarding: StateFlow<OnboardingPreferences> = _onboarding.asStateFlow()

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

    private val _downloadedTracks = MutableStateFlow(storage.getDownloadedTracks())
    val downloadedTracks: StateFlow<List<DownloadedTrack>> = _downloadedTracks.asStateFlow()

    private val _downloadingSongId = MutableStateFlow<String?>(null)
    val downloadingSongId: StateFlow<String?> = _downloadingSongId.asStateFlow()

    private val _downloadingSongTitle = MutableStateFlow<String?>(null)
    val downloadingSongTitle: StateFlow<String?> = _downloadingSongTitle.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    private val _pendingDownloadRequest = MutableStateFlow<Pair<Song, AudioQuality>?>(null)
    val pendingDownloadRequest: StateFlow<Pair<Song, AudioQuality>?> = _pendingDownloadRequest.asStateFlow()

    private var downloadJob: Job? = null

    private val _playlists = MutableStateFlow(storage.getPlaylists())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _history = MutableStateFlow(storage.getHistory())
    val history: StateFlow<List<ListeningRecord>> = _history.asStateFlow()

    private val _tasteProfile = MutableStateFlow(TasteProfile())
    val tasteProfile: StateFlow<TasteProfile> = _tasteProfile.asStateFlow()

    private val _wrappedSnapshot = MutableStateFlow(WrappedArchiveSnapshot())
    val wrappedSnapshot: StateFlow<WrappedArchiveSnapshot> = _wrappedSnapshot.asStateFlow()

    private val _lyrics = MutableStateFlow<LyricsData?>(null)
    val lyrics: StateFlow<LyricsData?> = _lyrics.asStateFlow()

    private val _isLoadingLyrics = MutableStateFlow(false)
    val isLoadingLyrics: StateFlow<Boolean> = _isLoadingLyrics.asStateFlow()

    private val _settings = MutableStateFlow(storage.getSettings())
    val settings: StateFlow<UserSettings> = _settings.asStateFlow()

    private val _dataUsage = MutableStateFlow(dataTracker.sampleAndGetSnapshot())
    val dataUsage: StateFlow<DataUsageSnapshot> = _dataUsage.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _availableUpdate = MutableStateFlow<UpdateInfo?>(null)
    val availableUpdate: StateFlow<UpdateInfo?> = _availableUpdate.asStateFlow()

    private val _isDownloadingUpdate = MutableStateFlow(false)
    val isDownloadingUpdate: StateFlow<Boolean> = _isDownloadingUpdate.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow(0f)
    val updateDownloadProgress: StateFlow<Float> = _updateDownloadProgress.asStateFlow()

    val allMixPresets: List<MixPreset> = listOf(
        MixPreset("anirudh", "Anirudh & South Hits", "Anirudh, Sai Abhyankkar, Hiphop Tamizha", "Anirudh Ravichander hit songs mix", "Tamil", 0xFF8B5CF6, 0xFF3B82F6),
        MixPreset("arjn", "ARJN & Mal-Rap", "ARJN, Aksomaniac, Dabzee, Vedan", "Malayalam rap hip hop songs mix", "Malayalam", 0xFF10B981, 0xFF065F46),
        MixPreset("sai", "Fresh Indie & Pop Mix", "Sai Abhyankkar, Paal Dabba, indie & pop", "Indie pop hit songs mix 2026", "Tamil", 0xFFA855F7, 0xFFEC4899),
        MixPreset("swag", "Swag & Mass Bangers", "High-energy mass cinema anthems", "Tamil Malayalam swag mass banger songs 2026", "Vibe", 0xFFEF4444, 0xFFF97316),
        MixPreset("mal2026", "Malayalam Movie 2026", "Fresh Mollywood cinema soundtracks", "Malayalam new movie hit songs 2026", "Malayalam", 0xFF2563EB, 0xFF1D4ED8),
        MixPreset("tam2026", "Tamil Movie 2026", "Latest Kollywood movie releases", "Tamil new movie hit songs 2026", "Tamil", 0xFF0D9488, 0xFF0F766E),
        MixPreset("top2026", "Top 2026 Global", "Biggest chart hits streaming now", "Top trending hit songs 2026 official audio", "Global", 0xFFD97706, 0xFFB45309),
        MixPreset("mal_melody", "Malayalam Soul", "Jakes Bejoy, Hesham, Vineeth Sreenivasan", "Malayalam soulful melody hit songs", "Malayalam", 0xFF059669, 0xFF047857),
        MixPreset("rahman", "A.R. Rahman & Classics", "Timeless Tamil, Hindi & Malayalam magic", "AR Rahman classic hit songs mix", "Classics", 0xFF6366F1, 0xFF4338CA),
        MixPreset("sushin", "Sushin & Jakes Radio", "Sushin Shyam, Jakes Bejoy, Rex Vijayan", "Sushin Shyam Jakes Bejoy hit songs", "Malayalam", 0xFF7C3AED, 0xFF5B21B6),
        MixPreset("night_drive", "Midnight Drive", "Synthwave, dark R&B & cruising beats", "Late night drive chill songs", "Vibe", 0xFF312E81, 0xFF6D28D9),
        MixPreset("gym_phonk", "Gym & Phonk Beast", "Heavy bass workout & Brazilian phonk", "Workout gym phonk bass music", "Vibe", 0xFFB91C1C, 0xFF7F1D1D),
        MixPreset("lofi", "Chill Lo-Fi Study", "Focus beats & soft ambient grooves", "Chill lofi study beats music", "Vibe", 0xFF0284C7, 0xFF0369A1),
        MixPreset("mollywood_indie", "Mollywood Indie", "Job Kurian, Thaikkudam Bridge, Avial", "Malayalam indie band hit songs", "Malayalam", 0xFF14B8A6, 0xFF0D9488),
        MixPreset("kuthu", "Kollywood Kuthu", "Non-stop dance floor Tamil bangers", "Tamil kuthu party dance hit songs", "Tamil", 0xFFDB2777, 0xFFBE185D),
        MixPreset("hindi2026", "Bollywood Hits 2026", "Arijit Singh, Vishal Mishra, Pritam", "Hindi new movie hit songs 2026", "Hindi", 0xFFE11D48, 0xFF9F1239),
        MixPreset("rainy_sad", "Rainy & Acoustic", "Unplugged heartbreak & monsoon moods", "Malayalam Tamil sad acoustic songs", "Vibe", 0xFF475569, 0xFF1E293B),
        MixPreset("mal2000s", "2000s Mollywood Gold", "Vidyasagar, Deepak Dev, Ouseppachan", "2000s Malayalam evergreen hit songs", "Classics", 0xFFCA8A04, 0xFFA16207),
        MixPreset("tam90s", "90s Tamil Evergreen", "Ilaiyaraaja, Harris Jayaraj, Yuvan", "Yuvan Harris Jayaraj Tamil hit songs", "Classics", 0xFF9333EA, 0xFF6B21A8),
        MixPreset("pop_rnb", "Global Pop & R&B", "The Weeknd, Billie Eilish, Bruno Mars", "Global pop RnB hit songs", "Global", 0xFFEC4899, 0xFF9333EA),
        MixPreset("hiphop_global", "Hip-Hop & Rap Mix", "Drake, Kendrick, Travis Scott, Hanumankind", "Hip hop rap top songs", "Global", 0xFFEA580C, 0xFFC2410C),
        MixPreset("focus_inst", "Deep Focus Flow", "Instrumental piano, strings & cinematic", "Instrumental focus study music", "Vibe", 0xFF0EA5E9, 0xFF2563EB),
        MixPreset("viral_reels", "Viral & Trending", "Tracks blowing up across feeds", "Viral trending songs 2026 India", "Global", 0xFFF43F5E, 0xFFE11D48),
        MixPreset("morning_calm", "Morning Acoustic", "Peaceful sunrise tunes & soft melodies", "Morning peaceful acoustic songs", "Vibe", 0xFF16A34A, 0xFF15803D)
    )

    private var playJob: Job? = null
    private var lyricsJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var queueExpandJob: Job? = null
    private var activeTrackId: String? = null
    private var trackWallStartMs: Long = 0L
    private var accumulatedActiveMs: Long = 0L
    private var lastTickSampleMs: Long = 0L
    private var prefetchJob: Job? = null
    private var plannedShuffleNextId: String? = null

    private val playerController = PlayerController(application) { isPlaying, ended ->
        _playerState.update { it.copy(isPlaying = isPlaying) }
        if (ended) {
            onTrackCompleted()
        }
    }

    init {
        playerController.connect()
        wirePlaybackBridge()
        MusifyAudioEnhancer.setLevel(_settings.value.enhancerLevel)
        MusifyAudioEnhancer.setStreamQuality(getActiveStreamQuality())
        MusifyAudioEnhancer.setMode(application, _settings.value.spatialAudioMode)
        MusifyAudioEnhancer.setNormalizeVolume(_settings.value.normalizeVolume)
        wrappedStore.purgeExpiredWrapped()
        recomputeTasteProfile()
        refreshWrappedSnapshot()
        loadPersonalizedHome()
        startBackgroundTickers()
        checkForAppUpdates(silent = true)
    }

    fun completeOnboarding(selectedArtists: List<String>, selectedStyles: List<String>) {
        val prefs = OnboardingPreferences(
            completed = true,
            favoriteArtists = selectedArtists.distinct(),
            favoriteStyles = selectedStyles.distinct()
        )
        _onboarding.value = prefs
        storage.saveOnboardingPreferences(prefs)
        recomputeTasteProfile()
        loadPersonalizedHome()
        _snackbarMessage.value = "Home feed personalized for your taste!"
    }

    fun skipOnboarding() {
        val prefs = OnboardingPreferences(
            completed = true,
            favoriteArtists = _onboarding.value.favoriteArtists,
            favoriteStyles = _onboarding.value.favoriteStyles
        )
        _onboarding.value = prefs
        storage.saveOnboardingPreferences(prefs)
    }

    private fun wirePlaybackBridge() {
        MusifyPlaybackBridge.onSkipNext = { skipNext() }
        MusifyPlaybackBridge.onSkipPrevious = { skipPrevious() }
        MusifyPlaybackBridge.onToggleLikeCurrent = {
            _playerState.value.currentSong?.let { toggleLike(it) }
        }
        MusifyPlaybackBridge.onToggleShuffle = { toggleShuffle() }
    }

    private fun startBackgroundTickers() {
        viewModelScope.launch {
            var tickCount = 0
            while (true) {
                delay(500L)
                tickCount++
                val now = System.currentTimeMillis()
                val state = _playerState.value
                if (state.currentSong != null) {
                    val playingNow = playerController.isPlaying()
                    val pos = playerController.currentPositionMs()
                    val dur = playerController.durationMs().takeIf { it > 0L }
                        ?: (state.currentSong.durationSec * 1000L)

                    if (playingNow && !state.isLoadingStream && lastTickSampleMs > 0L) {
                        val delta = (now - lastTickSampleMs).coerceIn(0L, 1_500L)
                        val maxCap = if (dur > 0L) dur else 600_000L
                        accumulatedActiveMs = (accumulatedActiveMs + delta).coerceAtMost(maxCap)
                    }
                    lastTickSampleMs = now

                    _playerState.update {
                        it.copy(
                            positionMs = pos,
                            durationMs = dur,
                            isPlaying = playingNow
                        )
                    }
                } else {
                    lastTickSampleMs = now
                }
                if (tickCount % 4 == 0) {
                    _dataUsage.value = dataTracker.sampleAndGetSnapshot()
                }
            }
        }
    }

    fun refreshWrappedSnapshot() {
        val snap = wrappedStore.buildAndSaveSnapshot(
            history = _history.value,
            likedSongs = _likedSongs.value,
            playlists = _playlists.value
        )
        _wrappedSnapshot.value = snap
    }

    fun playWrappedPreview(song: Song, queueContext: List<Song> = emptyList()) {
        playSong(song, queueContext, contextLabel = "Wrapped", lockToPlaylist = false)
        wrappedPreviewTrackId = song.id
    }

    fun stopWrappedPreview() {
        val current = _playerState.value.currentSong
        if (current != null && current.id == wrappedPreviewTrackId && _playerState.value.isPlaying) {
            playerController.pause()
        }
    }

    fun createPlaylistWithSongs(name: String, songs: List<Song>) {
        val clean = name.trim()
        if (clean.isBlank() || songs.isEmpty()) return
        val playlist = Playlist(name = clean, songs = songs.distinctBy { it.id })
        val updated = listOf(playlist) + _playlists.value
        _playlists.value = updated
        storage.savePlaylists(updated)
        _snackbarMessage.value = "Added '$clean' to Your Library"
    }

    fun purgeWrappedArchiveNow() {
        wrappedStore.clearAllWrappedArchives()
        _wrappedSnapshot.value = WrappedArchiveSnapshot(isTemporarySeason = false)
        _snackbarMessage.value = "Temporary Wrapped archive removed"
    }

    fun refreshDataUsage() {
        _dataUsage.value = dataTracker.sampleAndGetSnapshot()
    }

    fun resetDataUsage() {
        _dataUsage.value = dataTracker.resetCounters()
        _snackbarMessage.value = "Internet data usage counters reset"
    }

    fun getActiveStreamQuality(): AudioQuality {
        val s = _settings.value
        if (s.dataSaverMode) return AudioQuality.LOW
        val onWifi = dataTracker.isOnWifi()
        val chosen = if (onWifi) s.wifiQuality else s.cellularQuality
        return if (chosen == AudioQuality.AUTO) {
            if (onWifi) AudioQuality.VERY_HIGH else AudioQuality.HIGH
        } else {
            chosen
        }
    }

    private fun isDataSaverActive(): Boolean = _settings.value.dataSaverMode

    private fun applyQualityToCurrentTrack() {
        val song = _playerState.value.currentSong ?: return
        if (_playerState.value.isLoadingStream) return
        val quality = getActiveStreamQuality()
        viewModelScope.launch {
            val resolved = ytRepo.extractAudioStream(song, quality) ?: return@launch
            if (_playerState.value.currentSong?.id != song.id) return@launch
            val pos = playerController.currentPositionMs()
            val wasPlaying = playerController.isPlaying()
            playerController.replaceCurrentStream(resolved.song, resolved.streamUrl, pos, wasPlaying)
            MusifyAudioEnhancer.adaptToTrack(getApplication(), resolved.song, resolved.credits.bitrateKbps)
            _playerState.update { it.copy(currentCredits = resolved.credits) }
            _snackbarMessage.value = "Quality: ${resolved.credits.audioCodec} • ${resolved.credits.bitrateKbps} kbps"
        }
    }

    private fun schedulePrefetchNext() {
        prefetchJob?.cancel()
        if (isDataSaverActive()) return
        prefetchJob = viewModelScope.launch {
            delay(2500L)
            val state = _playerState.value
            val queue = state.queue
            if (queue.size < 2) return@launch
            val next = if (state.shuffleEnabled) {
                val pick = queue.filterIndexed { idx, _ -> idx != state.currentIndex }.randomOrNull()
                plannedShuffleNextId = pick?.id
                pick
            } else {
                plannedShuffleNextId = null
                queue.getOrNull(state.currentIndex + 1)
                    ?: if (state.repeatMode == RepeatModeState.ALL) queue.firstOrNull() else null
            }
            if (next != null) {
                ytRepo.prefetch(next)
                playerController.prefetchArtwork(next.thumbnailUrl)
            }
        }
    }

    private fun ensureEndlessQueue(anchorSong: Song, currentQueue: List<Song>) {
        if (isExpandingQueue || !_settings.value.autoQueueRecommendations) return
        val state = _playerState.value
        val remaining = (currentQueue.size - 1 - state.currentIndex).coerceAtLeast(0)
        if (remaining >= 12) return

        isExpandingQueue = true
        queueExpandJob?.cancel()
        queueExpandJob = viewModelScope.launch {
            try {
                val existingIds = _playerState.value.queue.mapTo(mutableSetOf()) { it.id }
                val lockedArtist = lockedArtistRadioName
                val freshTracks = mutableListOf<Song>()

                if (!lockedArtist.isNullOrBlank()) {
                    val strictFound = ytRepo.searchArtistTracksStrict(lockedArtist, _settings.value.youtubeApiKey)
                    for (s in strictFound) {
                        if (s.id !in existingIds && freshTracks.none { it.id == s.id }) {
                            freshTracks.add(s)
                            existingIds.add(s.id)
                        }
                    }
                } else {
                    val queries = buildList {
                        _tasteProfile.value.recommendedQueries.take(4).forEach { add(it) }
                        val artist = anchorSong.artist.substringBefore(",").substringBefore("&").trim()
                        if (artist.isNotBlank()) add("$artist similar songs mix")
                        add("Top Hit Songs Playlist Mix")
                    }.distinct()

                    for (q in queries) {
                        val found = ytRepo.searchMusicOnly(q, _settings.value.youtubeApiKey)
                        for (s in found) {
                            if (s.id !in existingIds && freshTracks.none { it.id == s.id }) {
                                freshTracks.add(s)
                                existingIds.add(s.id)
                            }
                        }
                        if (freshTracks.size >= 30) break
                    }
                }

                if (freshTracks.isNotEmpty()) {
                    val orderedAddition = if (_aiUpcomingMode.value && _settings.value.personalAiEnabled) {
                        tasteEngine.rankUpcomingCandidates(
                            candidates = freshTracks,
                            currentSong = _playerState.value.currentSong ?: anchorSong,
                            history = _history.value,
                            likedSongs = _likedSongs.value,
                            onboarding = _onboarding.value
                        )
                    } else {
                        freshTracks
                    }
                    baseUnrankedQueue = (baseUnrankedQueue + freshTracks).distinctBy { it.id }
                    _playerState.update { st ->
                        val merged = (st.queue + orderedAddition).distinctBy { it.id }
                        st.copy(queue = merged)
                    }
                }
            } finally {
                isExpandingQueue = false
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
                _snackbarMessage.value = "Update downloaded! Tap Install to finish."
            }.onFailure { err ->
                _snackbarMessage.value = "Update failed: ${err.message ?: "Check connection"}"
            }
        }
    }

    fun setEnhancerLevel(level: EnhancerLevel) {
        MusifyAudioEnhancer.setLevel(level)
        updateSettings(enhancerLevel = level)
        _snackbarMessage.value = "Audio Enhancer: ${level.label}"
    }

    fun setSpatialAudioMode(mode: SpatialAudioMode) {
        MusifyAudioEnhancer.setMode(getApplication(), mode)
        updateSettings(spatialAudioMode = mode, dacHighRes24BitEnabled = mode == SpatialAudioMode.FLAC_DAC_24BIT)
        _snackbarMessage.value = "Audio Engine: ${mode.label}"
    }

    fun openMixPreset(preset: MixPreset) {
        _openedStation.value = preset
        _stationSongs.value = emptyList()
        _isLoadingStation.value = true

        viewModelScope.launch {
            val songs = if (preset.strictArtistOnly && preset.artistName.isNotBlank()) {
                ytRepo.searchArtistTracksStrict(preset.artistName, _settings.value.youtubeApiKey)
            } else {
                ytRepo.searchMusicOnly(preset.query, _settings.value.youtubeApiKey)
            }
            if (songs.isNotEmpty() && !isDataSaverActive() && !preset.strictArtistOnly) {
                val firstThumb = songs.first().thumbnailUrl
                if (firstThumb.isNotBlank()) {
                    _mixCoverMap.update { it + (preset.id to firstThumb) }
                }
            }
            _stationSongs.value = songs
            _isLoadingStation.value = false
        }
    }

    fun closeOpenedStation() {
        _openedStation.value = null
        _stationSongs.value = emptyList()
        _isLoadingStation.value = false
    }

    fun playStationTrack(song: Song, stationSongs: List<Song>, stationTitle: String) {
        val opened = _openedStation.value
        lockedArtistRadioName = if (opened?.strictArtistOnly == true && opened.artistName.isNotBlank()) {
            opened.artistName
        } else null
        playSong(
            song = song,
            queueContext = stationSongs,
            contextLabel = stationTitle,
            lockToPlaylist = false
        )
    }

    fun playSearchArtistMix(mix: SearchArtistMix) {
        if (mix.tracks.isEmpty()) return
        lockedArtistRadioName = mix.artistName
        playSong(
            song = mix.tracks.first(),
            queueContext = mix.tracks,
            contextLabel = mix.mixTitle,
            lockToPlaylist = false
        )
    }

    fun openSearchArtistMix(mix: SearchArtistMix) {
        val preset = MixPreset(
            id = "search_mix_${mix.artistName.lowercase()}",
            title = mix.mixTitle,
            subtitle = mix.subtitle,
            query = "${mix.artistName} best hit songs",
            category = "AI Artist Mix",
            accentHex = 0xFF7C4DFF,
            secondaryHex = 0xFF1E1438,
            artistName = mix.artistName,
            artistImageUrl = mix.artistImageUrl,
            strictArtistOnly = true
        )
        _openedStation.value = preset
        _stationSongs.value = mix.tracks
        _isLoadingStation.value = false
    }

    fun playMixPreset(preset: MixPreset, onReadyToOpenPlayer: () -> Unit) {
        viewModelScope.launch {
            _snackbarMessage.value = "Starting ${preset.title}..."
            val songs = ytRepo.searchMusicOnly(preset.query, _settings.value.youtubeApiKey)
            if (songs.isNotEmpty()) {
                if (!isDataSaverActive()) {
                    val firstThumb = songs.first().thumbnailUrl
                    if (firstThumb.isNotBlank()) {
                        _mixCoverMap.update { it + (preset.id to firstThumb) }
                    }
                }
                playSong(songs.first(), songs, contextLabel = preset.title, lockToPlaylist = false)
                onReadyToOpenPlayer()
            } else {
                _snackbarMessage.value = "Couldn't load ${preset.title}. Check internet connection."
            }
        }
    }

    fun toggleAiUpcomingMode() {
        val nextMode = !_aiUpcomingMode.value
        _aiUpcomingMode.value = nextMode

        val state = _playerState.value
        val current = state.currentSong ?: return
        val idx = state.currentIndex
        if (idx !in state.queue.indices) return

        val playedOrCurrent = state.queue.take(idx + 1)
        val remaining = state.queue.drop(idx + 1)
        if (remaining.isEmpty()) return

        val reorderedUpcoming = if (nextMode) {
            tasteEngine.rankUpcomingCandidates(
                candidates = remaining,
                currentSong = current,
                history = _history.value,
                likedSongs = _likedSongs.value,
                onboarding = _onboarding.value
            )
        } else {
            val baseUpcoming = baseUnrankedQueue.filterNot { q -> playedOrCurrent.any { it.id == q.id } }
            if (baseUpcoming.isNotEmpty()) baseUpcoming else remaining
        }

        _playerState.update {
            it.copy(queue = playedOrCurrent + reorderedUpcoming)
        }
        _snackbarMessage.value = if (nextMode) {
            "AI Taste Queue ON • Ranked for your personal taste"
        } else {
            "Normal Queue ON • Standard playlist order"
        }
    }

    fun loadPersonalizedHome(moodFilter: String? = null) {
        viewModelScope.launch {
            _isLoadingHome.value = true
            val aiEnabled = _settings.value.personalAiEnabled
            val profile = _tasteProfile.value
            val sections = mutableListOf<HomeSection>()
            val apiKey = _settings.value.youtubeApiKey
            val coverUpdates = mutableMapOf<String, String>()
            val saveData = isDataSaverActive()

            val freshPersonalMixes = if (aiEnabled) {
                tasteEngine.buildPersonalMixes(
                    history = _history.value,
                    likedSongs = _likedSongs.value,
                    recentSearches = _recentSearches.value,
                    onboarding = _onboarding.value
                )
            } else {
                emptyList()
            }
            _personalMixes.value = freshPersonalMixes

            if (moodFilter != null && moodFilter != "All") {
                val matchedPresets = (allMixPresets + moodPresets + freshPersonalMixes).filter {
                    it.category.equals(moodFilter, true) || it.title.contains(moodFilter, true)
                }.ifEmpty { listOf(allMixPresets.first()) }

                for (preset in matchedPresets.take(4)) {
                    val songs = ytRepo.searchMusicOnly(preset.query, apiKey)
                    if (songs.isNotEmpty()) {
                        if (!saveData) coverUpdates[preset.id] = songs.first().thumbnailUrl
                        sections.add(HomeSection(preset.title, preset.subtitle, songs))
                    }
                }
                if (coverUpdates.isNotEmpty()) _mixCoverMap.update { it + coverUpdates }
                _homeSections.value = sections
                _isLoadingHome.value = false
                return@launch
            }

            if (aiEnabled) {
                for (aiMix in freshPersonalMixes.take(2)) {
                    val aiSongs = ytRepo.searchMusicOnly(aiMix.query, apiKey)
                    if (aiSongs.isNotEmpty()) {
                        if (!saveData) coverUpdates[aiMix.id] = aiSongs.first().thumbnailUrl
                        sections.add(HomeSection(aiMix.title, aiMix.subtitle, aiSongs))
                    }
                }

                val heavyRotation = tasteEngine.getHeavyRotation(_history.value, _likedSongs.value)
                if (heavyRotation.isNotEmpty()) {
                    sections.add(
                        HomeSection(
                            title = "Jump Back In",
                            subtitle = "Your most replayed tracks",
                            songs = heavyRotation
                        )
                    )
                }

                val smartQuery = profile.recommendedQueries.firstOrNull()
                if (!smartQuery.isNullOrBlank()) {
                    val smartSectionSongs = ytRepo.searchMusicOnly(smartQuery, apiKey)
                    if (smartSectionSongs.isNotEmpty()) {
                        val stageLabel = tasteEngine.getLearningStage(_history.value.size).label
                        sections.add(
                            HomeSection(
                                title = "Picked For Your Taste",
                                subtitle = "$stageLabel • Live from ${_history.value.size.coerceAtLeast(1)} plays",
                                songs = smartSectionSongs
                            )
                        )
                    }
                }
            }

            val featuredIds = listOf("anirudh", "arjn", "swag", "mal2026", "tam2026", "top2026")
            for (presetId in featuredIds) {
                val preset = allMixPresets.firstOrNull { it.id == presetId } ?: continue
                val songs = ytRepo.searchMusicOnly(preset.query, apiKey)
                if (songs.isNotEmpty()) {
                    if (!saveData) coverUpdates[preset.id] = songs.first().thumbnailUrl
                    sections.add(HomeSection(preset.title, preset.subtitle, songs))
                }
            }

            if (coverUpdates.isNotEmpty()) {
                _mixCoverMap.update { it + coverUpdates }
            }
            _homeSections.value = sections
            _isLoadingHome.value = false
        }
    }

    fun computeListeningStats(): ListeningStatsSummary {
        val now = System.currentTimeMillis()
        val weekStart = now - 7L * 24L * 60L * 60L * 1000L
        val records = _history.value.filter { it.playedAt >= weekStart }
        val fmt = SimpleDateFormat("d MMM", Locale.US)

        val totalMs = records.sumOf { rec ->
            val maxR = if (rec.song.durationSec > 0L) rec.song.durationSec * 1000L else 600_000L
            rec.listenedMs.coerceIn(0L, maxR)
        }
        val totalMin = totalMs / 60_000L
        val songCounts = mutableMapOf<String, Int>()
        val songMap = mutableMapOf<String, Song>()
        val artistCounts = mutableMapOf<String, Int>()
        val artistArt = mutableMapOf<String, String>()

        for (rec in records) {
            songMap[rec.song.id] = rec.song
            songCounts[rec.song.id] = (songCounts[rec.song.id] ?: 0) + 1
            val artist = rec.song.artist.substringBefore(",").substringBefore("&").trim()
            if (artist.isNotBlank()) {
                artistCounts[artist] = (artistCounts[artist] ?: 0) + 1
                if (artistArt[artist].isNullOrBlank() && rec.song.thumbnailUrl.isNotBlank()) {
                    artistArt[artist] = rec.song.thumbnailUrl
                }
            }
        }

        val topSongs = songCounts.entries.sortedByDescending { it.value }.take(8)
            .mapNotNull { (id, c) -> songMap[id]?.let { it to c } }
        val topArtist = artistCounts.maxByOrNull { it.value }?.key

        return ListeningStatsSummary(
            weekRangeLabel = "${fmt.format(Date(weekStart))} – ${fmt.format(Date(now))}",
            minutesThisWeek = totalMin,
            streamsThisWeek = records.size,
            topSong = topSongs.firstOrNull()?.first,
            topSongPlays = topSongs.firstOrNull()?.second ?: 0,
            topArtist = topArtist,
            topArtistArtUrl = topArtist?.let { artistArt[it] }.orEmpty(),
            topSongs = topSongs
        )
    }

    fun computePastWeeks(): List<PastWeekSummary> {
        val dateFmt = SimpleDateFormat("d MMM", Locale.US)
        val cal = Calendar.getInstance()
        val result = mutableListOf<PastWeekSummary>()
        val weekMs = 7L * 24L * 60L * 60L * 1000L
        val endOfCurrentWeek = cal.timeInMillis

        for (w in 1..4) {
            val end = endOfCurrentWeek - w * weekMs
            val start = end - weekMs
            val recs = _history.value.filter { it.playedAt in start..end }
            val mins = recs.sumOf { r ->
                val maxR = if (r.song.durationSec > 0L) r.song.durationSec * 1000L else 600_000L
                r.listenedMs.coerceIn(0L, maxR)
            } / 60_000L
            val topTitle = recs.groupingBy { it.song.title }.eachCount().maxByOrNull { it.value }?.key
            result.add(
                PastWeekSummary(
                    rangeLabel = "${dateFmt.format(Date(start))} – ${dateFmt.format(Date(end))}",
                    minutes = mins,
                    topSongTitle = topTitle
                )
            )
        }
        return result
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            _instantLibraryMatches.value = emptyList()
            _liveSearchSuggestions.value = emptyList()
            _searchArtistMix.value = null
            suggestJob?.cancel()
            return
        }

        _instantLibraryMatches.value = tasteEngine.buildInstantPrefixMatches(
            prefix = trimmed,
            history = _history.value,
            likedSongs = _likedSongs.value,
            playlists = _playlists.value
        )

        suggestJob?.cancel()
        suggestJob = viewModelScope.launch {
            delay(220L)
            if (_searchQuery.value.trim() != trimmed) return@launch
            val remote = ytRepo.fetchLiveSearchSuggestions(trimmed)
            val artistHint = if (trimmed.length >= 3) {
                listOf("$trimmed mix", "$trimmed top songs")
            } else emptyList()
            _liveSearchSuggestions.value = (remote + artistHint).distinct().take(7)
        }
    }

    fun executeSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _searchQuery.value).trim()
        if (q.isBlank()) return
        _searchQuery.value = q
        _searchArtistMix.value = null

        if (_settings.value.personalAiEnabled && !_settings.value.privateSession) {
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
            if (!isDataSaverActive()) {
                results.take(2).forEach { ytRepo.prefetch(it) }
            }
            if (results.isEmpty()) {
                _snackbarMessage.value = "No music tracks found. Try another song or artist."
                return@launch
            }

            val detectedArtist = tasteEngine.detectSearchArtistCandidate(q, results)
            if (detectedArtist != null) {
                val artistTracks = ytRepo.searchArtistTracksStrict(detectedArtist, _settings.value.youtubeApiKey)
                    .ifEmpty { results }
                val portraitUrl = ytRepo.fetchArtistPortraitUrl(detectedArtist)
                    ?: _artistImageMap.value[detectedArtist.lowercase()].orEmpty()
                if (portraitUrl.isNotBlank()) {
                    _artistImageMap.update { it + (detectedArtist.lowercase() to portraitUrl) }
                }
                val topTitles = artistTracks.take(2).joinToString(", ") {
                    it.title.substringBefore("(").substringBefore("[").trim()
                }
                val extraCount = (artistTracks.size - 2).coerceAtLeast(0)
                val subtitle = if (topTitles.isNotBlank() && extraCount > 0) {
                    "$topTitles & $extraCount more"
                } else {
                    "AI curated $detectedArtist essentials"
                }
                if (_searchQuery.value.trim().equals(q, ignoreCase = true)) {
                    _searchArtistMix.value = SearchArtistMix(
                        artistName = detectedArtist,
                        artistImageUrl = portraitUrl,
                        mixTitle = "$detectedArtist Mix",
                        subtitle = subtitle,
                        tracks = artistTracks
                    )
                }
            }
        }
    }

    fun playSong(
        song: Song,
        queueContext: List<Song> = emptyList(),
        contextLabel: String = "Musify",
        lockToPlaylist: Boolean = false
    ) {
        recordCurrentTrackEngagement(completed = false)
        wrappedPreviewTrackId = null
        isQueueLockedToPlaylist = lockToPlaylist
        if (!contextLabel.endsWith("Radio") && !contextLabel.endsWith("Mix")) {
            lockedArtistRadioName = null
        }

        val newQueue = if (queueContext.isNotEmpty()) {
            if (queueContext.any { it.id == song.id }) queueContext else listOf(song) + queueContext
        } else {
            val existing = _playerState.value.queue
            if (existing.any { it.id == song.id }) existing else listOf(song)
        }
        baseUnrankedQueue = newQueue
        val idx = newQueue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)

        activeTrackId = song.id
        trackWallStartMs = System.currentTimeMillis()
        accumulatedActiveMs = 0L
        lastTickSampleMs = trackWallStartMs

        _playerState.update {
            it.copy(
                currentSong = song,
                playingFromContext = contextLabel,
                queue = newQueue,
                currentIndex = idx,
                isLoadingStream = true,
                positionMs = 0L,
                durationMs = song.durationSec * 1000L,
                currentCredits = null
            )
        }
        MusifyPlaybackBridge.syncNotificationState(
            liked = _likedSongs.value.any { it.id == song.id },
            shuffle = _playerState.value.shuffleEnabled
        )
        _lyrics.value = null

        if (!isDataSaverActive()) {
            playerController.prefetchArtwork(song.thumbnailUrl)
        }
        playJob?.cancel()
        playJob = viewModelScope.launch {
            val offlineItem = _downloadedTracks.value.firstOrNull { it.song.id == song.id }
            if (offlineItem != null && songDownloader.isPlayableLocally(offlineItem.mediaStoreUri)) {
                val offlineCredits = TrackCredits(
                    title = offlineItem.song.title,
                    artist = offlineItem.song.artist,
                    label = "Offline Download (${offlineItem.qualityLabel})",
                    audioCodec = "${offlineItem.audioCodec} (Offline)",
                    bitrateKbps = offlineItem.bitrateKbps
                )
                MusifyAudioEnhancer.adaptToTrack(getApplication(), offlineItem.song, offlineItem.bitrateKbps)
                _playerState.update { state ->
                    val updatedQueue = newQueue.map { if (it.id == offlineItem.song.id) offlineItem.song else it }
                    val updatedIdx = updatedQueue.indexOfFirst { it.id == offlineItem.song.id }.coerceAtLeast(0)
                    state.copy(
                        currentSong = offlineItem.song,
                        queue = updatedQueue,
                        currentIndex = updatedIdx,
                        currentCredits = offlineCredits,
                        isLoadingStream = false,
                        durationMs = offlineItem.song.durationSec * 1000L
                    )
                }
                trackWallStartMs = System.currentTimeMillis()
                lastTickSampleMs = trackWallStartMs
                playerController.playAudioStream(offlineItem.song, offlineItem.mediaStoreUri, offlineItem.song.thumbnailUrl)
                fetchLyricsForSong(offlineItem.song)
                return@launch
            }

            val quality = getActiveStreamQuality()
            val resolved = ytRepo.extractAudioStream(song, quality)
            if (resolved == null) {
                _playerState.update { it.copy(isLoadingStream = false, isPlaying = false) }
                _snackbarMessage.value = "Couldn't extract audio for '${song.title}'."
                return@launch
            }

            MusifyAudioEnhancer.adaptToTrack(getApplication(), resolved.song, resolved.credits.bitrateKbps)

            val shouldAutoQueue = _settings.value.autoQueueRecommendations
            val mergedRaw = if (shouldAutoQueue && newQueue.size < 16 && resolved.relatedSongs.isNotEmpty()) {
                (newQueue + resolved.relatedSongs).distinctBy { it.id }
            } else {
                newQueue
            }
            baseUnrankedQueue = mergedRaw

            val finalQueue = if (_aiUpcomingMode.value && _settings.value.personalAiEnabled) {
                val currentIdx = mergedRaw.indexOfFirst { it.id == resolved.song.id }.coerceAtLeast(0)
                val head = mergedRaw.take(currentIdx + 1)
                val tail = mergedRaw.drop(currentIdx + 1)
                val rankedTail = tasteEngine.rankUpcomingCandidates(
                    candidates = tail,
                    currentSong = resolved.song,
                    history = _history.value,
                    likedSongs = _likedSongs.value,
                    onboarding = _onboarding.value
                )
                head + rankedTail
            } else {
                mergedRaw
            }

            _playerState.update { state ->
                val updatedQueue = finalQueue.map { if (it.id == resolved.song.id) resolved.song else it }
                val updatedIdx = updatedQueue.indexOfFirst { it.id == resolved.song.id }.coerceAtLeast(0)
                state.copy(
                    currentSong = resolved.song,
                    queue = updatedQueue,
                    currentIndex = updatedIdx,
                    currentCredits = resolved.credits,
                    isLoadingStream = false,
                    durationMs = resolved.song.durationSec * 1000L
                )
            }

            trackWallStartMs = System.currentTimeMillis()
            lastTickSampleMs = trackWallStartMs
            playerController.playAudioStream(resolved.song, resolved.streamUrl, song.thumbnailUrl)
            fetchLyricsForSong(resolved.song)
            schedulePrefetchNext()
            ensureEndlessQueue(resolved.song, finalQueue)
        }
    }

    private fun fetchLyricsForSong(song: Song) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _isLoadingLyrics.value = true
            val result = lyricsRepo.fetchLyrics(song.title, song.artist, song.durationSec)
            if (_playerState.value.currentSong?.id == song.id) {
                _lyrics.value = result
                _isLoadingLyrics.value = false
            }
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

        if (state.currentSong != null) {
            ensureEndlessQueue(state.currentSong, queue)
        }

        val nextIndex = when {
            state.shuffleEnabled && queue.size > 1 -> {
                val planned = plannedShuffleNextId
                    ?.let { id -> queue.indexOfFirst { it.id == id } }
                    ?.takeIf { it >= 0 && it != state.currentIndex }
                planned ?: queue.indices.filter { it != state.currentIndex }.random()
            }
            state.currentIndex + 1 < queue.size -> state.currentIndex + 1
            state.repeatMode == RepeatModeState.ALL -> 0
            else -> return
        }
        playSong(
            song = queue[nextIndex],
            queueContext = queue,
            contextLabel = state.playingFromContext,
            lockToPlaylist = isQueueLockedToPlaylist
        )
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
        playSong(
            song = queue[prevIndex],
            queueContext = queue,
            contextLabel = state.playingFromContext,
            lockToPlaylist = isQueueLockedToPlaylist
        )
    }

    fun toggleShuffle() {
        val newVal = !_playerState.value.shuffleEnabled
        _playerState.update { it.copy(shuffleEnabled = newVal) }
        MusifyPlaybackBridge.syncNotificationState(
            liked = _playerState.value.currentSong?.let { s -> _likedSongs.value.any { it.id == s.id } } ?: false,
            shuffle = newVal
        )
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
        if (_playerState.value.isLoadingStream) return
        recordCurrentTrackEngagement(completed = true)
        val state = _playerState.value
        if (state.sleepAfterCurrentTrack) {
            _playerState.update { it.copy(sleepAfterCurrentTrack = false) }
            playerController.pause()
            _snackbarMessage.value = "Sleep timer paused playback at end of track."
            return
        }

        if (state.repeatMode == RepeatModeState.ONE && state.currentSong != null) {
            accumulatedActiveMs = 0L
            lastTickSampleMs = System.currentTimeMillis()
            seekTo(0L)
            playerController.play()
        } else {
            skipNext()
        }
    }

    private fun recordCurrentTrackEngagement(completed: Boolean) {
        if (_settings.value.privateSession) return
        val current = _playerState.value.currentSong ?: return
        if (current.id == wrappedPreviewTrackId) return
        if (activeTrackId != current.id) return

        val now = System.currentTimeMillis()
        val maxTrackMs = if (current.durationSec > 0L) {
            current.durationSec * 1000L
        } else {
            _playerState.value.durationMs.takeIf { it > 0L } ?: 600_000L
        }

        val wallDeltaMs = if (trackWallStartMs > 0L) (now - trackWallStartMs).coerceIn(0L, maxTrackMs) else 0L
        val posMs = playerController.currentPositionMs().coerceIn(0L, maxTrackMs)
        val listenedMs = maxOf(accumulatedActiveMs, posMs).coerceAtMost(maxOf(maxTrackMs, wallDeltaMs)).coerceIn(0L, maxTrackMs)

        if (!completed && listenedMs < 4_000L) return

        val skippedEarly = !completed && listenedMs in 1_000L..25_000L && (listenedMs.toFloat() / maxTrackMs.coerceAtLeast(1L)) < 0.20f

        val record = ListeningRecord(
            song = current,
            playedAt = now,
            listenedMs = if (completed) maxTrackMs else listenedMs,
            completed = completed || (listenedMs.toFloat() / maxTrackMs.coerceAtLeast(1L)) >= 0.75f,
            skippedEarly = skippedEarly
        )

        accumulatedActiveMs = 0L
        trackWallStartMs = 0L

        val updated = listOf(record) + _history.value
        _history.value = updated
        storage.saveHistory(updated)
        if (_settings.value.personalAiEnabled) {
            recomputeTasteProfile()
            refreshLiveMixesOnly()
        }
        refreshWrappedSnapshot()
    }

    private fun refreshLiveMixesOnly() {
        if (!_settings.value.personalAiEnabled) return
        _personalMixes.value = tasteEngine.buildPersonalMixes(
            history = _history.value,
            likedSongs = _likedSongs.value,
            recentSearches = _recentSearches.value,
            onboarding = _onboarding.value
        )
    }

    private fun recomputeTasteProfile() {
        _tasteProfile.value = tasteEngine.analyze(
            history = _history.value,
            likedSongs = _likedSongs.value,
            recentSearches = _recentSearches.value,
            onboarding = _onboarding.value
        )
        _personalMixes.value = if (_settings.value.personalAiEnabled) {
            tasteEngine.buildPersonalMixes(
                history = _history.value,
                likedSongs = _likedSongs.value,
                recentSearches = _recentSearches.value,
                onboarding = _onboarding.value
            )
        } else {
            emptyList()
        }
        refreshArtistRadiosAndPortraits()
    }

    private fun refreshArtistRadiosAndPortraits() {
        val radios = tasteEngine.buildArtistRadioPresets(
            history = _history.value,
            likedSongs = _likedSongs.value,
            onboarding = _onboarding.value
        )
        _artistRadios.value = radios

        if (isDataSaverActive()) return
        viewModelScope.launch {
            for (radio in radios) {
                val artist = radio.artistName.trim()
                if (artist.isBlank()) continue
                val key = artist.lowercase()
                if (!_artistImageMap.value[key].isNullOrBlank()) continue
                val fetched = ytRepo.fetchArtistPortraitUrl(artist)
                    ?: radio.artistImageUrl.takeIf { it.isNotBlank() }
                if (!fetched.isNullOrBlank()) {
                    _artistImageMap.update { it + (key to fetched) }
                }
            }
        }
    }

    fun toggleLike(song: Song) {
        val current = _likedSongs.value
        val exists = current.any { it.id == song.id }
        val updated = if (exists) current.filterNot { it.id == song.id } else listOf(song) + current
        _likedSongs.value = updated
        storage.saveLikedSongs(updated)
        if (_playerState.value.currentSong?.id == song.id) {
            MusifyPlaybackBridge.syncNotificationState(
                liked = !exists,
                shuffle = _playerState.value.shuffleEnabled
            )
        }
        recomputeTasteProfile()
        refreshWrappedSnapshot()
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

    fun addSongToQueue(song: Song, playNext: Boolean = false) {
        val currentState = _playerState.value
        val currentQueue = currentState.queue
        if (currentQueue.isEmpty()) {
            playSong(song, listOf(song), contextLabel = "Queue")
            _snackbarMessage.value = "Playing '${song.title}'"
            return
        }

        val filtered = currentQueue.filterNot { it.id == song.id }
        val insertAt = if (playNext) {
            (currentState.currentIndex + 1).coerceIn(0, filtered.size)
        } else {
            filtered.size
        }
        val updated = filtered.toMutableList().apply { add(insertAt, song) }
        val adjustedIndex = if (insertAt <= currentState.currentIndex) {
            currentState.currentIndex + 1
        } else {
            currentState.currentIndex
        }
        _playerState.update {
            it.copy(queue = updated, currentIndex = adjustedIndex)
        }
        _snackbarMessage.value = if (playNext) {
            "Will play '${song.title}' next"
        } else {
            "Added '${song.title}' to queue"
        }
    }

    fun requestSongDownload(song: Song, quality: AudioQuality) {
        if (_downloadingSongId.value != null) {
            _snackbarMessage.value = "Another download is already in progress..."
            return
        }
        _pendingDownloadRequest.value = song to quality
    }

    fun onMediaPermissionResultForDownload() {
        val pending = _pendingDownloadRequest.value ?: return
        _pendingDownloadRequest.value = null
        startSongDownloadInternal(pending.first, pending.second)
    }

    fun cancelSongDownload() {
        if (downloadJob?.isActive == true) {
            downloadJob?.cancel()
            _downloadingSongId.value = null
            _downloadingSongTitle.value = null
            _downloadProgress.value = 0f
            _snackbarMessage.value = "Download cancelled"
        }
    }

    private fun startSongDownloadInternal(song: Song, quality: AudioQuality) {
        if (_downloadingSongId.value != null) return
        val effectiveQuality = if (quality == AudioQuality.AUTO) getActiveStreamQuality() else quality
        val previousDownload = _downloadedTracks.value.firstOrNull { it.song.id == song.id }

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _downloadingSongId.value = song.id
            _downloadingSongTitle.value = song.title
            _downloadProgress.value = 0f
            _snackbarMessage.value = "Downloading '${song.title}' (${quality.label})..."

            try {
                val res = songDownloader.downloadSong(song, effectiveQuality) { prog ->
                    _downloadProgress.value = prog
                }

                res.onSuccess { downloaded ->
                    if (previousDownload != null && previousDownload.mediaStoreUri != downloaded.mediaStoreUri) {
                        songDownloader.deleteDownloadedFile(previousDownload.mediaStoreUri)
                    }
                    val labeled = downloaded.copy(quality = quality, qualityLabel = quality.label)
                    val updated = listOf(labeled) + _downloadedTracks.value.filterNot { it.song.id == labeled.song.id }
                    _downloadedTracks.value = updated
                    storage.saveDownloadedTracks(updated)
                    val sizeStr = DataUsageTracker.formatBytes(labeled.fileSizeBytes)
                    _snackbarMessage.value = "Saved '${labeled.song.title}' (${labeled.qualityLabel} • $sizeStr)"
                }.onFailure { err ->
                    _snackbarMessage.value = "Download failed: ${err.message ?: "Check internet connection"}"
                }
            } catch (_: CancellationException) {
                // Handled cleanly in SongAudioDownloader cleanup
            } finally {
                _downloadingSongId.value = null
                _downloadingSongTitle.value = null
                _downloadProgress.value = 0f
            }
        }
    }

    fun deleteDownloadedTrack(songId: String) {
        val target = _downloadedTracks.value.firstOrNull { it.song.id == songId } ?: return
        songDownloader.deleteDownloadedFile(target.mediaStoreUri)
        val updated = _downloadedTracks.value.filterNot { it.song.id == songId }
        _downloadedTracks.value = updated
        storage.saveDownloadedTracks(updated)
        _snackbarMessage.value = "Removed '${target.song.title}' from Downloads"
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
        wifiQuality: AudioQuality = _settings.value.wifiQuality,
        cellularQuality: AudioQuality = _settings.value.cellularQuality,
        autoAdjustQuality: Boolean = _settings.value.autoAdjustQuality,
        dataSaverMode: Boolean = _settings.value.dataSaverMode,
        privateSession: Boolean = _settings.value.privateSession,
        normalizeVolume: Boolean = _settings.value.normalizeVolume,
        gaplessPlayback: Boolean = _settings.value.gaplessPlayback,
        autoQueue: Boolean = _settings.value.autoQueueRecommendations,
        personalAiEnabled: Boolean = _settings.value.personalAiEnabled,
        spatialAudioMode: SpatialAudioMode = _settings.value.spatialAudioMode,
        dacHighRes24BitEnabled: Boolean = _settings.value.dacHighRes24BitEnabled,
        enhancerLevel: EnhancerLevel = _settings.value.enhancerLevel
    ) {
        val qualityBefore = getActiveStreamQuality()
        val aiChanged = personalAiEnabled != _settings.value.personalAiEnabled
        val normChanged = normalizeVolume != _settings.value.normalizeVolume
        val updated = UserSettings(
            listenerName = listenerName.ifBlank { "Listener" },
            gmailProfile = gmailProfile.trim(),
            youtubeApiKey = youtubeApiKey.trim(),
            wifiQuality = wifiQuality,
            cellularQuality = cellularQuality,
            autoAdjustQuality = autoAdjustQuality,
            dataSaverMode = dataSaverMode,
            privateSession = privateSession,
            normalizeVolume = normalizeVolume,
            gaplessPlayback = gaplessPlayback,
            autoQueueRecommendations = autoQueue,
            personalAiEnabled = personalAiEnabled,
            spatialAudioMode = spatialAudioMode,
            dacHighRes24BitEnabled = dacHighRes24BitEnabled,
            enhancerLevel = enhancerLevel
        )
        _settings.value = updated
        storage.saveSettings(updated)
        MusifyAudioEnhancer.setStreamQuality(getActiveStreamQuality())
        if (getActiveStreamQuality() != qualityBefore) {
            applyQualityToCurrentTrack()
        }
        if (normChanged) {
            MusifyAudioEnhancer.setNormalizeVolume(normalizeVolume)
        }
        if (aiChanged) {
            loadPersonalizedHome()
        }
    }

    fun resetPersonalAiData() {
        storage.clearHistoryAndAiData()
        _history.value = emptyList()
        _recentSearches.value = emptyList()
        recomputeTasteProfile()
        refreshWrappedSnapshot()
        loadPersonalizedHome()
        _snackbarMessage.value = "Listening stats & AI history reset"
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        MusifyPlaybackBridge.onSkipNext = null
        MusifyPlaybackBridge.onSkipPrevious = null
        MusifyPlaybackBridge.onToggleLikeCurrent = null
        MusifyPlaybackBridge.onToggleShuffle = null
        playerController.release()
    }
}
