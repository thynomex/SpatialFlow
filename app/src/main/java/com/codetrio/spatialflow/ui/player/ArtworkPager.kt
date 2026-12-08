package com.codetrio.spatialflow.ui.player

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.codetrio.spatialflow.ui.canvas.CanvasTransitionStyle
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel

/** SongItem equality is ID-only; a new queue can contain a different file with the same ID. */
private class ArtworkQueueSource(private val songs: List<SongItem>) {
    override fun equals(other: Any?) = other is ArtworkQueueSource && songs === other.songs
    override fun hashCode() = System.identityHashCode(songs)
}

private fun artworkPageIdentity(song: SongItem): String {
    val source = song.videoId?.takeIf { it.isNotBlank() }?.let { "youtube:$it" }
        ?: run {
            val uri = song.contentUri.toString()
            val path = song.path.orEmpty()
            "${uri.length}:$uri:${path.length}:$path"
        }
    return "${song.id}:${source.length}:$source"
}

@Composable
fun ArtworkPager(
    viewModel: PlayerSharedViewModel,
    currentSong: SongItem,
    songList: List<SongItem>,
    currentSongIndex: Int,
    context: Context,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    transitionStyle: CanvasTransitionStyle = CanvasTransitionStyle.CROSSFADE,
    captureCanvasBackdrop: Boolean = false
) {
    val pageKeys = remember(ArtworkQueueSource(songList)) {
        val occurrences = HashMap<String, Int>(songList.size)
        songList.map { song ->
            val identity = artworkPageIdentity(song)
            val occurrence = occurrences[identity] ?: 0
            occurrences[identity] = occurrence + 1
            "$identity:$occurrence"
        }
    }
    val pagerState = rememberPagerState(
        initialPage = currentSongIndex.coerceAtLeast(0)
    ) {
        songList.size.coerceAtLeast(1)
    }

    // Sync Pager Page with VM when active song changes externally
    LaunchedEffect(currentSongIndex) {
        if (currentSongIndex >= 0 && currentSongIndex < pagerState.pageCount && pagerState.currentPage != currentSongIndex) {
            pagerState.animateScrollToPage(currentSongIndex)
        }
    }

    // Sync VM when swiped in Pager (only when settling/finished scrolling to avoid race conditions)
    LaunchedEffect(pagerState.currentPage, pagerState.isScrollInProgress) {
        if (!pagerState.isScrollInProgress && currentSongIndex >= 0 && pagerState.currentPage != currentSongIndex) {
            viewModel.playSongAtIndex(pagerState.currentPage)
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        HorizontalPager(
            state = pagerState,
            key = { page -> pageKeys.getOrNull(page) ?: "${artworkPageIdentity(currentSong)}:0" },
            userScrollEnabled = userScrollEnabled,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val song = if (page == currentSongIndex) currentSong else (songList.getOrNull(page) ?: currentSong)
            val artworkKey = song.getArtworkCacheKey()
            val artwork = remember(context, artworkKey) {
                ImageRequest.Builder(context)
                    .data(song.getArtworkModel())
                    .crossfade(true)
                    .precision(coil.size.Precision.EXACT)
                    .build()
            }
            var isError by remember(artworkKey) { mutableStateOf(false) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val offset = ArtworkPageTransition.offset(
                            pagerState.currentPage, page, pagerState.currentPageOffsetFraction
                        )
                        alpha = ArtworkPageTransition.alpha(transitionStyle, offset)
                        translationX = ArtworkPageTransition.translation(transitionStyle, offset) * size.width
                        val rotation = ArtworkPageTransition.rotation(transitionStyle, offset)
                        rotationY = if (transitionStyle == CanvasTransitionStyle.FLIP) rotation else 0f
                        rotationZ = if (transitionStyle == CanvasTransitionStyle.SHUFFLE) rotation else 0f
                        scaleX = ArtworkPageTransition.scale(transitionStyle, offset)
                        scaleY = scaleX
                        cameraDistance = 12f * density
                    },
                contentAlignment = Alignment.Center
            ) {
                if (!isError) {
                    AsyncImage(
                        model = artwork,
                        contentDescription = null,
                        onState = { state ->
                            if (state is AsyncImagePainter.State.Error) {
                                isError = true
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.surfaceVariant,
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_music_note),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(96.dp)
                        )
                    }
                }
                if (page == currentSongIndex) {
                    com.codetrio.spatialflow.ui.canvas.LocalPlayerCanvas.current?.let { canvas ->
                        com.codetrio.spatialflow.ui.canvas.CanvasVideo(canvas, captureCanvasBackdrop, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
