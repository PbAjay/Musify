package com.ajayrajesh.musify

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ajayrajesh.musify.model.WrappedPeriod
import com.ajayrajesh.musify.ui.components.MiniPlayer
import com.ajayrajesh.musify.ui.components.NowPlayingSheet
import com.ajayrajesh.musify.ui.components.SplashScreen
import com.ajayrajesh.musify.ui.screens.HomeScreen
import com.ajayrajesh.musify.ui.screens.LibraryScreen
import com.ajayrajesh.musify.ui.screens.SearchScreen
import com.ajayrajesh.musify.ui.screens.SettingsScreen
import com.ajayrajesh.musify.ui.screens.WrappedStatsScreen
import com.ajayrajesh.musify.ui.theme.*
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
    var showSplash by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var openedWrappedPeriod by remember { mutableStateOf<WrappedPeriod?>(null) }

    val playerState by vm.playerState.collectAsState()
    val snackbarMessage by vm.snackbarMessage.collectAsState()
    val availableUpdate by vm.availableUpdate.collectAsState()
    val isDownloadingUpdate by vm.isDownloadingUpdate.collectAsState()
    val updateProgress by vm.updateDownloadProgress.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        delay(2200L)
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
                                    openedWrappedPeriod = null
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
                                    indicatorColor = MusifyAccent.copy(alpha = 0.22f)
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
                            onOpenWrapped = { openedWrappedPeriod = it }
                        )
                        1 -> SearchScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true }
                        )
                        2 -> LibraryScreen(
                            vm = vm,
                            onOpenPlayer = { showNowPlaying = true },
                            onOpenWrapped = { openedWrappedPeriod = it }
                        )
                        3 -> SettingsScreen(vm = vm)
                    }
                }
            }
        }

        openedWrappedPeriod?.let { period ->
            WrappedStatsScreen(
                vm = vm,
                initialPeriod = period,
                onBack = { openedWrappedPeriod = null },
                onOpenPlayer = { showNowPlaying = true }
            )
        }

        if (showNowPlaying && playerState.currentSong != null) {
            NowPlayingSheet(
                vm = vm,
                onDismiss = { showNowPlaying = false }
            )
        }

        if (!showSplash && availableUpdate != null) {
            val info = availableUpdate!!
            val sizeMb = if (info.sizeBytes > 0) {
                String.format(" • %.1f MB", info.sizeBytes / (1024f * 1024f))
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
                            text = "A new version of Musify is ready$sizeMb.",
                            color = MusifyMagenta,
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
