package com.codetrio.spatialflow.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import android.os.Build
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import com.codetrio.spatialflow.data.lyrics.LyricsOffsetStore
import com.codetrio.spatialflow.data.lyrics.LyricsRomanizer
import com.codetrio.spatialflow.data.lyrics.MetadataRepair
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import com.codetrio.spatialflow.data.lyrics.rememberLyricsQolState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.lyrics.KaraokeSweep
import com.codetrio.spatialflow.data.lyrics.LyricLine
import com.codetrio.spatialflow.data.lyrics.LyricWord
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.ui.theme.GoogleSansFlexNonRounded

// ════════════════════════════════════════════════════════════════════════════════
// ─ Data Classes & Constants
// ════════════════════════════════════════════════════════════════════════════════

private data class LyricDisplayItem(
    val line: LyricLine,
    val originalIndex: Int,
    val isActive: Boolean = false,
    val isPast: Boolean = false
)

// Apple Music-inspired easing curves
private object AppleMusicEasing {
    val smoothEnter = CubicBezierEasing(0.25f, 0.46f, 0.45f, 0.94f)
    val smoothExit = CubicBezierEasing(0.25f, 0.46f, 0.45f, 0.94f)
    val wordSweep = CubicBezierEasing(0.33f, 0.66f, 0.66f, 1.00f)
    val scaleDown = CubicBezierEasing(0.4f, 0.0f, 1.0f, 1.0f)
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Main Synced Lyrics Composable
// ════════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SyncedLyricsCompose(
    onSeekTo: (Int) -> Unit,
    lyrics: List<LyricLine>,
    currentPositionProvider: () -> Int,
    contentColor: Color,
    dynamicAccentColor: Color,
    currentSong: SongItem? = null,
    selectedProvider: String? = null,
    providerResults: Map<String, LyricsResult> = emptyMap(),
    modifier: Modifier = Modifier,
    trackKey: String? = null,
    showSyncControls: Boolean = true,
    onInteraction: () -> Unit = {},
    romanizationEnabled: Boolean = false,
    selectionMode: Boolean = false,
    selectedLineIndices: Set<Int> = emptySet(),
    onLineSelected: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val qol = rememberLyricsQolState(context)
    val offsets = remember(context) { LyricsOffsetStore.getInstance(context) }
    val resolvedKey = remember(trackKey, currentSong, lyrics) {
        trackKey?.takeIf { it.isNotBlank() } ?: currentSong?.let {
            MetadataRepair().repair(it.title, it.artist, null, it.duration, it.path, it.videoId).getCacheKey()
        } ?: "lyrics:" + lyrics.hashCode().toString()
    }
    val offsetState = remember(resolvedKey, offsets) { offsets.observe(resolvedKey) }.collectAsState()
    val rawPosition = rememberUpdatedState(currentPositionProvider)
    val adjustedPosition = remember(resolvedKey) {
        { (rawPosition.value().toLong() + offsetState.value).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt() }
    }
    val romanizedLines = remember(lyrics, romanizationEnabled, qol) {
        LyricsRomanizer.romanizeLines(lyrics, qol.copy(romanizationEnabled = romanizationEnabled || qol.romanizationEnabled))
    }
    val primaryAgent = remember(lyrics) { lyrics.firstNotNullOfOrNull { it.agent } }
    val listState = rememberLazyListState()

    val currentView = LocalView.current
    DisposableEffect(currentView) {
        currentView.keepScreenOn = true
        onDispose {
            currentView.keepScreenOn = false
        }
    }

    // ── Detect karaoke mode ──
    val isKaraokeMode = remember(lyrics) {
        lyrics.any { !it.isInterlude && it.isWordByWord && it.words.isNotEmpty() }
    }

    // ── Filter out interludes when in karaoke mode ──
    val displayItems = remember(romanizedLines, isKaraokeMode) {
        romanizedLines.mapIndexedNotNull { index, line ->
            if (isKaraokeMode && line.isInterlude) null
            else LyricDisplayItem(
                line = line,
                originalIndex = index
            )
        }
    }

    // ── Optimized binary search for active line index using derivedStateOf ──
    val positionProvider = rememberUpdatedState(adjustedPosition)
    val activeIndex by remember(displayItems) {
        derivedStateOf {
            val currentPos = positionProvider.value()
            if (displayItems.isEmpty()) -1
            else binarySearchActiveIndex(displayItems, currentPos)
        }
    }

