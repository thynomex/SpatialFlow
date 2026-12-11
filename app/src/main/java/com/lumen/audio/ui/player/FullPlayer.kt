package com.lumen.audio.ui.player

import com.lumen.audio.ui.theme.observeKey
import androidx.compose.animation.core.animateFloat
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.lumen.audio.service.dac.UsbDacManager
import com.lumen.audio.ui.CreateLocalPlaylistDialog
import com.lumen.audio.ui.LocalPlaylistPickerDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.lumen.audio.ui.theme.GlassQuality
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.CircleShape
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.ui.components.glassSurface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.MainActivity
import com.lumen.audio.R
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.PlayerSharedViewModel

/**
 * Stateful wrapper for the FullPlayer UI component.
 * Decouples the UI component from ViewModel, Activity, and direct permission handling.
 */
@RequiresApi(Build.VERSION_CODES.Q)
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerScreen(
    activity: MainActivity,
    viewModel: PlayerSharedViewModel,
    uiState: PlayerUiState,
    songList: List<SongItem>,
    accentColor: Color,
    context: Context,
    onCollapse: () -> Unit,
    dragModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val isLyricsModeEnabled by viewModel.isLyricsModeEnabled.collectAsStateWithLifecycle()
    val syncedLyrics by viewModel.syncedLyrics.collectAsStateWithLifecycle()
    val plainLyrics by viewModel.plainLyrics.collectAsStateWithLifecycle()
    val isLyricsLoading by viewModel.isLyricsLoading.collectAsStateWithLifecycle()
    val lyricsError by viewModel.lyricsError.collectAsStateWithLifecycle()
    val providerResults by viewModel.providerResults.collectAsStateWithLifecycle()
    val selectedProvider by viewModel.selectedProvider.collectAsStateWithLifecycle()
    val currentPositionState = viewModel.currentPosition.collectAsStateWithLifecycle()

    // Handle back button when lyrics mode is enabled
    BackHandler(enabled = isLyricsModeEnabled) {
        viewModel.setLyricsModeEnabled(false)
    }

    // Modern Compose-way of handling audio recording permission
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.setHapticsEnabled(true)
        } else {
            com.lumen.audio.ui.SnackbarController.showMessage("Microphone permission required for haptics")
        }
    }

    FullPlayer(
        viewModel = viewModel,
        uiState = uiState,
        songList = songList,
        accentColor = accentColor,
        isLyricsModeEnabled = isLyricsModeEnabled,
        syncedLyrics = syncedLyrics,
        plainLyrics = plainLyrics,
        isLyricsLoading = isLyricsLoading,
        lyricsError = lyricsError,
        providerResults = providerResults,
        selectedProvider = selectedProvider,
        onProviderSelected = { viewModel.selectLyricsProvider(it) },
        currentPositionProvider = { currentPositionState.value },
        onCollapse = onCollapse,
        onPlayPauseClick = {
            if (uiState.isPlaying) viewModel.pauseAudio() else viewModel.playAudio()
        },
        onPreviousClick = {
            viewModel.playPreviousSong()
        },
        onNextClick = {
            viewModel.playNextSong(force = true)
        },
        onHapticChipClick = {
            val hasPermission = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

            if (!hasPermission) {
                permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            } else {
                viewModel.setHapticsEnabled(!uiState.isHapticsEnabled)
            }
        },
        onLyricsModeChanged = { enabled ->
            viewModel.setLyricsModeEnabled(enabled)
        },
        onFetchLyrics = {
            viewModel.fetchLyricsForCurrentSong()
        },
        onRetryLyrics = {
            viewModel.retryLyrics()
        },
        onSeekTo = { position ->
            viewModel.seekTo(position)
        },
        onFavoriteClick = {
            viewModel.toggleFavorite()
        },
        onDislikeClick = {
            viewModel.toggleDislike()
        },
        onArtistClick = { artistId, artistName ->
            onCollapse()
            activity.showArtistPage(artistId, artistName)
        },
        onNavigateToEffects = {
            onCollapse()
            activity.navigateToEffects()
        },
        dragModifier = dragModifier,
        modifier = modifier
    )
}

/**
 * Purely stateless UI representation of the Full Player.
 * Does not depend on ViewModels or Activities, ensuring great previewability and testability.
 */
