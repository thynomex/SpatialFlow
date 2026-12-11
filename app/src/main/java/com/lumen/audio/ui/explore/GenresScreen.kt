package com.lumen.audio.ui.explore

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Nightlight
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.InnerTubeClient
import com.lumen.audio.data.innertube.InnerTubeParser
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.data.innertube.path
import com.lumen.audio.data.personalization.ContentFilterState
import com.lumen.audio.data.personalization.ContentFilterStore
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private data class GenreCategory(
    val group: String,
    val title: String,
    val id: String,
    val params: String?,
    val stripeColor: Long? = null
)

private data class GenrePage(
    val categories: List<GenreCategory> = emptyList(),
    val sections: List<HomeSection> = emptyList()
)

private val FallbackMoodGradients = listOf(
    Color(0xFF5D3D38) to Color(0xFF3E2623),
    Color(0xFF1F5D73) to Color(0xFF123647),
    Color(0xFF4D2B7A) to Color(0xFF2B174D),
    Color(0xFF233A78) to Color(0xFF14214A),
    Color(0xFF7A4B1D) to Color(0xFF4A2B0E),
    Color(0xFF7D2E20) to Color(0xFF4B1A12),
    Color(0xFF6B6E1D) to Color(0xFF3D400E),
    Color(0xFF1E6E3A) to Color(0xFF0F4020),
    Color(0xFF6E3838) to Color(0xFF3D1D1D),
    Color(0xFF632B78) to Color(0xFF381647)
)

private fun moodIconFor(title: String) = when {
    title.contains("sleep", ignoreCase = true) || title.contains("night", ignoreCase = true) -> Icons.Rounded.Nightlight
    title.contains("chill", ignoreCase = true) || title.contains("relax", ignoreCase = true) || title.contains("focus", ignoreCase = true) -> Icons.Rounded.SelfImprovement
    title.contains("workout", ignoreCase = true) || title.contains("gym", ignoreCase = true) || title.contains("energ", ignoreCase = true) -> Icons.Rounded.FitnessCenter
    title.contains("party", ignoreCase = true) || title.contains("celebrat", ignoreCase = true) -> Icons.Rounded.Celebration
    title.contains("commute", ignoreCase = true) || title.contains("drive", ignoreCase = true) -> Icons.Rounded.DirectionsCar
    title.contains("romance", ignoreCase = true) || title.contains("love", ignoreCase = true) -> Icons.Rounded.Favorite
    title.contains("feel good", ignoreCase = true) || title.contains("happy", ignoreCase = true) -> Icons.Rounded.Mood
    title.contains("metal", ignoreCase = true) || title.contains("rock", ignoreCase = true) || title.contains("hip-hop", ignoreCase = true) || title.contains("rap", ignoreCase = true) -> Icons.Rounded.LocalFireDepartment
    title.contains("dance", ignoreCase = true) || title.contains("electronic", ignoreCase = true) || title.contains("edm", ignoreCase = true) -> Icons.Rounded.ElectricBolt
    title.contains("19", ignoreCase = true) || title.contains("20", ignoreCase = true) || title.contains("classic", ignoreCase = true) -> Icons.Rounded.Album
    title.contains("pop", ignoreCase = true) || title.contains("indie", ignoreCase = true) -> Icons.Rounded.AutoAwesome
    title.contains("jazz", ignoreCase = true) || title.contains("r&b", ignoreCase = true) || title.contains("soul", ignoreCase = true) -> Icons.Rounded.Headphones
    else -> Icons.Rounded.GraphicEq
}

private fun moodGradientFor(category: GenreCategory): Pair<Color, Color> {
    val stripe = category.stripeColor
    if (stripe != null && stripe != 0L) {
        val base = Color(stripe.toInt() or 0xFF000000.toInt())
        val start = androidx.compose.ui.graphics.lerp(base, Color(0xFF1B1B1F), 0.35f)
        val end = androidx.compose.ui.graphics.lerp(base, Color(0xFF101014), 0.65f)
        return start to end
    }
    return FallbackMoodGradients[abs(category.title.hashCode()) % FallbackMoodGradients.size]
}

