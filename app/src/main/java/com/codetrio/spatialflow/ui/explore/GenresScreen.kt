package com.codetrio.spatialflow.ui.explore

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.data.innertube.HomeSection
import com.codetrio.spatialflow.data.innertube.InnerTubeClient
import com.codetrio.spatialflow.data.innertube.InnerTubeParser
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.path
import com.codetrio.spatialflow.data.personalization.ContentFilterState
import com.codetrio.spatialflow.data.personalization.ContentFilterStore
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class GenreCategory(val group: String, val title: String, val id: String, val params: String?)
private data class GenrePage(val categories: List<GenreCategory> = emptyList(), val sections: List<HomeSection> = emptyList())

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
            add(GenreCategory(group, title, id, button.path("clickCommand.browseEndpoint.params")?.asString))
        }
    }
}

@Composable
internal fun GenresScreen(
    filter: ContentFilterState,
    playingVideoId: String?,
    onClose: () -> Unit,
    onItem: (SearchItem, List<OnlineSong>) -> Unit,
    onSongMenu: (OnlineSong) -> Unit
) {
    var id by rememberSaveable { mutableStateOf<String?>(null) }
    var params by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    fun back() { if (id == null) onClose() else id = null }
    BackHandler { back() }
    val page by produceState<Result<GenrePage>?>(null, id, params, attempt) {
        value = null
        value = try {
            withContext(Dispatchers.IO) {
                val json = InnerTubeClient.browse(id ?: "FEmusic_moods_and_genres", if (id == null) null else params)
                val result = if (id == null) GenrePage(categories = categories(json)) else {
                    val sections = InnerTubeParser.parseHomePage(json).sections.ifEmpty { listOfNotNull(InnerTubeParser.parseSectionPage(json)) }
                    GenrePage(sections = sections)
                }
                Result.success(result)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    }
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(
                WindowInsets.statusBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            )
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        TextButton(onClick = { back() }) { Text("Back") }
        Text(if (id == null) "Moods & Genres" else title, style = MaterialTheme.typography.headlineSmall)
        val data = page?.getOrNull()
        when {
            page == null -> CircularProgressIndicator()
            data == null -> TextButton(onClick = { attempt++ }) { Text("Couldn't load this page. Retry") }
            data.categories.isEmpty() && data.sections.isEmpty() -> Text("No results")
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                data.categories.groupBy { it.group }.forEach { (group, entries) ->
                    item { Text(group, style = MaterialTheme.typography.titleMedium) }
                    items(entries) { category ->
                        TextButton(onClick = { title = category.title; params = category.params; id = category.id }) { Text(category.title) }
                    }
                }
                ContentFilterStore.filterHomeSections(data.sections, filter).forEach { section ->
                    item { Text(section.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth()) }
                    val songs = section.items.filterIsInstance<SearchItem.Song>().map { it.song }
                    items(section.items) { entry ->
                        SearchResultItem(entry, entry is SearchItem.Song && entry.song.videoId == playingVideoId, false, onSongMenu) {
                            onItem(entry, songs)
                        }
                    }
                }
            }
        }
    }
}
