# LibraryScreen before/after comparison

Matched workload: **5000 seeded songs**, **5 samples per sort operation**, production LibraryScreen, debug build.
Inputs: BeforePath = E:\spatialfloww\build\e2e-pass\library-screen-artwork-before.json; AfterPath = E:\spatialfloww\build\e2e-pass\library-screen-artwork-after.json.

| Operation | Before elapsed ms | After elapsed ms | Delta | Before CPU ms | After CPU ms | CPU delta | Before max frame ms | After max frame ms | Before jank frames / total | After jank frames / total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| scroll_12_gestures | 8,451.59 | 8,437.56 | -0.17% | 2,087.44 | 1,526.64 | -26.87% | 48.24 | 19.59 | 208 / 317 (65.62%) | 193 / 302 (63.91%) |
| search_exact_title | 88.57 | 81.87 | -7.56% | 80.58 | 59.43 | -26.25% | 68.72 | 34.69 | 3 / 3 (100.00%) | 3 / 4 (75.00%) |
| sort_A_Z | 162.74 | 139.78 | -14.11% | 136.63 | 89.39 | -34.58% | 117.85 | 68.89 | 18 / 20 (90.00%) | 20 / 20 (100.00%) |
| sort_ARTIST | 113.73 | 123.44 | 8.54% | 97.91 | 85.07 | -13.11% | 101.16 | 68.68 | 17 / 18 (94.44%) | 18 / 20 (90.00%) |
| sort_DATE_ADDED | 152.71 | 119.43 | -21.79% | 125.44 | 81.87 | -34.73% | 134.60 | 67.49 | 16 / 19 (84.21%) | 18 / 20 (90.00%) |
| sort_DURATION | 111.38 | 110.97 | -0.37% | 86.05 | 85.43 | -0.72% | 84.05 | 88.91 | 19 / 20 (95.00%) | 18 / 20 (90.00%) |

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