private fun categories(json: JsonObject): List<GenreCategory> = buildList {
    val contents = json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents")
    contents?.asJsonArray?.forEach { section ->
        val group = section.path("gridRenderer.header.gridHeaderRenderer.title.runs.0.text")?.asString
            ?: section.path("musicCarouselShelfRenderer.header.musicCarouselShelfBasicHeaderRenderer.title.runs.0.text")?.asString ?: "Categories"
        val items = section.path("gridRenderer.items") ?: section.path("musicCarouselShelfRenderer.contents")
        for (item in items?.asJsonArray ?: return@forEach) {
            val button = item.path("musicNavigationButtonRenderer") ?: continue
            val title = button.path("buttonText.runs.0.text")?.asString ?: continue
            val id = button.path("clickCommand.browseEndpoint.browseId")?.asString ?: continue
            val colorVal = button.path("solid.leftStripeColor")?.asLong
            add(GenreCategory(group, title, id, button.path("clickCommand.browseEndpoint.params")?.asString, colorVal))
        }
    }
}

private fun SearchItem.thumbnailUrlOrNull(): String? = when (this) {
    is SearchItem.Song -> song.thumbnailUrl
    is SearchItem.Album -> album.thumbnailUrl
    is SearchItem.Artist -> artist.thumbnailUrl
    is SearchItem.Playlist -> playlist.thumbnailUrl
}

private fun SearchItem.displayTitle(): String = when (this) {
    is SearchItem.Song -> song.title
    is SearchItem.Album -> album.title
    is SearchItem.Artist -> artist.title
    is SearchItem.Playlist -> playlist.title
}

private fun SearchItem.displaySubtitle(): String = when (this) {
    is SearchItem.Song -> song.artist
    is SearchItem.Album -> album.artists.joinToString { it.name }.ifBlank { "Album" }
    is SearchItem.Artist -> artist.subscriberCount ?: "Artist"
    is SearchItem.Playlist -> playlist.author?.name ?: playlist.songCount?.let { "$it songs" } ?: "Playlist"
}

