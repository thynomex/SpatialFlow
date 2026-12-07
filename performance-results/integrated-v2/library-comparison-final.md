# LibraryScreen before/after comparison

Matched workload: **5000 seeded songs**, **5 samples per sort operation**, production LibraryScreen, debug build.
Inputs: BeforePath = E:\spatialfloww\build\integrated-v2\library-screen-before-final.json; AfterPath = E:\spatialfloww\build\integrated-v2\library-screen-after-final.json.

| Operation | Before elapsed ms | After elapsed ms | Delta | Before CPU ms | After CPU ms | CPU delta | Before max frame ms | After max frame ms | Before jank frames / total | After jank frames / total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| scroll_12_gestures | 8,456.25 | 8,408.50 | -0.56% | 2,286.57 | 1,726.30 | -24.50% | 36.46 | 42.55 | 221 / 319 (69.28%) | 174 / 302 (57.62%) |
| search_exact_title | 129.11 | 67.80 | -47.49% | 98.56 | 60.05 | -39.07% | 68.79 | 51.76 | 4 / 4 (100.00%) | 2 / 2 (100.00%) |
| sort_A_Z | 174.70 | 114.19 | -34.64% | 148.72 | 86.25 | -42.00% | 134.92 | 68.49 | 19 / 20 (95.00%) | 10 / 10 (100.00%) |
| sort_ARTIST | 121.15 | 100.31 | -17.20% | 102.28 | 78.51 | -23.23% | 118.16 | 84.19 | 17 / 20 (85.00%) | 11 / 11 (100.00%) |
| sort_DATE_ADDED | 163.11 | 107.35 | -34.18% | 138.31 | 85.19 | -38.41% | 134.90 | 85.26 | 16 / 19 (84.21%) | 11 / 11 (100.00%) |
| sort_DURATION | 111.68 | 87.75 | -21.43% | 91.15 | 79.02 | -13.30% | 85.71 | 84.74 | 19 / 19 (100.00%) | 11 / 11 (100.00%) |

Max frame is the worst FrameMetrics.TOTAL_DURATION observed across the operation. A jank frame exceeds 16.67 ms. The table reports jank counts and the share of delivered frames. Raw per-sample elapsed, main CPU and jank counts, plus each observed after <= before metric gate, are in the JSON sidecar. The gates describe these samples only and are not statistical significance tests.
All matched elapsed/CPU/max-frame/jank-count gates passed: False.

## Correctness gates

- Before known issue: known_recycled_first_row_after_clear=True, swipe gate .
- After: swipe/header gate True/True, same-ID metadata and remembered swipe True.
- After exact-search exclusion: True. Untimed scroll movement in both directions: True. Combined correctness status: pass.
- Sorting while scrolled returns to the first song: True.
- After-only operation(s): same_id_metadata_refresh. Excluded from timing comparisons.

## Reproduction commands

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "emulator-5580"
# The baseline APK must be built from the pre-change production tree with the SAME benchmark harness; save that APK before applying production edits.
& $adb -s $serial install -r build\e2e-pass\baseline-debug.apk
& $adb -s $serial install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& $adb -s $serial shell am instrument -w -r -e class com.codetrio.spatialflow.performance.LibraryScreenBenchmarkTest -e libraryPhase before com.codetrio.spatialflow.test/androidx.test.runner.AndroidJUnitRunner
& $adb -s $serial shell run-as com.codetrio.spatialflow cat files/performance/library-screen-before.json > build\e2e-pass\library-screen-before-confirm.json
& $adb -s $serial install -r app\build\outputs\apk\debug\app-debug.apk
& $adb -s $serial shell am instrument -w -r -e class com.codetrio.spatialflow.performance.LibraryScreenBenchmarkTest -e libraryPhase after com.codetrio.spatialflow.test/androidx.test.runner.AndroidJUnitRunner
& $adb -s $serial shell run-as com.codetrio.spatialflow cat files/performance/library-screen-after.json > build\e2e-pass\library-screen-after-confirm.json
.\scripts\summarize-library-benchmark.ps1
```

## Fairness and limits

- Both reports must retain the same seeded 5,000-song fixture, five samples per sort, accessibility input path, 120 ms pre-action settling interval, 60 ms post-frame collection interval, and frame listener. The script rejects mismatched song counts, sample counts, or scope text.
- Scope/count validation cannot prove APK or fixture provenance. Keep the baseline and tested APK hashes, the harness source revision, emulator profile, sample order, and install commands with the raw reports. Search and scroll have one measured sample each.
- These are debug emulator measurements with no audio playback or remote network. They cover production composition, filtering/sorting/grouping, lazy rows, artwork requests, and window frames. They do not establish release performance, cold launch, first network extraction, or whole-app speedup.
- Before and after initialization differ outside timing: the baseline waits for its automatic MediaStore scan before seeding, while the after build starts from the seeded source. The baseline returns before swipe and metadata assertions because it already exhibited stale recycled content; its timing success is not a correctness pass.
- FrameMetrics includes a 60 ms tail after the timed operation. The harness does not record the listener callback dropped-frame count, so jank/max refer to delivered frame samples only. Fixed-duration scroll gestures and accessibility polling contribute to elapsed time.
- Exact-search exclusion and scroll movement checks run outside timed operations. Scroll correctness uses additional forward/reverse gestures after the original timed 12 gestures and compares visible song identities, without requiring an exact final pixel coordinate. The matched timing path and fixture stay unchanged.
- Correctness gates remain separate from timing. The after report must pass search exclusion, real scroll movement, scroll reset on all sort changes, swipe-left queueing, swipe-right queue-next, section headers, and same-ID metadata refresh with the refreshed object reaching the queue.
- A timing regression is reported as a regression. The script does not turn latency into a pass condition or omit slow samples.