    // ── Improved Apple Music-style springy auto-scroll ──
    LaunchedEffect(activeIndex, selectionMode) {
        if (!selectionMode && activeIndex >= 0 && !listState.isScrollInProgress) {
            performSmoothedScroll(listState, activeIndex, displayItems)
        }
    }

    // Fade each visible row in its own draw layer, avoiding a viewport-sized mask FBO.
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 40.dp,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            itemsIndexed(
                items = displayItems,
                key = { _, item -> "${item.line.startTimeMs}_${item.originalIndex}" }
            ) { displayIndex, item ->
                val line = item.line
                val backgroundActive by remember(line, adjustedPosition) {
                    derivedStateOf {
                        line.isBackground && adjustedPosition().toLong() in line.startTimeMs..maxOf(line.startTimeMs, line.endTimeMs)
                    }
                }
                val isActive = if (line.isBackground) backgroundActive else displayIndex == activeIndex
                val isPast = displayIndex < activeIndex
                val isVisible by remember(listState, displayIndex) {
                    derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.index == displayIndex } }
                }

                Box(
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .then(if (selectionMode && item.originalIndex in selectedLineIndices) Modifier.background(dynamicAccentColor.copy(alpha = 0.2f), RoundedCornerShape(12.dp)) else Modifier)
                        .then(if (qol.lyricsBlurEnabled && isVisible && !selectionMode && !isActive && Build.VERSION.SDK_INT >= 31) Modifier.blur(2.dp) else Modifier)
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            val info = listState.layoutInfo
                            val visible = info.visibleItemsInfo.firstOrNull { it.index == displayIndex }
                            if (visible != null) {
                                val height = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
                                val visibleTop = maxOf(visible.offset, info.viewportStartOffset)
                                val visibleBottom = minOf(visible.offset + visible.size, info.viewportEndOffset)
                                val center = (visibleTop + visibleBottom) / 2f - info.viewportStartOffset
                                val edge = (height * 0.20f).coerceAtLeast(1f)
                                alpha = minOf(center / edge, (height - center) / edge).coerceIn(0f, 1f)
                            }
                        }
                ) {
                    if (line.isInterlude) {
                        AnimatedVisibility(
                            visible = isActive,
                            enter = expandVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + slideInVertically(
                                initialOffsetY = { it / 2 },
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(animationSpec = tween(300)),
                            exit = shrinkVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            ) + slideOutVertically(
                                targetOffsetY = { -it / 2 },
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            ) + fadeOut(animationSpec = tween(250))
                        ) {
                            InterludeItem(
                                isActive = true,
                                currentPositionProvider = adjustedPosition,
                                line = line,
                                nextLineStartMs = if (item.originalIndex + 1 < lyrics.size) {
                                    lyrics[item.originalIndex + 1].startTimeMs
                                } else {
                                    line.startTimeMs + 5000
                                },
                                accentColor = dynamicAccentColor,
                                contentColor = contentColor
                            )
                        }
                    } else {
                        LyricLineItem(
                            line = line,
                            isActive = isActive,
                            isPast = isPast,
                            currentPositionProvider = adjustedPosition,
                            lineStartMs = line.startTimeMs,
                            lineEndMs = if (line.endTimeMs > line.startTimeMs) line.endTimeMs else if (item.originalIndex + 1 < lyrics.size) {
                                lyrics[item.originalIndex + 1].startTimeMs
                            } else {
                                line.startTimeMs + 5000
                            },
                            contentColor = contentColor,
                            accentColor = dynamicAccentColor,
                            secondaryAgent = line.agent == "v2" || line.agent != null && line.agent != primaryAgent,
                            onClick = {
                                onInteraction()
                                if (selectionMode) onLineSelected(item.originalIndex) else onSeekTo(
                                    (line.startTimeMs - offsetState.value).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                                )
                            }
                        )
                    }
                }
            }

            // ── Metadata footer at the end of lyrics ──
            item(key = "lyrics_metadata_footer") {
                LyricsMetadataFooter(
                    currentSong = currentSong,
                    selectedProvider = selectedProvider,
                    providerResults = providerResults,
                    contentColor = contentColor
                )
            }
        }
        if (showSyncControls && !selectionMode) {
            LyricsSyncBar(offsets, resolvedKey, contentColor, onInteraction, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Lyric Line Item Composable - APPLE MUSIC STYLE HIGHLIGHTING
// ════════════════════════════════════════════════════════════════════════════════

@Composable
private fun LyricLineItem(
    line: LyricLine,
    isActive: Boolean,
    isPast: Boolean,
    currentPositionProvider: () -> Int,
    lineStartMs: Long,
    lineEndMs: Long,
    contentColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
    secondaryAgent: Boolean = false
) {
    val isKaraoke = line.isWordByWord && line.words.isNotEmpty()
    val scale = 1.0f

    val alphaState = animateFloatAsState(
        targetValue = when {
            isActive -> 1.0f
            line.isBackground -> 0f
            isPast -> 0.60f
            else -> 0.38f
        },
        animationSpec = if (line.isBackground) tween(350, easing = BackgroundSpringEasing) else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "LyricAlpha"
    )

    val bracketMatch = remember(line.content) {
        Regex("""^(.*?)\s*([({\[].+?[)}\]])\s*$""").find(line.content)
    }
    
    val hasValidMainContent = remember(bracketMatch) {
        bracketMatch != null && bracketMatch.groupValues[1].isNotBlank()
    }

    val mainContent = remember(line.content, bracketMatch, hasValidMainContent) {
        if (hasValidMainContent) {
            bracketMatch!!.groupValues[1].trimEnd() + " "
        } else {
            line.content + " "
        }
    }
    
    val bracketContent = remember(line.content, bracketMatch, hasValidMainContent) {
        if (hasValidMainContent) {
            bracketMatch!!.groupValues[2] + " "
        } else {
            null
        }
    }
    
    val bracketStartIndex = remember(line.content, bracketMatch, hasValidMainContent) {
        if (hasValidMainContent) bracketMatch!!.groups[2]?.range?.first ?: -1 else -1
    }

    val dimColor = contentColor.copy(alpha = 0.35f)
    val litColor = contentColor

    val commonModifier = Modifier
        .fillMaxWidth()
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
        .padding(start = if (line.isBackground) 44.dp else 28.dp, end = 24.dp, top = 12.dp, bottom = 12.dp)
        .graphicsLayer {
            this.alpha = alphaState.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
            scaleX = scale
            scaleY = scale
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)

            val driftProgress = if (isActive) {
                val pos = currentPositionProvider()
                val duration = (lineEndMs - lineStartMs).coerceAtLeast(1)
                ((pos - lineStartMs).toFloat() / duration).coerceIn(0f, 1f)
            } else 0f

            val driftDp = if (isActive) {
                val eased = easeOutCubic(driftProgress)
                (-2f * eased)
            } else 0f

            translationY = driftDp * density
        }

    val mainTextStyle = MaterialTheme.typography.headlineMedium.copy(
        fontFamily = GoogleSansFlexNonRounded,
        fontSize = if (line.isBackground) 23.sp else 38.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = if (line.isBackground) 32.sp else 50.sp,
        textAlign = if (secondaryAgent) TextAlign.End else TextAlign.Start,
        platformStyle = PlatformTextStyle(includeFontPadding = true)
    )

    val bracketTextStyle = MaterialTheme.typography.bodyLarge.copy(
        fontFamily = GoogleSansFlexNonRounded,
        fontSize = 20.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 28.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = true)
    )

    val mainTextLayoutResult = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    val bracketTextLayoutResult = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }

    val mainSweepPaint = remember(litColor) { SweepPaint(litColor) }
    val bracketSweepPaint = remember(litColor) { SweepPaint(litColor) }
    Column(modifier = commonModifier, horizontalAlignment = if (secondaryAgent) Alignment.End else Alignment.Start) {
        Text(
            text = mainContent,
            style = mainTextStyle,
            color = if (isKaraoke) dimColor else if (isActive) litColor else dimColor,
            onTextLayout = { mainTextLayoutResult.value = it },
            maxLines = Int.MAX_VALUE,
            modifier = if (isKaraoke && isActive) Modifier.karaokeHighlight(
                layoutProvider = { mainTextLayoutResult.value },
                words = line.words,
                positionProvider = { currentPositionProvider().toFloat() },
                sweepPaint = mainSweepPaint,
                wordOffset = 0,
                litColor = litColor,
                glowColor = accentColor.copy(alpha = 0.5f)
            ) else Modifier
        )
        if (line.romanizedContent != null) {
            Text(line.romanizedContent, style = bracketTextStyle, color = contentColor.copy(alpha = 0.65f))
        }
        for (backing in line.backgroundVocals) {
            BackgroundVocal(backing, currentPositionProvider, contentColor, accentColor, secondaryAgent, onClick)
        }
        if (bracketContent != null) {
            Text(
                text = bracketContent,
                style = bracketTextStyle,
                color = if (isKaraoke) dimColor else if (isActive) litColor else dimColor,
                onTextLayout = { bracketTextLayoutResult.value = it },
                maxLines = Int.MAX_VALUE,
                modifier = Modifier.padding(top = 4.dp).then(
                    if (isKaraoke && isActive) Modifier.karaokeHighlight(
                        layoutProvider = { bracketTextLayoutResult.value },
                        words = line.words,
                        positionProvider = { currentPositionProvider().toFloat() },
                        sweepPaint = bracketSweepPaint,
                        wordOffset = bracketStartIndex,
                        litColor = litColor,
                        glowColor = accentColor.copy(alpha = 0.4f)
                    ) else Modifier
                )
            )
        }
    }
}