@RequiresApi(Build.VERSION_CODES.Q)
@SuppressLint("ConfigurationScreenWidthHeight")
@OptIn(
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalMaterial3Api::class
)
@Composable
fun FullPlayer(
    viewModel: PlayerSharedViewModel,
    uiState: PlayerUiState,
    songList: List<SongItem>,
    accentColor: Color,
    isLyricsModeEnabled: Boolean,
    syncedLyrics: List<LyricLine>?,
    plainLyrics: String?,
    isLyricsLoading: Boolean,
    lyricsError: Throwable?,
    currentPositionProvider: () -> Int,
    onCollapse: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onHapticChipClick: () -> Unit,
    onLyricsModeChanged: (Boolean) -> Unit,
    onFetchLyrics: () -> Unit,
    onRetryLyrics: () -> Unit,
    onSeekTo: (Int) -> Unit,
    onFavoriteClick: () -> Unit,
    onDislikeClick: () -> Unit,
    providerResults: Map<String, LyricsResult>,
    selectedProvider: String?,
    onProviderSelected: (String) -> Unit,
    onArtistClick: (String?, String) -> Unit = { _, _ -> },
    onNavigateToEffects: () -> Unit = {},
    dragModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appearance = rememberPlayerAppearanceState(context)
    val isDark = isSystemInDarkTheme()
    val contentColor = if (isDark) Color.White else Color(0xFF1C1B1F)
    val contentSecondary = if (isDark) Color.White.copy(alpha = 0.6f) else Color(0xFF1C1B1F).copy(alpha = 0.6f)

    val dynamicAccentColor = remember(accentColor, isDark) {
        val hsl = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(accentColor.toArgb(), hsl)
        if (hsl[1] < 0.08f) {
            // Monochromatic / Grayscale
            if (isDark) Color.White else Color(0xFF1C1B1F)
        } else {
            if (isDark) {
                accentColor
            } else {
                hsl[2] = hsl[2].coerceAtMost(0.45f)
                hsl[1] = hsl[1].coerceAtLeast(0.6f)
                Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
            }
        }
    }

    val backgroundBrush = remember(uiState.playerBackgroundColor, isDark, dynamicAccentColor, appearance.backgroundStyle) {
        val playerColor = Color(uiState.playerBackgroundColor)
        val finalColor = deriveArtworkSurfaceColor(
            sourceColor = playerColor,
            isDark = isDark,
            darkLightness = 0.155f,
            lightLightness = 0.835f,
            darkSaturationRange = 0.32f..0.54f,
            lightSaturationRange = 0.30f..0.48f
        )
        if (appearance.backgroundStyle == NowPlayingBackgroundStyle.ADAPTIVE_GRADIENT) {
            Brush.verticalGradient(listOf(
                finalColor,
                androidx.compose.ui.graphics.lerp(finalColor, dynamicAccentColor, 0.28f),
                androidx.compose.ui.graphics.lerp(finalColor, dynamicAccentColor, 0.10f),
                finalColor
            ))
        } else SolidColor(finalColor)
    }

    val haptic = LocalHapticFeedback.current
    val hasLyrics = !syncedLyrics.isNullOrEmpty() || !plainLyrics.isNullOrBlank()
    val currentSongId = uiState.currentSong?.id
    var lastLyricsFetchSongId by remember { mutableStateOf<Long?>(null) }
    
    // Sliding Queue Drawer State
    val isQueueExpanded by viewModel.isQueueExpanded.collectAsStateWithLifecycle()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val isShuffleEnabled by viewModel.isShuffleEnabled.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val currentSongIndex by viewModel.currentSongIndex.collectAsStateWithLifecycle()
    var sharingSong by remember { mutableStateOf<com.lumen.audio.model.SongItem?>(null) }
    sharingSong?.let { SongShareBottomSheet(it) { sharingSong = null } }
    val canvasTransitionStyle = appearance.canvasTransitionStyle
    val canvasArtworkModel = remember(uiState.currentSong) {
        uiState.currentSong?.getArtworkModel()
    }
    val canvasPaletteColors = remember(uiState.playerBackgroundColor, dynamicAccentColor) {
        listOf(Color(uiState.playerBackgroundColor), dynamicAccentColor)
    }

    // Unify BackHandler to collapse the sliding Queue drawer first
    BackHandler(enabled = isLyricsModeEnabled || isQueueExpanded) {
        if (isLyricsModeEnabled) {
            onLyricsModeChanged(false)
        } else if (isQueueExpanded) {
            viewModel.setQueueExpanded(false)
        }
    }

    // Sleep Timer State & Controller Dialog state
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showPlayerOptionsSheet by remember { mutableStateOf(false) }
    var showTrackInfoSheet by remember { mutableStateOf(false) }
    var showAudioOutputSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    val localPlaylists by viewModel.localPlaylistsFlow.collectAsStateWithLifecycle(emptyList())
    val routeState by UsbDacManager.state.collectAsStateWithLifecycle()
    val appSettingsPrefs = remember(context) { context.getSharedPreferences(PlayerAppearancePrefs.PREFERENCES_NAME, Context.MODE_PRIVATE) }
    val dolbyAtmosEnabled by appSettingsPrefs.observeKey("dolby_atmos_enabled", true)
    val codecBadgeLabel = remember(routeState, dolbyAtmosEnabled) {
        buildCodecBadgeLabel(routeState, dolbyAtmosEnabled)
    }
    val codecBitrateDetail = remember(routeState) {
        buildCodecBitrateDetail(routeState)
    }
    val sleepTimerMode by viewModel.sleepTimerMode.collectAsStateWithLifecycle()
    val sleepTimerEndTime by viewModel.sleepTimerEndTime.collectAsStateWithLifecycle()
    
    val lyricsBackgroundBrush = remember(uiState.playerBackgroundColor, isDark) {
        val playerColor = Color(uiState.playerBackgroundColor)
        val finalColor = deriveArtworkSurfaceColor(
            sourceColor = playerColor,
            isDark = isDark,
            darkLightness = 0.145f,
            lightLightness = 0.825f,
            darkSaturationRange = 0.32f..0.54f,
            lightSaturationRange = 0.30f..0.48f
        )
        androidx.compose.ui.graphics.SolidColor(finalColor)
    }

    // Trigger lyrics load when enabled
    LaunchedEffect(isLyricsModeEnabled, currentSongId) {
        if (!isLyricsModeEnabled) return@LaunchedEffect
        if (currentSongId == null) {
            lastLyricsFetchSongId = null
            return@LaunchedEffect
        }
        if (lastLyricsFetchSongId != currentSongId) {
            lastLyricsFetchSongId = currentSongId
            onFetchLyrics()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .then(if (isQueueExpanded || isLyricsModeEnabled) Modifier else dragModifier) // Drag down anywhere to collapse
    ) {
        when (appearance.backgroundStyle) {
            NowPlayingBackgroundStyle.CANVAS -> com.lumen.audio.ui.canvas.CanvasBackdropOverlay(
                artworkModel = canvasArtworkModel,
                canvasUrl = com.lumen.audio.ui.canvas.LocalPlayerCanvas.current?.url,
                paletteColors = canvasPaletteColors,
                transitionStyle = canvasTransitionStyle,
                isVisible = isPlayerExpanded && !isLyricsModeEnabled,
                isPlaying = uiState.isPlaying,
                modifier = Modifier.fillMaxSize()
            )
            NowPlayingBackgroundStyle.FLUID -> if (isPlayerExpanded && !isLyricsModeEnabled) {
                val base = Color(uiState.playerBackgroundColor)
                Box(Modifier.fillMaxSize().fluidShaderBackground(
                    backgroundColor = base, vibrant = dynamicAccentColor,
                    darkVibrant = androidx.compose.ui.graphics.lerp(dynamicAccentColor, Color.Black, 0.6f),
                    darkMuted = androidx.compose.ui.graphics.lerp(base, Color.Black, 0.5f), isAnimated = uiState.isPlaying))
            }
            NowPlayingBackgroundStyle.BLURRED_ARTWORK -> if (isPlayerExpanded && !isLyricsModeEnabled) {
                BlurredPlayerArtwork(canvasArtworkModel, Color(uiState.playerBackgroundColor), isDark, uiState.isPlaying)
            }
            else -> Unit
        }
        val configuration = LocalConfiguration.current
        val screenWidth = configuration.screenWidthDp.dp
        val screenHeight = configuration.screenHeightDp.dp
        val albumArtSize = computeFullPlayerAlbumArtSize(screenWidth, screenHeight)

        val density = androidx.compose.ui.platform.LocalDensity.current
        val statusBarTopDp = with(density) { WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(this).toDp() }
        val minTopOffset = statusBarTopDp + 62.dp

        // Calculate top offset to perfectly match yEndPx in PlayerBottomSheetCompose
        val topOffset = computeFullPlayerTopOffset(screenHeight, albumArtSize, statusBarTopDp)

        var lyricsButtonCenterInRoot by remember { mutableStateOf<Offset?>(null) }
        val lyricsRevealProgress = animateFloatAsState(
            targetValue = if (isLyricsModeEnabled) 1f else 0f,
            animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
            label = "LyricsCircularReveal"
        )

        // Tie the visibility/readiness directly to the lyricsRevealProgress animation state
        val lyricsContentReady by remember(lyricsRevealProgress) {
            derivedStateOf { lyricsRevealProgress.value > 0.8f }
        }
        val lyricsVisible by remember(lyricsRevealProgress) {
            derivedStateOf { lyricsRevealProgress.value > 0f }
        }
        val marqueeModifier = if (!isQueueExpanded && !lyricsVisible) Modifier.basicMarqueeWithFadedEdges() else Modifier

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.statusBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header Row (Nav controls + collapse) - Symmetric centering
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_keyboard_arrow_down),
                        contentDescription = "Collapse Player",
                        tint = contentColor.copy(alpha = 0.85f),
                        modifier = Modifier.size(28.dp)
                    )
                }

                Text(
                    text = "NOW PLAYING",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = contentColor.copy(alpha = 0.9f)
                )

                IconButton(onClick = { showPlayerOptionsSheet = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Player Options",
                        tint = contentColor.copy(alpha = 0.9f),
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height((topOffset - minTopOffset).coerceAtLeast(0.dp)))

            // Album Art Container Placeholder (ArtworkPager is rendered at this absolute position)
            Box(
                modifier = Modifier
                    .size(albumArtSize)
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Metadata row: title/artist
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = uiState.currentSong?.title ?: "Unknown Title",
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        maxLines = 1,
                        modifier = marqueeModifier
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = uiState.currentSong?.artist ?: "Unknown Artist",
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentSecondary,
                        maxLines = 1,
                        modifier = marqueeModifier
                            .clickable {
                                val song = uiState.currentSong
                                if (song != null) {
                                    onArtistClick(song.artistId, song.artist)
                                }
                            }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Premium YT Music style horizontal control chips row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val pad = 20.dp.roundToPx()
                        val placeable = measurable.measure(
                            constraints.copy(
                                maxWidth = constraints.maxWidth + 2 * pad
                            )
                        )
                        layout(placeable.width - 2 * pad, placeable.height) {
                            placeable.place(-pad, 0)
                        }
                    }
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.width(12.dp))

                if (appearance.playerTheme == PlayerThemeStyle.MINIMAL && !appearance.useGlassPlayer) {
                    IconButton(onClick = onFavoriteClick) {
                        Icon(painterResource(if (uiState.isCurrentSongFavorite) R.drawable.ic_thumbup else R.drawable.ic_outline_thumbup),
                            "Like", tint = if (uiState.isCurrentSongFavorite) dynamicAccentColor else contentColor)
                    }
                    IconButton(onClick = onDislikeClick) {
                        Icon(painterResource(if (uiState.isCurrentSongDisliked) R.drawable.ic_thumbdown else R.drawable.ic_outline_thumbdown),
                            "Dislike", tint = contentColor)
                    }
                } else {
                    Box(if (appearance.useGlassPlayer) Modifier.glassSurface(CircleShape, quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced, isDark = isDark) else Modifier) {
                        SplitLikeDislikeChip(
                            isLiked = uiState.isCurrentSongFavorite,
                            isDisliked = uiState.isCurrentSongDisliked,
                            likesCount = uiState.likesCount,
                            onLikeClick = onFavoriteClick,
                            onDislikeClick = onDislikeClick,
                            contentColor = contentColor,
                            accentColor = dynamicAccentColor,
                            isDark = isDark
                        )
                    }
                }

                // Interactive Music Haptics Chip inside the same row
                AppearancePillChip(
                    appearance = appearance,
                    icon = painterResource(id = R.drawable.ic_haptic),
                    label = "Music Haptics",
                    isSelected = uiState.isHapticsEnabled,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onHapticChipClick()
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                // Interactive Lyrics Chip inside the same row
                AppearancePillChip(
                    appearance = appearance,
                    icon = painterResource(id = R.drawable.ic_lyrics),
                    label = "Lyrics",
                    isSelected = isLyricsModeEnabled,
                    onClick = {
                        onLyricsModeChanged(true)
                        if (currentSongId != null && lastLyricsFetchSongId != currentSongId && !hasLyrics && !isLyricsLoading) {
                            lastLyricsFetchSongId = currentSongId
                            onFetchLyrics()
                        }
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark,
                    modifier = Modifier.onGloballyPositioned { coordinates ->
                        val position = coordinates.positionInRoot()
                        lyricsButtonCenterInRoot = Offset(
                            x = position.x + coordinates.size.width / 2f,
                            y = position.y + coordinates.size.height / 2f
                        )
                    }
                )



                AppearancePillChip(
                    appearance = appearance,
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Save",
                    onClick = {
                        if (uiState.currentSong != null) {
                            showAddToPlaylistDialog = true
                        }
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                AppearancePillChip(
                    appearance = appearance,
                    icon = painterResource(id = R.drawable.ic_share),
                    label = "Share",
                    onClick = {
                        sharingSong = uiState.currentSong
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                val realDownloaded = uiState.isCurrentSongDownloaded
                val realDownloadProgress = uiState.currentSongDownloadProgress
                val isDownloading = realDownloadProgress != null
                
                val downloadLabel = when {
                    realDownloaded -> "Downloaded"
                    isDownloading -> "Downloading ${realDownloadProgress}%"
                    else -> "Download"
                }
                val downloadIcon: Any = when {
                    realDownloaded -> painterResource(id = R.drawable.ic_downloaded)
                    else -> painterResource(id = R.drawable.ic_download)
                }
                AppearancePillChip(
                    appearance = appearance,
                    icon = downloadIcon,
                    label = downloadLabel,
                    isSelected = realDownloaded || isDownloading,
                    progress = if (isDownloading) realDownloadProgress / 100f else null,
                    onClick = {
                        val currentSong = uiState.currentSong
                        if (currentSong != null && !realDownloaded && !isDownloading) {
                            com.lumen.audio.util.SongDownloader.downloadSong(context, currentSong)
                        }
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.width(12.dp))
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Premium Wavy Seek Bar (Isolated)
            AppearanceSliderWithLabels(
                seekbarStyle = appearance.seekbarStyle,
                currentPositionProvider = currentPositionProvider,
                duration = uiState.duration,
                isPlaying = uiState.isPlaying,
                onSeekTo = onSeekTo,
                dynamicAccentColor = dynamicAccentColor,
                contentColor = contentColor,
                contentSecondary = contentSecondary,
                isDark = isDark,
                codecBadgeLabel = codecBadgeLabel,
                codecBitrateDetail = codecBitrateDetail,
                onCodecBadgeClick = {
                    if (uiState.currentSong != null) {
                        showTrackInfoSheet = true
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            val playButtonContentColor = remember(appearance.useGlassPlayer, dynamicAccentColor, contentColor) {
                if (appearance.useGlassPlayer) {
                    contentColor
                } else if (dynamicAccentColor.luminance() > 0.58f) {
                    Color(0xFF1C1B1F)
                } else {
                    Color.White
                }
            }

            androidx.compose.material3.ButtonGroup(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                expandedRatio = 0.3f,
                overflowIndicator = {}
            ) {
                val scope = this
                customItem(
                    buttonGroupContent = {
                        val interactionSource = remember { MutableInteractionSource() }
                        val isPressed by interactionSource.collectIsPressedAsState()
                        val cornerRadius = animateDpAsState(
                            targetValue = if (appearance.expressiveShapeMorph && isPressed) 14.dp else 35.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "PrevCorner"
                        )
                        androidx.compose.material3.Button(
                            onClick = onPreviousClick,
                            modifier = with(scope) {
                                Modifier
                                    .then(if (appearance.expressiveShapeMorph) Modifier.animateWidth(interactionSource) else Modifier)
                                    .weight(1f)
                                    .height(70.dp)
                                    .then(if (appearance.useGlassPlayer) Modifier.glassSurface(rememberTransportShape(cornerRadius), quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced, isDark = isDark) else Modifier)
                            },
                            interactionSource = interactionSource,
                            shape = rememberTransportShape(cornerRadius),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = if (appearance.playerTheme == PlayerThemeStyle.MINIMAL || appearance.useGlassPlayer) Color.Transparent else contentColor.copy(alpha = if (isDark) 0.10f else 0.08f),
                                contentColor = contentColor
                            ),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_skip_previous),
                                    contentDescription = "Previous Song",
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    },
                    menuContent = {}
                )
                customItem(
                    buttonGroupContent = {
                        val interactionSource = remember { MutableInteractionSource() }
                        val isPressed by interactionSource.collectIsPressedAsState()
                        val cornerRadius = animateDpAsState(
                            targetValue = if (appearance.expressiveShapeMorph && isPressed) 14.dp else 35.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "PlayCorner"
                        )
                        androidx.compose.material3.Button(
                            onClick = onPlayPauseClick,
                            modifier = with(scope) {
                                Modifier
                                    .then(if (appearance.expressiveShapeMorph) Modifier.animateWidth(interactionSource) else Modifier)
                                    .weight(1.2f)
                                    .height(70.dp)
                                    .then(if (appearance.useGlassPlayer) Modifier.glassSurface(rememberTransportShape(cornerRadius), quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced, isDark = isDark) else Modifier)
                            },
                            interactionSource = interactionSource,
                            shape = rememberTransportShape(cornerRadius),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = if (appearance.useGlassPlayer) dynamicAccentColor.copy(alpha = 0.34f) else dynamicAccentColor,
                                contentColor = playButtonContentColor
                            ),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = if (uiState.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                                    contentDescription = if (uiState.isPlaying) "Pause" else "Play",
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }
                    },
                    menuContent = {}
                )
                customItem(
                    buttonGroupContent = {
                        val interactionSource = remember { MutableInteractionSource() }
                        val isPressed by interactionSource.collectIsPressedAsState()
                        val cornerRadius = animateDpAsState(
                            targetValue = if (appearance.expressiveShapeMorph && isPressed) 14.dp else 35.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "NextCorner"
                        )
                        androidx.compose.material3.Button(
                            onClick = onNextClick,
                            modifier = with(scope) {
                                Modifier
                                    .then(if (appearance.expressiveShapeMorph) Modifier.animateWidth(interactionSource) else Modifier)
                                    .weight(1f)
                                    .height(70.dp)
                                    .then(if (appearance.useGlassPlayer) Modifier.glassSurface(rememberTransportShape(cornerRadius), quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced, isDark = isDark) else Modifier)
                            },
                            interactionSource = interactionSource,
                            shape = rememberTransportShape(cornerRadius),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = if (appearance.playerTheme == PlayerThemeStyle.MINIMAL || appearance.useGlassPlayer) Color.Transparent else contentColor.copy(alpha = if (isDark) 0.10f else 0.08f),
                                contentColor = contentColor
                            ),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_skip_next),
                                    contentDescription = "Next Song",
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    },
                    menuContent = {}
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Swipe Up / Click Chevron Up Indicator to expand Queue
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { _, dragAmount ->
                            if (dragAmount < -10f && !isQueueExpanded && !isLyricsModeEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.setQueueExpanded(true)
                            }
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.setQueueExpanded(true)
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_keyboard_arrow_down),
                    contentDescription = "Open Queue",
                    tint = contentColor.copy(alpha = 0.65f),
                    modifier = Modifier
                        .size(28.dp)
                        .graphicsLayer { rotationZ = 180f }
                )
            }
        }

        if (lyricsVisible) {
            FullScreenLyricsOverlay(
                currentSong = uiState.currentSong,
                syncedLyrics = syncedLyrics,
                plainLyrics = plainLyrics,
                isLoading = isLyricsLoading,
                lyricsError = lyricsError,
                currentPositionProvider = currentPositionProvider,
                contentReady = lyricsContentReady,
                backgroundBrush = lyricsBackgroundBrush,
                revealProgressProvider = { lyricsRevealProgress.value },
                revealCenterProvider = { lyricsButtonCenterInRoot },
                contentColor = contentColor,
                contentSecondary = contentSecondary,
                dynamicAccentColor = dynamicAccentColor,
                onRetryLyrics = onRetryLyrics,
                onFetchLyrics = onFetchLyrics,
                onSeekTo = onSeekTo,
                providerResults = providerResults,
                selectedProvider = selectedProvider,
                onProviderSelected = onProviderSelected,
                trackKey = uiState.currentSong?.let { it.videoId ?: it.id.toString() },
                duration = uiState.duration,
                isPlaying = uiState.isPlaying,
                seekbarStyle = appearance.seekbarStyle,
                isDark = isDark,
                onClose = { onLyricsModeChanged(false) },
                onPlayPauseClick = onPlayPauseClick,
                onPreviousClick = onPreviousClick,
                onNextClick = onNextClick,
                codecBadgeLabel = codecBadgeLabel,
                codecBitrateDetail = codecBitrateDetail,
                onCodecBadgeClick = {
                    if (uiState.currentSong != null) {
                        showTrackInfoSheet = true
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // --- CUSTOM EMBEDDED SLIDING PLAY QUEUE ---
        SlidingQueueDrawer(
            isQueueExpanded = isQueueExpanded,
            onQueueExpandedChange = { viewModel.setQueueExpanded(it) },
            songList = songList,
            currentSongIndex = currentSongIndex,
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode,
            sleepTimerMode = sleepTimerMode,
            onReorderQueue = { from, to -> viewModel.reorderQueue(from, to) },
            onPlaySongAtIndex = { index -> viewModel.playSongAtIndex(index) },
            onToggleShuffle = { viewModel.toggleShuffle() },
            onToggleLoopMode = { viewModel.toggleLoopMode() },
            onShowSleepTimerDialog = { showSleepTimerDialog = true },
            playerBackgroundColor = uiState.playerBackgroundColor,
            dynamicAccentColor = dynamicAccentColor,
            isDark = isDark,
            onRemoveFromQueue = { index -> viewModel.removeFromQueue(index) },
            onClearQueue = { keepCurrent -> viewModel.clearQueue(keepCurrent) }
        )

        // --- Standalone Sleep Timer Bottom Sheet ---
        if (showSleepTimerDialog) {
            SleepTimerBottomSheet(
                onDismissRequest = { showSleepTimerDialog = false },
                sleepTimerEndTime = sleepTimerEndTime,
                sleepTimerMode = sleepTimerMode,
                onStartTimer = { mins ->
                    viewModel.startCustomSleepTimer(mins)
                },
                onCancelTimer = {
                    viewModel.cancelSleepTimer()
                },
                onSetEndOfSong = { enable ->
                    if (enable) viewModel.setSleepTimerMode(PlayerSharedViewModel.SleepTimerMode.END_OF_SONG)
                    else viewModel.cancelSleepTimer()
                }
            )
        }

        // --- Player Options Bottom Sheet ---
        if (showPlayerOptionsSheet) {
            PlayerOptionsSheet(
                song = uiState.currentSong,
                appearance = appearance,
                onDismiss = { showPlayerOptionsSheet = false },
                onAudioEqClick = onNavigateToEffects,
                onAddToPlaylistClick = {
                    if (uiState.currentSong != null) {
                        showAddToPlaylistDialog = true
                    }
                },
                onSleepTimerClick = { showSleepTimerDialog = true },
                onTrackInfoClick = {
                    if (uiState.currentSong != null) {
                        showTrackInfoSheet = true
                    }
                },
                onViewArtistClick = {
                    val song = uiState.currentSong
                    if (song != null) {
                        onArtistClick(song.artistId, song.artist)
                    }
                },
                onAudioOutputClick = { showAudioOutputSheet = true }
            )
        }

        // --- Track Info & Specs Bottom Sheet ---
        if (showTrackInfoSheet && uiState.currentSong != null) {
            TrackInfoSpecsSheet(
                song = uiState.currentSong,
                durationMs = uiState.duration,
                onDismiss = { showTrackInfoSheet = false },
                onShareClick = { sharingSong = uiState.currentSong }
            )
        }

        // --- Audio Output & USB DAC Sheet ---
        if (showAudioOutputSheet) {
            AudioOutputSheet(onDismiss = { showAudioOutputSheet = false })
        }

        // --- Add to Local Playlist Dialogs ---
        if (showAddToPlaylistDialog && uiState.currentSong != null) {
            LocalPlaylistPickerDialog(
                playlists = localPlaylists,
                selectedSong = uiState.currentSong,
                onCreateNew = {
                    showCreatePlaylistDialog = true
                    showAddToPlaylistDialog = false
                },
                onPlaylistSelected = { playlist ->
                    viewModel.addSongToLocalPlaylist(playlist.id, uiState.currentSong)
                    showAddToPlaylistDialog = false
                },
                onDismiss = { showAddToPlaylistDialog = false }
            )
        }
        if (showCreatePlaylistDialog) {
            CreateLocalPlaylistDialog(
                onConfirm = { name ->
                    viewModel.createLocalPlaylist(name)
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                },
                onDismiss = {
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                }
            )
        }
    }
}

@Composable
private fun AppearanceSliderWithLabels(
    seekbarStyle: SeekbarStyle,
    currentPositionProvider: () -> Int,
    duration: Int,
    isPlaying: Boolean,
    onSeekTo: (Int) -> Unit,
    dynamicAccentColor: Color,
    contentColor: Color,
    contentSecondary: Color,
    isDark: Boolean,
    codecBadgeLabel: String? = null,
    codecBitrateDetail: String = "128 kbps",
    onCodecBadgeClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var sliderScrubPos by remember { mutableFloatStateOf(0f) }

    val currentPosition = currentPositionProvider()
    val safeDur = if (duration > 0) duration.toFloat() else 1f
    val displayPos = if (isScrubbing) (sliderScrubPos * safeDur).toInt() else currentPosition
    val progressRatio = (currentPosition.toFloat() / safeDur).coerceIn(0f, 1f)
    val remainingMs = (duration - displayPos).coerceAtLeast(0)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
    ) {
        WavyMusicSlider(
            seekbarStyle = seekbarStyle,
            showMixWindow = true,
            value = if (isScrubbing) sliderScrubPos else progressRatio,
            onValueChange = {
                isScrubbing = true
                sliderScrubPos = it
            },
            onValueChangeFinished = {
                isScrubbing = false
                onSeekTo((sliderScrubPos * safeDur).toInt())
            },
            activeTrackColor = dynamicAccentColor,
            inactiveTrackColor = contentColor.copy(alpha = if (isDark) 0.08f else 0.06f),
            thumbColor = contentColor,
            isPlaying = isPlaying,
            trackHeight = 4.dp,
            thumbRadius = 6.dp,
            waveAmplitudeWhenPlaying = 6.dp,
            waveLength = 48.dp,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatDuration(displayPos.toLong()),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor.copy(alpha = 0.85f)
            )
            if (!codecBadgeLabel.isNullOrBlank()) {
                CodecBadgePill(
                    codecBadgeLabel = codecBadgeLabel,
                    contentColor = contentColor,
                    isDark = isDark,
                    bitrateDetail = codecBitrateDetail,
                    onClick = onCodecBadgeClick
                )
            }
            Text(
                text = if (duration > 0) "-${formatDuration(remainingMs.toLong())}" else formatDuration(0L),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun AppearancePillChip(
    appearance: PlayerAppearanceState,
    icon: Any,
    label: String,
    onClick: () -> Unit,
    contentColor: Color,
    accentColor: Color,
    isDark: Boolean,
    isSelected: Boolean = false,
    progress: Float? = null,
    modifier: Modifier = Modifier
) {
    if (appearance.playerTheme == PlayerThemeStyle.MINIMAL && !appearance.useGlassPlayer) {
        IconButton(onClick = onClick, modifier = modifier) {
            val tint = if (isSelected) accentColor else contentColor
            when (icon) {
                is Painter -> Icon(icon, label, tint = tint)
                is ImageVector -> Icon(icon, label, tint = tint)
            }
        }
    } else {
        PillChip(icon, label, onClick, contentColor, accentColor, isDark, isSelected, progress,
            modifier.then(if (appearance.useGlassPlayer) Modifier.glassSurface(CircleShape, quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced, isDark = isDark) else Modifier))
    }
}

@Composable
private fun BlurredPlayerArtwork(artworkModel: Any?, tint: Color, isDark: Boolean, playing: Boolean) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE) }
    val panEnabled by preferences.observeKey("now_playing_background_effect", false)
    val motion = if (playing && panEnabled && !com.lumen.audio.ui.components.rememberReducedMotion()) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "Cover pan").animateFloat(
            initialValue = -1f, targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(12000),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse),
            label = "Cover offset")
    } else null
    val request = remember(context, artworkModel) {
        ImageRequest.Builder(context).data(artworkModel).size(256)
            .precision(coil.size.Precision.EXACT).crossfade(false).build()
    }
    val blur = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PlayerArtworkBlur.create() else null
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            renderEffect = blur
            // Overscan avoids exposed edges around the blurred layer.
            scaleX = 1.12f
            scaleY = 1.12f
            translationX = (motion?.value ?: 0f) * size.width * 0.045f
            translationY = (motion?.value ?: 0f) * size.height * 0.03f
        }
    )
    Box(Modifier.fillMaxSize().background(tint.copy(alpha = if (isDark) 0.65f else 0.78f)))
}

@RequiresApi(Build.VERSION_CODES.S)
private object PlayerArtworkBlur {
    @androidx.annotation.DoNotInline
    fun create() = android.graphics.RenderEffect.createBlurEffect(
        36f, 36f, android.graphics.Shader.TileMode.CLAMP
    ).asComposeRenderEffect()
}

/** Shape outlines observe animation state without invalidating the player composition. */
@Composable
private fun rememberTransportShape(radius: State<Dp>): Shape = remember(radius) {
    val corner = object : CornerSize {
        override fun toPx(shapeSize: Size, density: Density): Float = with(density) { radius.value.toPx() }
    }
    RoundedCornerShape(corner)
}
