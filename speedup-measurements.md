# SpatialFlow elapsed-time performance pass

## Integrated 5-lane verification (`perf/integrated-v2`, December 7, 2026)

Merges all five isolated optimization lanes (`lane-ttfa-http`, `lane-playback-storms`, `lane-compose-ui`, `lane-lyrics-engine`, `lane-build-r8-profiles`) onto checkpoint `6e78cae`, plus cross-lane integration fixes: `@Keep`/`@SerializedName` on `LyricsDiskLruCache.Entry`, `PlayerSharedViewModel.setSongList(emptyList())` resetting `_currentSongIndex = -1`, ExoPlayer wired to `OkHttpDataSource.Factory(SharedHttpClients.streaming)` (`callTimeout = 0`), removal of the unused `glide` dependency, `OfflineDownloadTest` index update, and `MainActivity` scaffold lint suppression.

Raw reports and logs are saved in `performance-results/integrated-v2/`. All device timings below were collected back-to-back on `emulator-5580` (API 36 x86_64, debug build) with no concurrent builds.

### Matched `LibraryScreen` 5,000-song benchmark (`baseline-debug.apk` vs `perf/integrated-v2`)

| Action | Baseline elapsed ms | Final elapsed ms | Elapsed delta | Baseline CPU ms | Final CPU ms | CPU delta | Baseline worst frame ms | Final worst frame ms | Baseline jank / frames | Final jank / frames |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Scroll, 12 gestures | 8,456.25 | 8,408.50 | -0.56% | 2,286.57 | 1,726.30 | -24.50% | 36.46 | 42.55 | 221 / 319 (69.3%) | 174 / 302 (57.6%) |
| Exact search | 129.11 | 67.80 | -47.49% | 98.56 | 60.05 | -39.07% | 68.79 | 51.76 | 4 / 4 | 2 / 2 |
| A-Z sort | 174.70 | 114.19 | -34.64% | 148.72 | 86.25 | -42.00% | 134.92 | 68.49 | 19 / 20 | 10 / 10 |
| Artist sort | 121.15 | 100.31 | -17.20% | 102.28 | 78.51 | -23.23% | 118.16 | 84.19 | 17 / 20 | 11 / 11 |
| Date-added sort | 163.11 | 107.35 | -34.18% | 138.31 | 85.19 | -38.41% | 134.90 | 85.26 | 16 / 19 | 11 / 11 |
| Duration sort | 111.68 | 87.75 | -21.43% | 91.15 | 79.02 | -13.30% | 85.71 | 84.74 | 19 / 19 | 11 / 11 |

23 of 24 matched metrics improved (all 6 elapsed times, all 6 main-thread CPU totals, all 6 jank counts, and 5 of 6 worst-frame times; only the single worst scroll frame out of 302 delivered frames was 42.55 vs 36.46 ms). All library correctness gates pass (exact-search exclusion, forward/reverse scroll, sort-resets-scroll, swipe-left queue, swipe-right queue-next, section headers, and same-ID metadata refresh).

### Cold startup, live extraction, and release packaging

- **Paired cold launch** (`am force-stop` + `am start -W`, 7 measured samples, guest Explore route, debug APK): **`3,387 ms` → `2,866 ms`** median (**-521 ms / -15.4% faster**; WaitTime `3,478 → 2,938 ms`). Release-build + Baseline Profile startup on a physical device remains unmeasured.
- **Live YouTube extraction diagnostics** (`LiveExtractionDiagnosticsTest` on emulator):
  - `dQw4w9WgXcQ`: native `/player` **`196 ms`** vs NewPipe **`3,544 ms`** (`itag=251`, `audio/webm`, `stableKeyAvailable=true`, HTTP 206 first bytes).
  - `DhSdNJ3jSAM`: native `/player` **`286 ms`** vs NewPipe **`1,414 ms`** (`itag=251`, `audio/webm`, `stableKeyAvailable=true`, HTTP 206 first bytes).
  - `5qap5aO4i9A`: `UNPLAYABLE` on YouTube ("We're processing this video. Check back later.").
  - Note: the diagnostic harness calls `YouTubeMusic.invalidateStream()` right before `getResolvedStream()`, which intentionally exercises the post-invalidation NewPipe fallback route (`1,370–1,427 ms`) via `NativePlayerRetryPolicy`; normal non-invalidated cold taps take the direct native `/player` path first.