/** Cache glyph, wrapping and bidi geometry; playback state is read only while drawing. */
private fun Modifier.karaokeHighlight(
    layoutProvider: () -> TextLayoutResult?,
    words: List<LyricWord>,
    positionProvider: () -> Float,
    sweepPaint: SweepPaint,
    wordOffset: Int,
    litColor: Color,
    glowColor: Color
): Modifier = drawWithCache {
    val layout = layoutProvider()
    val sweep = layout?.let {
        KaraokeSweep(words, it.layoutInput.text.length, wordOffset) { index ->
            val box = it.getBoundingBox(index)
            val line = it.getLineForOffset(index)
            KaraokeSweep.Glyph(box.left, box.right, it.getLineTop(line), it.getLineBottom(line),
                line, it.getBidiRunDirection(index) == ResolvedTextDirection.Rtl)
        }
    }
    val glow = androidx.compose.ui.graphics.Shadow(glowColor, blurRadius = 18f)
    onDrawWithContent {
        drawContent()
        if (layout != null && sweep != null) {
            sweep.update(positionProvider())
            try {
                drawKaraokeSweep(layout, sweep, litColor, glow, sweepPaint)
            } catch (_: Exception) {
                sweepPaint.disableShader()
                drawKaraokeSweep(layout, sweep, litColor, glow, sweepPaint)
            }
        }
    }
}

