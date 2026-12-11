# Library gate follow-up

Apply the reviewed allocation, filtering, rendering and request changes. Preserve the startup, playback and cache fixes already in this checkout.

- [x] Add allocation-free key/type access and a small-match filter path. Check source-order queues, grouping, duplicate IDs, Unicode, cancellation and date expiry.
- [x] Share row shapes, bound artwork decoding and remove idle clipping layers while retaining gesture and click feedback.
- [x] Commit sort/search requests through one path, reset scroll on input changes and isolate list composition. Add a scrolled-sort regression.
- [x] Build debug and test APKs, run JVM/device regressions, then capture matched baseline/candidate screen benchmarks with the same test APK and no concurrent builds.
- [x] Inspect failing frame components, complete lint/release checks, remove diagnostics and update both performance reports with raw results and remaining limits.

The measured gate remains unchanged. Report all elapsed, CPU, worst-frame and jank-count failures; do not select favorable samples or change the workload to obtain a pass.

First follow-up build passed 132 JVM tests and the library device check. The full Android run uncovered an audio-effects submission after service shutdown and a preceding restore failure. Resolve that lifecycle failure before final validation.

The lifecycle fix passed the six restore tests, including real service destruction with queued effects callbacks and late effect toggles. The playback, download and logout group passed all 19 tests. A test-only initialization error in the new filter diagnostic was corrected; its 20 uncached attempts then completed, with 16 synchronous results within the production budget.

User added local-artwork repair during the final validation. A new worker owns a shared per-song source/fetcher, embedded-only fallback for Ogg/FLAC, tag-edit invalidation and surface integration. Two local songs sharing an album ID must retain distinct covers, and an untagged neighbor must show a placeholder. Rebuild and remeasure the final tree after this lands. The strengthened benchmark now retries rejected accessibility clicks against fresh nodes and marks incomplete reports as unsuitable for gates.

Final verification: 145 JVM passes; 39 Android passes plus two optional external-network diagnostics skipped; all ten focused artwork/playback-edit tests passed. Debug assembly and minified release assembly succeeded. Lint retains 86 errors and 141 warnings, with zero new error signatures against upstream. Independent reviews found no blocking correctness issue.

The matched final tree passed every library correctness check. Scroll worst frame fell 48.24 to 19.59 ms and scroll main CPU fell 26.87 percent. The unchanged full performance gate still FAILS on A-Z jank count, artist elapsed and jank count, date-added jank count, and duration worst frame. Detailed raw evidence and provenance are in performance-results/final-pass; the gate has not been weakened or declared passed.
