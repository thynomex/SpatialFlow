package com.lumen.audio.viewmodel

import com.lumen.audio.model.SongItem

/** SongItem equality compares IDs; a refreshed library must publish updated metadata as well. */
internal class LibrarySourceSnapshot(val songs: List<SongItem>)
