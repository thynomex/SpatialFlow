package com.codetrio.spatialflow.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.rememberCoroutineScope
import com.codetrio.spatialflow.data.lyrics.LyricsQolPreferences
import com.codetrio.spatialflow.data.lyrics.rememberLyricsQolState
import com.codetrio.spatialflow.data.lyrics.MetadataRepair
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.core.graphics.drawable.toBitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.lyrics.LyricLine
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.model.SongItem
import kotlin.math.hypot
import kotlin.math.max

/** Reuse reveal geometry and read animation state in the draw phase. */
private fun Modifier.circularRevealFrom(
    progressProvider: () -> Float,
    centerProvider: () -> Offset?
): Modifier = this.drawWithCache {
    val path = Path()
    var lastCenter: Offset? = null
    var maxRadius = 0f
    var lastRadius = Float.NaN
    onDrawWithContent {
        val progress = progressProvider()
        val normalizedProgress = progress.coerceIn(0f, 1f)
        if (normalizedProgress <= 0f) return@onDrawWithContent
        if (normalizedProgress >= 0.999f) {
            drawContent()
            return@onDrawWithContent
        }

        val fallbackCenter = Offset(size.width * 0.9f, size.height * 0.72f)
        val revealCenter = centerProvider() ?: fallbackCenter

        if (lastCenter != revealCenter) {
            maxRadius = max(
                max(
                    hypot(revealCenter.x.toDouble(), revealCenter.y.toDouble()),
                    hypot((size.width - revealCenter.x).toDouble(), revealCenter.y.toDouble())
                ),
                max(
                    hypot(revealCenter.x.toDouble(), (size.height - revealCenter.y).toDouble()),
                    hypot((size.width - revealCenter.x).toDouble(), (size.height - revealCenter.y).toDouble())
                )
            ).toFloat()
            lastCenter = revealCenter
            lastRadius = Float.NaN
        }

        val radius = maxRadius * normalizedProgress
        
        if (lastRadius != radius) {
            path.reset()
            path.addOval(
                Rect(
                    left = revealCenter.x - radius,
                    top = revealCenter.y - radius,
                    right = revealCenter.x + radius,
                    bottom = revealCenter.y + radius
                )
            )
            lastRadius = radius
        }

        clipPath(path) {
            this@onDrawWithContent.drawContent()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenLyricsOverlay(
    currentSong: SongItem?,
    syncedLyrics: List<LyricLine>?,
    plainLyrics: String?,
    isLoading: Boolean,
    lyricsError: Throwable?,
    currentPositionProvider: () -> Int,
    contentReady: Boolean,
    backgroundBrush: Brush,
    revealProgressProvider: () -> Float,
    revealCenterProvider: () -> Offset?,
    contentColor: Color,
    contentSecondary: Color,
    dynamicAccentColor: Color,
    onRetryLyrics: () -> Unit,
    onFetchLyrics: () -> Unit,
    onSeekTo: (Int) -> Unit,
    providerResults: Map<String, LyricsResult>,
    selectedProvider: String?,
    onProviderSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    trackKey: String? = null,
    romanizationEnabled: Boolean = false
) {
    val context = LocalContext.current
    val qol = rememberLyricsQolState(context)
    val showRomanization = romanizationEnabled || qol.romanizationEnabled
    val scope = rememberCoroutineScope()
    val resolvedKey = remember(trackKey, currentSong) {
        currentSong?.let { MetadataRepair().repair(it.title, it.artist, null, it.duration, it.path, it.videoId).getCacheKey() } ?: trackKey
    }
    var showEditor by remember(resolvedKey) { mutableStateOf(false) }
    var shareMode by remember(resolvedKey) { mutableStateOf(false) }
    var shareFormat by remember { mutableStateOf(LyricShareCardRenderer.Format.PORTRAIT) }
    var selectedLines by remember(resolvedKey, syncedLyrics, plainLyrics) { mutableStateOf(emptySet<Int>()) }
    var sharing by remember(resolvedKey) { mutableStateOf(false) }
    var shareError by remember(resolvedKey) { mutableStateOf<String?>(null) }
    val quoteLines = remember(syncedLyrics, plainLyrics) { syncedLyrics?.map { it.content } ?: plainLyrics.orEmpty().lines() }
    fun selectLine(index: Int) {
        selectedLines = if (index in selectedLines) selectedLines - index
            else if (selectedLines.size < 5 && quoteLines.getOrNull(index)?.isNotBlank() == true) selectedLines + index else selectedLines
    }
    var controlsVisible by remember { mutableStateOf(true) }
    val handler = remember { Handler(Looper.getMainLooper()) }
    val hideControls = remember { Runnable { controlsVisible = false } }
    val resetTimer = remember(handler) { { handler.removeCallbacks(hideControls); controlsVisible = true; handler.postDelayed(hideControls, 3000L); Unit } }
    DisposableEffect(currentSong, handler) {
        resetTimer()
        onDispose { handler.removeCallbacks(hideControls) }
    }
    val headerAlpha = animateFloatAsState(if (controlsVisible) 1f else 0f, tween(180), label = "LyricsControls")
    val grain = remember(qol.lyricsFilmGrainEnabled) { if (qol.lyricsFilmGrainEnabled && Build.VERSION.SDK_INT >= 33) LyricsGrain.cached else null }
    val consumeClicks = remember { MutableInteractionSource() }
    var showProvidersSheet by remember { mutableStateOf(false) }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
        }
    }

    Box(
        modifier = modifier
            .circularRevealFrom(
                progressProvider = revealProgressProvider,
                centerProvider = revealCenterProvider
            )
            .background(backgroundBrush)
            .spicyDynamicBackdrop(
                accentColor = dynamicAccentColor,
                enabled = contentReady && qol.visualStyle != com.codetrio.spatialflow.data.lyrics.SpicyVisualStyle.CLASSIC,
                positionProvider = currentPositionProvider
            )
            .lyricsGrain(grain, currentPositionProvider)
            .pointerInput(resetTimer) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) {
                            handler.removeCallbacks(hideControls)
                            handler.postDelayed(hideControls, 3000L)
                        }
                    }
                }
            }
            .clickable(
                interactionSource = consumeClicks,
                indication = null,
                onClick = {
                    controlsVisible = !controlsVisible
                    handler.removeCallbacks(hideControls)
                    if (controlsVisible) handler.postDelayed(hideControls, 3000L)
                }
            )
            .windowInsetsPadding(
                WindowInsets.statusBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            )
            .navigationBarsPadding()
            .padding(vertical = 12.dp)
    ) {
        val toggleRomanization = {
            resetTimer()
            LyricsQolPreferences.setRomanization(context, !showRomanization)
        }
        val toggleRomanizationDisplay = {
            resetTimer()
            val next = if (qol.romanizationDisplay == com.codetrio.spatialflow.data.lyrics.RomanizationDisplayMode.UNDER_LINE) {
                com.codetrio.spatialflow.data.lyrics.RomanizationDisplayMode.REPLACE
            } else {
                com.codetrio.spatialflow.data.lyrics.RomanizationDisplayMode.UNDER_LINE
            }
            LyricsQolPreferences.setRomanizationDisplay(context, next)
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Centered Title Header Layout (left 52.dp reserved for the flying 44.dp ArtworkPager thumbnail)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.width(52.dp))

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.animateContentSize(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                        )
                    ) {
                        Text(
                            text = "LYRICS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = contentColor.copy(alpha = 0.5f),
                            letterSpacing = 1.sp,
                            maxLines = 1,
                            softWrap = false
                        )

                        val activeResult = providerResults[selectedProvider] ?: providerResults.values
                            .filter { it.confidence >= 0f }
                            .maxWithOrNull(
                                compareBy<LyricsResult> { it.isWordByWord }.thenBy { it.isSynced }
                                    .thenBy { it.confidence }
                            )

                        val lyricTypeBadge = when {
                            activeResult == null -> null
                            !activeResult.hasLyrics() -> null
                            activeResult.isWordByWord -> "Karaoke Lyrics"
                            activeResult.isSynced -> "Synced Lyrics"
                            else -> "Plain Lyrics"
                        }

                        AnimatedVisibility(
                            visible = lyricTypeBadge != null,
                            enter = fadeIn(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessLow
                                )
                            ) + slideInHorizontally(
                                initialOffsetX = { it / 2 },
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessLow
                                )
                            ),
                            exit = fadeOut() + slideOutHorizontally()
                        ) {
                            if (lyricTypeBadge != null) {
                                Text(
                                    text = " • $lyricTypeBadge",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = contentColor.copy(alpha = 0.4f),
                                    letterSpacing = 1.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Text(
                        text = currentSong?.title ?: "Unknown Title",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        maxLines = 1,
                        modifier = Modifier.basicMarqueeWithFadedEdges(edgeWidth = 8.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .graphicsLayer { alpha = headerAlpha.value },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    IconButton(enabled = controlsVisible, onClick = { resetTimer(); showProvidersSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Change Lyrics Provider",
                            tint = contentColor.copy(alpha = 0.8f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                when {
                    !contentReady -> Unit

                    !syncedLyrics.isNullOrEmpty() -> {
                        SyncedLyricsCompose(
                            onSeekTo = { resetTimer(); onSeekTo(it) },
                            lyrics = syncedLyrics,
                            currentPositionProvider = currentPositionProvider,
                            contentColor = contentColor,
                            dynamicAccentColor = dynamicAccentColor,
                            currentSong = currentSong,
                            selectedProvider = selectedProvider,
                            providerResults = providerResults,
                            modifier = Modifier.fillMaxSize(),
                            trackKey = trackKey,
                            showSyncControls = controlsVisible,
                            onInteraction = resetTimer,
                            romanizationEnabled = showRomanization,
                            onToggleRomanization = toggleRomanization,
                            onToggleRomanizationDisplay = toggleRomanizationDisplay,
                            selectionMode = shareMode,
                            selectedLineIndices = selectedLines,
                            onLineSelected = ::selectLine
                        )
                    }

                    !plainLyrics.isNullOrBlank() -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 96.dp)
                            ) {
                                if (shareMode) {
                                    quoteLines.forEachIndexed { index, line ->
                                        Text(line, color = contentColor, style = MaterialTheme.typography.titleLarge,
                                            modifier = Modifier.fillMaxWidth()
                                                .background(if (index in selectedLines) dynamicAccentColor.copy(alpha = 0.2f) else Color.Transparent)
                                                .clickable { selectLine(index) }.padding(vertical = 10.dp))
                                    }
                                } else {
                                    val plainRows by androidx.compose.runtime.produceState(plainLyrics.lines().map { it to (null as String?) }, plainLyrics, qol) {
                                        value = withContext(Dispatchers.Default) { plainLyrics.lines().map { rawLine ->
                                            val rom = com.codetrio.spatialflow.data.lyrics.LyricsRomanizer.romanize(
                                                rawLine,
                                                qol.copy(romanizationEnabled = true)
                                            ).trim()
                                            val distinct = rom.takeIf {
                                                it.isNotEmpty() &&
                                                    com.codetrio.spatialflow.data.lyrics.LyricsRomanizer.bare(it) !=
                                                    com.codetrio.spatialflow.data.lyrics.LyricsRomanizer.bare(rawLine)
                                            }
                                            rawLine to distinct
                                        } }
                                    }
                                    plainRows.forEach { (orig, rom) ->
                                        if (orig.isBlank()) {
                                            Spacer(modifier = Modifier.height(14.dp))
                                        } else if (showRomanization && qol.romanizationDisplay == com.codetrio.spatialflow.data.lyrics.RomanizationDisplayMode.REPLACE && rom != null) {
                                            Text(
                                                text = rom,
                                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                                color = contentColor.copy(alpha = 0.9f),
                                                modifier = Modifier.padding(vertical = 4.dp)
                                            )
                                        } else {
                                            Text(
                                                text = orig,
                                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                                color = contentColor.copy(alpha = 0.9f),
                                                modifier = Modifier.padding(top = 4.dp)
                                            )
                                            if (showRomanization && rom != null) {
                                                Text(
                                                    text = rom,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontSize = (MaterialTheme.typography.titleLarge.fontSize.value * 0.6f).sp,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = contentColor.copy(alpha = 0.85f * 0.65f),
                                                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                LyricsMetadataFooter(
                                    currentSong = currentSong,
                                    selectedProvider = selectedProvider,
                                    providerResults = providerResults,
                                    contentColor = contentColor
                                )
                            }

                            androidx.compose.animation.AnimatedVisibility(
                                visible = controlsVisible && !shareMode,
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(180)),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 12.dp)
                            ) {
                                LyricsRomanizePill(
                                    showRomanization = showRomanization,
                                    romanizationDisplay = qol.romanizationDisplay,
                                    contentColor = contentColor,
                                    contentSecondary = contentSecondary,
                                    dynamicAccentColor = dynamicAccentColor,
                                    onToggleRomanization = toggleRomanization,
                                    onToggleRomanizationDisplay = toggleRomanizationDisplay
                                )
                            }
                        }
                    }

                    isLoading -> {
                        CircularProgressIndicator(color = dynamicAccentColor)
                    }

                    lyricsError != null -> {
                        LyricsErrorState(
                            message = lyricsError.message ?: "Lyrics not found",
                            onRetry = { resetTimer(); onRetryLyrics() }
                        )
                    }

                    else -> {
                        LyricsErrorState(
                            message = "Lyrics are not loaded yet",
                            onRetry = { resetTimer(); onFetchLyrics() }
                        )
                    }
                }
            }

            if (shareMode) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LyricShareCardRenderer.Format.entries.forEach { format ->
                        androidx.compose.material3.FilterChip(selected = format == shareFormat, onClick = { shareFormat = format }, label = { Text(format.label) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    androidx.compose.material3.TextButton(onClick = { shareMode = false; selectedLines = emptySet() }) { Text("Cancel") }
                    androidx.compose.material3.Button(enabled = selectedLines.isNotEmpty() && !sharing, onClick = {
                        val lines = LyricShareCardRenderer.selectedLines(quoteLines, selectedLines)
                        sharing = true; shareError = null
                        scope.launch {
                            try {
                                val artwork = withContext(Dispatchers.IO) {
                                    currentSong?.let { song ->
                                        val request = ImageRequest.Builder(context).data(song.getArtworkModel()).size(512).allowHardware(false).networkCachePolicy(coil.request.CachePolicy.DISABLED).build()
                                        (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.toBitmap()?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                    }
                                }
                                try {
                                    val png = LyricShareCardRenderer.render(currentSong?.title.orEmpty(), currentSong?.artist.orEmpty(), lines, dynamicAccentColor.toArgb(), artwork, shareFormat)
                                    LyricShareCardRenderer.share(context, png)
                                } finally { artwork?.recycle() }
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { shareError = "Could not share card. Try again." }
                            finally { sharing = false }
                        }
                    }) { Text(if (sharing) "Rendering..." else "Share Card (" + selectedLines.size + "/5)") }
                }
                shareError?.let { Text(it, color = contentColor, modifier = Modifier.padding(horizontal = 20.dp)) }
            }
            if (showEditor && resolvedKey != null) {
                CustomLyricsEditorSheet(resolvedKey, providerResults[selectedProvider]?.syncedLyrics ?: syncedLyrics?.filterNot { it.isInterlude }?.joinToString("\n") {
                    val time = it.startTimeMs.coerceAtLeast(0)
                    "[%02d:%02d.%03d]".format(java.util.Locale.ROOT, time / 60000, time / 1000 % 60, time % 1000) + it.content
                } ?: plainLyrics.orEmpty(),
                    onDismiss = { showEditor = false; resetTimer() }, onSaved = onRetryLyrics)
            }
            if (showProvidersSheet && contentReady) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ModalBottomSheet(
                    onDismissRequest = { showProvidersSheet = false; resetTimer() },
                    sheetState = sheetState,
                    containerColor = Color.Transparent,
                    dragHandle = null
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                            .background(backgroundBrush)
                            .navigationBarsPadding()
                            .padding(top = 16.dp)
                    ) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Box(
                                modifier = Modifier
                                    .width(32.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(contentColor.copy(alpha = 0.4f))
                                    .align(Alignment.CenterHorizontally)
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Style", color = contentSecondary, style = MaterialTheme.typography.labelLarge)
                                com.codetrio.spatialflow.data.lyrics.SpicyVisualStyle.entries.forEach { style ->
                                    androidx.compose.material3.FilterChip(
                                        selected = qol.visualStyle == style,
                                        onClick = {
                                            resetTimer()
                                            LyricsQolPreferences.setVisualStyle(context, style)
                                        },
                                        label = { Text(style.label) }
                                    )
                                }
                            }
                            androidx.compose.material3.TextButton(onClick = { showProvidersSheet = false; shareMode = true; resetTimer() }, enabled = quoteLines.any { it.isNotBlank() }) {
                                Text("Share Lyrics", color = contentColor)
                            }
                            androidx.compose.material3.TextButton(onClick = { showProvidersSheet = false; showEditor = true; resetTimer() }, enabled = resolvedKey != null) {
                                Text("Edit / Paste Lyrics", color = contentColor)
                            }
                            ProvidersSelector(
                                providerResults = providerResults,
                                selectedProvider = selectedProvider,
                                onProviderSelected = { resetTimer(); onProviderSelected(it) },
                                onRefindClick = { resetTimer(); onRetryLyrics() },
                                accentColor = dynamicAccentColor,
                                contentColor = contentColor,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProvidersSelector(
    providerResults: Map<String, LyricsResult>,
    selectedProvider: String?,
    onProviderSelected: (String) -> Unit,
    onRefindClick: () -> Unit,
    accentColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    val knownProviders = listOf(
        "SyncLRC",
        "Apple Music",
        "Spotify",
        "Musixmatch",
        "LRCLIB",
        "YouTube Music",
        "YouTube (Paxsenix)",
        "SimpMusic",
        "BetterLyrics",
        "BiniLyrics",
        "Kugou",
        "Unison",
        "YouLyPlus"
    ).plus(providerResults.keys).distinct()

    val visibleProviders = knownProviders.filter { provider ->
        val result = providerResults[provider]
        val hasFinished = providerResults.containsKey(provider)
        val hasData = result != null && result.hasLyrics() && result.confidence >= 0f
        
        // Show if it hasn't finished searching, has lyrics, or is the currently selected provider
        !hasFinished || hasData || selectedProvider == provider
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "LYRICS PROVIDERS",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = contentColor.copy(alpha = 0.5f),
            letterSpacing = 1.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            visibleProviders.forEachIndexed { index, provider ->
                val result = providerResults[provider]

                val isSelected = selectedProvider == provider || (selectedProvider == null && result != null && result.confidence >= 0f && result == providerResults.values.filter { it.confidence >= 0f }.maxWithOrNull(
                    compareBy<LyricsResult> { it.isWordByWord }.thenBy { it.isSynced }
                        .thenBy { it.confidence }
                ))

                val hasData = result != null && result.hasLyrics() && result.confidence >= 0f

                val displayName = when (provider) {
                    "EmbeddedID3" -> "Embedded ID3"
                    else -> provider
                }

                val supportingText = when {
                    result == null -> "Searching..."
                    !result.hasLyrics() -> "No lyrics found"
                    result.isWordByWord -> "Karaoke (Word-by-word)"
                    result.isSynced -> "Synced (LRC)"
                    else -> "Plain Text"
                }

                val shape = getSegmentedShape(index = index, count = visibleProviders.size)

                val itemBgColor = when {
                    isSelected -> accentColor.copy(alpha = 0.15f)
                    hasData || result == null -> contentColor.copy(alpha = 0.06f)
                    else -> contentColor.copy(alpha = 0.02f)
                }

                ListItem(
                    selected = isSelected,
                    onClick = {
                        if (hasData) {
                            onProviderSelected(provider)
                        }
                    },
                    supportingContent = {
                        Text(text = supportingText)
                    },
                    leadingContent = {
                        val iconRes = when (provider) {
                            "SyncLRC" -> R.drawable.ic_lyrics
                            "LRCLIB" -> R.drawable.ic_lyrics
                            "YouTube Music" -> R.drawable.ic_youtube_music
                            else -> R.drawable.ic_lyrics
                        }
                        Icon(
                            painter = painterResource(id = iconRes),
                            contentDescription = provider,
                            modifier = Modifier.size(24.dp)
                        )
                    },
                    trailingContent = {
                        if (isSelected) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_check),
                                contentDescription = "Selected",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    colors = ListItemDefaults.colors(
                        containerColor = itemBgColor,
                        selectedContainerColor = itemBgColor,
                        contentColor = contentColor.copy(alpha = if (hasData || result == null) 0.9f else 0.4f),
                        selectedContentColor = accentColor,
                        leadingContentColor = contentColor.copy(alpha = if (hasData || result == null) 0.8f else 0.4f),
                        selectedLeadingContentColor = accentColor,
                        trailingContentColor = contentColor.copy(alpha = 0.8f),
                        selectedTrailingContentColor = accentColor,
                        supportingContentColor = contentColor.copy(alpha = 0.6f),
                        selectedSupportingContentColor = accentColor.copy(alpha = 0.7f),
                        disabledContainerColor = itemBgColor,
                        disabledContentColor = contentColor.copy(alpha = 0.3f),
                        disabledLeadingContentColor = contentColor.copy(alpha = 0.3f),
                        disabledTrailingContentColor = contentColor.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                ) {
                    Text(
                        text = displayName,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val buttonInteractionSource = remember { MutableInteractionSource() }
        val buttonIsPressed by buttonInteractionSource.collectIsPressedAsState()

        val buttonCornerRadius by animateDpAsState(
            targetValue = if (buttonIsPressed) 28.dp else 16.dp,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "refind_button_corners"
        )

        androidx.compose.material3.Button(
            onClick = onRefindClick,
            interactionSource = buttonInteractionSource,
            shape = RoundedCornerShape(buttonCornerRadius),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = Color.Black
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = Color.Black
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Refind Lyrics",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black
                )
            }
        }
    }
}

private fun getSegmentedShape(index: Int, count: Int): androidx.compose.ui.graphics.Shape {
    val outer = 24.dp
    val inner = 4.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}
private fun Modifier.spicyDynamicBackdrop(
    accentColor: Color,
    enabled: Boolean,
    positionProvider: () -> Int
): Modifier = drawWithCache {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(accentColor.toArgb(), hsl)
    val orb1Color = Color(
        androidx.core.graphics.ColorUtils.HSLToColor(
            floatArrayOf(hsl[0], hsl[1].coerceIn(0.45f, 0.85f), hsl[2].coerceIn(0.28f, 0.50f))
        )
    )
    val orb2Color = Color(
        androidx.core.graphics.ColorUtils.HSLToColor(
            floatArrayOf((hsl[0] + 42f) % 360f, (hsl[1] * 0.9f).coerceIn(0.38f, 0.78f), hsl[2].coerceIn(0.22f, 0.44f))
        )
    )
    val orb3Color = Color(
        androidx.core.graphics.ColorUtils.HSLToColor(
            floatArrayOf((hsl[0] + 315f) % 360f, (hsl[1] * 0.85f).coerceIn(0.35f, 0.75f), hsl[2].coerceIn(0.20f, 0.40f))
        )
    )
    val vignette = Brush.verticalGradient(
        colors = listOf(Color.Black.copy(alpha = 0.28f), Color.Black.copy(alpha = 0.14f), Color.Black.copy(alpha = 0.34f))
    )
    onDrawBehind {
        if (!enabled) return@onDrawBehind
        val t = (positionProvider() / 1000f) * 0.085f
        val w = size.width
        val h = size.height
        val radiusBig = maxOf(w, h) * 0.72f

        val c1 = Offset(
            x = w * (0.25f + 0.22f * kotlin.math.cos(t.toDouble()).toFloat()),
            y = h * (0.28f + 0.18f * kotlin.math.sin((t * 0.8f).toDouble()).toFloat())
        )
        val c2 = Offset(
            x = w * (0.76f + 0.20f * kotlin.math.sin((t * 0.7f + 1.4f).toDouble()).toFloat()),
            y = h * (0.68f + 0.18f * kotlin.math.cos((t * 0.6f + 0.8f).toDouble()).toFloat())
        )
        val c3 = Offset(
            x = w * (0.50f + 0.28f * kotlin.math.cos((t * 0.5f + 3.1f).toDouble()).toFloat()),
            y = h * (0.52f + 0.24f * kotlin.math.sin((t * 0.9f + 2.2f).toDouble()).toFloat())
        )

        drawRect(Brush.radialGradient(listOf(orb1Color.copy(alpha = 0.42f), Color.Transparent), center = c1, radius = radiusBig))
        drawRect(Brush.radialGradient(listOf(orb2Color.copy(alpha = 0.36f), Color.Transparent), center = c2, radius = radiusBig * 0.92f))
        drawRect(Brush.radialGradient(listOf(orb3Color.copy(alpha = 0.28f), Color.Transparent), center = c3, radius = radiusBig * 0.85f))
        drawRect(vignette)
    }
}

private fun Modifier.lyricsGrain(grain: LyricsGrain?, positionProvider: () -> Int): Modifier = drawWithCache {
    var enabled = grain != null && Build.VERSION.SDK_INT >= 33
    onDrawBehind {
        if (enabled && Build.VERSION.SDK_INT >= 33 && grain != null) {
            try { drawRect(grain.update(positionProvider())) } catch (_: Exception) { enabled = false }
        }
    }
}

@androidx.annotation.RequiresApi(33)
private class LyricsGrain private constructor(private val shader: android.graphics.RuntimeShader) {
    private val brush = ShaderBrush(shader)
    fun update(positionMs: Int): Brush {
        shader.setFloatUniform("phase", positionMs / 1000f)
        return brush
    }
    companion object {
        private const val SOURCE = "uniform float phase; half4 main(float2 point) { float noise = fract(sin(dot(floor(point) + phase, float2(12.9898,78.233))) * 43758.5453); return half4(half3(noise * 0.022), 0.022); }"
        val cached: LyricsGrain? by lazy {
            try { LyricsGrain(android.graphics.RuntimeShader(SOURCE)) } catch (_: Exception) { null }
        }
    }
}
