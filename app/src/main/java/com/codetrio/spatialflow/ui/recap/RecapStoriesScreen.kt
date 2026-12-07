package com.codetrio.spatialflow.ui.recap

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import com.codetrio.spatialflow.data.db.MusicDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RecapStoriesScreen(
    onClose: () -> Unit,
    onSharePng: (ByteArray) -> Unit,
    database: MusicDatabase? = null,
    initialPeriod: RecapPeriod = RecapPeriod.MONTH
) {
    val context = LocalContext.current
    val source = remember(database, context) { RecapStorySource(database ?: MusicDatabase.getDatabase(context)) }
    var period by remember { mutableStateOf(initialPeriod) }
    var stories by remember { mutableStateOf<List<RecapStorySlide>>(emptyList()) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(source, period) {
        stories = emptyList()
        failure = null
        try { source.observe(period).collect { stories = it } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failure = "Your recap could not be loaded. Close it and try again." }
    }
    BackHandler(onBack = onClose)
    if (stories.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color(0xFF15121D)).safeDrawingPadding()) {
            if (failure == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else Text(failure.orEmpty(), Modifier.align(Alignment.Center).padding(28.dp), color = Color.White)
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd)) { Icon(Icons.Default.Close, "Close recap", tint = Color.White) }
        }
    } else {
        RecapStoryViewer(stories, period, onPeriodChange = { period = it }, onClose = onClose, onSharePng = onSharePng)
    }
}

@Composable
fun RecapStoryViewer(
    stories: List<RecapStorySlide>,
    period: RecapPeriod,
    onPeriodChange: (RecapPeriod) -> Unit,
    onClose: () -> Unit,
    onSharePng: (ByteArray) -> Unit
) {
    if (stories.isEmpty()) return
    var index by remember(period) { mutableIntStateOf(0) }
    val slide = stories[index.coerceIn(stories.indices)]
    val progress = remember(period, index) { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    var manuallyPaused by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val currentClose by rememberUpdatedState(onClose)
    val scope = rememberCoroutineScope()
    val accent = rememberArtworkAccent(slide.artworkUrl)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(period, index, stories.size, resumed, held, manuallyPaused, sharing) {
        if (!resumed || held || manuallyPaused || sharing) return@LaunchedEffect
        var previousFrame = 0L
        while (isActive) {
            val frame = withFrameNanos { it }
            if (previousFrame != 0L) {
                progress.floatValue = (progress.floatValue + (frame - previousFrame).coerceIn(0, 100_000_000) / 8_000_000_000f).coerceAtMost(1f)
                if (progress.floatValue >= 1f) {
                    if (index < stories.lastIndex) index++ else currentClose()
                    break
                }
            }
            previousFrame = frame
        }
    }
    fun previous() { if (index > 0) index-- else progress.floatValue = 0f }
    fun next() { if (index < stories.lastIndex) index++ else onClose() }

    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 1f), Color(0xFF15121D)))).safeDrawingPadding()) {
        Canvas(Modifier.fillMaxWidth().height(14.dp).padding(horizontal = 16.dp, vertical = 5.dp)) {
            val gap = 5.dp.toPx()
            val segmentWidth = ((size.width - gap * (stories.size - 1)) / stories.size).coerceAtLeast(0f)
            stories.indices.forEach { segment ->
                val position = Offset(segment * (segmentWidth + gap), 0f)
                drawRoundRect(Color.White.copy(alpha = 0.25f), position, Size(segmentWidth, size.height), CornerRadius(8f))
                val fraction = when { segment < index -> 1f; segment == index -> progress.floatValue; else -> 0f }
                drawRoundRect(Color.White, position, Size(segmentWidth * fraction, size.height), CornerRadius(8f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("YOUR RECAP", Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = { manuallyPaused = !manuallyPaused }) { Icon(if (manuallyPaused) Icons.Default.PlayArrow else Icons.Default.Pause, if (manuallyPaused) "Resume story" else "Pause story", tint = Color.White) }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close recap", tint = Color.White) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecapPeriod.entries.forEach { option -> FilterChip(selected = period == option, onClick = { onPeriodChange(option) }, label = { Text(option.label, color = Color.White) }) }
        }
        val scroll = rememberScrollState()
        LaunchedEffect(index, period) { scroll.scrollTo(0) }
        Box(Modifier.weight(1f).fillMaxWidth()
            .pointerInput(index, period) {
                detectTapGestures(onPress = { held = true; try { tryAwaitRelease() } finally { held = false } }, onLongPress = {},
                    onTap = { position -> if (position.x < size.width * 0.4f) previous() else next() })
            }
            .pointerInput(onClose) {
                var dragDistance = 0f
                detectVerticalDragGestures(onDragStart = { dragDistance = 0f; held = true },
                    onDragEnd = { held = false; if (dragDistance > 120.dp.toPx()) onClose() },
                    onDragCancel = { held = false },
                    onVerticalDrag = { change, amount ->
                        if (scroll.value == 0 && amount > 0) { dragDistance += amount; change.consume() }
                    })
            }) {
            RecapStoryCard(slide, Modifier.fillMaxSize().verticalScroll(scroll))
        }
        shareError?.let { Text(it, Modifier.padding(horizontal = 24.dp), color = Color.White, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = ::previous, enabled = index > 0) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Previous story", tint = Color.White.copy(alpha = if (index > 0) 1f else 0.3f)) }
            if (slide.kind == RecapSlideKind.SUMMARY) Button(enabled = !sharing, onClick = {
                sharing = true
                shareError = null
                scope.launch {
                    try { onSharePng(RecapShareRenderer.renderPng(slide, accent.toArgb())) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { shareError = "This recap could not be exported. Please try again." }
                    finally { sharing = false }
                }
            }) { Icon(Icons.Default.Share, null); Text(if (sharing) " Preparing..." else " Share recap") }
            else Text("Hold to pause / swipe down to close", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
            IconButton(onClick = ::next) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Next story", tint = Color.White) }
        }
    }
}

@Composable
private fun rememberArtworkAccent(artworkUrl: String?): Color {
    val context = LocalContext.current
    var color by remember(artworkUrl) { mutableStateOf(Color(0xFF53418B)) }
    LaunchedEffect(artworkUrl) {
        if (artworkUrl.isNullOrBlank()) return@LaunchedEffect
        try {
            val drawable = context.imageLoader.execute(ImageRequest.Builder(context).data(artworkUrl).allowHardware(false).size(128).build()).drawable
            val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
            val result = withContext(Dispatchers.Default) {
                val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null
                try { Palette.from(copy).maximumColorCount(12).generate().getDarkVibrantColor(0xFF53418B.toInt()) }
                finally { copy.recycle() }
            }
            if (result != null) color = Color(result)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { color = Color(0xFF53418B) }
    }
    return color
}
