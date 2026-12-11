# Local artwork correction

Verified on emulator-5580, Android API 36, December 7, 2026.

The former `SongItem.getAlbumArtUri()` selected `content://media/external/audio/albumart/$albumId`, and the playback service independently loaded the same album-level address. Songs sharing an album ID therefore shared an image request even when their embedded covers differed. Two valid MP3 fixtures with the same album ID now load distinct red and blue covers through the actual image loader.

The official Android API deprecation concerns the `MediaStore.Audio.AlbumColumns.ALBUM_ART` filesystem-path column, deprecated in API 29. It does not establish that the literal `albumart` URI is formally deprecated. The relevant bug here was using album identity to select an individual file's cover.

## Image source and execution

All local artwork uses `LocalArtworkSource`, keyed by the exact song content URI, fallback file path, scanner artwork version, and edit revision. The source first reads that file's embedded picture with `MediaMetadataRetriever`. A bounded header parser supports Vorbis/Opus `METADATA_BLOCK_PICTURE`, legacy Vorbis `COVERART`, and FLAC picture blocks when native extraction returns no image. URI-only sources work without a filesystem path. An unavailable URI can fall back to the exact saved file path.

There is no album-art URI or `ContentResolver.loadThumbnail` fallback. Missing artwork displays the default image. Remote thumbnail handling remains available for online songs.

Extraction and image decoding run on `Dispatchers.IO`. Two extraction permits and 32 striped mutexes bound concurrent native work. Compressed pictures and misses share an 8 MiB LRU. Readable files without artwork retain their negative entry until version change, invalidation, or eviction. Failed reads expire after five seconds so a permission or transient access failure can recover. Container header parsing stops at 16 MiB. The fetcher reads image bounds and calculates `BitmapFactory.Options.inSampleSize` before decoding. The device regression checks a 512-pixel source requested at 16 pixels.

The library keeps its explicit density-aware 54 dp request size. The pager, queue, song actions, tag editor, player palette, external player, notifications/MediaSession, and widgets use the same per-song loader. Widgets use image-only partial updates and cancel prior requests. The playback service cancels old requests, checks the playback request generation, and clears prior artwork before the next cover arrives.

## Tag updates and downloaded Ogg files

Tag edits evict this song's compressed-picture and negative entries, remove matching Coil memory entries and known disk keys, and bump an observable edit revision. The custom fetcher does not persist embedded artwork on disk. The scanner includes modification time and file size in the source version.

ID-only `SongItem.equals()` previously suppressed edited current-song and queue values. Reference-backed metadata snapshots now deliver replacement objects to collectors and Compose while preserving playback IDs. An instrumentation regression edits a playing local song and checks current/queue metadata, URI, playback generation, advancing position, and absence of a restart, seek, or new buffering event.

The real Opus `.ogg` fixture exposed a separate download bug. Jaudiotagger 3.0.1 rejects the remuxer's Opus identification header, so the old download path could not embed its cover. The shared `LocalAudioTagWriter` now writes OpusTags without re-encoding audio. It updates comment pages, sequence numbers, and Ogg checksums, preserves audio packet payloads, and leaves other chained stream pages unchanged. It finishes the replacement before replacing the original file. Malformed headers fail while preserving the original.

The device also exposed `StandardArtwork` invoking desktop `javax.imageio.ImageIO` while writing Vorbis artwork. The shared writer uses an Android artwork implementation that supplies dimensions from decode bounds. MP3, M4A, FLAC, and Vorbis use this writer through jaudiotagger; Opus uses the container writer. Tag-editor image MIME types come from the resolver or decoded image bounds. Download and tag-editor paths call the same writer.

API 36 native retrieval returned 1,880 embedded picture bytes for both the tagged Opus and Vorbis fixtures. The header fallback is independently checked against the original PNG bytes, and all tested formats then load their actual per-song bitmap. The Opus test also verifies identical original audio payloads and a readable `audio/opus` sample through `MediaExtractor`.

## Verification receipts

- `build/e2e-pass/local-artwork-v3-build.log`: debug app/test assembly and JVM tests succeeded.
- `build/e2e-pass/local-artwork-v3-tests.log`: all 10 focused Android tests passed, comprising nine artwork tests and one actual-playing metadata update test.
- `EmbeddedArtworkReaderTest`: four JVM tests covering Vorbis, split-page Opus, FLAC, and corrupt/missing pictures.
- `OggOpusTagsTest`: four JVM tests covering large comment repagination, checksums, original-file preservation on failure, ordinary format detection, and chained-stream preservation.
- `MetadataStateTest`: five JVM tests covering same-ID replacements, queue updates, snapshots, and cancellation of stale metadata work.

Fixtures are in `app/src/androidTest/assets/artwork`. Tests check distinct same-album covers, URI-only loading, decoding size, cache eviction and invalidation, exact-path fallback, scanner revision keys, Opus/Vorbis tagging, and MP3/M4A/FLAC cover writing. Raw reports from earlier failing iterations are retained to show the two format bugs that the tests discovered.

## Limits

The focused device run covers API 36. The same descriptor, software decoder, and streamed header paths support the app's API 25 minimum, but this pass did not run an API 25 device. Existing coverless Opus downloads need a tag update or another download to gain artwork that the old writer never saved. Externally edited files refresh after a library scan; in-app edits refresh immediately.

These correctness tests do not establish a LibraryScreen speedup. Matched library measurements, the full instrumentation suite, lint comparison, and release/R8 verification are recorded separately by the coordinating pass.