- **Release APK & R8**:
  - Total release DEX: `12,966,240 B` (2 DEX files) → **`7,984,240 B`** (**single `classes.dex`, -38.4%**, `classes2.dex` eliminated).
  - `seeds.txt`: `6,923,367 B` → **`337,346 B`** (**-95.1%**).
  - `google_sans_flex.ttf`: `4,153,208 B` → **`321,916 B`** (**-92.25%**, all 682 glyphs & full `wght`/`ROND` axes preserved).
  - Bundled `assets/dexopt/baseline.prof` (`14,918 B`) + `baseline.profm` (`1,684 B`) with `ProfileInstaller 1.4.1`.
  - Universal release APK: `106,150,582 B` → **`101,257,695 B`** (optional arm64-v8a split APK via `-PreleaseAbiSplits=true` ~23.8 MB).
- **Tests & lint**: **279 JVM tests** pass (48 suites, 0 failures/skips), **43 Android tests** pass + 2 opt-in network probes skipped (0 failures), `:app:assembleRelease` R8 passes cleanly, and `:app:lintDebug` reports **0 new errors** vs saved upstream (`86` inherited errors).
- **Remaining limits**: Overall 100x app speedup is still not claimed (real end-to-end gains are multi-factor improvements across startup, extraction, scrolling, sorting, background playback contention, lyrics rendering, and release DEX/profile size). Physical-phone release startup, active-playback scroll contention, prolonged weak-Wi-Fi listening, and post-merge `material-icons-extended` call-site migration remain follow-up work.

---

## Checkpoint verification (`perf/checkpoint-1`, December 7, 2026)

Final integrated verification, December 7, 2026. The final tree includes the per-song artwork fix, lossless Opus cover tagging, current-song metadata refresh and the playback effects shutdown guard. HEAD matches the freshly fetched upstream at 95106e56c1a31213be45a48eb820ff6f6fe4aa6b. Earlier cache ratios below measure selected repeated operations; they do not establish a whole-app multiplier.

Raw reports, APK/test-source hashes, fixture provenance and verification receipts are saved in performance-results/final-pass. The matched LibraryScreen run used the same installed test APK, emulator-5580 on API 36, 5,000 seeded songs, five samples per sort, one exact search and one 12-gesture scroll. Baseline ran before the final candidate, with no concurrent builds. These are debug emulator timings with no remote network or audio playback.

| Action | Baseline elapsed ms | Final elapsed ms | Baseline main CPU ms | Final main CPU ms | Baseline worst frame ms | Final worst frame ms | Baseline jank / frames | Final jank / frames |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Scroll, 12 gestures | 8451.59 | 8437.56 | 2087.44 | 1526.64 | 48.24 | 19.59 | 208 / 317 | 193 / 302 |
| Exact search | 88.57 | 81.87 | 80.58 | 59.43 | 68.72 | 34.69 | 3 / 3 | 3 / 4 |
| A-Z sort | 162.74 | 139.78 | 136.63 | 89.39 | 117.85 | 68.89 | 18 / 20 | 20 / 20 |
| Artist sort | 113.73 | 123.44 | 97.91 | 85.07 | 101.16 | 68.68 | 17 / 18 | 18 / 20 |
| Date-added sort | 152.71 | 119.43 | 125.44 | 81.87 | 134.60 | 67.49 | 16 / 19 | 18 / 20 |
| Duration sort | 111.38 | 110.97 | 86.05 | 85.43 | 84.05 | 88.91 | 19 / 20 | 18 / 20 |

