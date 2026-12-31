package com.ajayrajesh.musify.viewmodel

import android.app.Application
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ajayrajesh.musify.ai.TasteEngine
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionStatus
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionQualityLevel
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionJobState
import com.ajayrajesh.musify.audio.reconstruction.LosslessFlacCacheManager
import com.ajayrajesh.musify.audio.source.GenuineFlacServerSource
import com.ajayrajesh.musify.audio.source.SubsonicFlacClient
import com.ajayrajesh.musify.audio.reconstruction.ReconstructionJobManager
import com.ajayrajesh.musify.audio.reconstruction.InstalledModelInfo
import com.ajayrajesh.musify.audio.reconstruction.AudioModelManager
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.data.DataUsageTracker
import com.ajayrajesh.musify.data.LocalMusicScanner
import com.ajayrajesh.musify.data.LocalStorage
import com.ajayrajesh.musify.audio.studio.AutoEqProfileCatalog
import com.ajayrajesh.musify.audio.studio.AutoEqTextImporter
import com.ajayrajesh.musify.data.PlaylistFolder
import com.ajayrajesh.musify.player.NextTrackPreloadPlanner
import com.ajayrajesh.musify.player.QueueReorderEngine
import com.ajayrajesh.musify.security.LocalCrashReport
import com.ajayrajesh.musify.security.MusifyCrashLogStore
import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import com.ajayrajesh.musify.data.NetworkDiagnosticReport
import com.ajayrajesh.musify.data.PlaylistFolderStore
import com.ajayrajesh.musify.data.BulkLinkAndPlaylistExporter
import com.ajayrajesh.musify.data.ContentExclusionFilter
import com.ajayrajesh.musify.data.DownloadHealthAuditor
import com.ajayrajesh.musify.data.PlaylistExportFormat
import com.ajayrajesh.musify.data.StreamClientHealthStore
import com.ajayrajesh.musify.data.lyrics.CustomLyricsStore
import com.ajayrajesh.musify.player.PersistentQueueAndTombstoneStore
import com.ajayrajesh.musify.player.SavedPlaybackSession
import com.ajayrajesh.musify.data.StreamNetworkDiagnostics
import com.ajayrajesh.musify.data.UniversalPlaylistImporter
import com.ajayrajesh.musify.data.VerifiedStreamPinStore
import com.ajayrajesh.musify.data.TrackVersionMatcher
import com.ajayrajesh.musify.insights.MusifyWrappedEngine
import com.ajayrajesh.musify.widget.MusifyWidgetSnapshot
import com.ajayrajesh.musify.widget.MusifyWidgetStateStore
import com.ajayrajesh.musify.model.UserAccount
import com.ajayrajesh.musify.model.DevNotification
import com.ajayrajesh.musify.model.DetectedEmotion
import com.ajayrajesh.musify.data.UserAccountStore
import com.ajayrajesh.musify.data.DevNotificationRepository
import com.ajayrajesh.musify.data.LyricsRepository
import com.ajayrajesh.musify.data.SongAudioDownloader
import com.ajayrajesh.musify.data.YouTubeMusicRepository
import com.ajayrajesh.musify.model.ArtistProfileData
import com.ajayrajesh.musify.model.AudioFxPreset
import com.ajayrajesh.musify.model.AudioFxState
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DataUsageSnapshot
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.HomeSection
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.ListeningStatsSummary
import com.ajayrajesh.musify.model.LyricsData
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.PastWeekSummary
import com.ajayrajesh.musify.model.CrossfadeUiState
import com.ajayrajesh.musify.model.PlayerUiState
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.RepeatModeState
import com.ajayrajesh.musify.model.SearchArtistMix
import com.ajayrajesh.musify.data.YouTubeMetadataNormalizer
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.model.TasteProfile
import com.ajayrajesh.musify.model.TrackCredits
import com.ajayrajesh.musify.model.UpdateInfo
import com.ajayrajesh.musify.model.UserSettings
import com.ajayrajesh.musify.player.MusifyPlaybackBridge
import com.ajayrajesh.musify.player.PlaybackClockStallDetector
import com.ajayrajesh.musify.player.PlayerController
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import com.ajayrajesh.musify.search.SearchSuggestionPolicy
import com.ajayrajesh.musify.update.AppUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MusifyViewModel(application: Application) : AndroidViewModel(application) {

    private val storage = LocalStorage(application)
    private val ytRepo = YouTubeMusicRepository()
    private val streamClientHealth = StreamClientHealthStore(
        storageFile = File(application.filesDir, "musify_stream_health.json")
    )
    private val verifiedStreamPins = VerifiedStreamPinStore(
        storageFile = File(application.filesDir, "musify_stream_pins.tsv")
    )
    private val playlistFolderStore = PlaylistFolderStore(
        storageFile = File(application.filesDir, "musify_playlist_folders.tsv")
    )
    private val _activeAutoEqId = MutableStateFlow<String?>(null)
    val activeAutoEqId: StateFlow<String?> = _activeAutoEqId.asStateFlow()

    private val _activeCrossfeedLevel = MutableStateFlow(CrossfeedLevel.OFF)
    val activeCrossfeedLevel: StateFlow<CrossfeedLevel> = _activeCrossfeedLevel.asStateFlow()

    private val _binauralMonitorsEnabled = MutableStateFlow(false)
    val binauralMonitorsEnabled: StateFlow<Boolean> = _binauralMonitorsEnabled.asStateFlow()

    private val _lookaheadLimiterEnabled = MutableStateFlow(true)
    val lookaheadLimiterEnabled: StateFlow<Boolean> = _lookaheadLimiterEnabled.asStateFlow()

    private val _networkDiagnosticReport = MutableStateFlow<NetworkDiagnosticReport?>(null)
    val networkDiagnosticReport: StateFlow<NetworkDiagnosticReport?> = _networkDiagnosticReport.asStateFlow()

    private val _isRunningNetworkDiagnostics = MutableStateFlow(false)
    val isRunningNetworkDiagnostics: StateFlow<Boolean> = _isRunningNetworkDiagnostics.asStateFlow()

    private val _skipSilenceEnabled = MutableStateFlow(false)
    val skipSilenceEnabled: StateFlow<Boolean> = _skipSilenceEnabled.asStateFlow()

    private val _playlistFolders = MutableStateFlow(playlistFolderStore.getAllFolders())
    val playlistFolders: StateFlow<List<PlaylistFolder>> = _playlistFolders.asStateFlow()

    private val _localCrashLogs = MutableStateFlow(MusifyCrashLogStore.listReports(application))
    val localCrashLogs: StateFlow<List<LocalCrashReport>> = _localCrashLogs.asStateFlow()

    private val persistentQueueStore = PersistentQueueAndTombstoneStore(
        sessionFile = File(application.filesDir, "musify_last_session.json")
    )
    private val contentExclusionFilter = ContentExclusionFilter(
        storageFile = File(application.filesDir, "musify_excluded_artists.txt")
    )
    private val customLyricsStore = CustomLyricsStore(
        storageDir = File(application.filesDir, "custom_lyrics")
    )

    private val _isOffline = MutableStateFlow(!isNetworkAvailable())
    val isOffline: StateFlow<Boolean> = _isOffline.asStateFlow()

    private val _smartResumeSession = MutableStateFlow(persistentQueueStore.loadSession())
    val smartResumeSession: StateFlow<SavedPlaybackSession?> = _smartResumeSession.asStateFlow()

    private val _nightListeningEnabled = MutableStateFlow(false)
    val nightListeningEnabled: StateFlow<Boolean> = _nightListeningEnabled.asStateFlow()

    private val _studioNoiseGateEnabled = MutableStateFlow(false)
    val studioNoiseGateEnabled: StateFlow<Boolean> = _studioNoiseGateEnabled.asStateFlow()

    private val _studioTubeWarmth = MutableStateFlow(0f)
    val studioTubeWarmth: StateFlow<Float> = _studioTubeWarmth.asStateFlow()

    private val _studioChorusMix = MutableStateFlow(0f)
    val studioChorusMix: StateFlow<Float> = _studioChorusMix.asStateFlow()

    private val _excludedArtists = MutableStateFlow(contentExclusionFilter.listExcludedArtists())
    val excludedArtists: StateFlow<List<String>> = _excludedArtists.asStateFlow()

    private val _aiSlopFilterEnabled = MutableStateFlow(false)
    val aiSlopFilterEnabled: StateFlow<Boolean> = _aiSlopFilterEnabled.asStateFlow()

    private var dynamicPreloadedForId: String? = null
    private val playbackClockStallDetector = PlaybackClockStallDetector()
    private var networkScopeCallback: ConnectivityManager.NetworkCallback? = null
    private val lyricsRepo = LyricsRepository()
    private val tasteEngine = TasteEngine()
    private val appUpdater = AppUpdater(application)
    private val dataTracker = DataUsageTracker(application)
    private val songDownloader = SongAudioDownloader(application, ytRepo)
    private val audioModelManager = AudioModelManager(application, MusifyAudioEnhancer.processor.liteRtRuntime)
    private val _installedModelInfo = MutableStateFlow<InstalledModelInfo?>(null)
    val installedModelInfo: StateFlow<InstalledModelInfo?> = _installedModelInfo.asStateFlow()
    private val reconstructionManager = ReconstructionJobManager(application, MusifyAudioEnhancer.processor.liteRtRuntime)
    private val losslessFlacCache = LosslessFlacCacheManager(application, reconstructionManager)
    private val _losslessCacheBytes = MutableStateFlow(losslessFlacCache.totalCacheBytes())
    val losslessCacheBytes: StateFlow<Long> = _losslessCacheBytes.asStateFlow()
    private val _losslessCacheCount = MutableStateFlow(losslessFlacCache.cachedFileCount())
    val losslessCacheCount: StateFlow<Int> = _losslessCacheCount.asStateFlow()
    private var losslessUpgradeJob: Job? = null
    private val genuineFlacSource = GenuineFlacServerSource(application)
    val flacServerStatus: StateFlow<GenuineFlacServerSource.Status> = genuineFlacSource.status
    @Volatile private var activeGenuineServerFlacTrackId: String? = null
    @Volatile private var activeLosslessSourceTrackId: String? = null
    private val _reconstructionState = MutableStateFlow(ReconstructionJobState())
    val reconstructionState: StateFlow<ReconstructionJobState> = _reconstructionState.asStateFlow()
    private var reconstructionJob: Job? = null
    private val localScanner = LocalMusicScanner(application)
    private val accountStore = UserAccountStore(application)
    private val devNotifRepo = DevNotificationRepository(application)

    private val _currentUser = MutableStateFlow(accountStore.getCurrentUser())
    val currentUser: StateFlow<UserAccount?> = _currentUser.asStateFlow()

    private val _savedAccountCount = MutableStateFlow(accountStore.getAllAccounts().size)
    val savedAccountCount: StateFlow<Int> = _savedAccountCount.asStateFlow()

    private var backupSyncJob: Job? = null

    private val _devNotifications = MutableStateFlow(devNotifRepo.getCachedNotifications())
    val devNotifications: StateFlow<List<DevNotification>> = _devNotifications.asStateFlow()

    private val _hasUnreadDevNotifs = MutableStateFlow(devNotifRepo.hasUnread(_devNotifications.value))
    val hasUnreadDevNotifs: StateFlow<Boolean> = _hasUnreadDevNotifs.asStateFlow()

    private val _detectedEmotion = MutableStateFlow(DetectedEmotion.CHILL)
    val detectedEmotion: StateFlow<DetectedEmotion> = _detectedEmotion.asStateFlow()

    private val _playerState = MutableStateFlow(PlayerUiState())
    val playerState: StateFlow<PlayerUiState> = _playerState.asStateFlow()

    private val _audioFx = MutableStateFlow(AudioFxState())
    val audioFx: StateFlow<AudioFxState> = _audioFx.asStateFlow()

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

    private val _openedArtistProfile = MutableStateFlow<ArtistProfileData?>(null)
    val openedArtistProfile: StateFlow<ArtistProfileData?> = _openedArtistProfile.asStateFlow()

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

    private val _localDeviceSongs = MutableStateFlow<List<Song>>(emptyList())
    val localDeviceSongs: StateFlow<List<Song>> = _localDeviceSongs.asStateFlow()

    private val _isScanningLocalMusic = MutableStateFlow(false)
    val isScanningLocalMusic: StateFlow<Boolean> = _isScanningLocalMusic.asStateFlow()

    private val _isImportingPlaylist = MutableStateFlow(false)
    val isImportingPlaylist: StateFlow<Boolean> = _isImportingPlaylist.asStateFlow()

    private val _downloadingSongId = MutableStateFlow<String?>(null)
    val downloadingSongId: StateFlow<String?> = _downloadingSongId.asStateFlow()

    private val _downloadingSongTitle = MutableStateFlow<String?>(null)
    val downloadingSongTitle: StateFlow<String?> = _downloadingSongTitle.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    private val _pendingDownloadRequest = MutableStateFlow<Pair<Song, AudioQuality>?>(null)
    val pendingDownloadRequest: StateFlow<Pair<Song, AudioQuality>?> = _pendingDownloadRequest.asStateFlow()

    private var downloadJob: Job? = null
    private var batchDownloadJob: Job? = null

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
    private var updateDownloadJob: Job? = null

    val allMixPresets: List<MixPreset>
        get() = tasteEngine.buildDynamicMixes(
            languages = _currentUser.value?.languages?.ifEmpty { _onboarding.value.favoriteStyles } ?: _onboarding.value.favoriteStyles,
            favoriteArtists = _currentUser.value?.favoriteArtists?.ifEmpty { _onboarding.value.favoriteArtists } ?: _onboarding.value.favoriteArtists,
            history = _history.value,
            likedSongs = _likedSongs.value,
            emotion = _detectedEmotion.value
        )

    private var playJob: Job? = null
    private var lyricsJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var queueExpandJob: Job? = null
    private var fadeInJob: Job? = null
    private var crossfadeOutJob: Job? = null
    // --- Overlap crossfade state (ending track is carried by PlayerController's tail player) ---
    private val crossfadeTailLeadMs = 1_000L
    @Volatile private var crossfadeTailPending: Boolean = false
    @Volatile private var crossfadeOutgoingDurMs: Long = 0L
    @Volatile private var crossfadeHandoffUntilMs: Long = 0L
    @Volatile private var crossfadeOutgoingSong: Song? = null
    private val playRequestSeq = AtomicLong(0L)
    private var crossfadePrefetchedForId: String? = null
    private var crossfadeTailPreppedForId: String? = null
    private var activeTrackId: String? = null
    private var checkpointedHistoryForTrackId: String? = null
    private var trackWallStartMs: Long = 0L
    private var accumulatedActiveMs: Long = 0L
    private var lastTickSampleMs: Long = 0L
    private var prefetchJob: Job? = null
    private var plannedShuffleNextId: String? = null
    private var crossfadeTriggeredForId: String? = null

    @Volatile private var lastPlayedStreamUrl: String? = null
    @Volatile private var isCurrentTrackOffline: Boolean = false

    /** Songs skipped in a row because they could not be streamed; reset as soon as something plays. */
    private var consecutiveUnplayableSkips: Int = 0

    private val playerController = PlayerController(
        context = application,
        onPlaybackStateChanged = { isPlaying, ended ->
            if (isPlaying) consecutiveUnplayableSkips = 0
            _playerState.update { state ->
                state.copy(
                    isPlaying = isPlaying,
                    isLoadingStream = if (isPlaying) false else state.isLoadingStream
                )
            }
            syncHomeWidgets(isPlayingOverride = isPlaying)
            if (ended) {
                onTrackCompleted()
            }
        },
        onStreamError = { message -> handlePlayerError(message) },
        onBufferingChanged = { buffering ->
            _playerState.update { state ->
                if (state.currentSong == null) {
                    state
                } else if (!buffering && playJob?.isActive == true) {
                    // Keep loading spinner steady while playSong() / retry extraction is still running
                    state
                } else {
                    state.copy(isLoadingStream = buffering)
                }
            }
        }
    )

    private var lastErrorRetryTrackId: String? = null
    private var errorRetryCountForTrack: Int = 0
    private val failedStreamUrlsForTrack = LinkedHashSet<String>()

    /**
     * ExoPlayer failed to play the current stream (expired/403 URL, bad format, ...).
     * Never hits the internet for local or downloaded offline files.
     * For online streams, forces a fresh fallback client/mirror excluding the failed URL.
     */
    private fun handlePlayerError(message: String) {
        val song = _playerState.value.currentSong ?: return
        val reqToken = playRequestSeq.get()
        val rawResumePos = playerController.currentPositionMs().coerceAtLeast(0L)
        val resumePositionMs = if (rawResumePos < 4_000L) 0L else rawResumePos
        playbackClockStallDetector.reset()
        // Never leave the main player muted or track-switch flag stuck if an error strikes during a switch/crossfade.
        MusifyPlaybackBridge.isTrackSwitching = false
        fadeInJob?.cancel()
        fadeInJob = null
        crossfadeTailPending = false
        crossfadeHandoffUntilMs = 0L
        crossfadeOutgoingSong = null
        playerController.cancelCrossfadeTail()
        MusifyAudioEnhancer.processor.pcmCrossfade.resetToUnity()
        playerController.setVolume(1f)
        if (_playerState.value.crossfade.isActive) {
            _playerState.update { it.copy(crossfade = CrossfadeUiState()) }
        }
        if (song.localUri.isBlank() && !isCurrentTrackOffline) {
            streamClientHealth.recordFailure("PRIMARY_STREAM")
        }

        // If Android's AudioTrack/AudioSink rejected 24-bit/float PCM, downgrade immediately to
        // 16-bit Int PCM and replay the SAME stream URL without wasting stream retries or skipping!
        val isAudioSinkFailure = message.contains("AUDIO_TRACK", ignoreCase = true) ||
            message.contains("AudioSink", ignoreCase = true) ||
            message.contains("AudioTrack", ignoreCase = true) ||
            message.contains("UnhandledAudioFormat", ignoreCase = true)
        if (isAudioSinkFailure) {
            val didDowngrade = MusifyAudioEnhancer.forceFallbackTo16BitPcm()
            val replayUrl = lastPlayedStreamUrl?.takeIf { it.isNotBlank() }
            if (replayUrl != null && (didDowngrade || errorRetryCountForTrack == 0)) {
                errorRetryCountForTrack = 1
                lastErrorRetryTrackId = song.id
                playerController.replaceCurrentStream(song, replayUrl, resumePositionMs, true)
                playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                _snackbarMessage.value = "Switched live output to 16-bit PCM for smooth playback."
                return
            }
        }
        val isCachedLosslessFlac = activeLosslessSourceTrackId == song.id ||
            losslessFlacCache.isLosslessCacheUri(song.localUri) ||
            losslessFlacCache.isLosslessCacheUri(lastPlayedStreamUrl.orEmpty())
        val isGenuineServerFlac = activeGenuineServerFlacTrackId == song.id
        if (isCachedLosslessFlac || isGenuineServerFlac) {
            if (isGenuineServerFlac) {
                // Server FLAC failed (offline / moved / bad file): never retry it this session, fall back to live.
                genuineFlacSource.markPlaybackFailed(song.id)
                activeGenuineServerFlacTrackId = null
            } else {
                // Delete corrupted cached FLAC and recover smoothly to live streaming at the same position!
                losslessFlacCache.deleteCachedFlac(song.id)
                refreshLosslessCacheStats()
                activeLosslessSourceTrackId = null
            }
            isCurrentTrackOffline = false
            val streamSong = song.copy(localUri = "")
            MusifyNeuralCore.updateFlacPipelineStatus(
                losslessModeActive = LosslessFlacCacheManager.isEligibleForLosslessFlac(getActiveStreamQuality()),
                flacContainerActive = false,
                statusLabel = if (isGenuineServerFlac) "Server FLAC failed — recovering live stream..." else "Cached FLAC failed — recovering live stream..."
            )
            _playerState.update { it.copy(isLoadingStream = true) }
            lastPlayedStreamUrl?.let { failedStreamUrlsForTrack.add(it) }
            playJob?.cancel()
            playJob = viewModelScope.launch {
                val resolved = ytRepo.extractFreshAudioStream(streamSong, getActiveStreamQuality(), excludeUrl = null, forceMirrorRescue = true)
                if (playRequestSeq.get() != reqToken || activeTrackId != song.id) return@launch
                if (resolved != null) {
                    lastPlayedStreamUrl = resolved.streamUrl
                    MusifyNeuralCore.updateSourceFormat(resolved.credits.audioCodec, resolved.credits.bitrateKbps, isOfflineVault = false)
                    playerController.playAudioStream(resolved.song.copy(id = song.id), resolved.streamUrl, song.thumbnailUrl, initialVolume = 1f, startPositionMs = resumePositionMs)
                    playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                    _playerState.update { it.copy(currentSong = streamSong, currentCredits = resolved.credits) }
                    _snackbarMessage.value = "Recovered playback via live stream after FLAC error."
                } else {
                    _playerState.update { it.copy(isLoadingStream = false, isPlaying = false) }
                    skipAfterUnplayable(streamSong)
                }
            }
            return
        }
        if (song.localUri.isNotBlank() || isCurrentTrackOffline) {
            _playerState.update { it.copy(isLoadingStream = false, isPlaying = false) }
            _snackbarMessage.value = "Could not play offline file for '${song.title}'. Please re-download it."
            skipAfterUnplayable(song)
            return
        }
        if (lastErrorRetryTrackId != song.id) {
            lastErrorRetryTrackId = song.id
            errorRetryCountForTrack = 0
            failedStreamUrlsForTrack.clear()
        }
        lastPlayedStreamUrl?.takeIf { it.isNotBlank() }?.let { failedStreamUrlsForTrack.add(it) }
        if (errorRetryCountForTrack < 3) {
            errorRetryCountForTrack++
            val attempt = errorRetryCountForTrack
            // Attempt 1: refresh the EXACT same videoId via NewPipe -> Innertube (no mirror substitution).
            // Attempt 2: refresh the EXACT same videoId via alternate Innertube clients (skipNewPipe = true).
            // Attempt 3: only if the original videoId itself is dead, try strictly verified mirror rescue.
            val useMirror = attempt >= 3
            val skipNewPipe = attempt == 2
            val excludedSnapshot = failedStreamUrlsForTrack.toSet()
            Log.w("MusifyPlayback", "[song=${song.id}] playback error ($message) -> retry $attempt/3 (skipNewPipe=$skipNewPipe, mirror=$useMirror)")
            _playerState.update { it.copy(isLoadingStream = true) }
            playJob?.cancel()
            playJob = viewModelScope.launch {
                try {
                    if (attempt > 1) delay(350L)
                    val resolved = ytRepo.extractFreshAudioStream(
                        song = song,
                        quality = getActiveStreamQuality(),
                        excludeUrl = lastPlayedStreamUrl,
                        forceMirrorRescue = useMirror,
                        excludeUrls = excludedSnapshot,
                        skipNewPipe = skipNewPipe,
                        allowMirrorRescue = useMirror
                    )
                    if (playRequestSeq.get() != reqToken || _playerState.value.currentSong?.id != song.id) {
                        return@launch
                    }
                    if (resolved != null) {
                        lastPlayedStreamUrl = resolved.streamUrl
                        MusifyNeuralCore.updateSourceFormat(resolved.credits.audioCodec, resolved.credits.bitrateKbps, isOfflineVault = false)
                        // Keep original song.id on the MediaItem so togglePlayPause() never mismatches after mirror rescue!
                        val playbackSong = song.copy(
                            durationSec = if (resolved.song.durationSec > 0L) resolved.song.durationSec else song.durationSec
                        )
                        streamClientHealth.recordSuccess(if (useMirror) "MIRROR_RESCUE" else "INNERTUBE_FALLBACK")
                        playerController.playAudioStream(playbackSong, resolved.streamUrl, song.thumbnailUrl, initialVolume = 1f, startPositionMs = resumePositionMs)
                        playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                        return@launch
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
                if (playRequestSeq.get() == reqToken && _playerState.value.currentSong?.id == song.id) {
                    _playerState.update { it.copy(isLoadingStream = false, isPlaying = false, crossfade = CrossfadeUiState()) }
                    _snackbarMessage.value = "Couldn't stream '${song.title}' right now. Try another track."
                    skipAfterUnplayable(song)
                }
            }
        } else {
            _playerState.update { it.copy(isLoadingStream = false, isPlaying = false) }
            _snackbarMessage.value = "Couldn't stream '${song.title}' right now."
            skipAfterUnplayable(song)
        }
    }

    /**
     * Keeps background playback alive: a track that cannot be streamed (expired URL, removed
     * video, unplayable mix item) is skipped instead of leaving the player stopped.
     * Capped so a fully broken queue or no network cannot skip forever.
     */
    private fun resolveNetworkScope(): StreamClientHealthStore.NetworkScope = try {
        val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ->
                StreamClientHealthStore.NetworkScope.OFFLINE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                StreamClientHealthStore.NetworkScope.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                StreamClientHealthStore.NetworkScope.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                StreamClientHealthStore.NetworkScope.ETHERNET
            else -> StreamClientHealthStore.NetworkScope.OTHER
        }
    } catch (_: Exception) {
        StreamClientHealthStore.NetworkScope.OTHER
    }

    private fun registerNetworkScopeMonitor() {
        runCatching {
            val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            streamClientHealth.invalidateNetworkScope(resolveNetworkScope())
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    viewModelScope.launch {
                        val wasOffline = _isOffline.value
                        _isOffline.value = false
                        if (streamClientHealth.invalidateNetworkScope(resolveNetworkScope())) {
                            ytRepo.clearStreamUrlCache()
                            playbackClockStallDetector.reset()
                        }
                        if (wasOffline) {
                            val st = _playerState.value
                            val cur = st.currentSong
                            if (cur != null && !st.isPlaying && !st.isLoadingStream && cur.localUri.isBlank() && playerController.isIdleOrEnded()) {
                                playSong(cur, st.queue.ifEmpty { listOf(cur) }, contextLabel = st.playingFromContext)
                            }
                        }
                    }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val scope = when {
                        !networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ->
                            StreamClientHealthStore.NetworkScope.OFFLINE
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                            StreamClientHealthStore.NetworkScope.WIFI
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                            StreamClientHealthStore.NetworkScope.CELLULAR
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                            StreamClientHealthStore.NetworkScope.ETHERNET
                        else -> StreamClientHealthStore.NetworkScope.OTHER
                    }
                    if (streamClientHealth.invalidateNetworkScope(scope)) {
                        ytRepo.clearStreamUrlCache()
                        playbackClockStallDetector.reset()
                    }
                }

                override fun onLost(network: Network) {
                    viewModelScope.launch {
                        _isOffline.value = !isNetworkAvailable()
                        streamClientHealth.invalidateNetworkScope(StreamClientHealthStore.NetworkScope.OFFLINE)
                        playbackClockStallDetector.reset()
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            networkScopeCallback = callback
        }
    }

    fun getStreamClientHealthSnapshot(): Map<String, StreamClientHealthStore.ClientHealthSnapshot> =
        streamClientHealth.snapshot()

    private fun isNetworkAvailable(): Boolean = try {
        val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        // Doze / screen-off frequently drops NET_CAPABILITY_VALIDATED transiently even while audio sockets work.
        // Checking NET_CAPABILITY_INTERNET prevents background playback from dying unnecessarily at night.
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }

    private fun skipAfterUnplayable(song: Song) {
        if (song.localUri.isBlank() && !isNetworkAvailable()) {
            _snackbarMessage.value = "No internet connection. Playback paused - tap play when you're back online."
            return
        }
        if (consecutiveUnplayableSkips >= 10) {
            consecutiveUnplayableSkips = 0
            return
        }
        consecutiveUnplayableSkips++
        Log.w("MusifyPlayback", "[song=${song.id}] giving up -> auto-skip #$consecutiveUnplayableSkips")
        viewModelScope.launch {
            delay(350L)
            val state = _playerState.value
            if (state.currentSong?.id == song.id && !state.isPlaying) {
                playNextSafely(isAutoCrossfade = false)
            }
        }
    }

    /**
     * Guarantees uninterrupted playback: if the queue has a next track, plays it immediately;
     * if at the end of the queue (or queue only has 1 song), fetches fresh YouTube Music tracks
     * asynchronously and seamlessly starts the next playable song.
     */
    private fun playNextSafely(isAutoCrossfade: Boolean = false) {
        val state = _playerState.value
        val queue = state.queue
        val anchor = state.currentSong ?: return

        val hasNextInQueue = (state.shuffleEnabled && queue.size > 1) ||
            (state.currentIndex + 1 < queue.size) ||
            (state.repeatMode == RepeatModeState.ALL && queue.size > 1)

        if (hasNextInQueue) {
            skipNext(isAutoCrossfade = isAutoCrossfade)
            return
        }

        if (!_settings.value.autoQueueRecommendations || anchor.localUri.isNotBlank()) return

        viewModelScope.launch {
            val fresh = fetchFreshNextBatch(anchor, queue)
            if (fresh.isEmpty()) return@launch
            val merged = (_playerState.value.queue + fresh).distinctBy { it.id }
            baseUnrankedQueue = (baseUnrankedQueue + fresh).distinctBy { it.id }
            _playerState.update { it.copy(queue = merged) }
            val currentIdx = merged.indexOfFirst { it.id == anchor.id }.coerceAtLeast(0)
            val nextTrack = merged.getOrNull(currentIdx + 1) ?: return@launch
            playSong(
                song = nextTrack,
                queueContext = merged,
                contextLabel = _playerState.value.playingFromContext,
                lockToPlaylist = isQueueLockedToPlaylist,
                isAutoCrossfade = isAutoCrossfade,
                isUserExplicitSelection = false
            )
        }
    }

    private suspend fun fetchFreshNextBatch(anchorSong: Song, currentQueue: List<Song>): List<Song> {
        val existingIds = currentQueue.mapTo(mutableSetOf()) { it.id }
        val existingCoreKeys = currentQueue
            .mapNotNull { YouTubeMetadataNormalizer.coreTrackKey(it.title).takeIf { k -> k.length >= 3 } }
            .toMutableSet()
        YouTubeMetadataNormalizer.coreTrackKey(anchorSong.title).takeIf { it.length >= 3 }?.let { existingCoreKeys.add(it) }
        val freshTracks = mutableListOf<Song>()

        fun tryAddCandidate(s: Song) {
            if (s.id in existingIds) return
            val key = YouTubeMetadataNormalizer.coreTrackKey(s.title)
            if (key.length >= 3 && existingCoreKeys.any { ex -> ex == key || (ex.length >= 5 && key.contains(ex)) || (key.length >= 5 && ex.contains(key)) }) {
                return
            }
            freshTracks.add(s)
            existingIds.add(s.id)
            if (key.length >= 3) existingCoreKeys.add(key)
        }

        // 1. Official YouTube Music Up-Next radio for the playing track (pure ATV audio songs, zero videos!)
        val ytmUpNext = ytRepo.fetchYouTubeMusicUpNext(anchorSong.id, anchorSong.artist)
        for (s in ytmUpNext) {
            tryAddCandidate(s)
        }

        // 2. If AI Upcoming is ON and not locked to a single artist radio, diversify with similar artists & TasteEngine
        val lockedArtist = lockedArtistRadioName
        if (!lockedArtist.isNullOrBlank()) {
            val strictFound = ytRepo.searchArtistTracksStrict(lockedArtist, _settings.value.youtubeApiKey)
            for (s in strictFound) {
                tryAddCandidate(s)
            }
        } else {
            val queries = mutableListOf<String>()
            val baseArtist = anchorSong.artist.substringBefore(",").substringBefore("&").trim()
            if (baseArtist.length >= 2 && !baseArtist.equals("Unknown Artist", true) && !baseArtist.equals("Musify Artist", true)) {
                val similar = ytRepo.fetchSimilarArtists(baseArtist).take(2)
                similar.forEach { sim -> queries.add("$sim top songs") }
            }
            _tasteProfile.value.recommendedQueries.take(3).forEach { q ->
                queries.add(q.replace(Regex("\\b(mix|playlist)\\b", RegexOption.IGNORE_CASE), "").trim())
            }
            if (queries.isEmpty()) {
                val lang = _onboarding.value.favoriteStyles.firstOrNull() ?: "Malayalam"
                queries.add("$lang trending hit songs")
            }

            for (q in queries.filter { it.isNotBlank() }.distinct().take(3)) {
                if (freshTracks.size >= 24) break
                val found = ytRepo.searchMusicOnly(q, _settings.value.youtubeApiKey)
                for (s in found) {
                    tryAddCandidate(s)
                }
            }
        }

        // Independent final admission gate: mixes, videos and podcasts never reach the AI ranker or the queue.
        freshTracks.retainAll {
            YouTubeMetadataNormalizer.isQueueAdmissible(it) &&
                !persistentQueueStore.isDismissed(it.id) &&
                !contentExclusionFilter.shouldFilterOut(it)
        }

        return if (_aiUpcomingMode.value && _settings.value.personalAiEnabled) {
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
    }

    init {
        ytRepo.attachReliabilityStores(streamClientHealth, verifiedStreamPins)
        playerController.connect()
        wirePlaybackBridge()
        val initQ = getActiveStreamQuality()
        MusifyAudioEnhancer.setLevel(initQ.linkedEnhancerLevel())
        MusifyAudioEnhancer.setStreamQuality(initQ)
        MusifyAudioEnhancer.setMode(application, _settings.value.spatialAudioMode)
        MusifyAudioEnhancer.setNormalizeVolume(_settings.value.normalizeVolume)
        recomputeTasteProfile()
        loadPersonalizedHome()
        registerNetworkScopeMonitor()
        startBackgroundTickers()
        checkForAppUpdates(silent = true)
        refreshDevNotifications()
        viewModelScope.launch(Dispatchers.IO) {
            _installedModelInfo.value = audioModelManager.initializeSavedOrBundledModel()
        }
    }

    fun isVaultHardwareEncrypted(): Boolean =
        MusifyVaultCrypto.isHardwareKeystoreAvailable() && storage.isVaultEncrypted()

    fun hasVaultPin(): Boolean = _settings.value.vaultPinHash.isNotBlank()

    fun verifyVaultPin(pin: String): Boolean {
        val storedHash = _settings.value.vaultPinHash
        if (storedHash.isBlank()) return true
        val valid = MusifyVaultCrypto.verifyPin(pin, storedHash)
        if (valid && !storedHash.startsWith("pbkdf2_pin_v1$")) {
            updateSettings(vaultPinHash = MusifyVaultCrypto.hashPin(pin))
        }
        return valid
    }

    fun setVaultPin(pin: String) {
        if (pin.length != 4 || !pin.all { it.isDigit() }) {
            _snackbarMessage.value = "PIN must be 4 digits"
            return
        }
        updateSettings(vaultPinHash = MusifyVaultCrypto.hashPin(pin))
        _snackbarMessage.value = "PIN Lock enabled"
    }

    fun clearVaultPin() {
        updateSettings(vaultPinHash = "")
        _snackbarMessage.value = "PIN Lock disabled"
    }

    // Inbuilt Username + Password + DOB Account System
    private fun restoreUserLibraryFromExternalIfAvailable(username: String) {
        val backupJson = accountStore.getBackedUpLibraryJson(username) ?: return
        if (storage.importLibraryBackupJson(backupJson)) {
            _likedSongs.value = storage.getLikedSongs()
            _playlists.value = storage.getPlaylists()
            _history.value = storage.getHistory()
            _recentSearches.value = storage.getRecentSearches()
        }
    }

    private fun scheduleExternalBackupSync() {
        val active = _currentUser.value ?: return
        backupSyncJob?.cancel()
        backupSyncJob = viewModelScope.launch(Dispatchers.IO) {
            delay(800L)
            runCatching {
                val snapshotJson = storage.exportLibraryBackupJson()
                accountStore.syncUserLibraryBackup(active.username, snapshotJson)
            }
        }
    }

    fun restoreAccountBackupFromUri(uri: Uri): Pair<Boolean, String> {
        val restoredCount = accountStore.restoreFromBackupUri(uri)
        val total = accountStore.getAllAccounts().size
        _savedAccountCount.value = total
        return if (restoredCount > 0) {
            val msg = "Restored $restoredCount account${if (restoredCount > 1) "s" else ""} from backup! Log in now."
            _snackbarMessage.value = msg
            true to msg
        } else {
            false to "Selected file is not a valid Musify backup (.mbak)."
        }
    }

    fun loginWithUsername(username: String, password: String): String? {
        val res = accountStore.login(username, password)
        return res.fold(
            onSuccess = { acc ->
                _currentUser.value = acc
                _savedAccountCount.value = accountStore.getAllAccounts().size
                restoreUserLibraryFromExternalIfAvailable(acc.username)
                updateSettings(listenerName = acc.displayName)
                if (acc.languages.isNotEmpty() || acc.favoriteArtists.isNotEmpty()) {
                    val prefs = OnboardingPreferences(
                        completed = true,
                        favoriteArtists = acc.favoriteArtists,
                        favoriteStyles = acc.languages
                    )
                    _onboarding.value = prefs
                    storage.saveOnboardingPreferences(prefs)
                }
                recomputeTasteProfile()
                loadPersonalizedHome()
                scheduleExternalBackupSync()
                _snackbarMessage.value = "Welcome back, ${acc.displayName}!"
                null
            },
            onFailure = { it.message ?: "Login failed" }
        )
    }

    private val _lastGeneratedRecoveryCode = MutableStateFlow<String?>(null)
    val lastGeneratedRecoveryCode: StateFlow<String?> = _lastGeneratedRecoveryCode.asStateFlow()

    fun dismissRecoveryCodeBanner() {
        _lastGeneratedRecoveryCode.value = null
    }

    fun deleteActiveAccount() {
        if (accountStore.deleteActiveAccount()) {
            storage.clearHistoryAndAiData()
            _history.value = emptyList()
            _recentSearches.value = emptyList()
            _currentUser.value = null
            _savedAccountCount.value = accountStore.getAllAccounts().size
            _snackbarMessage.value = "Account deleted from this device"
        }
    }

    fun signUpWithUsername(username: String, password: String, dob: String, displayName: String): String? {
        val res = accountStore.signUpWithRecoveryCode(username, password, dob, displayName)
        return res.fold(
            onSuccess = { outcome ->
                val acc = outcome.account
                _currentUser.value = acc
                _savedAccountCount.value = accountStore.getAllAccounts().size
                _lastGeneratedRecoveryCode.value = outcome.recoveryCode
                updateSettings(listenerName = acc.displayName)
                val prefs = OnboardingPreferences(completed = false)
                _onboarding.value = prefs
                storage.saveOnboardingPreferences(prefs)
                scheduleExternalBackupSync()
                _snackbarMessage.value = "Account created! Save Recovery Code: ${outcome.recoveryCode}"
                null
            },
            onFailure = { it.message ?: "Sign up failed" }
        )
    }

    fun recoverPasswordWithDob(username: String, dob: String, newPassword: String): String? {
        val res = accountStore.resetPasswordWithDob(username, dob, newPassword)
        return res.fold(
            onSuccess = { acc ->
                _currentUser.value = acc
                _savedAccountCount.value = accountStore.getAllAccounts().size
                restoreUserLibraryFromExternalIfAvailable(acc.username)
                updateSettings(listenerName = acc.displayName)
                if (acc.languages.isNotEmpty() || acc.favoriteArtists.isNotEmpty()) {
                    val prefs = OnboardingPreferences(
                        completed = true,
                        favoriteArtists = acc.favoriteArtists,
                        favoriteStyles = acc.languages
                    )
                    _onboarding.value = prefs
                    storage.saveOnboardingPreferences(prefs)
                }
                recomputeTasteProfile()
                loadPersonalizedHome()
                scheduleExternalBackupSync()
                _snackbarMessage.value = "Password updated! Welcome back, ${acc.displayName}."
                null
            },
            onFailure = { it.message ?: "Recovery failed" }
        )
    }

    fun updateUserProfile(
        displayName: String? = null,
        dob: String? = null,
        avatarUri: String? = null,
        languages: List<String>? = null,
        favoriteArtists: List<String>? = null
    ) {
        val updated = accountStore.updateActiveProfile(
            displayName = displayName,
            dob = dob,
            avatarUri = avatarUri,
            languages = languages,
            favoriteArtists = favoriteArtists
        ) ?: return
        _currentUser.value = updated
        if (displayName != null) {
            updateSettings(listenerName = updated.displayName)
        }
        if (languages != null || favoriteArtists != null) {
            val prefs = OnboardingPreferences(
                completed = true,
                favoriteArtists = updated.favoriteArtists,
                favoriteStyles = updated.languages
            )
            _onboarding.value = prefs
            storage.saveOnboardingPreferences(prefs)
            recomputeTasteProfile()
            loadPersonalizedHome()
        }
        scheduleExternalBackupSync()
        _snackbarMessage.value = "Profile saved"
    }

    fun logoutAccount() {
        scheduleExternalBackupSync()
        accountStore.logout()
        _currentUser.value = null
        _savedAccountCount.value = accountStore.getAllAccounts().size
        _snackbarMessage.value = "Signed out"
    }

    fun refreshDevNotifications() {
        viewModelScope.launch {
            val list = devNotifRepo.fetchNotifications()
            _devNotifications.value = list
            _hasUnreadDevNotifs.value = devNotifRepo.hasUnread(list)
        }
    }

    fun markDevNotificationsSeen() {
        devNotifRepo.markAllSeen(_devNotifications.value)
        _hasUnreadDevNotifs.value = false
    }


    fun exportEncryptedLibraryBackup(passphrase: String) {
        if (passphrase.length < 8) {
            _snackbarMessage.value = "Use a strong passphrase of at least 8 characters"
            return
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val plainJson = storage.exportLibraryBackupJson()
                    val blob = MusifyVaultCrypto.encryptBackupWithPassphrase(plainJson, passphrase)
                    val outDir = File(getApplication<Application>().cacheDir, "vault_backups").apply { mkdirs() }
                    val file = File(outDir, "Musify_Backup_${System.currentTimeMillis()}.musifyvault")
                    file.writeBytes(blob)
                    file
                }
            }
            res.onSuccess { file ->
                val app = getApplication<Application>()
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Musify Library Backup")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(Intent.createChooser(share, "Save Backup").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                _snackbarMessage.value = "Backup ready to save"
            }.onFailure {
                _snackbarMessage.value = "Backup failed: ${it.message ?: "Error"}"
            }
        }
    }

    fun importEncryptedLibraryBackup(
        bytes: ByteArray,
        passphrase: String,
        replaceExisting: Boolean = false
    ) {
        viewModelScope.launch {
            val strategy = if (replaceExisting) {
                LocalStorage.BackupImportStrategy.REPLACE
            } else {
                LocalStorage.BackupImportStrategy.MERGE
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val plain = MusifyVaultCrypto.decryptBackupWithPassphrase(bytes, passphrase)
                    storage.importLibraryBackupJson(plain, strategy)
                }.getOrDefault(false)
            }
            if (ok) {
                _likedSongs.value = storage.getLikedSongs()
                _playlists.value = storage.getPlaylists()
                _history.value = storage.getHistory()
                _recentSearches.value = storage.getRecentSearches()
                recomputeTasteProfile()
                _snackbarMessage.value = "Backup restored successfully!"
            } else {
                _snackbarMessage.value = "Wrong passphrase or invalid backup file"
            }
        }
    }

    // Live FX Studio controls
    fun applyAudioFxPreset(preset: AudioFxPreset) {
        val next = AudioFxState(
            preset = preset,
            speed = preset.speed,
            pitch = preset.pitch,
            reverbMix = preset.reverbMix,
            orbital8D = preset.orbital8D,
            lofiWarmth = preset.lofiWarmth,
            orbitalSpeakerFlow = preset.orbitalSpeakerFlow,
            orbitalSpeed = preset.orbitalSpeed,
            spatialDimension = preset.spatialDimension
        )
        _audioFx.value = next
        playerController.setPlaybackSpeedAndPitch(next.speed, next.pitch)
        _snackbarMessage.value = "FX Studio: ${preset.label}"
    }

    fun updateCustomAudioFx(
        speed: Float = _audioFx.value.speed,
        pitch: Float = _audioFx.value.pitch,
        reverbMix: Float = _audioFx.value.reverbMix,
        orbital8D: Boolean = _audioFx.value.orbital8D,
        lofiWarmth: Float = _audioFx.value.lofiWarmth,
        orbitalSpeakerFlow: Boolean = _audioFx.value.orbitalSpeakerFlow,
        orbitalSpeed: Float = _audioFx.value.orbitalSpeed,
        spatialDimension: Int = _audioFx.value.spatialDimension
    ) {
        val next = AudioFxState(
            preset = AudioFxPreset.CUSTOM,
            speed = speed.coerceIn(0.65f, 1.50f),
            pitch = pitch.coerceIn(0.75f, 1.35f),
            reverbMix = reverbMix.coerceIn(0f, 0.85f),
            orbital8D = orbital8D,
            lofiWarmth = lofiWarmth.coerceIn(0f, 1f),
            orbitalSpeakerFlow = orbitalSpeakerFlow,
            orbitalSpeed = orbitalSpeed.coerceIn(0.05f, 0.55f),
            spatialDimension = spatialDimension.coerceIn(8, 128)
        )
        _audioFx.value = next
        playerController.setPlaybackSpeedAndPitch(next.speed, next.pitch)
    }

    // Artist Profile Page
    fun openArtistProfile(rawArtistName: String) {
        val clean = rawArtistName.substringBefore(",").substringBefore("&").substringBefore(" feat.").trim()
        if (clean.length < 2) return

        val cachedImg = _artistImageMap.value[clean.lowercase()].orEmpty()
        _openedArtistProfile.value = ArtistProfileData(
            artistName = clean,
            portraitUrl = cachedImg,
            topSongs = emptyList(),
            similarArtists = emptyList(),
            isLoading = true
        )

        viewModelScope.launch {
            val portrait = ytRepo.fetchArtistPortraitUrl(clean) ?: cachedImg
            if (portrait.isNotBlank()) {
                _artistImageMap.update { it + (clean.lowercase() to portrait) }
            }
            val tracks = ytRepo.searchArtistTracksStrict(clean, _settings.value.youtubeApiKey)
            val similar = ytRepo.fetchSimilarArtists(clean)

            _openedArtistProfile.value = ArtistProfileData(
                artistName = clean,
                portraitUrl = portrait,
                topSongs = tracks,
                similarArtists = similar,
                isLoading = false
            )

            // Prefetch portraits for similar artists silently
            if (!isDataSaverActive()) {
                for (sim in similar.take(6)) {
                    val key = sim.lowercase()
                    if (_artistImageMap.value[key].isNullOrBlank()) {
                        val simPic = ytRepo.fetchArtistPortraitUrl(sim)
                        if (!simPic.isNullOrBlank()) {
                            _artistImageMap.update { it + (key to simPic) }
                        }
                    }
                }
            }
        }
    }

    fun closeArtistProfile() {
        _openedArtistProfile.value = null
    }

    fun prefetchArtistPortraits(artistNames: List<String>) {
        viewModelScope.launch {
            for (raw in artistNames.distinct()) {
                val clean = raw.trim()
                val key = clean.lowercase()
                if (clean.length < 2 || !_artistImageMap.value[key].isNullOrBlank()) continue
                val url = ytRepo.fetchArtistPortraitUrl(clean)
                if (!url.isNullOrBlank()) {
                    _artistImageMap.update { it + (key to url) }
                }
            }
        }
    }


    fun playArtistRadioStrict(artistName: String, songs: List<Song>, startSong: Song? = null) {
        if (songs.isEmpty()) return
        lockedArtistRadioName = artistName
        playSong(
            song = startSong ?: songs.first(),
            queueContext = songs,
            contextLabel = "$artistName Radio",
            lockToPlaylist = false
        )
    }

    // Local Phone Music Scanner
    fun scanLocalDeviceMusic() {
        if (_isScanningLocalMusic.value) return
        viewModelScope.launch {
            _isScanningLocalMusic.value = true
            val found = localScanner.scanDeviceMusic()
            _localDeviceSongs.value = found
            _isScanningLocalMusic.value = false
            if (found.isEmpty()) {
                _snackbarMessage.value = "No local audio files found on device"
            }
        }
    }

    // YouTube Playlist Link Importer
    fun importPlaylistFromUrl(url: String) {
        val clean = url.trim()
        if (clean.isBlank() || _isImportingPlaylist.value) return
        viewModelScope.launch {
            _isImportingPlaylist.value = true
            _snackbarMessage.value = "Importing playlist..."
            val imported = ytRepo.importYouTubePlaylist(clean)
            _isImportingPlaylist.value = false
            if (imported != null) {
                val (title, songs) = imported
                createPlaylistWithSongs(title, songs)
                _snackbarMessage.value = "Imported '$title' (${songs.size} tracks)"
            } else {
                _snackbarMessage.value = "Couldn't import playlist. Make sure the link is a valid public playlist."
            }
        }
    }

    // Batch Download for Playlists / Liked Songs / Artist Top 5
    fun downloadSongsBatch(songs: List<Song>, quality: AudioQuality) {
        val toDownload = songs.distinctBy { it.id }
            .filter { s -> _downloadedTracks.value.none { it.song.id == s.id } && s.localUri.isBlank() }
        if (toDownload.isEmpty()) {
            _snackbarMessage.value = "All tracks are already downloaded offline!"
            return
        }
        if (batchDownloadJob?.isActive == true || _downloadingSongId.value != null) {
            _snackbarMessage.value = "Download already in progress..."
            return
        }

        val effectiveQuality = if (quality == AudioQuality.AUTO) getActiveStreamQuality() else quality
        
        batchDownloadJob = viewModelScope.launch {
            var completedCount = 0
            _snackbarMessage.value = "Batch downloading ${toDownload.size} songs..."
            try {
                for ((idx, song) in toDownload.withIndex()) {
                    _downloadingSongId.value = song.id
                    _downloadingSongTitle.value = "(${idx + 1}/${toDownload.size}) ${song.title}"
                    _downloadProgress.value = 0f

                    val res = songDownloader.downloadSong(song, effectiveQuality) { prog ->
                        _downloadProgress.value = prog
                    }
                    res.onSuccess { downloaded ->
                        completedCount++
                        val labeled = downloaded.copy(quality = quality, qualityLabel = quality.label)
                        val updated = listOf(labeled) + _downloadedTracks.value.filterNot { it.song.id == labeled.song.id }
                        _downloadedTracks.value = updated
                        storage.saveDownloadedTracks(updated)
                        cacheLyricsForOffline(labeled.song)
                    }
                }
                _snackbarMessage.value = "Offline songs saved $completedCount/${toDownload.size} songs"
            } catch (_: CancellationException) {
                _snackbarMessage.value = "Batch download stopped ($completedCount saved)"
            } finally {
                _downloadingSongId.value = null
                _downloadingSongTitle.value = null
                _downloadProgress.value = 0f
            }
        }
    }

    private fun cacheLyricsForOffline(song: Song) {
        if (storage.getCachedLyrics(song.id) != null) return
        viewModelScope.launch {
            val lyr = lyricsRepo.fetchLyrics(song.title, song.artist, song.durationSec)
            if (lyr != null) {
                storage.saveCachedLyrics(song.id, lyr)
            }
        }
    }

    fun removeSongFromQueue(index: Int) {
        val state = _playerState.value
        if (index !in state.queue.indices || index == state.currentIndex) return
        val removed = state.queue[index]
        persistentQueueStore.markDismissed(removed.id)
        val updated = state.queue.toMutableList().apply { removeAt(index) }
        val newCurrentIdx = if (index < state.currentIndex) state.currentIndex - 1 else state.currentIndex
        _playerState.update { it.copy(queue = updated, currentIndex = newCurrentIdx) }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val state = _playerState.value
        val res = QueueReorderEngine.moveItem(state.queue, state.currentIndex, fromIndex, toIndex)
        if (res.queue !== state.queue) {
            _playerState.update { it.copy(queue = res.queue, currentIndex = res.currentIndex) }
        }
    }

    fun setSkipSilenceEnabled(enabled: Boolean) {
        _skipSilenceEnabled.value = enabled
        MusifyAudioEnhancer.setSkipSilenceEnabled(enabled)
        _snackbarMessage.value = if (enabled) "Skip Silence ON" else "Skip Silence OFF"
    }

    fun importCustomAutoEqText(profileName: String, equaliserApoText: String): Boolean {
        val parsed = AutoEqTextImporter.parseEqualizerApoText(profileName, equaliserApoText)
        if (parsed == null) {
            _snackbarMessage.value = "Invalid AutoEQ text (needs 'Filter N: ON PK Fc ... Gain ... Q ...')"
            return false
        }
        _activeAutoEqId.value = parsed.id
        MusifyAudioEnhancer.setAutoEqProfile(parsed)
        _snackbarMessage.value = "Applied Custom AutoEQ: ${parsed.name} (${parsed.bands.size} bands)"
        return true
    }

    fun createPlaylistFolder(name: String) {
        val created = playlistFolderStore.createFolder(name)
        if (created != null) {
            _playlistFolders.value = playlistFolderStore.getAllFolders()
            _snackbarMessage.value = "Folder '${created.name}' created"
        }
    }

    fun deletePlaylistFolder(folderId: String) {
        if (playlistFolderStore.deleteFolder(folderId)) {
            _playlistFolders.value = playlistFolderStore.getAllFolders()
            _snackbarMessage.value = "Folder removed"
        }
    }

    fun assignPlaylistToFolder(playlistId: String, folderId: String) {
        if (playlistFolderStore.assignPlaylistToFolder(playlistId, folderId)) {
            _playlistFolders.value = playlistFolderStore.getAllFolders()
            _snackbarMessage.value = "Moved playlist to folder"
        }
    }

    fun refreshLocalCrashLogs() {
        _localCrashLogs.value = MusifyCrashLogStore.listReports(getApplication())
    }

    fun clearLocalCrashLogs() {
        val cleared = MusifyCrashLogStore.clearAll(getApplication())
        _localCrashLogs.value = emptyList()
        _snackbarMessage.value = "Cleared $cleared local crash log(s)"
    }

    fun resumeSmartSession() {
        val session = _smartResumeSession.value ?: return
        _smartResumeSession.value = null
        playSong(
            song = session.currentSong,
            queueContext = session.queue,
            contextLabel = session.contextLabel,
            lockToPlaylist = false
        )
        if (session.positionMs > 5_000L) {
            viewModelScope.launch {
                delay(1_200L)
                if (_playerState.value.currentSong?.id == session.currentSong.id) {
                    seekTo(session.positionMs)
                }
            }
        }
    }

    fun shufflePlayLikedOrHome() {
        val pool = _likedSongs.value.ifEmpty {
            _homeSections.value.flatMap { it.songs }.distinctBy { it.id }
        }
        if (pool.isEmpty()) {
            _snackbarMessage.value = "Like some songs first to shuffle!"
            return
        }
        val shuffled = pool.shuffled()
        playSong(shuffled.first(), shuffled, contextLabel = if (_likedSongs.value.isNotEmpty()) "Liked Shuffle" else "Quick Shuffle")
    }

    fun setNightListeningEnabled(enabled: Boolean) {
        _nightListeningEnabled.value = enabled
        MusifyAudioEnhancer.setNightListeningEnabled(enabled)
        _snackbarMessage.value = if (enabled) "Night Listening Mode ON (warm ceiling)" else "Night Listening Mode OFF"
    }

    fun setStudioNoiseGateEnabled(enabled: Boolean) {
        _studioNoiseGateEnabled.value = enabled
        MusifyAudioEnhancer.setPedalboardNoiseGateEnabled(enabled)
        _snackbarMessage.value = if (enabled) "Pedalboard Noise Gate ON" else "Pedalboard Noise Gate OFF"
    }

    fun setStudioTubeWarmth(amount: Float) {
        val clamped = amount.coerceIn(0f, 1f)
        _studioTubeWarmth.value = clamped
        MusifyAudioEnhancer.setPedalboardTubeWarmth(clamped)
    }

    fun setStudioChorusMix(mix: Float) {
        val clamped = mix.coerceIn(0f, 0.75f)
        _studioChorusMix.value = clamped
        MusifyAudioEnhancer.setPedalboardStereoChorus(clamped)
    }

    fun excludeArtist(artistName: String) {
        if (contentExclusionFilter.excludeArtist(artistName)) {
            _excludedArtists.value = contentExclusionFilter.listExcludedArtists()
            _snackbarMessage.value = "Excluded artist: $artistName"
        }
    }

    fun unexcludeArtist(artistName: String) {
        if (contentExclusionFilter.unexcludeArtist(artistName)) {
            _excludedArtists.value = contentExclusionFilter.listExcludedArtists()
            _snackbarMessage.value = "Restored artist: $artistName"
        }
    }

    fun setAiSlopFilterEnabled(enabled: Boolean) {
        _aiSlopFilterEnabled.value = enabled
        contentExclusionFilter.aiSlopFilterEnabled = enabled
        _snackbarMessage.value = if (enabled) "AI-Slop Content Filter ON" else "AI-Slop Content Filter OFF"
    }

    fun runDownloadHealthAuditAndRepair() {
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                DownloadHealthAuditor.audit(_downloadedTracks.value) { uri ->
                    songDownloader.isPlayableLocally(uri)
                }
            }
            if (report.allHealthy) {
                _snackbarMessage.value = "Download Health OK: all ${report.totalScanned} offline files intact!"
            } else {
                _downloadedTracks.value = report.healthyTracks
                storage.saveDownloadedTracks(report.healthyTracks)
                _snackbarMessage.value = "Repaired library: removed ${report.brokenCount} corrupted/missing download(s)"
            }
        }
    }

    fun getRawCustomLyricsForTrack(trackId: String): String =
        customLyricsStore.getRawCustomLyrics(trackId)

    fun saveCustomLyricsForTrack(trackId: String, rawText: String) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { customLyricsStore.saveCustomLyrics(trackId, rawText) }
            if (saved != null) {
                if (_playerState.value.currentSong?.id == trackId) {
                    _lyrics.value = saved
                }
                _snackbarMessage.value = "Saved custom offline lyrics"
            } else {
                _snackbarMessage.value = "Enter at least one line of lyrics"
            }
        }
    }

    fun clearCustomLyricsForTrack(trackId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { customLyricsStore.deleteCustomLyrics(trackId) }
            _playerState.value.currentSong?.takeIf { it.id == trackId }?.let { fetchLyricsForSong(it) }
            _snackbarMessage.value = "Reset to automatic lyrics"
        }
    }

    fun exportPlaylistToFile(name: String, songs: List<Song>, format: PlaylistExportFormat) {
        if (songs.isEmpty()) {
            _snackbarMessage.value = "Playlist is empty"
            return
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val content = when (format) {
                        PlaylistExportFormat.M3U8 -> BulkLinkAndPlaylistExporter.exportToM3u8(name, songs)
                        PlaylistExportFormat.CSV -> BulkLinkAndPlaylistExporter.exportToCsv(songs)
                    }
                    val safeName = name.replace(Regex("""[^a-zA-Z0-9_-]+"""), "_").take(40).ifBlank { "Musify_Playlist" }
                    val outDir = File(getApplication<Application>().cacheDir, "playlist_exports").apply { mkdirs() }
                    val outFile = File(outDir, "${safeName}.${format.extension}")
                    outFile.writeText(content, Charsets.UTF_8)
                    outFile
                }
            }
            res.onSuccess { file ->
                val app = getApplication<Application>()
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = format.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "$name (${format.label})")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(Intent.createChooser(share, "Export ${format.label}").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                _snackbarMessage.value = "Exported '$name' as .${format.extension}"
            }.onFailure {
                _snackbarMessage.value = "Export failed: ${it.message ?: "Error"}"
            }
        }
    }

    private fun importBulkMusicLinks(urls: List<String>, playlistName: String) {
        viewModelScope.launch {
            _isImportingPlaylist.value = true
            _snackbarMessage.value = "Capturing ${urls.size} bulk links..."
            val collected = mutableListOf<Song>()
            for (u in urls.take(30)) {
                val found = runCatching { ytRepo.searchMusicOnly(u, _settings.value.youtubeApiKey).firstOrNull() }.getOrNull()
                if (found != null) collected.add(found)
            }
            _isImportingPlaylist.value = false
            if (collected.isNotEmpty()) {
                createPlaylistWithSongs(playlistName.ifBlank { "Captured Links" }, collected)
                _snackbarMessage.value = "Captured ${collected.size}/${urls.size} tracks into playlist"
            } else {
                _snackbarMessage.value = "Could not resolve any tracks from pasted links"
            }
        }
    }

    fun saveCurrentQueueAsPlaylist(name: String) {
        val queue = _playerState.value.queue
        if (queue.isEmpty()) return
        createPlaylistWithSongs(name.ifBlank { "Saved Queue" }, queue)
    }

    fun completeOnboarding(selectedArtists: List<String>, selectedStyles: List<String>) {
        val prefs = OnboardingPreferences(
            completed = true,
            favoriteArtists = selectedArtists.distinct(),
            favoriteStyles = selectedStyles.distinct()
        )
        _onboarding.value = prefs
        storage.saveOnboardingPreferences(prefs)
        accountStore.updateActiveProfile(languages = selectedStyles.distinct(), favoriteArtists = selectedArtists.distinct())?.let { _currentUser.value = it }
        scheduleExternalBackupSync()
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
        MusifyPlaybackBridge.onAudioSinkFallbackReload = { reloadCurrentTrackForSinkFallback() }
    }

    private fun reloadCurrentTrackForSinkFallback() {
        val song = _playerState.value.currentSong ?: return
        val url = lastPlayedStreamUrl?.takeIf { it.isNotBlank() } ?: return
        val posMs = playerController.currentPositionMs().coerceAtLeast(0L)
        val wasPlaying = playerController.isPlaying()
        playerController.replaceCurrentStream(song, url, posMs, wasPlaying)
        playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
        _snackbarMessage.value = "Output route rejected high-res PCM; switched to fallback format."
    }

    private fun startBackgroundTickers() {
        viewModelScope.launch {
            var tickCount = 0
            while (true) {
                delay(350L)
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
                        // Checkpoint active listen at >= 12s so swiping the app away NEVER loses TasteEngine history!
                        if (accumulatedActiveMs >= 12_000L && checkpointedHistoryForTrackId != state.currentSong.id) {
                            checkpointedHistoryForTrackId = state.currentSong.id
                            recordCurrentTrackEngagement(completed = false, isCheckpoint = true)
                        }
                    }
                    lastTickSampleMs = now

                    // Overlap crossfade: prefetch the next track early, then start it while the ending
                    // track keeps playing (carried by the tail player) and fades out underneath.
                    val preloadNextId = state.queue.getOrNull(state.currentIndex + 1)?.id
                    val preloadDecision = NextTrackPreloadPlanner.evaluate(
                        currentTrackId = state.currentSong.id,
                        nextTrackId = preloadNextId,
                        alreadyPreloadedForTrackId = dynamicPreloadedForId,
                        positionMs = pos,
                        durationMs = dur,
                        isPlaying = playingNow,
                        isDataSaverActive = isDataSaverActive(),
                        stopAfterCurrentTrack = state.sleepAfterCurrentTrack
                    )
                    if (preloadDecision.shouldPreload) {
                        dynamicPreloadedForId = state.currentSong.id
                        schedulePrefetchNext()
                    }
                    val cfSec = _settings.value.crossfadeSeconds
                    val elapsedNow = SystemClock.elapsedRealtime()
                    val inHandoff = elapsedNow < crossfadeHandoffUntilMs
                    if (!inHandoff && playbackClockStallDetector.observe(
                            trackId = state.currentSong.id,
                            isPlaying = playingNow,
                            isBuffering = state.isLoadingStream,
                            positionMs = pos,
                            durationMs = dur,
                            elapsedRealtimeMs = elapsedNow
                        )
                    ) {
                        Log.w("MusifyPlayback", "[song=${state.currentSong.id}] frozen playback clock at ${pos}ms -> recovering")
                        handlePlayerError("PLAYBACK_CLOCK_STALL: frozen at ${pos}ms")
                    }
                    if (cfSec > 0 && playingNow && !state.isLoadingStream && dur > (cfSec * 1800L) && state.repeatMode != RepeatModeState.ONE) {
                        val remainingMs = (dur - pos).coerceAtLeast(0L)
                        val cfMs = cfSec * 1000L
                        if (remainingMs <= cfMs + 12_000L && crossfadePrefetchedForId != state.currentSong.id) {
                            crossfadePrefetchedForId = state.currentSong.id
                            schedulePrefetchNext(immediate = true)
                        }
                        // Pre-buffer the tail player EARLY (6.5s ahead of crossfade start) parked cleanly at (dur - cfMs)
                        // so it is 100% STATE_READY before crossfade begins — ZERO 1-2s blank silence gap!
                        val outgoingUrl = lastPlayedStreamUrl
                        if (!outgoingUrl.isNullOrBlank() &&
                            remainingMs <= cfMs + 6_500L &&
                            remainingMs > cfMs + 1_200L &&
                            crossfadeTailPreppedForId != state.currentSong.id
                        ) {
                            crossfadeTailPreppedForId = state.currentSong.id
                            val parkPos = (dur - cfMs).coerceAtLeast(pos + 1_500L)
                            playerController.prepareCrossfadeTail(outgoingUrl, parkPos)
                        }
                        if (remainingMs in 1L..(cfMs + 350L) && crossfadeTriggeredForId != state.currentSong.id) {
                            crossfadeTriggeredForId = state.currentSong.id
                            beginOverlapCrossfade(cfMs, dur)
                        } else if (!inHandoff && fadeInJob?.isActive != true && crossfadeOutJob?.isActive != true) {
                            playerController.setVolume(1f)
                        }
                    } else if (!inHandoff && fadeInJob?.isActive != true && crossfadeOutJob?.isActive != true) {
                        playerController.setVolume(1f)
                    }

                    val activeMediaId = playerController.currentMediaId()
                    val isSyncedToCurrent = activeMediaId == null || activeMediaId == state.currentSong.id
                    _playerState.update {
                        if (it.isLoadingStream || !isSyncedToCurrent) {
                            it.copy(durationMs = if (dur > 0L && isSyncedToCurrent) dur else it.durationMs)
                        } else {
                            it.copy(
                                positionMs = pos,
                                durationMs = dur,
                                isPlaying = playingNow
                            )
                        }
                    }
                } else {
                    lastTickSampleMs = now
                }
                if (tickCount % 6 == 0) {
                    _dataUsage.value = dataTracker.sampleAndGetSnapshot()
                }
                if (tickCount % 18 == 0) {
                    val st = _playerState.value
                    st.currentSong?.let { cur ->
                        persistentQueueStore.saveSession(cur, st.queue, st.currentIndex, st.positionMs, st.playingFromContext)
                    }
                }
            }
        }
    }

    /**
     * Starts the next track while the ending one keeps playing. The ending stream is re-opened on the
     * tail player (paused, buffering ahead of the current position); playSong(isAutoCrossfade = true) then
     * calls [startCrossfadeTailForSwap] right before swapping the main player to the new track.
     * If anything is unavailable the crossfade silently degrades to "next track fades in".
     */
    private fun beginOverlapCrossfade(cfMs: Long, durMs: Long) {
        val outgoingUrl = lastPlayedStreamUrl?.takeIf { it.isNotBlank() } ?: return
        val curSong = _playerState.value.currentSong
        crossfadeOutJob?.cancel()
        crossfadeOutJob = null
        crossfadeOutgoingSong = curSong
        crossfadeOutgoingDurMs = durMs
        crossfadeTailPending = true
        crossfadeHandoffUntilMs = android.os.SystemClock.elapsedRealtime() + 15_000L
        // Reuse already pre-buffered tail player if ready; otherwise prepare it cleanly now.
        if (crossfadeTailPreppedForId != curSong?.id || !playerController.crossfadeTailReady()) {
            val curPos = playerController.rawPositionMs()
            playerController.prepareCrossfadeTail(outgoingUrl, (curPos + 600L).coerceAtMost((durMs - 800L).coerceAtLeast(0L)))
        }
        Log.d("MusifyCrossfade", "overlap crossfade start: cf=${cfMs}ms remaining=${durMs - playerController.rawPositionMs()}ms")
        onTrackCompleted(isCrossfadeTransition = true)
    }

    /**
     * Zero-gap handoff: waits for the pre-buffered tail player to be ready, lets the main player reach
     * the tail's parked position (NEVER calling seekTo right before playback, which caused 1-2s rebuffer silence!),
     * starts the tail player, confirms it is actively producing audio, and ONLY THEN mutes/swaps the main player.
     */
    private suspend fun startCrossfadeTailForSwap(isStillCurrent: () -> Boolean): Boolean {
        if (!crossfadeTailPending) return false
        crossfadeTailPending = false
        try {
            var waited = 0
            while (!playerController.crossfadeTailReady() && waited < 20) {
                delay(40L)
                waited++
            }
            if (!playerController.crossfadeTailReady() || !isStillCurrent()) {
                playerController.cancelCrossfadeTail()
                return false
            }
            var outgoingPos = playerController.rawPositionMs()
            val tailPos = playerController.crossfadeTailPositionMs()
            if (tailPos > outgoingPos + 40L) {
                val catchUpMs = (tailPos - outgoingPos).coerceAtMost(1_400L)
                delay(catchUpMs)
                outgoingPos = playerController.rawPositionMs()
            }
            val remainingMs = (crossfadeOutgoingDurMs - outgoingPos).coerceAtLeast(0L)
            if (remainingMs < 500L || !isStillCurrent()) {
                playerController.cancelCrossfadeTail()
                return false
            }
            // Start tail player WITHOUT seeking (avoiding STATE_BUFFERING silence cut!)
            playerController.startCrossfadeTailFade(remainingMs.coerceAtMost(12_000L))
            // Wait briefly for tail AudioTrack to actually begin playing before muting the main player
            var playWait = 0
            while (!playerController.crossfadeTailIsPlaying() && playWait < 8) {
                delay(25L)
                playWait++
            }
            playerController.setVolume(0f)
            return true
        } catch (e: CancellationException) {
            playerController.cancelCrossfadeTail()
            playerController.setVolume(1f)
            throw e
        } catch (_: Exception) {
            playerController.cancelCrossfadeTail()
            playerController.setVolume(1f)
            return false
        }
    }

    private fun triggerFadeInIfCrossfadeEnabled(isAutoCrossfade: Boolean = false, trackId: String? = null) {
        val cfSec = _settings.value.crossfadeSeconds
        fadeInJob?.cancel()
        if (!isAutoCrossfade || cfSec <= 0) {
            crossfadeHandoffUntilMs = 0L
            crossfadeOutgoingSong = null
            if (_playerState.value.crossfade.isActive) {
                _playerState.update { it.copy(crossfade = CrossfadeUiState()) }
            }
            playerController.setVolume(1f)
            return
        }
        val outgoingSnapshot = crossfadeOutgoingSong
        val totalFadeMs = (cfSec * 1000L).coerceIn(800L, 10_000L)
        fadeInJob = viewModelScope.launch {
            try {
                // Wait briefly for the incoming track to start producing audio before ramping up
                var waited = 0
                while (waited < 25 && !playerController.isPlaying()) {
                    delay(60L)
                    waited++
                }
                val incomingNow = _playerState.value.currentSong
                if (outgoingSnapshot != null && incomingNow != null && outgoingSnapshot.id != incomingNow.id) {
                    _playerState.update {
                        it.copy(
                            crossfade = CrossfadeUiState(
                                isActive = true,
                                outgoingSong = outgoingSnapshot,
                                incomingSong = incomingNow,
                                progress = 0.02f,
                                durationMs = totalFadeMs
                            )
                        )
                    }
                }
                val steps = (totalFadeMs / 60L).toInt().coerceIn(14, 160)
                val stepDelay = totalFadeMs / steps
                for (s in 1..steps) {
                    if (trackId != null && _playerState.value.currentSong?.id != trackId) return@launch
                    val frac = s.toFloat() / steps.toFloat()
                    // Equal-power fade-in (pairs with the tail player's cosine fade-out)
                    val vol = kotlin.math.sin(frac * Math.PI / 2.0).toFloat().coerceIn(0.05f, 1f)
                    playerController.setVolume(vol)
                    if (outgoingSnapshot != null) {
                        _playerState.update { st ->
                            if (st.crossfade.isActive) {
                                st.copy(crossfade = st.crossfade.copy(progress = frac))
                            } else st
                        }
                    }
                    delay(stepDelay)
                }
                playerController.setVolume(1f)
            } finally {
                crossfadeHandoffUntilMs = 0L
                crossfadeOutgoingSong = null
                if (trackId == null || _playerState.value.currentSong?.id == trackId) {
                    playerController.setVolume(1f)
                }
                _playerState.update { st ->
                    if (st.crossfade.isActive && (trackId == null || st.currentSong?.id == trackId)) {
                        st.copy(crossfade = CrossfadeUiState())
                    } else st
                }
            }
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
        val isFromLosslessCache = activeLosslessSourceTrackId == song.id ||
            losslessFlacCache.isLosslessCacheUri(song.localUri) ||
            losslessFlacCache.isLosslessCacheUri(lastPlayedStreamUrl.orEmpty())
        val isExternalLocal = song.localUri.isNotBlank() && !isFromLosslessCache
        val quality = getActiveStreamQuality()
        val switchingToLossless = LosslessFlacCacheManager.isEligibleForLosslessFlac(quality)

        // Always cancel obsolete background Lossless jobs when switching quality!
        losslessUpgradeJob?.cancel()
        losslessUpgradeJob = null
        if (!switchingToLossless) {
            cancelLosslessFlacPipeline("")
        }
        if (isExternalLocal) return

        val reqToken = playRequestSeq.incrementAndGet()
        val streamSong = song.copy(localUri = "")
        val pos = playerController.currentPositionMs().coerceAtLeast(0L)
        val wasPlaying = playerController.isPlaying()

        viewModelScope.launch {
            if (switchingToLossless && genuineFlacSource.isConfigured()) {
                val serverMatch = genuineFlacSource.findFor(streamSong)
                if (playRequestSeq.get() != reqToken || activeTrackId != song.id) return@launch
                if (serverMatch != null) {
                    applyGenuineServerFlacState(streamSong, serverMatch)
                    playerController.replaceCurrentStream(streamSong, serverMatch.streamUrl, pos, wasPlaying)
                    playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                    return@launch
                }
            }
            val resolved = ytRepo.extractAudioStream(streamSong, quality) ?: return@launch
            if (playRequestSeq.get() != reqToken || activeTrackId != song.id) return@launch
            activeLosslessSourceTrackId = null
            activeGenuineServerFlacTrackId = null
            isCurrentTrackOffline = false
            lastPlayedStreamUrl = resolved.streamUrl
            val inferredRate = if (resolved.credits.audioCodec.contains("Opus", ignoreCase = true)) 48_000 else 44_100
            MusifyAudioEnhancer.adaptToTrack(getApplication(), resolved.song, resolved.credits.bitrateKbps)
            MusifyNeuralCore.updateSourceFormat(
                codec = resolved.credits.audioCodec,
                bitrateKbps = resolved.credits.bitrateKbps,
                isOfflineVault = false,
                sampleRateHz = inferredRate
            )
            _playerState.update { it.copy(currentSong = streamSong, currentCredits = resolved.credits) }
            playerController.replaceCurrentStream(resolved.song, resolved.streamUrl, pos, wasPlaying)
            playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)

            if (switchingToLossless) {
                val srcIsFlac = resolved.containerExt.equals("flac", ignoreCase = true) ||
                    resolved.credits.audioCodec.contains("FLAC", ignoreCase = true)
                _snackbarMessage.value = "Lossless mode active: preparing verified 24-bit / 44.1 kHz FLAC..."
                launchLosslessFlacUpgrade(
                    song = resolved.song,
                    streamUrl = resolved.streamUrl,
                    sourceCodec = resolved.credits.audioCodec,
                    sourceBitrateKbps = resolved.credits.bitrateKbps,
                    sourceIsGenuineFlac = srcIsFlac,
                    reqToken = reqToken
                )
            } else {
                _snackbarMessage.value = "Quality: ${resolved.credits.audioCodec} • ${resolved.credits.bitrateKbps} kbps"
            }
        }
    }

    private fun schedulePrefetchNext(immediate: Boolean = false) {
        prefetchJob?.cancel()
        if (isDataSaverActive()) return
        prefetchJob = viewModelScope.launch {
            if (!immediate) delay(900L)
            val state = _playerState.value
            val queue = state.queue
            if (queue.size < 2) return@launch
            val upcomingToWarm = if (state.shuffleEnabled) {
                val pick = queue.filterIndexed { idx, _ -> idx != state.currentIndex }.randomOrNull()
                plannedShuffleNextId = pick?.id
                listOfNotNull(pick)
            } else {
                plannedShuffleNextId = null
                buildList {
                    for (offset in 1..3) {
                        val candidate = queue.getOrNull(state.currentIndex + offset)
                            ?: if (offset == 1 && state.repeatMode == RepeatModeState.ALL) queue.firstOrNull() else null
                        if (candidate != null) add(candidate)
                    }
                }
            }
            if (upcomingToWarm.isNotEmpty()) {
                ytRepo.prefetchBatch(upcomingToWarm)
                upcomingToWarm.firstOrNull()?.takeIf { it.localUri.isBlank() }?.let { firstNext ->
                    playerController.prefetchArtwork(firstNext.thumbnailUrl)
                }
            }
        }
    }

    private fun ensureEndlessQueue(anchorSong: Song, currentQueue: List<Song>) {
        if (isExpandingQueue || !_settings.value.autoQueueRecommendations || anchorSong.localUri.isNotBlank()) return
        val state = _playerState.value
        val remaining = (currentQueue.size - 1 - state.currentIndex).coerceAtLeast(0)
        // When AI Upcoming is ON and current upcoming tracks are dominated by one artist, expand proactively!
        val tail = currentQueue.drop(state.currentIndex + 1)
        val uniqueTailArtists = tail.take(8)
            .map { it.artist.substringBefore(",").trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .size
        val needsDiversityRefresh = _aiUpcomingMode.value && _settings.value.personalAiEnabled &&
            lockedArtistRadioName.isNullOrBlank() && !isQueueLockedToPlaylist &&
            tail.size >= 3 && uniqueTailArtists <= 2

        if (remaining >= 12 && !needsDiversityRefresh) return

        isExpandingQueue = true
        queueExpandJob?.cancel()
        queueExpandJob = viewModelScope.launch {
            try {
                val freshBatch = fetchFreshNextBatch(anchorSong, _playerState.value.queue)
                if (freshBatch.isNotEmpty()) {
                    baseUnrankedQueue = (baseUnrankedQueue + freshBatch).distinctBy { it.id }
                    _playerState.update { st ->
                        val cur = st.currentSong ?: anchorSong
                        val idx = st.queue.indexOfFirst { it.id == cur.id }.coerceAtLeast(0)
                        val head = st.queue.take(idx + 1)
                        val existingTail = st.queue.drop(idx + 1)
                        val curCoreKey = YouTubeMetadataNormalizer.coreTrackKey(cur.title)
                        val seenTailKeys = mutableSetOf<String>()
                        if (curCoreKey.length >= 3) seenTailKeys.add(curCoreKey)
                        val combinedTail = (existingTail + freshBatch).distinctBy { it.id }
                            .filterNot { it.id == cur.id }
                            .filter { YouTubeMetadataNormalizer.isQueueAdmissible(it) }
                            .filter { cand ->
                                val k = YouTubeMetadataNormalizer.coreTrackKey(cand.title)
                                if (k.length < 3) true
                                else if (seenTailKeys.any { ex -> ex == k || (ex.length >= 5 && k.contains(ex)) || (k.length >= 5 && ex.contains(k)) }) false
                                else {
                                    seenTailKeys.add(k)
                                    true
                                }
                            }
                        val finalTail = if (_aiUpcomingMode.value && _settings.value.personalAiEnabled) {
                            tasteEngine.rankUpcomingCandidates(
                                candidates = combinedTail,
                                currentSong = cur,
                                history = _history.value,
                                likedSongs = _likedSongs.value,
                                onboarding = _onboarding.value
                            )
                        } else {
                            combinedTail
                        }
                        st.copy(queue = head + finalTail, currentIndex = idx)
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

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _updateDownloadProgress.value = 0f
            try {
                val res = appUpdater.downloadAndInstallApk(info) { progress ->
                    _updateDownloadProgress.value = progress
                }
                res.onSuccess { outcome ->
                    when (outcome) {
                        AppUpdater.InstallResult.InstallerLaunched -> {
                            _availableUpdate.value = null
                            _snackbarMessage.value = "Update downloaded! Tap Install to finish."
                        }
                        AppUpdater.InstallResult.NeedsInstallPermission -> {
                            _snackbarMessage.value = "Allow 'Install unknown apps' for Musify, then tap Update Now again."
                        }
                    }
                }.onFailure { err ->
                    _snackbarMessage.value = "Update failed: ${err.message ?: "Check connection"}"
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isDownloadingUpdate.value = false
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
        updateSettings(spatialAudioMode = mode, dacHighRes24BitEnabled = mode == SpatialAudioMode.MUSIFY_AI)
        _snackbarMessage.value = "Audio Engine: ${mode.label}"
    }

    fun selectAutoEqProfile(profileId: String?) {
        val profile = AutoEqProfileCatalog.findById(profileId)
        _activeAutoEqId.value = profile?.id
        MusifyAudioEnhancer.setAutoEqProfile(profile)
        _snackbarMessage.value = if (profile != null) "AutoEQ: ${profile.name}" else "AutoEQ: Off (Flat)"
    }

    fun setHeadphoneCrossfeed(level: CrossfeedLevel, binauralMonitors: Boolean = _binauralMonitorsEnabled.value) {
        _activeCrossfeedLevel.value = level
        _binauralMonitorsEnabled.value = binauralMonitors
        MusifyAudioEnhancer.setHeadphoneCrossfeed(level, binauralMonitors)
        _snackbarMessage.value = if (level == CrossfeedLevel.OFF && !binauralMonitors) {
            "Headphone Crossfeed: Off"
        } else {
            "Crossfeed: ${level.label}" + if (binauralMonitors) " + HRTF" else ""
        }
    }

    fun setLookaheadLimiterEnabled(enabled: Boolean) {
        _lookaheadLimiterEnabled.value = enabled
        MusifyAudioEnhancer.setLookaheadLimiterEnabled(enabled)
        _snackbarMessage.value = if (enabled) "8 ms Lookahead Brickwall Limiter ON" else "Lookahead Limiter OFF"
    }

    fun runStreamNetworkDiagnostics() {
        if (_isRunningNetworkDiagnostics.value) return
        viewModelScope.launch {
            _isRunningNetworkDiagnostics.value = true
            val report = StreamNetworkDiagnostics.runFullCheck()
            _networkDiagnosticReport.value = report
            _isRunningNetworkDiagnostics.value = false
            _snackbarMessage.value = report.overallVerdict
        }
    }

    fun launchVibeRadioMood(mood: com.ajayrajesh.musify.ai.VibeMoodPreset) {
        viewModelScope.launch {
            _snackbarMessage.value = "Starting Vibe Radio: ${mood.label}"
            val found = runCatching {
                ytRepo.searchMusicOnly(mood.searchSeedQuery, _settings.value.youtubeApiKey)
            }.getOrDefault(emptyList())
            val first = found.firstOrNull()
            if (first == null) {
                _snackbarMessage.value = "No tracks found for ${mood.label}"
                return@launch
            }
            playSong(first, queueContext = found, contextLabel = "${mood.label} Radio")
        }
    }

    fun pinVerifiedStreamForTrack(trackId: String, videoId: String, label: String = "Verified Version") {
        verifiedStreamPins.pin(trackId, videoId, label)
        ytRepo.clearStreamUrlCache()
        _snackbarMessage.value = "Pinned verified stream for track"
    }

    fun importPlaylistFromTextOrUrl(rawInput: String, fallbackName: String = "Imported Playlist") {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank() || _isImportingPlaylist.value) return
        val looksLikeUrl = trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.contains("youtube.com/playlist", ignoreCase = true) ||
            trimmed.contains("list=", ignoreCase = true)
        val bulkUrls = BulkLinkAndPlaylistExporter.extractBulkUrls(trimmed)
        if (bulkUrls.size == 1 && !trimmed.contains('\n')) {
            importPlaylistFromUrl(bulkUrls.first())
            return
        }
        if (bulkUrls.size > 1) {
            importBulkMusicLinks(bulkUrls, fallbackName)
            return
        }
        viewModelScope.launch {
            _isImportingPlaylist.value = true
            _snackbarMessage.value = "Importing M3U / CSV playlist..."
            val parsed = withContext(Dispatchers.Default) {
                UniversalPlaylistImporter.importAuto(trimmed, fallbackName)
            }
            val resolvedSongs = mutableListOf<Song>()
            for (entry in parsed.tracks.take(40)) {
                val query = entry.toSearchQuery()
                val match = runCatching { ytRepo.searchMusicOnly(query, _settings.value.youtubeApiKey).firstOrNull() }.getOrNull()
                if (match != null) {
                    resolvedSongs.add(match)
                }
            }
            _isImportingPlaylist.value = false
            if (resolvedSongs.isNotEmpty()) {
                createPlaylistWithSongs(parsed.name, resolvedSongs)
                _snackbarMessage.value = "Imported '${parsed.name}' (${resolvedSongs.size}/${parsed.tracks.size} via ${parsed.formatLabel})"
            } else {
                _snackbarMessage.value = "Could not match tracks from ${parsed.formatLabel} text"
            }
        }
    }

    private fun syncHomeWidgets(isPlayingOverride: Boolean? = null) {
        runCatching {
            val st = _playerState.value
            val wrapped = MusifyWrappedEngine.buildWrapped(_history.value)
            MusifyWidgetStateStore.saveAndRefresh(
                getApplication(),
                MusifyWidgetSnapshot(
                    trackTitle = st.currentSong?.title ?: "Nothing Playing",
                    artistName = st.currentSong?.artist ?: "Tap to open Musify",
                    isPlaying = isPlayingOverride ?: st.isPlaying,
                    weeklyMinutes = wrapped.totalMinutes,
                    streakDays = wrapped.longestStreakDays,
                    topArtist = wrapped.topArtists.firstOrNull()?.artist ?: "Musify"
                )
            )
        }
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
        openArtistProfile(mix.artistName)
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

        if (!nextMode) {
            // Normal Queue: cancel any AI refresh and immediately restore pure original order
            queueExpandJob?.cancel()
            isExpandingQueue = false
            val baseUpcoming = baseUnrankedQueue.filterNot { q -> playedOrCurrent.any { it.id == q.id } }
            val restored = if (baseUpcoming.isNotEmpty()) baseUpcoming else remaining
            _playerState.update { it.copy(queue = playedOrCurrent + restored) }
            _snackbarMessage.value = "Normal Queue ON • Standard playlist order"
            return
        }

        // AI Taste Queue ON: immediately rank existing tracks, then actively fetch fresh taste-matched tracks!
        val instantRanked = tasteEngine.rankUpcomingCandidates(
            candidates = remaining,
            currentSong = current,
            history = _history.value,
            likedSongs = _likedSongs.value,
            onboarding = _onboarding.value
        )
        _playerState.update { it.copy(queue = playedOrCurrent + instantRanked) }
        _snackbarMessage.value = "AI Taste Queue ON • Building queue for your taste..."

        queueExpandJob?.cancel()
        isExpandingQueue = true
        queueExpandJob = viewModelScope.launch {
            try {
                val curKey = YouTubeMetadataNormalizer.coreTrackKey(current.title)
                val seenIds = playedOrCurrent.mapTo(mutableSetOf()) { it.id }
                val seenKeys = mutableSetOf<String>()
                if (curKey.length >= 3) seenKeys.add(curKey)

                val tastePool = mutableListOf<Song>()
                fun addFresh(s: Song) {
                    if (s.id in seenIds) return
                    if (!YouTubeMetadataNormalizer.isQueueAdmissible(s)) return
                    if (persistentQueueStore.isDismissed(s.id) || contentExclusionFilter.shouldFilterOut(s)) return
                    val k = YouTubeMetadataNormalizer.coreTrackKey(s.title)
                    if (k.length >= 3 && seenKeys.any { ex -> ex == k || (ex.length >= 5 && k.contains(ex)) || (k.length >= 5 && ex.contains(k)) }) return
                    tastePool.add(s)
                    seenIds.add(s.id)
                    if (k.length >= 3) seenKeys.add(k)
                }

                // Pull fresh tracks from user's top liked/played artists & taste queries
                val profile = _tasteProfile.value
                val queries = mutableListOf<String>()
                profile.topArtists.take(3).forEach { (art, _) ->
                    if (art.length >= 2) queries.add("$art songs")
                }
                profile.recommendedQueries.take(2).forEach { q ->
                    queries.add(q.replace(Regex("\\b(mix|playlist)\\b", RegexOption.IGNORE_CASE), "").trim())
                }
                val baseArtist = current.artist.substringBefore(",").substringBefore("&").trim()
                if (baseArtist.length >= 2) {
                    ytRepo.fetchSimilarArtists(baseArtist).take(2).forEach { sim ->
                        queries.add("$sim top songs")
                    }
                }
                for (q in queries.filter { it.isNotBlank() }.distinct().take(4)) {
                    if (tastePool.size >= 24) break
                    ytRepo.searchMusicOnly(q, _settings.value.youtubeApiKey).forEach { addFresh(it) }
                }
                // Blend in best remaining candidates as fallback if pool is small
                if (tastePool.size < 10) {
                    remaining.forEach { addFresh(it) }
                }

                if (tastePool.isNotEmpty() && _aiUpcomingMode.value) {
                    val rankedTasteQueue = tasteEngine.rankUpcomingCandidates(
                        candidates = tastePool,
                        currentSong = current,
                        history = _history.value,
                        likedSongs = _likedSongs.value,
                        onboarding = _onboarding.value
                    )
                    _playerState.update { st ->
                        if (st.currentSong?.id != current.id || !_aiUpcomingMode.value) return@update st
                        val curIdx = st.queue.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
                        val head = st.queue.take(curIdx + 1)
                        st.copy(queue = head + rankedTasteQueue, currentIndex = curIdx)
                    }
                }
            } finally {
                isExpandingQueue = false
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
                for (aiMix in freshPersonalMixes.take(3)) {
                    val aiSongs = ytRepo.searchMusicOnly(aiMix.query, apiKey)
                    if (aiSongs.isNotEmpty()) {
                        if (!saveData) coverUpdates[aiMix.id] = aiSongs.first().thumbnailUrl
                        if (sections.size < 2) {
                            sections.add(HomeSection(aiMix.title, aiMix.subtitle, aiSongs))
                        }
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

            for (preset in allMixPresets.take(5)) {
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
        val preferredArtistPic = topArtist?.let {
            _artistImageMap.value[it.lowercase()]?.takeIf { u -> u.isNotBlank() } ?: artistArt[it]
        }.orEmpty()

        return ListeningStatsSummary(
            weekRangeLabel = "${fmt.format(Date(weekStart))} – ${fmt.format(Date(now))}",
            minutesThisWeek = totalMin,
            streamsThisWeek = records.size,
            topSong = topSongs.firstOrNull()?.first,
            topSongPlays = topSongs.firstOrNull()?.second ?: 0,
            topArtist = topArtist,
            topArtistArtUrl = preferredArtistPic,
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
            delay(SearchSuggestionPolicy.DEBOUNCE_MILLIS)
            if (_searchQuery.value.trim() != trimmed) return@launch
            try {
                val remote = ytRepo.fetchLiveSearchSuggestions(trimmed)
                // A slower response for an older query must never overwrite newer suggestions.
                if (_searchQuery.value.trim() == trimmed) {
                    _liveSearchSuggestions.value = SearchSuggestionPolicy.merge(remote, trimmed)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep local suggestions usable when the provider is offline or unavailable.
                if (_searchQuery.value.trim() == trimmed) {
                    _liveSearchSuggestions.value = SearchSuggestionPolicy.merge(emptyList(), trimmed)
                }
            }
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
                results.take(4).forEach { ytRepo.prefetch(it) }
            }
            if (results.isEmpty()) {
                _snackbarMessage.value = "No music tracks found. Try another song or artist."
                return@launch
            }

            val artistStudioNames = buildSet {
                _artistRadios.value.mapNotNull { it.artistName.takeIf { n -> n.isNotBlank() } }.forEach { add(it) }
                _onboarding.value.favoriteArtists.forEach { add(it) }
                _currentUser.value?.favoriteArtists?.forEach { add(it) }
            }
            val detectedArtist = tasteEngine.detectSearchArtistCandidate(q, results, artistStudioNames)
                ?: ytRepo.resolveCanonicalArtistName(q)
            if (detectedArtist != null) {
                val primaryTracks = ytRepo.searchArtistTracksStrict(detectedArtist, _settings.value.youtubeApiKey)
                    .ifEmpty { results }
                // Diversify the AI Artist Mix with similar artists so it feels like a genuine AI radio
                val similarArtists = ytRepo.fetchSimilarArtists(detectedArtist).take(2)
                val similarTracks = similarArtists.flatMap { sim ->
                    ytRepo.searchMusicOnly("$sim top songs", _settings.value.youtubeApiKey).take(4)
                }
                val artistTracks = (primaryTracks + similarTracks).distinctBy { it.id }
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
        lockToPlaylist: Boolean = false,
        isAutoCrossfade: Boolean = false,
        isUserExplicitSelection: Boolean = !isAutoCrossfade
    ) {
        val reqToken = playRequestSeq.incrementAndGet()
        recordCurrentTrackEngagement(completed = false)
        crossfadeTriggeredForId = null
        crossfadePrefetchedForId = null
        crossfadeTailPreppedForId = null
        checkpointedHistoryForTrackId = null
        dynamicPreloadedForId = null
        lastErrorRetryTrackId = null
        errorRetryCountForTrack = 0
        failedStreamUrlsForTrack.clear()
        fadeInJob?.cancel()
        crossfadeOutJob?.cancel()
        losslessUpgradeJob?.cancel()
        losslessUpgradeJob = null
        activeLosslessSourceTrackId = null
        activeGenuineServerFlacTrackId = null
        if (!isAutoCrossfade) {
            crossfadeTailPending = false
            crossfadeHandoffUntilMs = 0L
            crossfadeOutgoingSong = null
            // Immediately stop & clear old MediaItem so tapping Play while loading can NEVER resume the old song!
            playerController.prepareForTrackSwitch(song.id)
        }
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
        persistentQueueStore.clearDismissed(song.id)
        _smartResumeSession.value = null
        persistentQueueStore.saveSession(song, newQueue, idx, 0L, contextLabel)
        playbackClockStallDetector.reset()
        trackWallStartMs = System.currentTimeMillis()
        accumulatedActiveMs = 0L
        lastTickSampleMs = trackWallStartMs

        val nextCrossfadeUi = if (
            isAutoCrossfade &&
            _settings.value.crossfadeSeconds > 0 &&
            crossfadeOutgoingSong != null &&
            crossfadeOutgoingSong?.id != song.id
        ) {
            CrossfadeUiState(
                isActive = true,
                outgoingSong = crossfadeOutgoingSong,
                incomingSong = song,
                progress = 0f,
                durationMs = (_settings.value.crossfadeSeconds * 1000L).coerceIn(800L, 10_000L)
            )
        } else {
            CrossfadeUiState()
        }
        _playerState.update {
            it.copy(
                currentSong = song,
                playingFromContext = contextLabel,
                queue = newQueue,
                currentIndex = idx,
                isLoadingStream = true,
                positionMs = 0L,
                durationMs = song.durationSec * 1000L,
                currentCredits = null,
                crossfade = nextCrossfadeUi
            )
        }
        MusifyPlaybackBridge.syncNotificationState(
            liked = _likedSongs.value.any { it.id == song.id },
            shuffle = _playerState.value.shuffleEnabled
        )
        _lyrics.value = null

        if (!isDataSaverActive() && song.localUri.isBlank()) {
            playerController.prefetchArtwork(song.thumbnailUrl)
        }
        playJob?.cancel()
        playJob = viewModelScope.launch {
          try {
            // 1. Local On-Device audio file
            if (song.localUri.isNotBlank()) {
                isCurrentTrackOffline = true
                lastPlayedStreamUrl = song.localUri
                val isFlacFile = song.localUri.endsWith(".flac", ignoreCase = true) ||
                    song.title.contains("FLAC", ignoreCase = true)
                val localCodec = if (isFlacFile) "FLAC • 24-bit / 44.1 kHz" else "Local Audio"
                val localBitrate = if (isFlacFile) 2116 else 320
                val localCredits = TrackCredits(
                    title = song.title,
                    artist = song.artist,
                    label = if (isFlacFile) "Verified Local FLAC" else "On This Device",
                    audioCodec = localCodec,
                    bitrateKbps = localBitrate
                )
                if (playRequestSeq.get() != reqToken) return@launch
                MusifyAudioEnhancer.adaptToTrack(getApplication(), song, localBitrate)
                MusifyNeuralCore.updateSourceFormat(
                    codec = localCodec,
                    bitrateKbps = localBitrate,
                    isOfflineVault = true,
                    sampleRateHz = if (isFlacFile) 44_100 else 0
                )
                MusifyNeuralCore.updateFlacPipelineStatus(
                    losslessModeActive = isFlacFile || LosslessFlacCacheManager.isEligibleForLosslessFlac(getActiveStreamQuality()),
                    flacContainerActive = isFlacFile,
                    statusLabel = if (isFlacFile) "Cached 24-bit / 44.1 kHz FLAC Playing" else ""
                )
                _playerState.update { state ->
                    state.copy(
                        currentSong = song,
                        currentCredits = localCredits,
                        durationMs = song.durationSec * 1000L
                    )
                }
                trackWallStartMs = System.currentTimeMillis()
                lastTickSampleMs = trackWallStartMs
                val tailActive = startCrossfadeTailForSwap { playRequestSeq.get() == reqToken }
                val startVol = if (isAutoCrossfade && _settings.value.crossfadeSeconds > 0) {
                    if (tailActive) 0.08f else 0.35f
                } else 1f
                playerController.playAudioStream(song, song.localUri, song.thumbnailUrl, initialVolume = startVol)
                playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                triggerFadeInIfCrossfadeEnabled(isAutoCrossfade = isAutoCrossfade, trackId = song.id)
                fetchLyricsForSong(song)
                return@launch
            }

            // 2. Downloaded Offline Track (instant playback, 100% offline, never requires internet)
            val normTitle = song.title.substringBefore("(").substringBefore("[").trim().lowercase()
            val offlineItem = _downloadedTracks.value.firstOrNull { it.song.id == song.id }
                ?: _downloadedTracks.value.firstOrNull { dl ->
                    val dlNorm = dl.song.title.substringBefore("(").substringBefore("[").trim().lowercase()
                    val artistMatches = song.artist.isBlank() || dl.song.artist.isBlank() ||
                        TrackVersionMatcher.tokenSimilarity(song.artist, dl.song.artist) >= 0.45
                    dlNorm == normTitle && dlNorm.length >= 5 && artistMatches &&
                        (song.durationSec <= 0L || dl.song.durationSec <= 0L || kotlin.math.abs(song.durationSec - dl.song.durationSec) <= 8L)
                }
            if (offlineItem != null && songDownloader.isPlayableLocally(offlineItem.mediaStoreUri)) {
                isCurrentTrackOffline = true
                lastPlayedStreamUrl = offlineItem.mediaStoreUri
                val offlineCredits = TrackCredits(
                    title = offlineItem.song.title,
                    artist = offlineItem.song.artist,
                    label = "Downloaded (${offlineItem.qualityLabel})",
                    audioCodec = offlineItem.audioCodec.replace(" • AES-256 Vault", "").replace(" • AES-256", ""),
                    bitrateKbps = offlineItem.bitrateKbps
                )
                if (playRequestSeq.get() != reqToken) return@launch
                MusifyAudioEnhancer.adaptToTrack(getApplication(), offlineItem.song, offlineItem.bitrateKbps)
                MusifyNeuralCore.updateSourceFormat(offlineCredits.audioCodec, offlineItem.bitrateKbps, isOfflineVault = true)
                _playerState.update { state ->
                    val updatedQueue = newQueue.map { if (it.id == song.id) offlineItem.song else it }
                    val updatedIdx = updatedQueue.indexOfFirst { it.id == offlineItem.song.id }.coerceAtLeast(0)
                    state.copy(
                        currentSong = offlineItem.song,
                        queue = updatedQueue,
                        currentIndex = updatedIdx,
                        currentCredits = offlineCredits,
                        durationMs = offlineItem.song.durationSec * 1000L
                    )
                }
                trackWallStartMs = System.currentTimeMillis()
                lastTickSampleMs = trackWallStartMs
                val tailActive = startCrossfadeTailForSwap { playRequestSeq.get() == reqToken }
                val startVol = if (isAutoCrossfade && _settings.value.crossfadeSeconds > 0) {
                    if (tailActive) 0.08f else 0.35f
                } else 1f
                playerController.playAudioStream(offlineItem.song, offlineItem.mediaStoreUri, offlineItem.song.thumbnailUrl, initialVolume = startVol)
                playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                triggerFadeInIfCrossfadeEnabled(isAutoCrossfade = isAutoCrossfade, trackId = offlineItem.song.id)
                fetchLyricsForSong(offlineItem.song)
                return@launch
            }

            // 3. Online HTTPS Stream (or verified cached 24-bit / 44.1 kHz FLAC when Lossless is selected)
            isCurrentTrackOffline = false
            val quality = getActiveStreamQuality()
            val isLosslessSelected = LosslessFlacCacheManager.isEligibleForLosslessFlac(quality)
            if (isLosslessSelected) {
                val serverMatch = if (genuineFlacSource.isConfigured()) genuineFlacSource.findFor(song) else null
                if (playRequestSeq.get() != reqToken || activeTrackId != song.id) return@launch
                if (serverMatch != null) {
                    applyGenuineServerFlacState(song, serverMatch)
                    trackWallStartMs = System.currentTimeMillis()
                    lastTickSampleMs = trackWallStartMs
                    val tailActive = startCrossfadeTailForSwap { playRequestSeq.get() == reqToken }
                    val startVol = if (isAutoCrossfade && _settings.value.crossfadeSeconds > 0) {
                        if (tailActive) 0.08f else 0.35f
                    } else 1f
                    playerController.playAudioStream(song, serverMatch.streamUrl, song.thumbnailUrl, initialVolume = startVol)
                    playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                    triggerFadeInIfCrossfadeEnabled(isAutoCrossfade = isAutoCrossfade, trackId = song.id)
                    fetchLyricsForSong(song)
                    schedulePrefetchNext()
                    ensureEndlessQueue(song, newQueue)
                    return@launch
                }
                val cachedFlac = withContext(Dispatchers.IO) { losslessFlacCache.getVerifiedFlacFile(song.id) }
                if (playRequestSeq.get() != reqToken || activeTrackId != song.id) return@launch
                if (cachedFlac != null) {
                    val flacUri = Uri.fromFile(cachedFlac).toString()
                    val sizeStr = DataUsageTracker.formatBytes(cachedFlac.length())
                    activeLosslessSourceTrackId = song.id
                    lastPlayedStreamUrl = flacUri
                    val flacSong = song.copy(localUri = flacUri)
                    val flacCredits = TrackCredits(
                        title = song.title,
                        artist = song.artist,
                        label = "Cached Lossless FLAC ($sizeStr)",
                        audioCodec = "FLAC • 24-bit / 44.1 kHz",
                        bitrateKbps = 2116
                    )
                    if (playRequestSeq.get() != reqToken || activeTrackId != song.id) return@launch
                    MusifyAudioEnhancer.adaptToTrack(getApplication(), flacSong, 2116)
                    MusifyNeuralCore.updateSourceFormat("FLAC • 24-bit / 44.1 kHz", 2116, isOfflineVault = true, sampleRateHz = 44_100)
                    MusifyNeuralCore.updateFlacPipelineStatus(
                        losslessModeActive = true,
                        flacContainerActive = true,
                        statusLabel = "Cached 24-bit / 44.1 kHz FLAC Playing ($sizeStr)"
                    )
                    _playerState.update { state ->
                        state.copy(
                            currentSong = song,
                            currentCredits = flacCredits,
                            durationMs = song.durationSec * 1000L
                        )
                    }
                    trackWallStartMs = System.currentTimeMillis()
                    lastTickSampleMs = trackWallStartMs
                    val tailActive = startCrossfadeTailForSwap { playRequestSeq.get() == reqToken }
                    val startVol = if (isAutoCrossfade && _settings.value.crossfadeSeconds > 0) {
                        if (tailActive) 0.08f else 0.35f
                    } else 1f
                    playerController.playAudioStream(flacSong, flacUri, song.thumbnailUrl, initialVolume = startVol)
                    playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                    triggerFadeInIfCrossfadeEnabled(isAutoCrossfade = isAutoCrossfade, trackId = song.id)
                    fetchLyricsForSong(song)
                    schedulePrefetchNext()
                    ensureEndlessQueue(song, newQueue)
                    return@launch
                }
            } else {
                cancelLosslessFlacPipeline("")
            }
            var resolved = ytRepo.extractAudioStream(song, quality)
            if (playRequestSeq.get() != reqToken) return@launch
            if (resolved != null) {
                streamClientHealth.recordSuccess("PRIMARY_STREAM")
            } else {
                streamClientHealth.recordFailure("PRIMARY_STREAM")
                // Retry the EXACT same videoId via alternate Innertube clients BEFORE ever considering mirror rescue!
                resolved = ytRepo.extractFreshAudioStream(
                    song = song,
                    quality = quality,
                    excludeUrl = null,
                    forceMirrorRescue = false,
                    skipNewPipe = true,
                    allowMirrorRescue = false
                )
                if (playRequestSeq.get() != reqToken) return@launch
                if (resolved != null) {
                    streamClientHealth.recordSuccess("INNERTUBE_EXACT")
                } else {
                    // Only if the original videoId is dead across all clients, try strictly dual-verified mirror rescue.
                    resolved = ytRepo.extractFreshAudioStream(
                        song = song,
                        quality = quality,
                        excludeUrl = null,
                        forceMirrorRescue = true
                    )
                    if (playRequestSeq.get() != reqToken) return@launch
                    if (resolved != null) {
                        streamClientHealth.recordSuccess("MIRROR_RESCUE")
                    } else {
                        streamClientHealth.recordFailure("MIRROR_RESCUE")
                    }
                }
            }
            if (playRequestSeq.get() != reqToken) return@launch
            if (resolved == null) {
                MusifyPlaybackBridge.isTrackSwitching = false
                playerController.cancelCrossfadeTail()
                playerController.setVolume(1f)
                _playerState.update { it.copy(isLoadingStream = false, isPlaying = false, crossfade = CrossfadeUiState()) }
                if (isUserExplicitSelection) {
                    // User tapped this specific song — never hijack to an unrelated song!
                    _snackbarMessage.value = "Couldn't load '${song.title}' right now. Tap play to retry."
                } else {
                    _snackbarMessage.value = "Skipping unavailable track '${song.title}'..."
                    skipAfterUnplayable(song)
                }
                return@launch
            }
            lastPlayedStreamUrl = resolved.streamUrl

            // Attach structured composer/director metadata into song.tags so TasteEngine learns directors accurately
            val creditTags = buildList {
                addAll(resolved.song.tags)
                val comp = resolved.credits.composer.trim()
                if (comp.length >= 2 && !comp.equals("Not listed", true) && !comp.equals("Unknown", true)) {
                    add("composer:$comp")
                    add("director:$comp")
                }
            }.distinct()
            val enrichedSong = resolved.song.copy(tags = creditTags)

            val inferredRate = if (resolved.credits.audioCodec.contains("Opus", ignoreCase = true)) 48_000 else 44_100
            MusifyAudioEnhancer.adaptToTrack(getApplication(), enrichedSong, resolved.credits.bitrateKbps)
            MusifyNeuralCore.updateSourceFormat(
                codec = resolved.credits.audioCodec,
                bitrateKbps = resolved.credits.bitrateKbps,
                isOfflineVault = false,
                sampleRateHz = inferredRate
            )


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
                val updatedQueue = finalQueue.map { if (it.id == enrichedSong.id) enrichedSong else it }
                val updatedIdx = updatedQueue.indexOfFirst { it.id == enrichedSong.id }.coerceAtLeast(0)
                state.copy(
                    currentSong = enrichedSong,
                    queue = updatedQueue,
                    currentIndex = updatedIdx,
                    currentCredits = resolved.credits,
                    durationMs = resolved.song.durationSec * 1000L
                )
            }

            trackWallStartMs = System.currentTimeMillis()
            lastTickSampleMs = trackWallStartMs
            if (playRequestSeq.get() != reqToken) return@launch
            val tailActive = startCrossfadeTailForSwap { playRequestSeq.get() == reqToken }
            val startVol = if (isAutoCrossfade && _settings.value.crossfadeSeconds > 0) {
                if (tailActive) 0.08f else 0.35f
            } else 1f
            playerController.playAudioStream(enrichedSong, resolved.streamUrl, song.thumbnailUrl, initialVolume = startVol)
            playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
            triggerFadeInIfCrossfadeEnabled(isAutoCrossfade = isAutoCrossfade, trackId = resolved.song.id)
            fetchLyricsForSong(resolved.song)
            if (isLosslessSelected) {
                val srcIsFlac = resolved.containerExt.equals("flac", ignoreCase = true) ||
                    resolved.credits.audioCodec.contains("FLAC", ignoreCase = true)
                launchLosslessFlacUpgrade(
                    song = enrichedSong,
                    streamUrl = resolved.streamUrl,
                    sourceCodec = resolved.credits.audioCodec,
                    sourceBitrateKbps = resolved.credits.bitrateKbps,
                    sourceIsGenuineFlac = srcIsFlac,
                    reqToken = reqToken
                )
            }
            schedulePrefetchNext()
            ensureEndlessQueue(resolved.song, finalQueue)
          } catch (e: CancellationException) {
              throw e
          } catch (e: Exception) {
              MusifyPlaybackBridge.isTrackSwitching = false
              playerController.cancelCrossfadeTail()
              playerController.setVolume(1f)
              _playerState.update { it.copy(isLoadingStream = false, isPlaying = false, crossfade = CrossfadeUiState()) }
              if (isUserExplicitSelection) {
                  _snackbarMessage.value = "Couldn't load '${song.title}' right now. Tap play to retry."
              } else {
                  _snackbarMessage.value = "Skipping '${song.title}' — trying next track..."
                  skipAfterUnplayable(song)
              }
          }
        }
    }

    private fun fetchLyricsForSong(song: Song) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _isLoadingLyrics.value = true
            // 1. Check user-edited custom offline lyrics first (Levyra CustomLyricsStore)!
            val custom = withContext(Dispatchers.IO) { customLyricsStore.getCustomLyrics(song.id) }
            if (custom != null) {
                if (_playerState.value.currentSong?.id == song.id) {
                    _lyrics.value = custom
                    _isLoadingLyrics.value = false
                }
                return@launch
            }
            // 2. Check AES-256 encrypted offline lyrics cache!
            val cached = storage.getCachedLyrics(song.id)
            if (cached != null) {
                if (_playerState.value.currentSong?.id == song.id) {
                    _lyrics.value = cached
                    _isLoadingLyrics.value = false
                }
                return@launch
            }
            val result = lyricsRepo.fetchLyrics(song.title, song.artist, song.durationSec, song.album)
            if (result != null) {
                storage.saveCachedLyrics(song.id, result)
            }
            if (_playerState.value.currentSong?.id == song.id) {
                _lyrics.value = result
                _isLoadingLyrics.value = false
            }
        }
    }

    fun togglePlayPause() {
        val state = _playerState.value
        val song = state.currentSong ?: return
        // Ignore taps while the requested song is still resolving/buffering
        if (state.isLoadingStream && playJob?.isActive == true) return

        val loadedId = playerController.currentMediaId()
        if (loadedId != song.id || playerController.isIdleOrEnded()) {
            playSong(
                song = song,
                queueContext = state.queue,
                contextLabel = state.playingFromContext,
                lockToPlaylist = isQueueLockedToPlaylist
            )
            return
        }
        // Clear any lingering crossfade/fade-in mute state so manual pause/resume never goes silent.
        fadeInJob?.cancel()
        fadeInJob = null
        crossfadeTailPending = false
        crossfadeHandoffUntilMs = 0L
        crossfadeOutgoingSong = null
        MusifyAudioEnhancer.processor.pcmCrossfade.resetToUnity()
        if (_playerState.value.crossfade.isActive) {
            _playerState.update { it.copy(crossfade = CrossfadeUiState()) }
        }
        playbackClockStallDetector.reset()
        playerController.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playbackClockStallDetector.reset()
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

    fun skipNext(isAutoCrossfade: Boolean = false) {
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
            else -> {
                playNextSafely(isAutoCrossfade = isAutoCrossfade)
                return
            }
        }
        playSong(
            song = queue[nextIndex],
            queueContext = queue,
            contextLabel = state.playingFromContext,
            lockToPlaylist = isQueueLockedToPlaylist,
            isAutoCrossfade = isAutoCrossfade,
            isUserExplicitSelection = !isAutoCrossfade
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

    private fun onTrackCompleted(isCrossfadeTransition: Boolean = false) {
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
            skipNext(isAutoCrossfade = isCrossfadeTransition)
        }
    }

    private fun recordCurrentTrackEngagement(completed: Boolean, isCheckpoint: Boolean = false) {
        if (_settings.value.privateSession) return
        val current = _playerState.value.currentSong ?: return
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

        val skippedEarly = !isCheckpoint && !completed && listenedMs in 1_000L..25_000L &&
            (listenedMs.toFloat() / maxTrackMs.coerceAtLeast(1L)) < 0.20f

        val record = ListeningRecord(
            song = current,
            playedAt = now,
            listenedMs = if (completed) maxTrackMs else listenedMs,
            completed = completed || (listenedMs.toFloat() / maxTrackMs.coerceAtLeast(1L)) >= 0.75f,
            skippedEarly = skippedEarly
        )

        if (!isCheckpoint) {
            accumulatedActiveMs = 0L
            trackWallStartMs = 0L
        }

        val prev = _history.value
        // If we already checkpointed this same song play within the last 10 minutes, update that top entry in-place instead of duplicating!
        val updated = if (prev.isNotEmpty() && prev.first().song.id == current.id && (now - prev.first().playedAt) < 600_000L) {
            val merged = record.copy(
                listenedMs = maxOf(prev.first().listenedMs, record.listenedMs),
                completed = prev.first().completed || record.completed,
                skippedEarly = if (prev.first().completed || record.completed) false else record.skippedEarly
            )
            listOf(merged) + prev.drop(1)
        } else {
            listOf(record) + prev
        }
        _history.value = updated
        storage.saveHistory(updated)
        scheduleExternalBackupSync()
        if (_settings.value.personalAiEnabled) {
            recomputeTasteProfile()
            refreshLiveMixesOnly()
        }
    }

    /** Called from MainActivity.ON_STOP and ViewModel.onCleared() so history & queue survive app swipe-kill. */
    fun flushPlaybackState() {
        recordCurrentTrackEngagement(completed = false, isCheckpoint = true)
        val st = _playerState.value
        st.currentSong?.let { cur ->
            persistentQueueStore.saveSession(cur, st.queue, st.currentIndex, st.positionMs, st.playingFromContext)
        }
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
        _detectedEmotion.value = tasteEngine.detectCurrentEmotion(_history.value, _playerState.value.currentSong)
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
        if (exists) storage.recordLikedSongDeletion(song.id)
        val updated = if (exists) current.filterNot { it.id == song.id } else listOf(song) + current
        _likedSongs.value = updated
        storage.saveLikedSongs(updated)
        scheduleExternalBackupSync()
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
        storage.recordPlaylistDeletion(playlistId)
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
        scheduleExternalBackupSync()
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

        val activeId = currentState.currentSong?.id
        if (song.id == activeId) {
            _snackbarMessage.value = "'${song.title}' is already playing"
            return
        }
        val filtered = currentQueue.filterNot { it.id == song.id }
        val newActiveIdx = filtered.indexOfFirst { it.id == activeId }
            .takeIf { it >= 0 }
            ?: currentState.currentIndex.coerceIn(0, (filtered.size - 1).coerceAtLeast(0))
        val insertAt = if (playNext) {
            (newActiveIdx + 1).coerceIn(0, filtered.size)
        } else {
            filtered.size
        }
        val updated = filtered.toMutableList().apply { add(insertAt, song) }
        val adjustedIndex = updated.indexOfFirst { it.id == activeId }.takeIf { it >= 0 } ?: newActiveIdx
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
        if (downloadJob?.isActive == true || batchDownloadJob?.isActive == true) {
            downloadJob?.cancel()
            batchDownloadJob?.cancel()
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
            _snackbarMessage.value = if (effectiveQuality == AudioQuality.LOSSLESS_DAC) {
                "Preparing '${song.title}' for offline..."
            } else {
                "Saving '${song.title}' (${quality.label}) for offline..."
            }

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
                    cacheLyricsForOffline(labeled.song)
                    val sizeStr = DataUsageTracker.formatBytes(labeled.fileSizeBytes)
                    _snackbarMessage.value = "Saved '${labeled.song.title}' (${labeled.qualityLabel} • $sizeStr)"
                }.onFailure { err ->
                    _snackbarMessage.value = "Download failed: ${err.message ?: "Check internet connection"}"
                }
            } catch (_: CancellationException) {
            } finally {
                _downloadingSongId.value = null
                _downloadingSongTitle.value = null
                _downloadProgress.value = 0f
            }
        }
    }



    fun importNeuralModelFromUri(uri: Uri) {
        viewModelScope.launch {
            _snackbarMessage.value = "Validating .tflite restoration model..."
            val res = withContext(Dispatchers.IO) { audioModelManager.importModelFromUri(uri) }
            res.onSuccess { info ->
                _installedModelInfo.value = info
                _snackbarMessage.value = "Verified LiteRT model loaded: ${info.modelName} (${info.chunkFrames}f)"
            }.onFailure { err ->
                _snackbarMessage.value = err.message ?: "Invalid .tflite model"
            }
        }
    }

    fun removeImportedNeuralModel() {
        viewModelScope.launch(Dispatchers.IO) {
            audioModelManager.removeInstalledModel()
            _installedModelInfo.value = null
            _snackbarMessage.value = "Neural model removed • Adaptive DSP fallback active"
        }
    }


    fun clearLosslessFlacCache() {
        losslessUpgradeJob?.cancel()
        losslessUpgradeJob = null
        viewModelScope.launch(Dispatchers.IO) {
            val freed = losslessFlacCache.clearCache()
            refreshLosslessCacheStats()
            _snackbarMessage.value = "Cleared Lossless FLAC cache (${DataUsageTracker.formatBytes(freed)})"
        }
    }

    private fun refreshLosslessCacheStats() {
        _losslessCacheBytes.value = losslessFlacCache.totalCacheBytes()
        _losslessCacheCount.value = losslessFlacCache.cachedFileCount()
    }

    /** Updates UI/diagnostic state for a genuine FLAC file streamed from the user's server. Reports only what the server says. */
    private fun applyGenuineServerFlacState(song: Song, m: SubsonicFlacClient.Match) {
        val fmt = m.describeFormat()
        val kbps = when {
            m.bitRateKbps > 0 -> m.bitRateKbps
            m.sizeBytes > 0L && m.durationSec > 0 -> (m.sizeBytes * 8L / m.durationSec / 1000L).toInt()
            else -> 0
        }
        activeGenuineServerFlacTrackId = song.id
        activeLosslessSourceTrackId = null
        isCurrentTrackOffline = false
        lastPlayedStreamUrl = m.streamUrl
        MusifyAudioEnhancer.adaptToTrack(getApplication(), song, kbps)
        MusifyNeuralCore.updateSourceFormat(fmt, kbps, isOfflineVault = false, sampleRateHz = m.samplingRateHz)
        MusifyNeuralCore.updateFlacPipelineStatus(
            losslessModeActive = true,
            flacContainerActive = true,
            statusLabel = "Genuine FLAC streaming from your server • $fmt"
        )
        _playerState.update { st ->
            st.copy(
                currentSong = song,
                currentCredits = TrackCredits(
                    title = song.title,
                    artist = song.artist,
                    label = "Genuine FLAC (your server)",
                    audioCodec = fmt,
                    bitrateKbps = kbps
                ),
                durationMs = (song.durationSec.takeIf { it > 0L } ?: m.durationSec.toLong()) * 1000L
            )
        }
    }

    fun saveFlacServer(url: String, user: String, password: String) {
        viewModelScope.launch {
            _snackbarMessage.value = "Verifying FLAC server..."
            val err = genuineFlacSource.saveAndVerify(url, user, password)
            _snackbarMessage.value = if (err == null) {
                "FLAC server connected. Lossless will prefer genuine FLAC files from it."
            } else {
                "FLAC server not saved: $err"
            }
        }
    }

    fun clearFlacServer() {
        genuineFlacSource.clear()
        _snackbarMessage.value = "FLAC server removed"
    }

    private fun cancelLosslessFlacPipeline(statusNote: String = "") {
        losslessUpgradeJob?.cancel()
        losslessUpgradeJob = null
        MusifyNeuralCore.updateFlacPipelineStatus(
            losslessModeActive = false,
            flacContainerActive = false,
            statusLabel = statusNote
        )
    }

    private val liveFlacHotSwapEnabled = false

    private fun launchLosslessFlacUpgrade(
        song: Song,
        streamUrl: String,
        sourceCodec: String,
        sourceBitrateKbps: Int,
        sourceIsGenuineFlac: Boolean,
        reqToken: Long
    ) {
        if (!LosslessFlacCacheManager.isEligibleForLosslessFlac(getActiveStreamQuality())) {
            cancelLosslessFlacPipeline("")
            return
        }
        losslessUpgradeJob?.cancel()
        MusifyNeuralCore.updateFlacPipelineStatus(
            losslessModeActive = true,
            flacContainerActive = false,
            statusLabel = "Background full-track 24-bit / 44.1 kHz FLAC build starting..."
        )
        losslessUpgradeJob = viewModelScope.launch {
            // Only cache background FLAC on Wi-Fi after playback is solidly buffered (>= 15s)
            // so a second simultaneous HTTP download NEVER triggers googlevideo.com throttling or 403s mid-song!
            if (!dataTracker.isOnWifi()) {
                MusifyNeuralCore.updateFlacPipelineStatus(
                    losslessModeActive = true,
                    flacContainerActive = false,
                    statusLabel = "Live High-Res PCM (mobile data protected)"
                )
                return@launch
            }
            var waited = 0
            while (waited < 90) {
                delay(500L)
                waited++
                if (playRequestSeq.get() != reqToken || activeTrackId != song.id || !LosslessFlacCacheManager.isEligibleForLosslessFlac(getActiveStreamQuality())) {
                    return@launch
                }
                if (playerController.isPlaying() && !_playerState.value.isLoadingStream && playerController.currentPositionMs() >= 15_000L) {
                    break
                }
            }
            if (!playerController.isPlaying() || _playerState.value.isLoadingStream || playRequestSeq.get() != reqToken || activeTrackId != song.id || !dataTracker.isOnWifi()) {
                return@launch
            }
            val res = losslessFlacCache.buildAndCacheLosslessFlac(
                song = song,
                streamUrl = streamUrl,
                sourceIsGenuineFlac = sourceIsGenuineFlac,
                onProgress = { stage, prog ->
                    if (playRequestSeq.get() == reqToken &&
                        activeTrackId == song.id &&
                        LosslessFlacCacheManager.isEligibleForLosslessFlac(getActiveStreamQuality())
                    ) {
                        val pct = (prog * 100f).toInt().coerceIn(0, 100)
                        MusifyNeuralCore.updateFlacPipelineStatus(
                            losslessModeActive = true,
                            flacContainerActive = false,
                            statusLabel = "$stage ($pct%)"
                        )
                    }
                }
            )
            res.onSuccess { flacFile ->
                refreshLosslessCacheStats()
                // Do not swap the stream mid-song: the swap is a suspected cause of audio going silent
                // 10-30 s into a track. The FLAC stays cached for the next play.
                if (!liveFlacHotSwapEnabled) return@launch
                if (playRequestSeq.get() != reqToken ||
                    activeTrackId != song.id ||
                    !LosslessFlacCacheManager.isEligibleForLosslessFlac(getActiveStreamQuality())
                ) {
                    return@launch
                }
                val current = _playerState.value.currentSong ?: return@launch
                if (current.id != song.id) return@launch
                val posMs = playerController.currentPositionMs().coerceAtLeast(0L)
                val durMs = playerController.durationMs()
                val wasPlaying = playerController.isPlaying()
                if (!wasPlaying || (durMs > 15_000L && posMs >= durMs - 8_000L)) {
                    // Keep cached for instant Lossless playback on next play without interrupting pause/outro
                    return@launch
                }
                val flacUri = Uri.fromFile(flacFile).toString()
                val flacSong = current.copy(localUri = flacUri)
                val sizeStr = DataUsageTracker.formatBytes(flacFile.length())

                activeLosslessSourceTrackId = song.id
                lastPlayedStreamUrl = flacUri
                MusifyAudioEnhancer.adaptToTrack(getApplication(), flacSong, 2116)
                MusifyNeuralCore.updateSourceFormat(
                    codec = if (sourceIsGenuineFlac) "FLAC (native source)" else "$sourceCodec (origin • reconstructed PCM in FLAC)",
                    bitrateKbps = sourceBitrateKbps,
                    isOfflineVault = true,
                    sampleRateHz = 44_100
                )
                MusifyNeuralCore.updateFlacPipelineStatus(
                    losslessModeActive = true,
                    flacContainerActive = true,
                    statusLabel = "Cached 24-bit / 44.1 kHz FLAC Playing ($sizeStr)"
                )
                _playerState.update { st ->
                    st.copy(
                        currentCredits = (st.currentCredits ?: TrackCredits(title = song.title, artist = song.artist)).copy(
                            audioCodec = "FLAC • 24-bit / 44.1 kHz",
                            bitrateKbps = 2116,
                            label = if (sourceIsGenuineFlac) "Native FLAC ($sizeStr)" else "Reconstructed FLAC (from $sourceCodec ${sourceBitrateKbps}k)"
                        )
                    )
                }
                playerController.replaceCurrentStream(flacSong, flacUri, posMs, wasPlaying)
                playerController.setPlaybackSpeedAndPitch(_audioFx.value.speed, _audioFx.value.pitch)
                _snackbarMessage.value = "Switched to verified 24-bit / 44.1 kHz FLAC ($sizeStr)"
            }.onFailure { err ->
                if (playRequestSeq.get() == reqToken && activeTrackId == song.id) {
                    MusifyNeuralCore.updateFlacPipelineStatus(
                        losslessModeActive = true,
                        flacContainerActive = false,
                        statusLabel = "Live High-Res PCM (${err.message ?: "FLAC cache skipped"})"
                    )
                }
            }
        }
    }

    fun startTrackReconstruction(
        song: Song,
        level: ReconstructionQualityLevel = _settings.value.reconstructionQuality
    ) {
        if (_reconstructionState.value.status == ReconstructionStatus.RUNNING) {
            _snackbarMessage.value = "Another track reconstruction is already running..."
            return
        }
        val offlineItem = _downloadedTracks.value.firstOrNull { it.song.id == song.id }
        val localSource = when {
            song.localUri.isNotBlank() -> song.localUri
            offlineItem != null && songDownloader.isPlayableLocally(offlineItem.mediaStoreUri) -> offlineItem.mediaStoreUri
            else -> ""
        }
        if (localSource.isBlank()) {
            _snackbarMessage.value = "Download '${song.title}' first (or pick a local file) to run full-track 24-bit FLAC reconstruction."
            return
        }

        reconstructionJob?.cancel()
        reconstructionJob = viewModelScope.launch {
            _snackbarMessage.value = "Reconstructing '${song.title}' (${level.label})..."
            val result = reconstructionManager.reconstructTrackToFlac(
                song = song,
                sourceUriOrPath = localSource,
                level = level,
                onState = { st -> _reconstructionState.value = st }
            )
            result.onSuccess { done ->
                val sizeStr = DataUsageTracker.formatBytes(done.outputFileSizeBytes)
                val md5Ok = done.flacVerification?.bitExactMatch == true
                _snackbarMessage.value = if (md5Ok) {
                    "Verified 24-bit/44.1 kHz FLAC ready ($sizeStr) • Original file untouched"
                } else {
                    "Reconstruction finished with warnings"
                }
            }.onFailure { err ->
                _snackbarMessage.value = "Reconstruction failed: ${err.message ?: "Error"}"
            }
        }
    }

    fun cancelTrackReconstruction() {
        if (reconstructionJob?.isActive == true) {
            reconstructionJob?.cancel()
            _snackbarMessage.value = "Reconstruction cancelled"
        }
    }

    fun dismissReconstructionReport() {
        if (_reconstructionState.value.status != ReconstructionStatus.RUNNING) {
            _reconstructionState.value = ReconstructionJobState()
        }
    }

    fun playReconstructedFlac(song: Song, flacFilePath: String) {
        val file = File(flacFilePath)
        if (!file.exists()) {
            _snackbarMessage.value = "Reconstructed FLAC file not found"
            return
        }
        val reconSong = song.copy(
            id = "${song.id}_flac24",
            title = "${song.title} (24-bit/44.1kHz FLAC)",
            localUri = Uri.fromFile(file).toString()
        )
        playSong(reconSong, listOf(reconSong), contextLabel = "Reconstructed 24-bit FLAC")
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
        enhancerLevel: EnhancerLevel = _settings.value.enhancerLevel,
        crossfadeSeconds: Int = _settings.value.crossfadeSeconds,
        encryptedVaultDownloads: Boolean = _settings.value.encryptedVaultDownloads,
        vaultPinHash: String = _settings.value.vaultPinHash,
        reconstructionQuality: ReconstructionQualityLevel = _settings.value.reconstructionQuality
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
            enhancerLevel = enhancerLevel,
            crossfadeSeconds = crossfadeSeconds.coerceIn(0, 10),
            encryptedVaultDownloads = encryptedVaultDownloads,
            vaultPinHash = vaultPinHash,
            reconstructionQuality = reconstructionQuality
        )
        _settings.value = updated
        storage.saveSettings(updated)
        val activeQ = getActiveStreamQuality()
        MusifyAudioEnhancer.setStreamQuality(activeQ)
        if (activeQ != qualityBefore) {
            _snackbarMessage.value = "Streaming Quality: ${activeQ.label} (${activeQ.linkedEnhancerLevel().label})"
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
        loadPersonalizedHome()
        _snackbarMessage.value = "Listening stats & AI history reset"
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    override fun onCleared() {
        flushPlaybackState()
        super.onCleared()
        losslessUpgradeJob?.cancel()
        reconstructionJob?.cancel()
        updateDownloadJob?.cancel()
        MusifyPlaybackBridge.onSkipNext = null
        MusifyPlaybackBridge.onSkipPrevious = null
        MusifyPlaybackBridge.onToggleLikeCurrent = null
        MusifyPlaybackBridge.onToggleShuffle = null
        MusifyPlaybackBridge.onAudioSinkFallbackReload = null
        playbackClockStallDetector.reset()
        networkScopeCallback?.let { cb ->
            runCatching {
                val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
        }
        networkScopeCallback = null
        playerController.release()
    }
}
