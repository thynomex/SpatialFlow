package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem

/** SongItem equality compares IDs; a refreshed library must publish updated metadata as well. */
internal class LibrarySourceSnapshot(val songs: List<SongItem>)
