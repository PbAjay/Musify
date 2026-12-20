package com.ajayrajesh.musify

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ajayrajesh.musify.ui.components.MiniPlayer
import com.ajayrajesh.musify.ui.components.MusifyCommandPalette
import com.ajayrajesh.musify.ui.components.NowPlayingSheet
import com.ajayrajesh.musify.widget.MusifyWidgetStateStore
import com.ajayrajesh.musify.ui.components.SplashScreen
import com.ajayrajesh.musify.ui.components.VaultLockOverlay
import com.ajayrajesh.musify.ui.screens.ArtistProfileScreen
import com.ajayrajesh.musify.ui.screens.AuthScreen
import com.ajayrajesh.musify.ui.screens.HomeScreen
import com.ajayrajesh.musify.ui.screens.LibraryScreen
import com.ajayrajesh.musify.ui.screens.OnboardingScreen
import com.ajayrajesh.musify.ui.screens.SearchScreen
import com.ajayrajesh.musify.ui.screens.SettingsScreen
import com.ajayrajesh.musify.ui.screens.WrappedStatsScreen
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyCardBorder
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyTheme
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val pendingLaunchAction = mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        pendingLaunchAction.value = intent?.action

        setContent {
            MusifyTheme {
                MusifyRootApp(
                    launchAction = pendingLaunchAction.value,
                    onConsumeLaunchAction = { pendingLaunchAction.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingLaunchAction.value = intent.action
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

private data class NavTab(val label: String, val icon: ImageVector)

@Composable
fun MusifyRootApp(
    vm: MusifyViewModel = viewModel(),
    launchAction: String? = null,
    onConsumeLaunchAction: () -> Unit = {}
) {
    val context = LocalContext.current
    var showSplash by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showListeningStats by remember { mutableStateOf(false) }
    var showMiniSettings by remember { mutableStateOf(false) }
    var showDevNotifs by remember { mutableStateOf(false) }
    var showCommandPalette by remember { mutableStateOf(false) }

    LaunchedEffect(launchAction) {
        when (launchAction) {
            "com.ajayrajesh.musify.ACTION_OPEN_SEARCH" -> {
                selectedTab = 1
                showMiniSettings = false
                showListeningStats = false
                onConsumeLaunchAction()
            }
            "com.ajayrajesh.musify.ACTION_OPEN_LIBRARY" -> {
                selectedTab = 2
                showMiniSettings = false
                showListeningStats = false
                onConsumeLaunchAction()
            }
            "com.ajayrajesh.musify.ACTION_OPEN_STATS" -> {
                showListeningStats = true
                onConsumeLaunchAction()
            }
            MusifyWidgetStateStore.ACTION_OPEN_NOW_PLAYING -> {
                showNowPlaying = true
                onConsumeLaunchAction()
            }
            MusifyWidgetStateStore.ACTION_OPEN_RECOGNIZER -> {
                showCommandPalette = true
                onConsumeLaunchAction()
            }
        }
    }
    val currentUser by vm.currentUser.collectAsStateWithLifecycle()
    val savedAccountCount by vm.savedAccountCount.collectAsStateWithLifecycle()
    val devNotifs by vm.devNotifications.collectAsStateWithLifecycle()
    var isVaultUnlocked by remember { mutableStateOf(!vm.hasVaultPin()) }

    val onboarding by vm.onboarding.collectAsStateWithLifecycle()
    val playerState by vm.playerState.collectAsStateWithLifecycle()
    val openedArtistProfile by vm.openedArtistProfile.collectAsStateWithLifecycle()
    val snackbarMessage by vm.snackbarMessage.collectAsStateWithLifecycle()
    val availableUpdate by vm.availableUpdate.collectAsStateWithLifecycle()
    val isDownloadingUpdate by vm.isDownloadingUpdate.collectAsStateWithLifecycle()
    val updateProgress by vm.updateDownloadProgress.collectAsStateWithLifecycle()
    val pendingDownload by vm.pendingDownloadRequest.collectAsStateWithLifecycle()
    val downloadingTitle by vm.downloadingSongTitle.collectAsStateWithLifecycle()
    val songDownloadProgress by vm.downloadProgress.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.onMediaPermissionResultForDownload()
    }

    LaunchedEffect(pendingDownload) {
        if (pendingDownload == null) return@LaunchedEffect
        val requiredPermissions = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
            }
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.P -> {
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            }
            else -> {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        val allGranted = requiredPermissions.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            vm.onMediaPermissionResultForDownload()
        } else {
            mediaPermissionLauncher.launch(requiredPermissions)
        }
    }

    LaunchedEffect(Unit) {
        delay(1700L)
        showSplash = false
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearSnackbar()
        }
    }

    val tabs = remember {
        listOf(
            NavTab("Home", Icons.Rounded.Home),
            NavTab("Explore", Icons.Rounded.Explore),
            NavTab("Library", Icons.Rounded.LibraryMusic)
        )
    }


    val canHandleSystemBack = showCommandPalette || showDevNotifs ||
        (showNowPlaying && playerState.currentSong != null) ||
        openedArtistProfile != null ||
        showListeningStats ||
        showMiniSettings ||
        selectedTab != 0

    BackHandler(enabled = canHandleSystemBack) {
        when {
            showCommandPalette -> showCommandPalette = false
            showDevNotifs -> showDevNotifs = false
            showNowPlaying && playerState.currentSong != null -> showNowPlaying = false
            openedArtistProfile != null -> vm.closeArtistProfile()
            showListeningStats -> showListeningStats = false
            showMiniSettings -> showMiniSettings = false
            selectedTab != 0 -> selectedTab = 0
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
    ) {
        Scaffold(
            containerColor = MusifyBackground,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = MusifySurfaceElevated,
                        contentColor = Color.White,
                        actionColor = MusifyVioletGlow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .border(1.dp, MusifyCardBorder, RoundedCornerShape(14.dp))
                    )
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xF00A0716), Color(0xFF06040D))
                            )
                        )
                        .navigationBarsPadding()
                ) {
                    if (downloadingTitle != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MusifySurface)
                                .border(1.dp, MusifyCardBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Downloading ${downloadingTitle.orEmpty()} (${(songDownloadProgress * 100).toInt()}%)",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { vm.cancelSongDownload() },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Cancel download", tint = MusifyTextMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { songDownloadProgress },
                                color = MusifyAccent,
                                trackColor = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth().height(3.dp)
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = playerState.currentSong != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        playerState.currentSong?.let { song ->
                            MiniPlayer(
                                song = song,
                                isPlaying = playerState.isPlaying,
                                isLoading = playerState.isLoadingStream,
                                progress = if (playerState.durationMs > 0) {
                                    (playerState.positionMs.toFloat() / playerState.durationMs.toFloat()).coerceIn(0f, 1f)
                                } else 0f,
                                onTogglePlay = { vm.togglePlayPause() },
                                onNext = { vm.skipNext() },
                                onPrevious = { vm.skipPrevious() },
                                onClick = { showNowPlaying = true }
                            )
                        }
                    }

                    HorizontalDivider(color = MusifyAccent.copy(alpha = 0.16f), thickness = 0.8.dp)

                    // Obsidian Neon-Violet Bottom Bar with Glowing Active Underline
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            val selected = selectedTab == index
                            val interaction = remember { MutableInteractionSource() }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null
                                    ) {
                                        showListeningStats = false
                                        vm.closeArtistProfile()
                                        selectedTab = index
                                    }
                                    .padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = if (selected) MusifyVioletGlow else MusifyTextMuted,
                                    modifier = Modifier.size(25.dp)
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = tab.label,
                                    color = if (selected) MusifyVioletGlow else MusifyTextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                                Spacer(Modifier.height(5.dp))
                                Box(
                                    modifier = Modifier
                                        .width(if (selected) 36.dp else 0.dp)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(
                                            if (selected) {
                                                Brush.horizontalGradient(listOf(MusifyAccent, MusifyMagenta))
                                            } else {
                                                Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                                            }
                                        )
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Crossfade(targetState = selectedTab, label = "tabCrossfade") { tab ->
                    when (tab) {
                        0 -> HomeScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true },
                            onOpenStats = { showListeningStats = true },
                            onOpenArtist = { artist -> vm.openArtistProfile(artist) },
                            onOpenExplore = { query ->
                                if (query != null) {
                                    vm.executeSearch(query)
                                }
                                selectedTab = 1
                            },
                            onOpenSettings = { showMiniSettings = true }
                        )
                        1 -> SearchScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true },
                            onOpenArtist = { artist -> vm.openArtistProfile(artist) },
                            onOpenStats = { showListeningStats = true },
                            onOpenSettings = { showMiniSettings = true }
                        )
                        2 -> LibraryScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true },
                            onOpenStats = { showListeningStats = true },
                            onOpenSettings = { showMiniSettings = true }
                        )
                    }
                }
            }
        }

        if (showMiniSettings) {
            SettingsScreen(
                vm = vm,
                onBack = { showMiniSettings = false },
                onSignOut = {
                    showMiniSettings = false
                    vm.logoutAccount()
                }
            )
        }

        if (!showSplash && currentUser == null) {
            AuthScreen(
                savedAccountCount = savedAccountCount,
                onLogin = { u, p -> vm.loginWithUsername(u, p) },
                onSignUp = { u, p, d, n -> vm.signUpWithUsername(u, p, d, n) },
                onRecoverWithDob = { u, d, np -> vm.recoverPasswordWithDob(u, d, np) },
                onRestoreFromBackupUri = { uri -> vm.restoreAccountBackupFromUri(uri) }
            )
        }

        if (!showSplash && currentUser != null && !onboarding.completed) {
            OnboardingScreen(
                vm = vm,
                onComplete = { artists, styles ->
                    vm.completeOnboarding(artists, styles)
                },
                onSkip = { vm.skipOnboarding() }
            )
        }

        if (showListeningStats) {
            WrappedStatsScreen(
                vm = vm,
                onBack = { showListeningStats = false },
                onOpenPlayer = { showNowPlaying = true }
            )
        }

        if (openedArtistProfile != null) {
            ArtistProfileScreen(
                vm = vm,
                onBack = { vm.closeArtistProfile() },
                onOpenPlayer = { showNowPlaying = true }
            )
        }

        AnimatedVisibility(
            visible = showNowPlaying && playerState.currentSong != null,
            enter = slideInVertically(
                initialOffsetY = { it / 3 },
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 240)),
            exit = slideOutVertically(
                targetOffsetY = { it / 3 },
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 200))
        ) {
            NowPlayingSheet(
                vm = vm,
                onDismiss = { showNowPlaying = false },
                onOpenArtist = { artist -> vm.openArtistProfile(artist) }
            )
        }

        if (!showSplash && currentUser != null && onboarding.completed && !showNowPlaying && !showMiniSettings && !showListeningStats && !showCommandPalette) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 10.dp, end = 12.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MusifySurfaceElevated.copy(alpha = 0.85f))
                    .border(1.dp, MusifyVioletGlow.copy(alpha = 0.45f), CircleShape)
                    .clickable { showCommandPalette = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = "Quick Command Palette",
                    tint = MusifyEmerald,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (showCommandPalette) {
            MusifyCommandPalette(
                vm = vm,
                onDismiss = { showCommandPalette = false },
                onNavigateTab = { selectedTab = it },
                onOpenSettings = { showMiniSettings = true },
                onOpenStats = { showListeningStats = true },
                onOpenPlayer = { showNowPlaying = true }
            )
        }

        if (!showSplash && !isVaultUnlocked && vm.hasVaultPin()) {
            VaultLockOverlay(
                onVerifyPin = { pin -> vm.verifyVaultPin(pin) },
                onUnlocked = { isVaultUnlocked = true }
            )
        }

        if (!showSplash && isVaultUnlocked && availableUpdate != null) {
            val info = availableUpdate!!
            val sizeMb = if (info.sizeBytes > 0) {
                String.format(" • %.2f MB", info.sizeBytes / (1024.0 * 1024.0))
            } else ""

            AlertDialog(
                onDismissRequest = { vm.dismissUpdateDialog() },
                containerColor = MusifySurface,
                shape = RoundedCornerShape(22.dp),
                icon = {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = "Update Available", tint = MusifyMagenta)
                },
                title = {
                    Text(
                        text = "Update Available • v${info.versionName}",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 19.sp
                    )
                },
                text = {
                    Column {
                        Text(
                            text = "In-App Update$sizeMb",
                            color = MusifyVioletGlow,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = info.changelog,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )

                        if (isDownloadingUpdate) {
                            Spacer(Modifier.height(14.dp))
                            LinearProgressIndicator(
                                progress = { updateProgress },
                                color = MusifyAccent,
                                trackColor = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Downloading update... ${(updateProgress * 100).toInt()}%",
                                color = MusifyTextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { vm.startUpdateDownload() },
                        enabled = !isDownloadingUpdate,
                        colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent)
                    ) {
                        Text(if (isDownloadingUpdate) "Downloading..." else "Update Now", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    if (!isDownloadingUpdate) {
                        TextButton(onClick = { vm.dismissUpdateDialog() }) {
                            Text("Later", color = MusifyTextMuted)
                        }
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = showSplash,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(520))
        ) {
            SplashScreen()
        }
    }
}
