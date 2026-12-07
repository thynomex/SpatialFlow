# End-to-end performance and audit closure

Scope: startup, real extraction/download fallback, whole-library behavior, account isolation and the added local-artwork fix. Preserve the existing playback/cache changes and the original 83 JVM / 18 Android baseline. Whole-screen timings remain separate from synthetic row/cache ratios.

1. [x] Capture multiple force-stop / start-W cold-launch samples on emulator-5580 before production edits. Record the profile, startup route, and raw samples.
2. [x] Audit Application and MainActivity initialization; defer unused FFmpeg, image and cleanup work safely. Repeat identical launch measurements and inspect startup main-thread costs.
3. [x] Diagnose live NewPipe and InnerTube fallback responses for the three prior probes; fix our download fallback and any verified client bug, with real-source evidence and regressions.
4. [x] Add stable library row keys, move sorting/grouping off the UI thread, and measure actual library preparation/UI interactions before and after. Keep section/swipe behavior covered.
5. [x] Validate corrupt playlist authors; purge persisted search pages on logout and guard concurrent writes; test both cases.
6. [x] Run JVM and Android regressions, compare lint to saved upstream, assemble/minify release, independently review changes, and update speedup-measurements.md with raw evidence and limits.
7. [x] Replace album-level local artwork with a shared asynchronous per-song loader, test same-album isolation and tag-edit invalidation, and verify actual downloaded Opus Ogg cover writing/reading.

Done when all requested changes are verified, original test coverage remains green, lint has no new errors, release/R8 outcome is recorded, and real launch/library/live-source evidence is saved. Decisions: use the currently installed app state and the same emulator/configuration for both launch runs; never mix startup timing with instrumented test runners. Coordinate Gradle and device runs centrally.

The original matched cold-launch run improved from 3,023 to 2,597 ms. A repeat baseline measured 3,012 ms. These are process-cold debug launches with retained filesystem/ART caches, not first-install launches. The live extractor returned itag 251 audio and complete representation identity for two playable probes after the fallback changes; the third probe remained explicitly UNPLAYABLE. Raw JSON is preserved under build/e2e-pass.

The first library follow-up passes filtering, headers, both swipe directions, refreshed row callbacks and sorting while scrolled. Search measured 98.63 to 79.98 ms and scroll main-thread CPU fell 20.25 percent, but the full elapsed/CPU/max-frame/jank-count gate still failed. Subsequent changes and the added artwork fix require a final matched run; earlier candidate timings are not final-tree evidence.

A full-suite run uncovered an effects callback submitting after service shutdown and a restore fixture that never established a playback URI. Both were repaired. The focused playback/download/logout group passed all 19 tests. Actual Opus and Vorbis artwork tests exposed unsupported Opus tagging and desktop ImageIO calls. Both are now fixed in the shared download/tag-editor writer; actual MP3, M4A, FLAC, Vorbis and Opus cover tests pass.

Final validation passed all 145 JVM tests and 39 Android tests. Two opt-in external-network diagnostics were skipped. Ten focused artwork/playback-edit tests pass. Release assembly and R8 minification succeeded. Lint reports 86 errors and 141 warnings; error-signature comparison with the saved upstream report found zero new errors. Two independent reviews found no blocking correctness issue. Receipts, artifact hashes and raw timings are under performance-results/final-pass.

The final integrated cold-process launch median was 2,759 ms across seven samples, about 8.7 percent below the original 3,023 ms saved baseline. The earlier 2,597 ms measurement belongs to the intermediate startup-only candidate and is not the final tree result.

The final matched library run passes the requested scroll worst-frame check: 48.24 to 19.59 ms. Scroll main CPU fell 26.87 percent and exact search elapsed fell from 88.57 to 81.87 ms. All library correctness checks pass. The full stricter performance gate remains FAILED on five checks: A-Z jank count, artist elapsed and jank count, date-added jank count, and duration worst frame. Timing and test execution are complete; that unresolved gate is not marked as a successful performance closure. No 100x whole-app speedup is established.
