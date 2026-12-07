package com.ajayrajesh.musify.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ajayrajesh.musify.ai.TasteEngine
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.data.LocalStorage
import com.ajayrajesh.musify.data.LyricsRepository
import com.ajayrajesh.musify.data.YouTubeMusicRepository
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DataUsageSnapshot
import com.ajayrajesh.musify.model.HomeSection
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.PastWeekSummary
import com.ajayrajesh.musify.model.PlayerUiState
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.TasteProfile
import com.ajayrajesh.musify.model.UpdateInfo
import com.ajayrajesh.musify.model.UserSettings
import com.ajayrajesh.musify.model.WrappedPeriod
import com.ajayrajesh.musify.model.WrappedSummary
import com.ajayrajesh.musify.player.MusifyPlaybackBridge
import com.ajayrajesh.musify.player.PlayerController
import com.ajayrajesh.musify.update.AppUpdater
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

    private val _playerState = MutableStateFlow(PlayerUiState())
    val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

    private val _homeSections = MutableStateFlow<List<HomeSection>>(emptyList())
    val homeSections: StateFlow<List<HomeSection>> = _homeSections.asStateFlow()

    private val _isLoadingHome = MutableStateFlow(true)
    val isLoadingHome: StateFlow<Boolean> = _isLoadingHome.asStateFlow()

    private val _mixCoverMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val mixCoverMap: StateFlow<Map<String, String>> = _mixCoverMap.asStateFlow()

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
        MixPreset("anirudh", "Anirudh Radio", "Anirudh, Sai Abhyankkar, Hiphop Tamizha", "Anirudh Ravichander top hit songs", "Tamil", 0xFF8B5CF6, 0xFF3B82F6),
        MixPreset("arjn", "ARJN & Mal-Rap", "ARJN, Aksomaniac, Dabzee, Vedan", "ARJN Malayalam rap hip hop songs", "Malayalam", 0xFF10B981, 0xFF065F46),
        MixPreset("sai", "Sai Abhyankkar Mix", "Sai Abhyankkar, Paal Dabba, Santhosh", "Sai Abhyankkar Tamil hit songs", "Tamil", 0xFFA855F7, 0xFFEC4899),
        MixPreset("swag", "Swag & Mass Bangers", "High-energy mass cinema anthems", "Tamil Malayalam swag mass banger songs 2026", "Vibe", 0xFFEF4444, 0xFFF97316),
        MixPreset("mal2026", "Malayalam Movie 2026", "Fresh Mollywood cinema soundtracks", "Malayalam new movie hit songs 2026", "Malayalam", 0xFF2563EB, 0xFF1D4ED8),
        MixPreset("tam2026", "Tamil Movie 2026", "Latest Kollywood movie releases", "Tamil new movie hit songs 2026", "Tamil", 0xFF0D9488, 0xFF0F766E),
        MixPreset("top2026", "Top 2026 Global", "Biggest chart hits streaming now", "Top trending hit songs 2026 official audio", "Global", 0xFFD97706, 0xFFB45309),
        MixPreset("mal_melody", "Malayalam Soul", "Jakes Bejoy, Hesham, Vineeth Sreenivasan", "Malayalam soulful melody hit songs", "Malayalam", 0xFF059669, 0xFF047857),
        MixPreset("rahman", "A.R. Rahman Classics", "Timeless Tamil, Hindi & Malayalam magic", "AR Rahman all time best songs", "Classics", 0xFF6366F1, 0xFF4338CA),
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
        wirePlaybackBridge()
        MusifyAudioEnhancer.setMode(application, _settings.value.spatialAudioMode)
        MusifyAudioEnhancer.setNormalizeVolume(_settings.value.normalizeVolume)
        recomputeTasteProfile()
        loadPersonalizedHome()
        startBackgroundTickers()
        checkForAppUpdates(silent = true)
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
                if (tickCount % 4 == 0) {
                    _dataUsage.value = dataTracker.sampleAndGetSnapshot()
                }
            }
        }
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
        return if (dataTracker.isOnWifi()) s.wifiQuality else s.cellularQuality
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

    fun setSpatialAudioMode(mode: SpatialAudioMode) {
        MusifyAudioEnhancer.setMode(getApplication(), mode)
        updateSettings(spatialAudioMode = mode, dacHighRes24BitEnabled = mode == SpatialAudioMode.FLAC_DAC_24BIT)
        _snackbarMessage.value = "Audio Engine: ${mode.label}"
    }

    fun playMixPreset(preset: MixPreset, onReadyToOpenPlayer: () -> Unit) {
        viewModelScope.launch {
            _snackbarMessage.value = "Starting ${preset.title}..."
            val songs = ytRepo.searchMusicOnly(preset.query, _settings.value.youtubeApiKey)
            if (songs.isNotEmpty()) {
                val firstThumb = songs.first().thumbnailUrl
                if (firstThumb.isNotBlank()) {
                    _mixCoverMap.update { it + (preset.id to firstThumb) }
                }
                playSong(songs.first(), songs, contextLabel = preset.title)
                onReadyToOpenPlayer()
            } else {
                _snackbarMessage.value = "Couldn't load ${preset.title}. Check internet connection."
            }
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

            if (moodFilter != null && moodFilter != "All") {
                val matchedPresets = allMixPresets.filter {
                    it.category.equals(moodFilter, true) || it.title.contains(moodFilter, true)
                }.ifEmpty { listOf(allMixPresets.first()) }

                for (preset in matchedPresets.take(3)) {
                    val songs = ytRepo.searchMusicOnly(preset.query, apiKey)
                    if (songs.isNotEmpty()) {
                        coverUpdates[preset.id] = songs.first().thumbnailUrl
                        sections.add(HomeSection(preset.title, preset.subtitle, songs))
                    }
                }
                if (coverUpdates.isNotEmpty()) _mixCoverMap.update { it + coverUpdates }
                _homeSections.value = sections
                _isLoadingHome.value = false
                return@launch
            }

            if (aiEnabled) {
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

                if (profile.topArtists.isNotEmpty()) {
                    val topArtist = profile.topArtists.first().first
                    val aiMix = ytRepo.searchMusicOnly("$topArtist hit songs mix", apiKey)
                    if (aiMix.isNotEmpty()) {
                        sections.add(
                            HomeSection(
                                title = "AI Mix • Inspired by $topArtist",
                                subtitle = "Tailored to your listening taste",
                                songs = aiMix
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
                    coverUpdates[preset.id] = songs.first().thumbnailUrl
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

    fun computeWrapped(period: WrappedPeriod): WrappedSummary {
        val now = System.currentTimeMillis()
        val windowStart = now - period.days.toLong() * 24L * 60L * 60L * 1000L
        val records = _history.value.filter { it.playedAt >= windowStart }

        val dateFmt = SimpleDateFormat("d MMM", Locale.US)
        val rangeLabel = when (period) {
            WrappedPeriod.WEEKLY -> "${dateFmt.format(Date(windowStart))} – ${dateFmt.format(Date(now))}"
            WrappedPeriod.MONTHLY -> "Last 30 Days"
            WrappedPeriod.YEARLY -> "2026 Year in Music"
        }

        val totalMin = records.sumOf { it.listenedMs.coerceAtLeast(30_000L) } / 60_000L
        val songCounts = mutableMapOf<String, Int>()
        val songObjMap = mutableMapOf<String, Song>()
        val artistCounts = mutableMapOf<String, Int>()
        val artistArtMap = mutableMapOf<String, String>()
        val vibeCounts = mutableMapOf<String, Int>()

        for (rec in records) {
            songObjMap[rec.song.id] = rec.song
            songCounts[rec.song.id] = (songCounts[rec.song.id] ?: 0) + 1

            val primaryArtist = rec.song.artist.substringBefore(",").substringBefore("&").trim()
            if (primaryArtist.isNotBlank()) {
                artistCounts[primaryArtist] = (artistCounts[primaryArtist] ?: 0) + 1
                if (artistArtMap[primaryArtist].isNullOrBlank() && rec.song.thumbnailUrl.isNotBlank()) {
                    artistArtMap[primaryArtist] = rec.song.thumbnailUrl
                }
            }
            for (tag in rec.song.tags) {
                vibeCounts[tag] = (vibeCounts[tag] ?: 0) + 1
            }
        }

        val topSongs = songCounts.entries
            .sortedByDescending { it.value }
            .take(10)
            .mapNotNull { (id, count) -> songObjMap[id]?.let { it to count } }

        val topArtists = artistCounts.entries
            .sortedByDescending { it.value }
            .take(8)
            .map { it.key to it.value }

        val topArtistName = topArtists.firstOrNull()?.first
        val topVibe = vibeCounts.maxByOrNull { it.value }?.key
            ?.replaceFirstChar { it.uppercase() }
            ?: "Eclectic Explorer"

        return WrappedSummary(
            period = period,
            dateRangeLabel = rangeLabel,
            totalMinutes = totalMin,
            totalStreams = records.size,
            uniqueArtists = artistCounts.size,
            topSong = topSongs.firstOrNull()?.first,
            topSongPlays = topSongs.firstOrNull()?.second ?: 0,
            topArtist = topArtistName,
            topArtistArtUrl = topArtistName?.let { artistArtMap[it] } ?: "",
            topSongs = topSongs,
            topArtists = topArtists,
            topVibe = topVibe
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
            val mins = recs.sumOf { it.listenedMs } / 60_000L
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
    }

    fun executeSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _searchQuery.value).trim()
        if (q.isBlank()) return
        _searchQuery.value = q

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
            if (results.isEmpty()) {
                _snackbarMessage.value = "No music tracks found. Try another song or artist."
            }
        }
    }

    fun playSong(song: Song, queueContext: List<Song> = emptyList(), contextLabel: String = "Musify") {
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
        trackStartPositionMs = 0L

        playJob?.cancel()
        playJob = viewModelScope.launch {
            val quality = getActiveStreamQuality()
            val resolved = ytRepo.extractAudioStream(song, quality)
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
        playSong(queue[nextIndex], queue, contextLabel = state.playingFromContext)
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
        playSong(queue[prevIndex], queue, contextLabel = state.playingFromContext)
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
        if (_settings.value.privateSession) return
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
        if (_settings.value.personalAiEnabled) {
            recomputeTasteProfile()
        }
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
        if (_playerState.value.currentSong?.id == song.id) {
            MusifyPlaybackBridge.syncNotificationState(
                liked = !exists,
                shuffle = _playerState.value.shuffleEnabled
            )
        }
        recomputeTasteProfile()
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
        dacHighRes24BitEnabled: Boolean = _settings.value.dacHighRes24BitEnabled
    ) {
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
            dacHighRes24BitEnabled = dacHighRes24BitEnabled
        )
        _settings.value = updated
        storage.saveSettings(updated)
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
