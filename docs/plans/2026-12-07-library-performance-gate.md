# Library performance gate implementation plan

**Goal:** Keep the measured startup/audio/cache fixes and remove the library regression against the matched 5,000-song emulator-5580 baseline.

**Architecture:** Index each source snapshot once on Default, publish immutable cached sort results, and retain the committed rows during query preparation. Use compact stable row keys, inexpensive idle rows, and current metadata/queue callbacks.

**Tech stack:** Kotlin, Compose, coroutines, JVM JUnit, Android instrumentation, Gradle/R8, PowerShell.

1. [x] Read current preparation, screen, benchmark and saved reports. Confirm regressions rather than reusing synthetic ratios.
2. [x] Preparation worker owns LibraryPreparation/LibraryRows and JVM regressions. Pre-index search/sort fields, only disambiguate duplicate IDs, cache four orders and bounded queries, keep cancellation/date invalidation.
3. [x] Parent owns LibraryScreen. Remove preparation overlay/semantics replacement, use indexed cache, reduce idle gesture/row allocations, preserve section geometry, actions and metadata refresh.
4. [ ] Benchmark worker reviews matched workload and owns report comparison script. Parent coordinates all builds/device operations; measure final candidate and matched baseline on emulator-5580. All requested metrics must be no worse; revise candidates that regress.
5. [x] Run full JVM and full Android suite, compare lint issue signatures to build/upstream-lint-results-debug.xml, and assembleRelease with real R8 minification. Audit models and playback/extraction keep rules.
6. [x] Independent reviewer reads final diff/results. Update ../reports/speedup-measurements.md and ../reports/end-to-end-performance-pass.md with raw reports, verified gains and unresolved limits.

Done means every requested library metric passes the matched gate, correctness assertions pass, tests are green, lint has zero new errors, release/R8 result is recorded, and both reports reflect actual evidence.

Decisions follow the user's explicit constraints. No network/playback speedup is inferred from seeded metadata. Cached preparation is an implementation choice until end-to-end results verify it. Original source snapshots remain separate from ID-only SongItem equality.

Progress: December 7, 2026. Before-confirm report and regressed after-confirm report preserved in build/e2e-pass. Startup 3,023 to 2,597 ms, itag 251 extraction/download fallback and author/logout purge preserved. Final verification remains pending.

Final integration adds local-artwork fixes and passes 145 JVM tests plus 39 Android tests, with two optional network diagnostics skipped. Release/R8 succeeds and lint has zero new error signatures. Final launch median is 2,759 ms; 2,597 ms was an intermediate candidate. Final matched LibraryScreen scroll worst frame is 19.59 ms versus baseline 48.24 ms, all correctness checks pass, and scroll main CPU falls 26.87 percent. Step 4 remains incomplete because five strict metric checks still fail: A-Z jank count, artist elapsed and jank count, date-added jank count, and duration worst frame. Raw reports and hashes are in performance-results/final-pass. This plan's all-metric gate is not achieved.