private fun ContentDrawScope.drawKaraokeSweep(
    layout: TextLayoutResult,
    sweep: KaraokeSweep,
    color: Color,
    glow: androidx.compose.ui.graphics.Shadow,
    sweepPaint: SweepPaint
) {
    var completedLeft = 0f
    var completedRight = 0f
    var completedTop = 0f
    var completedBottom = 0f
    var completedLine = -1
    for (spanIndex in sweep.spans.indices) {
        val span = sweep.spans[spanIndex]
        val progress = sweep.progress[span.word]
        val front = span.front(progress)
        if (progress >= 1f || front >= span.width + span.feather) {
            if (completedLine == span.visualLine && span.left <= completedRight + 1f) {
                completedRight = maxOf(completedRight, span.right)
            } else {
                if (completedLine >= 0) drawLitClip(layout, color, glow,
                    completedLeft, completedTop, completedRight, completedBottom)
                completedLeft = span.left
                completedRight = span.right
                completedTop = span.top
                completedBottom = span.bottom
                completedLine = span.visualLine
            }
        } else {
            if (completedLine >= 0) drawLitClip(layout, color, glow,
                completedLeft, completedTop, completedRight, completedBottom)
            completedLine = -1
            if (progress <= 0f || front <= 0f) continue
            val start = if (span.rtl) span.right - front else span.left + front - span.feather
            val brush = sweepPaint.update(start, span.feather, span.rtl)
            // One shader for the active word fragment. No per-character paths, erases or FBOs.
            clipRect(span.left, span.top, span.right, span.bottom) {
                drawText(layout, brush = brush, shadow = glow)
            }
        }
    }
    if (completedLine >= 0) drawLitClip(layout, color, glow,
        completedLeft, completedTop, completedRight, completedBottom)
}

