package com.codetrio.spatialflow.data.spotify

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

@androidx.annotation.Keep
data class SpotifyPage<T>(
    @com.google.gson.annotations.SerializedName("items") val items: List<T>,
    @com.google.gson.annotations.SerializedName("next") val next: String?,
    @com.google.gson.annotations.SerializedName("total") val total: Int = 0,
)

object SpotifyJson {
    fun parse(text: String): JsonElement? = try {
        JsonParser.parseString(text)
    } catch (_: Exception) { null }

    fun profile(root: JsonElement?): SpotifyProfile? {
        val raw = root.obj() ?: return null
        val pathfinderProfile = raw.get("data").obj()?.get("me").obj()?.get("profile").obj()
        val value = pathfinderProfile ?: raw
        val id = value.text("id")
            ?: value.text("uri")?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
            ?: return null
        return SpotifyProfile(
            id,
            value.text("display_name") ?: value.text("name") ?: value.text("accountName") ?: id,
            image(value) ?: value.text("accountAvatarUrl"),
        )
    }

    fun track(root: JsonElement?): SpotifyTrack? {
        val node = root.obj() ?: return null
        val rawTrack = when {
            node.has("track") -> node.get("track").obj() ?: return null
            node.has("itemV2") -> node.getAsJsonObjectSafe("itemV2")?.get("data").obj() ?: return null
            else -> node
        }
        val value = rawTrack.get("data").obj() ?: rawTrack
        if (value.get("is_local")?.bool() == true || value.get("is_playable")?.bool() == false) return null
        val uri = value.text("uri") ?: rawTrack.text("_uri") ?: rawTrack.text("uri") ?: node.text("_uri")
        val id = value.text("id") ?: uri?.takeIf { it.startsWith("spotify:track:") }?.substringAfterLast(':') ?: return null
        val title = value.text("name") ?: value.text("title") ?: return null
        val artists = value.get("artists")
        val artistNodes = if (artists?.isJsonArray == true) artists.asJsonArray.toList() else artists.obj()?.get("items").elements()
        val artist = artistNodes.mapNotNull { item ->
            item.obj()?.text("name") ?: item.obj()?.get("profile").obj()?.text("name")
        }.joinToString(", ").ifBlank { value.text("artist") ?: "Unknown artist" }
        val album = value.get("album").obj() ?: value.get("albumOfTrack").obj()
        val duration = value.get("duration_ms").long() ?: value.get("durationMs").long()
            ?: value.get("duration").obj()?.get("totalMilliseconds").long()
            ?: value.get("trackDuration").obj()?.get("totalMilliseconds").long() ?: 0
        return SpotifyTrack(id, title, artist, duration.coerceAtLeast(0),
            image(album) ?: image(value) ?: value.text("imageUrl"),
            album?.text("name") ?: value.text("albumName"),
            value.get("external_ids").obj()?.text("isrc") ?: value.text("isrc"))
    }

    fun playlist(root: JsonElement?): SpotifyPlaylist? {
        val raw = root.obj() ?: return null
        val unwrapped = raw.get("data").obj()?.get("playlistV2").obj()
            ?: raw.get("item").obj()?.get("data").obj()
            ?: raw.get("data").obj()?.takeIf { it.has("uri") || it.has("name") }
            ?: raw
        val uri = unwrapped.text("uri") ?: raw.text("_uri") ?: raw.text("uri")
        val id = unwrapped.text("id") ?: uri?.takeIf { it.startsWith("spotify:playlist:") }?.substringAfterLast(':') ?: return null
        val name = unwrapped.text("name") ?: return null
        val owner = unwrapped.get("owner").obj()?.let { it.text("display_name") ?: it.text("name") ?: it.text("id") }
            ?: unwrapped.get("ownerV2").obj()?.get("data").obj()?.let { it.text("name") ?: it.text("username") }
            ?: unwrapped.text("ownerName")
        val count = unwrapped.get("tracks").obj()?.get("total").long()
            ?: unwrapped.get("content").obj()?.get("totalCount").long()
            ?: unwrapped.get("trackCount").long() ?: 0
        return SpotifyPlaylist(
            id,
            name,
            image(unwrapped) ?: unwrapped.text("imageUrl"),
            owner,
            unwrapped.text("description") ?: "",
            count.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
        )
    }

    fun tracks(root: JsonElement?): SpotifyPage<SpotifyTrack> {
        val obj = root.obj()
        val pathfinderContainer = obj?.get("data").obj()?.get("me").obj()?.get("library").obj()?.get("tracks").obj()
            ?: obj?.get("data").obj()?.get("playlistV2").obj()?.get("content").obj()
        return page(pathfinderContainer ?: root, ::track)
    }