The scroll worst-frame check now passes. Main CPU fell 26.87 percent, worst scroll frame fell from 48.24 to 19.59 ms, and exact-search elapsed fell 7.56 percent. The full unchanged performance gate still FAILS five checks: A-Z jank count, artist elapsed and jank count, date-added jank count, and duration worst frame. The candidate is not an all-metric library performance pass. All measured samples and failures are retained in library-artwork-comparison.json; no favorable sample selection or workload change was used.

Library correctness passes cover exact-search exclusion, actual forward/backward movement, first-song anchoring after clearing search and changing sorts while scrolled, section headers, both queue swipe directions, and refreshed metadata reaching retained row callbacks. All 145 JVM tests pass. The full Android runner discovered 41 tests, with 39 passed and two opt-in external-network diagnostics skipped. There were no failures or crashes. The ten focused artwork/playback-edit device tests passed. Release assembly and R8 minification succeeded. Lint still fails on 86 existing errors; comparison by ID/message/file against the saved upstream report found zero new error signatures. The final tree has 141 lint warnings.

The final seven-sample cold-process launch median was 2,759 ms. Earlier saved baseline medians were 3,023 ms and 3,012 ms; the intermediate startup-only candidate measured 2,597 ms. All used force-stop then am start -W, the guest Explore route and retained filesystem/ART caches. The final tree is about 8.7 percent faster than the original saved baseline in this scenario. Those samples are separate from the library frames and are not time to first audible audio.

The artwork tests use real same-album red/blue files and a coverless neighbor, URI-only reads, sampled decoding, cache invalidation, five audio containers, actual Opus audio samples, and edits during active playback without a new seek or restart. See local-artwork-fix.md, local-artwork-review.md and final-diff-review.md. API 25 and a physical phone were not exercised.

## Earlier operation-specific measurements

User request: continue toward the 100x speedup. Compare elapsed time and work performed, with correctness checks. Preserve the previous fixes and the existing audit.

- [x] Record repeatable baseline scenarios for reopened search, refreshed signed audio URLs, and large-library selection. Keep cold-network and cached cases separate.
- [x] Preserve useful search results across ViewModel/process recreation with bounded storage, account isolation, refresh behavior, cancellation and expiry tests.
- [x] Audit audio byte-cache identity and implement safe reuse only when the encoding identity is known. Verify changed encodings and recovery.
- [x] Remove the largest measured library row lookup cost while preserving deleted-file and publication behavior.
- [x] Run benchmarks on the emulator, report medians and raw samples, and independently review cache correctness and invalidation.
- [x] Run the relevant JVM/device regressions, build the APK, compare lint with the saved upstream report, and update the performance report.

Done for this pass when improvements have measured before/after results, regressions pass, and the report states exactly which scenarios reach 100x and which remain limited by the network or hardware. An overall 100x improvement is a target, not a stopping claim without evidence.

Verified December 7, 2026 on the LumaDrama API 36 x86_64 emulator, Android 16, debug build. These measurements compare specific operations with their preceding implementations. They do not establish an overall 100x application speedup.

| Operation | Previous median | New median | Elapsed-time improvement |
| --- | ---: | ---: | ---: |
| Section rows and full scroll, 5,000 songs in one group | 1,178.2075 ms | 2.4648 ms | 478.01x |
| Section rows and full scroll, 5,000 songs in 26 groups | 46.0257 ms | 0.4757 ms | 96.75x |
| Section rows and full scroll, 250 songs in mixed groups | 1.9650 ms | 0.0392 ms | 50.13x |
| Reopened cached search, controller creation through result publication | 1,392.9287 ms | 3.9408 ms | 353.46x |
| Complete cached audio read after a signed URL changes | 1,748.5376 ms | 0.2031 ms | 8,609.24x |

The library benchmark includes constructing flattened section rows on every sample, then walking identical visible rows while scrolling down and up. The preceding implementation searched a section to find each song's index. `prepareLibraryRows` now records that index once, so the row reads its boundary flags directly. The benchmark checks song order, identity, section headers and corner boundaries. It runs three warm-ups and seven alternating samples per path. Sorting, grouping, Compose rendering and artwork are outside the measured operation.

