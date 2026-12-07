# SpatialFlow performance and weak-network playback

Goal: reduce redundant work and make search and playback reliable on slow or intermittent connections, with measured claims and regression coverage.

Follow-up measurements and additional optimizations from December 7, 2026 are recorded in [speedup-measurements.md](speedup-measurements.md). That pass adds persistent search results, indexed library rows, exact audio representation caching, and repeatable elapsed-time benchmarks. The results below describe the preceding reliability pass.

- [x] Fetch the fork and original repository, preserve existing work, and fast-forward to upstream. Verify commit ancestry and a clean tracked working tree.
- [x] Playback agent: preserve playback intent and position during transient failures, guard next-track preparation and crossfade, and reduce competing buffering. Verify recovery and stale-selection cases.
- [x] Search agent: cancel stale requests, make loading and retry behavior accurate, cache useful results, and cap speculative work. Verify delayed out-of-order responses and errors.
- [x] Stream agent: bound and deduplicate extraction, expire URLs, honor quality changes, and support cancellation. Verify cache and concurrency behavior.
- [x] Main agent: prefer downloaded copies for online entries, fix stuck downloads and unnecessary background traffic, and establish a working Android build. Verify offline URI selection and failure cleanup.
- [x] Integrate all changes, run focused regression tests, build and lint where tooling allows, and document measured improvements and remaining device checks.

Done when upstream is incorporated, changes have passed the available build and regression checks, and any unverified real-network behavior is stated plainly.

Verified December 7, 2026. The checkout was fast-forwarded from `ab6336c` to upstream `95106e56c1a31213be45a48eb820ff6f6fe4aa6b`. Both remotes were fetched again after implementation; HEAD matches upstream. The pre-existing `plans/wifi-playback-audit.md` was preserved. Three parallel Codex workers handled search, streams and playback, then reviewed each other's cancellation and playback behavior.

| Area | Result | Evidence or limit |
| --- | --- | --- |
| Repeated search | 100 identical submitted queries issue one request, both during an outstanding request and after completion. | Deterministic controller tests assert the request count. This is a 100:1 request reduction for this case, not a claim of 100x overall application speed. |
| Slow search | Latest query owns results, errors and loading state. Cancelling old requests closes their HTTP calls and bodies. Slow feedback appears after two seconds; requests have a 20-second deadline, Cancel and Retry. | 14 search controller tests and three HTTP tests cover delayed responses, failed pagination, cache retention, timeout, accounts and cancellation. |
| Stream extraction | Shared URL and metadata fetches, two extraction workers, bounded queues, cancellation through body reads, signed URL expiry, quality-aware cache selection. | 15 cache/quality tests and two NewPipe downloader tests. Selected URL cache holds 200 entries; raw metadata holds 150, with a 30-minute maximum age and signed expiry margin. |
| Playback recovery | Preserve song, queue and position. Retry transient failures with a bounded budget. Pause and newer selections invalidate obsolete work. Rejected signed URLs reach refresh without repeated reads of the same rejected URL. | Seven policy tests and three real service/ExoPlayer Android regressions. The terminal-error test asserts exactly four errors and four HTTP requests before explicit retry. |
| Next track | Prepare after the current stream has a reserve. Validate queue and selection ownership; retry failed preparation within a bounded budget. Crossfade only when the incoming audio is ready and buffered. | Policy tests and reciprocal source review. Crossfade transitions still need a physical-device listening check. |
| Local playback | Use content/file URIs directly and prefer a recorded downloaded copy for online queue entries. Ordinary playback no longer copies whole songs on the main thread. | Android regression selects a content URI and asserts no temporary audio copy is created. |
| Downloads | Serialize downloads, validate full transfers, always clear progress on failure, record the local URI, and publish playable containers. WebM audio is copied into Ogg without re-encoding. | Eight transfer/helper tests and five Android download tests check publication, deleted URIs, remux cleanup, library visibility, audio packets and MediaPlayer preparation. |
| Background work | Remove startup dummy extraction and automatic Explore/touch warmups. Retain artwork disk cache between launches. Cancel obsolete artwork, use a small palette image, delay likes traffic until audio is ready, and skip optional likes/background lyric upgrades in Data Saver. | Source review and five lyrics policy tests. |

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Android Gradle Plugin was updated from 9.1.0 to 9.1.1 so the existing SDK 37 configuration builds.

Validation completed with 58 JVM tests and nine Android tests passing on the API 36 emulator. `:app:assembleDebug` passed. Commands used:

```powershell
$env:ANDROID_HOME='C:\Users\momo\AppData\Local\Android\Sdk'
$env:ANDROID_SERIAL='emulator-5580'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:connectedDebugAndroidTest --console=plain
.\gradlew.bat :app:lintDebug --console=plain
```

Full lint remains blocked by 86 errors and 139 warnings. An isolated upstream checkout, using the same AGP build fix, reported 331 errors and 145 warnings. Comparing diagnostic ID, file and message found zero new errors. The main reduction comes from removing an unnecessary API 29 requirement from the whole player ViewModel and releasing embedded-art retrievers compatibly with the declared minimum SDK. No lint checks were disabled and no baseline was added. Reports are in `app/build/reports/lint-results-debug.html` and `build/upstream-lint-results-debug.xml`.

The installed APK launched successfully and guest search returned real results. A disconnected emulator showed the slow-connection message with a usable Cancel control, then an explicit connection error and Retry instead of empty results. Retry returned results after connectivity was restored. Selecting a real result reached `PLAYING`, with position advancing and buffered audio ahead of playback. This was a smoke check, not a benchmark against the original build. Loopback playback tests control delayed replies and HTTP failures; they do not reproduce the gym router or its packet loss.

For gym use, select Data Saver before streaming or download the queue first. The buffer can cover a temporary outage only while enough audio remains. Remaining listening checks are prolonged weak-Wi-Fi playback, crossfade, Bluetooth/audio focus, and 8D processing on the target phone. Release signing and release APK optimization were not tested.
