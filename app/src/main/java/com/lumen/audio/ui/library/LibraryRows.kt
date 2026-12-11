package com.lumen.audio.ui.library

import com.lumen.audio.model.SongItem

/** Numeric IDs remain compact; only duplicate IDs and section headers need string keys. */
internal data class KeyedLibraryRow(val key: Any, val row: LibraryRow)

internal sealed interface LibraryRow {
    data class Header(val title: String) : LibraryRow

    data class Song(
        val song: SongItem,
        val localIndex: Int,
        val groupSize: Int
    ) : LibraryRow
}

/** Store section positions while flattening, so composing a song never scans its section. */
internal fun prepareLibraryRows(groups: Map<String, List<SongItem>>): List<LibraryRow> {
    val rowCount = groups.size + groups.values.sumOf { it.size }
    return buildList(rowCount) {
        for ((header, songs) in groups) {
            add(LibraryRow.Header(header))
            songs.forEachIndexed { index, song ->
                add(LibraryRow.Song(song, localIndex = index, groupSize = songs.size))
            }
        }
    }
}