The search benchmark uses actual loopback HTTP, the production response parser, a newly created controller and store for every sample, and the same 30 song results. The server delays responses by 1,000 ms and sends a 13,469-byte body at 32,768 bytes/second. Seven alternating samples follow two warm-ups per path. The preceding memory-only controller makes one request after recreation; the new store publishes the same results from disk with zero requests. Forced refresh still makes a request. The new path's initial cache miss took 1,398.4940 ms in this run, so the measured benefit is repeated search with saved results, not first-query latency.

Recent search pages now survive ViewModel or process recreation in a private cache directory. Keys include query, filter, a hash of account identity, and locale. The cache stores at most 24 entries, 2 MiB total, 256 KiB per entry and 100 items per entry. Results remain fresh for three minutes; older results can appear while refreshing for up to 30 minutes. The store omits raw account credentials, validates its schema and required fields, tolerates corrupt files and full storage, and cleans temporary files left by stopped processes. A dedicated disk lane and a 100 ms lookup deadline prevent a slow cache read from holding up a network search. A regression holds that disk lane blocked and verifies that the network request still starts before the lock is released. Only first pages are persisted; additional pages still require fetching after reopening.

The audio benchmark primes separate Media3 disk caches with the old signed URL, changes the URL, then measures opening, reading and closing the entire 64,044-byte fixture through a new `CacheDataSource`. Five samples per policy alternate their order after an explicit untimed warm-up. The origin adds 800 ms latency and serves 65,536 bytes/second. The previous complete-URL key downloads the body again; exact representation identity reads the same bytes from disk with zero requests and zero upstream bytes. Raw byte equality is asserted for every read. Separate tests check partial-prefix reuse with the exact suffix Range request, changed encodings requiring fresh bytes, and a newly created ExoPlayer preparing cached audio while the origin rejects new requests. The timed ratio excludes URL extraction, playback startup and rendering.

`ResolvedStream` carries the URL and an optional representation key through selection, retries, next-song preparation, native transitions and crossfade adoption. Key fields include video ID, format, MIME type, codec, length, last-modified value, audio track, DRC and provider tags. Missing identity, segmented streams, range-limited URLs, non-HTTP sources and video fallback retain the complete-URL key. Processed local audio never uses the original encoded representation's key. Restoring the original source retains its key.

An independent review found and corrected a segmented OTF fallback classification and a test that confused the original selection URI with the resolved transport URI. An Android parser regression now verifies that OTF formats cannot receive progressive audio keys. Search review also drove tests and fixes for corrupt nested metadata, clock overflow, blocked disk deadlines and orphaned temporary files. No unresolved blocking review finding remains.

The optional live probe resolved `dQw4w9WgXcQ` in 3,221.3351 ms. The provider returned a muxed video fallback without complete audio identity, so its stable-key eligibility was correctly false. That source does not receive the measured audio-cache improvement. Two other probe attempts returned no playable audio; those external-source failures remain a provider limitation. No live cold-start or gym-router benchmark has been completed.

Validation: 83 JVM tests pass. The Android suite has 18 passing tests and one optional external-network probe skipped; that probe was also run separately and passed its conservative-key check. Debug APK and test APK build successfully. Lint still fails with 86 pre-existing errors and 139 warnings; comparison with the saved upstream lint report found zero new errors. Git whitespace validation passes.

Raw nanosecond samples and network byte/request counts are in `performance-results/2026-12-07/library-rows.json`, `search-reopen.json` and `audio-cache.json`. The live probe and verification summary are saved alongside them. Run `./scripts/measure-performance.ps1 -Serial emulator-5580` from PowerShell with an emulator already running to rebuild, run JVM/Android regressions, and collect new raw reports under `build/performance`. Timings are recorded rather than enforced as fragile pass/fail thresholds. Physical-device release builds, cold process launch, cold network resolution, whole-screen frame timing, actual login/logout and abrupt process termination during writes remain follow-up checks.