    fun playlists(root: JsonElement?): SpotifyPage<SpotifyPlaylist> {
        val obj = root.obj()
        val pathfinderContainer = obj?.get("data").obj()?.get("me").obj()?.get("libraryV3").obj()
        return page(pathfinderContainer ?: root, ::playlist)
    }

    fun home(root: JsonElement?): List<SpotifyHomeSection> {
        val sections = LinkedHashMap<String, SpotifyHomeSection>()
        walk(root) { node ->
            val title = node.text("title")
                ?: node.get("data").obj()?.get("title").obj()?.let { it.text("transformedLabel") ?: it.text("text") }
                ?: node.get("title").obj()?.let { it.text("transformedLabel") ?: it.text("text") }
            if (title != null) {
                val container = node.get("sectionItems") ?: node.get("items") ?: node.get("tracks") ?: node.get("playlists")
                if (container != null) {
                    val foundTracks = LinkedHashMap<String, SpotifyTrack>()
                    val foundPlaylists = LinkedHashMap<String, SpotifyPlaylist>()
                    fun collect(content: JsonElement?) {
                        walk(content) { entry ->
                            val uri = entry.text("uri").orEmpty()
                            val type = entry.text("__typename").orEmpty()
                            when {
                                uri.startsWith("spotify:track:") || type == "Track" || entry.has("duration_ms") || entry.has("durationMs") ->
                                    track(entry)?.let { foundTracks[it.id] = it }
                                uri.startsWith("spotify:playlist:") || type == "Playlist" || entry.has("owner") || entry.has("ownerV2") || entry.has("trackCount") ->
                                    playlist(entry)?.let { foundPlaylists[it.id] = it }
                            }
                        }
                    }
                    collect(container)
                    if (node.has("playlists") && container !== node.get("playlists")) collect(node.get("playlists"))
                    if (node.has("tracks") && container !== node.get("tracks")) collect(node.get("tracks"))
                    if (foundTracks.isNotEmpty() || foundPlaylists.isNotEmpty()) {
                        val id = node.text("id") ?: node.text("uri") ?: "section-${sections.size}-${title.hashCode()}"
                        sections[id] = SpotifyHomeSection(id, title, foundPlaylists.values.toList(), foundTracks.values.toList())
                    }
                }
            }
        }
        return sections.values.toList()
    }

    private fun <T> page(root: JsonElement?, convert: (JsonElement?) -> T?): SpotifyPage<T> {
        val value = root.obj()
        val entries = if (root?.isJsonArray == true) root.elements() else value?.get("items").elements()
        return SpotifyPage(entries.mapNotNull(convert), value?.text("next"),
            (value?.get("total").long() ?: entries.size.toLong()).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    }

    private fun image(value: JsonObject?): String? {
        val images = value?.get("images")
        val nodes = if (images?.isJsonArray == true) images.elements() else images.obj()?.get("items").elements()
        return nodes.firstNotNullOfOrNull { entry ->
            entry.obj()?.text("url") ?: entry.obj()?.get("sources").elements().firstNotNullOfOrNull { it.obj()?.text("url") }
        } ?: value?.get("coverArt").obj()?.get("sources").elements().firstNotNullOfOrNull { it.obj()?.text("url") }
            ?: value?.get("avatar").obj()?.get("sources").elements().firstNotNullOfOrNull { it.obj()?.text("url") }
    }

    private fun walk(root: JsonElement?, visit: (JsonObject) -> Unit) {
        if (root == null) return
        val pending = ArrayDeque<Pair<JsonElement, Int>>()
        pending.add(root to 0)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 20_000) {
            val (value, depth) = pending.removeLast()
            if (depth > 24) continue
            when {
                value.isJsonObject -> {
                    visit(value.asJsonObject)
                    value.asJsonObject.entrySet().take(256).asReversed().forEach { pending.add(it.value to depth + 1) }
                }
                value.isJsonArray -> value.asJsonArray.take(1000).asReversed().forEach { pending.add(it to depth + 1) }
            }
        }
    }

    internal fun JsonElement?.obj(): JsonObject? = this?.takeIf { it.isJsonObject }?.asJsonObject
    internal fun JsonObject.text(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString?.takeIf { it.isNotBlank() }
    private fun JsonObject.getAsJsonObjectSafe(name: String): JsonObject? = get(name).obj()
    private fun JsonElement?.elements(): List<JsonElement> = this?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
    private fun JsonElement?.long(): Long? = try { this?.takeIf { it.isJsonPrimitive }?.asLong } catch (_: Exception) { null }
    private fun JsonElement?.bool(): Boolean? = this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
}
