# Local artwork independent review

Reviewed December 7, 2026. Read-only production review of the v3 source and its existing regression tests. No production files changed and no builds or device tests were run by this reviewer. The coordinator supplied the 10 focused Android and 145 JVM pass results; this review does not independently repeat them.

No blocking correctness finding was identified in the reviewed paths.

- `OggOpusTags.kt:25` writes a separate replacement before renaming the original. Invalid/truncated pages or comments abort before replacement. Repagination preserves audio payloads, adjusts sequence numbers only for the original stream serial, and recalculates checksums for rewritten pages. Existing tests cover large comments, CRCs, malformed metadata preserving the original, and later chained streams remaining unchanged.
- `LocalAudioTagWriter.kt:17` rejects main-thread tag writes. Opus uses the container writer; other tested formats use jaudiotagger. Its Android artwork adapter obtains image dimensions through decode bounds rather than desktop ImageIO. A null artwork argument preserves the existing cover.
- `EmbeddedArtworkReader.kt:13` bounds header scanning at 16 MiB and checks comment/picture lengths before allocating the requested payload. It reads only embedded pictures from the supplied file, with no album-level fallback.
- `LocalArtwork.kt:79` removes compressed and decoded entries and changes the source revision. In-flight compressed reads check the revision before caching. Native extraction and decoding run on IO. Extraction uses two permits and 32 striped locks; the compressed cache includes readable negative results. Transient read failures expire after five seconds. Decode bounds determine the software bitmap sample size before allocation.
- `LocalArtwork.kt:174` cancels the previous request for each widget/image pair and publishes an image-only partial update after a cancellation check. It cannot replay an older title or transport state. Playback artwork jobs likewise cancel on a new selection and verify the playback generation.

The Opus writer deliberately accepts the download remuxer layout where OpusTags ends on its own header page. Other multiplexed/header layouts fail before replacement. It validates page structure and output CRC calculations, but it does not verify incoming page CRCs. Its two-rename replacement with rollback is not a power-loss durability guarantee. Those limits do not invalidate the tested download/tag-edit paths.

The extraction semaphore bounds native/header reads, not all concurrent bitmap decodes. Decode sizing and Coil caching reduce those allocations; peak decoder concurrency was not measured in this review. The focused device evidence covers API 36. Library performance, the complete Android suite, release/R8, and lint remain the coordinator's separate verification gates.