@Composable
internal fun GenresScreen(
    filter: ContentFilterState,
    playingVideoId: String?,
    onClose: () -> Unit,
    onItem: (SearchItem, List<OnlineSong>) -> Unit,
    onSongMenu: (OnlineSong) -> Unit,
    initialBrowseId: String? = null,
    initialTitle: String? = null,
    onStartRadio: ((String) -> Unit)? = null
) {
    val rootBrowseId = initialBrowseId ?: "FEmusic_moods_and_genres"
    val rootTitle = initialTitle ?: "Moods & Genres"
    val isRootMoodGrid = rootBrowseId == "FEmusic_moods_and_genres"

    var id by rememberSaveable(rootBrowseId) { mutableStateOf<String?>(if (isRootMoodGrid) null else rootBrowseId) }
    var params by rememberSaveable(rootBrowseId) { mutableStateOf<String?>(null) }
    var title by rememberSaveable(rootBrowseId) { mutableStateOf(rootTitle) }
    var attempt by remember { mutableIntStateOf(0) }

    fun back() {
        if (!isRootMoodGrid || id == null) onClose() else {
            id = null
            params = null
            title = rootTitle
        }
    }
    BackHandler { back() }

    val activeBrowseId = id ?: "FEmusic_moods_and_genres"
    val page by produceState<Result<GenrePage>?>(null, activeBrowseId, params, attempt) {
        value = null
        value = try {
            withContext(Dispatchers.IO) {
                val json = InnerTubeClient.browse(activeBrowseId, if (id == null) null else params)
                val result = if (activeBrowseId == "FEmusic_moods_and_genres") {
                    GenrePage(categories = categories(json))
                } else {
                    val parsedSections = InnerTubeParser.parseHomePage(json).sections
                        .ifEmpty { listOfNotNull(InnerTubeParser.parseSectionPage(json)) }
                    GenrePage(categories = categories(json), sections = parsedSections)
                }
                Result.success(result)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    val data = page?.getOrNull()
    val filteredSections = remember(data, filter) {
        data?.sections?.let { ContentFilterStore.filterHomeSections(it, filter) }.orEmpty()
    }
    val allSongsInHub = remember(filteredSections) {
        filteredSections.flatMap { it.items.filterIsInstance<SearchItem.Song>().map { s -> s.song } }
    }
    val heroArtUrl = remember(filteredSections) {
        filteredSections.firstOrNull()?.items?.firstOrNull()?.thumbnailUrlOrNull()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(
                WindowInsets.statusBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            )
            .navigationBarsPadding()
    ) {
        when {
            page == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            data == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 72.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Couldn't load $title", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { attempt++ }) { Text("Retry") }
                }
            }

            activeBrowseId == "FEmusic_moods_and_genres" -> {
                // 2-column vibrant gradient Moods & Genres grid (official 1.8.2 style)
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 68.dp, bottom = 140.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Text(
                            text = "Moods & Genres",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    data.categories.groupBy { it.group }.forEach { (group, entries) ->
                        if (group.isNotBlank() && group != "Categories") {
                            item(key = "group-$group") {
                                Text(
                                    text = group,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                        }
                        val rows = entries.chunked(2)
                        items(rows, key = { row -> row.joinToString("-") { "${it.id}-${it.title}" } }) { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                row.forEach { category ->
                                    val (startColor, endColor) = moodGradientFor(category)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(112.dp)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(Brush.linearGradient(listOf(startColor, endColor)))
                                            .clickable {
                                                title = category.title
                                                params = category.params
                                                id = category.id
                                            }
                                            .padding(14.dp)
                                    ) {
                                        Text(
                                            text = category.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(end = 42.dp)
                                        )
                                        // Tilted glossy badge card in bottom-right corner matching official 1.8.2
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .offset(x = 12.dp, y = 14.dp)
                                                .size(62.dp)
                                                .rotate(14f)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(Color.White.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = moodIconFor(category.title),
                                                contentDescription = null,
                                                tint = Color.White.copy(alpha = 0.88f),
                                                modifier = Modifier.size(28.dp)
                                            )
                                        }
                                    }
                                }
                                if (row.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                // Unified Mood Hub Screen (New Releases / Charts / Podcasts / Mood detail)
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 140.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Hero banner header
                    item(key = "mood-hub-hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                            MaterialTheme.colorScheme.background
                                        )
                                    )
                                )
                        ) {
                            if (!heroArtUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = heroArtUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(
                                                    Color.Black.copy(alpha = 0.35f),
                                                    MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                                                )
                                            )
                                        )
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Mood Hub • ${filteredSections.size} ${if (filteredSections.size == 1) "category" else "categories"}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (allSongsInHub.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Surface(
                                            onClick = {
                                                val shuffled = allSongsInHub.shuffled()
                                                shuffled.firstOrNull()?.let { first ->
                                                    onItem(SearchItem.Song(first), shuffled)
                                                }
                                            },
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                                Text("Shuffle", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                            }
                                        }
                                        if (onStartRadio != null) {
                                            Surface(
                                                onClick = {
                                                    allSongsInHub.firstOrNull()?.videoId?.let { vid -> onStartRadio(vid) }
                                                },
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(Icons.Rounded.Radio, null, modifier = Modifier.size(18.dp))
                                                    Text("Radio", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (filteredSections.isEmpty() && data.categories.isEmpty()) {
                        item {
                            Text(
                                text = "No items available right now",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }
                    }

                    filteredSections.forEachIndexed { sIdx, section ->
                        val songs = section.items.filterIsInstance<SearchItem.Song>().map { it.song }
                        val allCards = section.items.none { it is SearchItem.Song } || section.items.size >= 4 && section.items.any { it !is SearchItem.Song }

                        item(key = "sec-header-$sIdx-${section.title}") {
                            Text(
                                text = section.title.ifBlank { "Featured" },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                        }

                        if (allCards) {
                            item(key = "sec-carousel-$sIdx-${section.title}") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(section.items) { entry ->
                                        Column(
                                            modifier = Modifier
                                                .width(156.dp)
                                                .clickable { onItem(entry, songs) },
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            AsyncImage(
                                                model = entry.thumbnailUrlOrNull(),
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(156.dp)
                                                    .clip(if (entry is SearchItem.Artist) CircleShape else RoundedCornerShape(18.dp))
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            )
                                            Text(
                                                text = entry.displayTitle(),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = entry.displaySubtitle(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            items(section.items, key = { entry -> "sec-$sIdx-${entry.displayTitle()}-${entry.hashCode()}" }) { entry ->
                                SearchResultItem(
                                    item = entry,
                                    isCurrentlyPlaying = entry is SearchItem.Song && entry.song.videoId == playingVideoId,
                                    isLoading = false,
                                    onSongMenuClick = onSongMenu
                                ) {
                                    onItem(entry, songs)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating circular glass Back button (top-left)
        Surface(
            onClick = { back() },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
            tonalElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = 12.dp)
                .size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