private fun ContentDrawScope.drawLitClip(
    layout: TextLayoutResult,
    color: Color,
    glow: androidx.compose.ui.graphics.Shadow,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float
) {
    clipRect(left, top, right, bottom) { drawText(layout, color = color, shadow = glow) }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Interlude Item Composable
// ════════════════════════════════════════════════════════════════════════════════

@Composable
private fun InterludeItem(
    isActive: Boolean,
    currentPositionProvider: () -> Int,
    line: LyricLine,
    nextLineStartMs: Long,
    accentColor: Color,
    contentColor: Color
) {
    val duration = (nextLineStartMs - line.startTimeMs).coerceAtLeast(1)
    val rawProgressState = remember(isActive, line.startTimeMs, nextLineStartMs) {
        derivedStateOf {
            if (isActive) {
                ((currentPositionProvider() - line.startTimeMs).toFloat() / duration).coerceIn(0f, 1f)
            } else 0f
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "InterludeBreathing")
    val breatheScale = infiniteTransition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 1400,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "BreathScale"
    )

    val iconAlpha = animateFloatAsState(
        targetValue = if (isActive) 0.85f else 0.25f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "InterludeAlpha"
    )

    val density = LocalDensity.current
    val thickStroke = remember(density) {
        androidx.compose.ui.graphics.drawscope.Stroke(
            width = with(density) { 4.dp.toPx() },
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 24.dp, top = 24.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_music_note),
            contentDescription = "Interlude",
            tint = accentColor,
            modifier = Modifier
                .size(26.dp)
                .graphicsLayer {
                    alpha = iconAlpha.value
                    scaleX = if (isActive) breatheScale.value else 1f
                    scaleY = if (isActive) breatheScale.value else 1f
                }
        )

        LinearWavyProgressIndicator(
            progress = {
                rawProgressState.value
            },
            modifier = Modifier
                .weight(1f)
                .height(11.dp),
            color = accentColor.copy(alpha = if (isActive) 0.75f else 0.18f),
            trackColor = contentColor.copy(alpha = 0.06f),
            stroke = thickStroke,
            trackStroke = thickStroke,
            wavelength = WavyProgressIndicatorDefaults.LinearDeterminateWavelength,
            amplitude = { p -> WavyProgressIndicatorDefaults.indicatorAmplitude(p) * 2.5f }
        )
    }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Error State Composable
// ════════════════════════════════════════════════════════════════════════════════

@Composable
internal fun LyricsErrorState(
    message: String,
    onRetry: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val textColor = if (isDark) {
        Color.White.copy(alpha = 0.85f)
    } else {
        Color(0xFF1C1B1F).copy(alpha = 0.85f)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            color = textColor,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Button(onClick = onRetry) {
            Text("Retry")
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Helper Functions
// ════════════════════════════════════════════════════════════════════════════════

/**
 * Interpolate between two colors smoothly
 * Used for Apple Music-style word highlighting
 */
private fun interpolateColor(
    startColor: Color,
    endColor: Color,
    progress: Float
): Color {
    val clampedProgress = progress.coerceIn(0f, 1f)

    return Color(
        red = startColor.red + (endColor.red - startColor.red) * clampedProgress,
        green = startColor.green + (endColor.green - startColor.green) * clampedProgress,
        blue = startColor.blue + (endColor.blue - startColor.blue) * clampedProgress,
        alpha = startColor.alpha + (endColor.alpha - startColor.alpha) * clampedProgress
    )
}

/**
 * Binary search to find the index of the active lyric line
 */
private fun binarySearchActiveIndex(
    displayItems: List<LyricDisplayItem>,
    currentPosition: Int
): Int {
    if (displayItems.isEmpty()) return -1

    var lo = 0
    var hi = displayItems.size - 1
    var result = -1

    while (lo <= hi) {
        val mid = (lo + hi) / 2
        val itemStartTime = displayItems[mid].line.startTimeMs

        when {
            itemStartTime <= currentPosition -> {
                result = mid
                lo = mid + 1
            }
            else -> hi = mid - 1
        }
    }

    return result
}

/**
 * Performs smoothed scroll animation with spring physics
 */
private suspend fun performSmoothedScroll(
    listState: androidx.compose.foundation.lazy.LazyListState,
    activeIndex: Int,
    displayItems: List<LyricDisplayItem>
) {
    val visibleItem = listState.layoutInfo.visibleItemsInfo
        .firstOrNull { it.index == activeIndex }

    val viewportHeight = listState.layoutInfo.viewportEndOffset -
            listState.layoutInfo.viewportStartOffset

    if (visibleItem != null && viewportHeight > 0) {
        val targetCenterOffset = visibleItem.offset -
                (viewportHeight / 2 - visibleItem.size / 2)

        if (targetCenterOffset != 0) {
            var previousValue = 0f
            val animState = AnimationState(initialValue = 0f)

            listState.scroll {
                animState.animateTo(
                    targetValue = targetCenterOffset.toFloat(),
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 85f
                    )
                ) {
                    val delta = this.value - previousValue
                    scrollBy(delta)
                    previousValue = this.value
                }
            }
        }
    } else {
        listState.animateScrollToItem(
            index = activeIndex,
            scrollOffset = -350
        )
    }
}

/**
 * Cubic easing out curve for smooth animations
 */
private fun easeOutCubic(t: Float): Float {
    val clampedT = t.coerceIn(0f, 1f)
    val f = clampedT - 1f
    return f * f * f + 1f
}

@Composable
private fun LyricsSyncBar(store: LyricsOffsetStore, trackKey: String, contentColor: Color, onInteraction: () -> Unit, modifier: Modifier) {
    val value by remember(store, trackKey) { store.observe(trackKey) }.collectAsState()
    Row(modifier.background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(50)).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((label, delta) in listOf("-0.5s" to -500L, "-50ms" to -50L, "reset" to 0L, "+50ms" to 50L, "+0.5s" to 500L)) {
            TextButton(onClick = { onInteraction(); if (delta == 0L) store.setOffset(trackKey, 0) else store.adjustOffset(trackKey, delta) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(if (label == "reset") (if (value > 0) "+" else "") + value + "ms" else label, color = contentColor, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun BackgroundVocal(line: LyricLine, position: () -> Int, color: Color, accent: Color, secondary: Boolean, onClick: () -> Unit) {
    val latestPosition = rememberUpdatedState(position)
    val active by remember(line) { derivedStateOf { latestPosition.value().toLong() in line.startTimeMs..maxOf(line.startTimeMs, line.endTimeMs) } }
    val entry = remember { Animatable(0f) }
    LaunchedEffect(active) {
        entry.animateTo(if (active) 1f else 0f, tween(350, easing = BackgroundSpringEasing))
    }
    Box(Modifier.graphicsLayer {
        alpha = entry.value.coerceIn(0f, 1f)
        translationY = (1f - entry.value) * 8.dp.toPx()
        scaleX = 0.96f + 0.04f * entry.value
        scaleY = scaleX
    }) {
        LyricLineItem(line.copy(isBackground = true, backgroundVocals = emptyList()), active, false, position, line.startTimeMs, line.endTimeMs, color, accent, onClick, line.agent == "v2" || secondary)
    }
}

private val BackgroundSpringEasing = androidx.compose.animation.core.Easing { fraction ->
    if (fraction >= 1f) 1f else (1.0 - kotlin.math.exp(-7.0 * fraction) * kotlin.math.cos(8.0 * fraction)).toFloat()
}

private class SweepPaint(color: Color) {
    private val matrix = android.graphics.Matrix()
    private val fallback = android.graphics.LinearGradient(0f, 0f, 1f, 0f, color.toArgb(), Color.Transparent.toArgb(), android.graphics.Shader.TileMode.CLAMP)
    private val fallbackBrush = ShaderBrush(fallback)
    private val tint = color.toArgb()
    private var runtime = if (Build.VERSION.SDK_INT >= 33) SweepShader.cached else null
    fun disableShader() { runtime = null }
    fun update(start: Float, feather: Float, rtl: Boolean): Brush {
        val current = runtime
        if (Build.VERSION.SDK_INT >= 33 && current != null) {
            try { return current.update(start, feather, rtl, tint) } catch (_: Exception) { runtime = null }
        }
        matrix.setScale(if (rtl) -feather else feather, 1f)
        matrix.postTranslate(if (rtl) start + feather else start, 0f)
        fallback.setLocalMatrix(matrix)
        return fallbackBrush
    }
}

@androidx.annotation.RequiresApi(33)
private class SweepShader private constructor(private val shader: android.graphics.RuntimeShader) {
    private val brush = ShaderBrush(shader)
    fun update(start: Float, feather: Float, rtl: Boolean, tint: Int): Brush {
        shader.setColorUniform("tint", tint)
        shader.setFloatUniform("front", start)
        shader.setFloatUniform("feather", feather)
        shader.setFloatUniform("direction", if (rtl) 1f else 0f)
        return brush
    }
    companion object {
        private const val SOURCE = "uniform float front; uniform float feather; uniform float direction; layout(color) uniform half4 tint; half4 main(float2 point) { float coverage = smoothstep(front, front + feather, point.x); coverage = mix(1.0 - coverage, coverage, direction); return tint * coverage; }"
        val cached: SweepShader? by lazy {
            try { SweepShader(android.graphics.RuntimeShader(SOURCE)) } catch (_: Exception) { null }
        }
    }
}
