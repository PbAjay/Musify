package com.ajayrajesh.musify

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.ajayrajesh.musify.ui.components.NowPlayingSheet
import com.ajayrajesh.musify.ui.components.SplashScreen
import com.ajayrajesh.musify.ui.components.VaultLockOverlay
import com.ajayrajesh.musify.ui.screens.ArtistProfileScreen
import com.ajayrajesh.musify.ui.screens.HomeScreen
import com.ajayrajesh.musify.ui.screens.LibraryScreen
import com.ajayrajesh.musify.ui.screens.OnboardingScreen
import com.ajayrajesh.musify.ui.screens.SearchScreen
import com.ajayrajesh.musify.ui.screens.SettingsScreen
import com.ajayrajesh.musify.ui.screens.WrappedStatsScreen
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyEmerald
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyTheme
import com.ajayrajesh.musify.viewmodel.MusifyViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        setContent {
            MusifyTheme {
                MusifyRootApp()
            }
        }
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
fun MusifyRootApp(vm: MusifyViewModel = viewModel()) {
    val context = LocalContext.current
    var showSplash by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showListeningStats by remember { mutableStateOf(false) }
    var isVaultUnlocked by remember { mutableStateOf(!vm.hasVaultPin()) }

    val onboarding by vm.onboarding.collectAsState()
    val playerState by vm.playerState.collectAsState()
    val openedArtistProfile by vm.openedArtistProfile.collectAsState()
    val snackbarMessage by vm.snackbarMessage.collectAsState()
    val availableUpdate by vm.availableUpdate.collectAsState()
    val isDownloadingUpdate by vm.isDownloadingUpdate.collectAsState()
    val updateProgress by vm.updateDownloadProgress.collectAsState()
    val pendingDownload by vm.pendingDownloadRequest.collectAsState()
    val downloadingTitle by vm.downloadingSongTitle.collectAsState()
    val songDownloadProgress by vm.downloadProgress.collectAsState()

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
            NavTab("Search", Icons.Rounded.Search),
            NavTab("Library", Icons.Rounded.LibraryMusic),
            NavTab("Settings", Icons.Rounded.Settings)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MusifyBackground)
    ) {
        Scaffold(
            containerColor = MusifyBackground,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .background(Color(0xF50B0B12))
                        .navigationBarsPadding()
                ) {
                    if (downloadingTitle != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MusifySurface)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = MusifyEmerald, modifier = Modifier.size(16.dp))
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
                                color = MusifyEmerald,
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

                    NavigationBar(
                        containerColor = Color.Transparent,
                        tonalElevation = 0.dp
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            val selected = selectedTab == index
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    showListeningStats = false
                                    vm.closeArtistProfile()
                                    selectedTab = index
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = {
                                    Text(
                                        text = tab.label,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.White,
                                    selectedTextColor = Color.White,
                                    unselectedIconColor = MusifyTextMuted,
                                    unselectedTextColor = MusifyTextMuted,
                                    indicatorColor = MusifyAccent.copy(alpha = 0.24f)
                                )
                            )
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
                            onOpenArtist = { artist -> vm.openArtistProfile(artist) }
                        )
                        1 -> SearchScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true },
                            onOpenArtist = { artist -> vm.openArtistProfile(artist) }
                        )
                        2 -> LibraryScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true },
                            onOpenStats = { showListeningStats = true }
                        )
                        3 -> SettingsScreen(vm = vm)
                    }
                }
            }
        }

        if (!showSplash && !onboarding.completed) {
            OnboardingScreen(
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

        if (showNowPlaying && playerState.currentSong != null) {
            NowPlayingSheet(
                vm = vm,
                onDismiss = { showNowPlaying = false },
                onOpenArtist = { artist -> vm.openArtistProfile(artist) }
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
                            text = "Direct GitHub APK$sizeMb",
                            color = MusifyEmerald,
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
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Note: If Android Play Protect shows a warning on direct APK install, tap 'More details → Install anyway'.",
                            color = MusifyTextMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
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
