# SpatialFlow 1.8.2 playback transitions

The release overlaps two Media3 ExoPlayers on an automatic fade or a prepared service-level Next. The full player's Next and Previous buttons and a queue-row tap take a different path. They select an index and replace the media on the primary player. In `v182/integrated`, that replacement path also stopped the outgoing player before resolving the new URI, making the entire stream lookup audible as silence.

## Release artifact

`docs/app-arm64-v8a-release.apk` is `com.codetrio.spatialflow` version `1.8.2` (code `10`), 45,521,038 bytes, SHA-256 `a3c5349073f9819764f185022867a9d47c58347d9c34573423e6397f33f9233d`. The three DEX files under `%TEMP%\spatialflow-182-apk\raw` matched the corresponding ZIP entries byte-for-byte. All offsets below refer to the uncompressed `classes.dex`. Addresses prefixed `0x` are byte offsets. A `PC` is a hexadecimal instruction offset in 16-bit code units within that method. The matching tagged Kotlin source supplied the human-readable names for obfuscated functions and Compose callbacks.

To reproduce the instruction listing from the existing extraction in PowerShell:

```powershell
$dex = Join-Path $env:TEMP 'spatialflow-182-apk\raw\classes.dex'
$dump = Join-Path $env:TEMP 'spatialflow-182-apk\crossfade-instructions.txt'
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\dexdump.exe" -d $dex > $dump
rg -n 'Standby player not ready|failed to advance audio|same-album sequence|Intelligent \(Automatic\)|AudioPlaybackService\.b0:\(Z\)' $dump
```

## User controls

| `AppSettings` key | Release default | Effect |
| --- | --- | --- |
| `crossfade_enabled` | `false` | Enables the ordinary two-player fade. |
| `crossfade_mode` | `"auto"` | The UI calls this “Intelligent (Automatic).” The service requests 4,000 ms. `"custom"` selects the configured duration. |
| `crossfade_duration` | `3.0f` seconds | The custom UI offers 1 to 12 seconds. The service converts seconds to milliseconds. |
| `automix_enabled` | `false` | Enables the analyzed DJ transition and sets the ordinary fade duration to zero. |
| `automix_performance_mode` | `"BALANCED"` | Analyzer options are `EFFICIENT`, `BALANCED` and `PERFORMANCE`. |

`AudioPlaybackService.W` (`0x853fcc`, PCs `0013` through `006a`) reads these keys and assigns the 4,000 ms default at `0037`. Enabling either mode in the release settings turns off the other. The two settings writes appear in `SettingsViewModel.setAutoMixEnabled` and `setCrossfadeEnabled` at `0x85a43a` and `0x85a62a`. `gp6.invoke` (`0x69b3a0`) contains the displayed mode and disabled-state text. The service checks active bit-perfect USB output again on entry to the fade in `AudioPlaybackService.x0` (`0x8567a0`, PC `0021`).

## Playback entry points

| Release entry point | Behavior | DEX evidence |
| --- | --- | --- |
| End of track, ordinary crossfade | After 5 s and halfway through the track, trigger when the remaining audio is within `max(1000 ms, min(requested duration, track duration / 10))`. | `AudioPlaybackService.x(JJ)` at `0x853268`, PCs `0076` through `00a2` |
| End of track, AutoMix | Plan from the outgoing and next tracks. Warm the standby within 30 s of the planned start, seek its cue, and start at the plan boundary. The scheduler limits overlap to the remaining audio. Poll intervals narrow from 1,000 to 250 to 50 ms. | `l00.invokeSuspend` at `0x25fe3c`, PCs `074e`, `075c`, `07f7`, `085a` onward |
| Gapless album or mixing off | Append the predicted item to the primary timeline. For automatic AutoMix, equal nonblank album names (case-insensitive) produce `GAPLESS` with zero fade and cue. The native transition callback adopts the new queue position. | `AudioPlaybackService.l0` at `0x855e74`, PCs `009a` and `00cd` read `albumName`. `l00` PC `020c` records `same-album sequence`. `c00.invokeSuspend` PC `068b` appends the item. `yz.q` at `0x25bf10`, PC `00a1` logs the native transition. |
| Service, notification or media-session Next | Consume a scheduled plan immediately when the standby exists, no fade is running and bit-perfect output is inactive. Otherwise use a prepared ordinary fade if enabled. The fallback selects the predicted index and loads it directly. | `AudioPlaybackService.b0(Z)` at `0x855094`, PCs `0027`, `003d`, `00b2`. `onStartCommand` at `0x85138c` and forwarding-player `uz.M0` / `uz.e0` call this entry point. |
| Service or media-session Previous | Past 3,000 ms, restart the current song. Otherwise choose the previous queue index (including shuffle/repeat behavior) and load it directly. | `AudioPlaybackService.c0` at `0x855234`, PCs `0039` and `008c`. `d0(I)` at `0x855364`, PC `00f6`, invokes the primary loader. |
| Full-player Next / Previous | User Next and track-changing Previous update the selected index, cancel obsolete loads, and coalesce taps for 150 ms. The final callback invokes `PlayerSharedViewModel.playSongAtIndex`. Previous also applies the 3 s restart rule. | `playNextSong` at `0x867a58`, `playPreviousSong` at `0x867c78`, `tv6.a` at `0x6b7724`, `o50.invokeSuspend` at `0x277204` PC `004f`, and `skipDebouncer_delegate$lambda$0$2` at `0x8645b0` |
| Queue-row tap | Pass the tapped index directly to `PlayerSharedViewModel.playSongAtIndex`. The VM sets the service playlist and calls `loadAndPlay`. | `tv1.invoke` at `0x39fcdc`, PC `00b9`, and `PlayerSharedViewModel.playSongAtIndex` at `0x867df4`, PCs `00f9` and `010a`. The tagged `FullPlayer.kt` and `player/queue/Queue.kt` identify the Compose binding. |

For a direct online selection the release can keep the old audio playing through URL resolution. `AudioPlaybackService.U` (`0x853c48`) enters resolver `k0` (`0x855ba4`). It checks the cached URL and otherwise launches the lookup. The freshly resolved remote branch calls `V` with `keepPlayingUntilReady` in `k00.invokeSuspend` (`0x25f80c`, PC `0238`). `V` (`0x853c70`) still installs the new item on the primary player. A listener can hear a gap while that player prepares the replacement. Cached or local direct loads can also execute `stop()` in `V` at PC `001c`.

## Standby, gain and handoff

1. `AudioPlaybackService.e0` (`0x8555b0`) predicts the next queue item. `ii.invokeSuspend` (`0x20a114`, PCs `0812`, `084f`, `08a8`) checks a pre-resolved URI, looks for an offline download, then resolves an online source. For a newly resolved non-cellular stream the release also pre-caches its first 512 KiB (`mm.invokeSuspend`, PC `078f`). The preload callback rechecks the expected song ID before touching the player (`c00.invokeSuspend`, PC `06a2`).
2. `f61.i` and `f61.u` both have DEX type `androidx.media3.exoplayer.ExoPlayer`. They own separate processors and filters. `c00.invokeSuspend` (`0x25d820`) builds or reuses the standby for the intended media ID, sets the media item and cue, prepares it, sets `playWhenReady=false` and sets volume to zero (PCs `04ed` through `0540`).
3. `e61.invokeSuspend` (`0x323bdc`) waits up to 5 s for `STATE_READY` and a buffer of `clamp(fadeMs + 5000, 5000, 12500)` ms. A short item needs only its remaining duration, or a buffer within 150 ms of its end. It then starts the muted standby and waits up to 2 s for its position to advance while ready and playing. Readiness polls every 50 ms (`f61.c`, `0x324a98`), advancement every 80 ms (`f61.b`, `0x324940`). Either failure cancels the standby. `f61.d` (`0x324cf0`, PCs `001f`, `0028`, `005b`) stops and releases it and restores the outgoing base volume.
4. With normalized progress `p`, outgoing gain is `cos(πp/2)`, ordinary incoming gain is `sin(πp/2)`, and incoming gain with an AutoMix plan is `sin²(πp/2)`. Both scale by the current base volume. The DEX has the cosine at `0x3241de`, the squared sine at `0x324222` and `0x32422c`, and the ordinary sine at `0x32425e`. The fade ticks every 32 ms. Ordinary crossfade uses elapsed time, AutoMix uses outgoing playback position, and a pause of both players suspends progress. At a natural outgoing end the incoming player takes full gain. AutoMix permits up to a further 2 s with the outgoing player muted.
5. At handoff, `dz.invoke` (`0x2579ec`, PCs `065b` through `06bb`) detaches the old listener, promotes `f61.u` to `f61.i`, moves its processor chain, then stops and releases the old player. The promotion callback rebinds the media session and main listener. The service returns the promoted player to the user's speed/pitch and prepares the following song.

## AutoMix analysis and filters

`j20.r` opens the source through `MediaExtractor`, and `g20.invokeSuspend` creates a `MediaCodec` decoder (`0x26963c`, `0x2678f6`). Analysis uses mono samples and an FFT of 512 at 11,025 Hz in efficient mode, or 1,024 at 22,050 Hz in the other modes (`0x2677e2` through `0x26780a`). Successive FFT windows overlap by half. The analyzer records RMS energy and the proportion of spectral magnitude between 300 and 3,400 Hz in 250 ms bins to estimate vocal activity. It also records BPM, beat confidence, downbeat phase, intro/outro and content boundaries, and cue candidates.

| Plan | Selection and playback |
| --- | --- |
| `DJ_BLEND` | Both beat confidences reach 0.55 and `abs(nextBpm / currentBpm - 1)` is at most 0.04. Align the cue with a downbeat. Target 4–16 beats and cap the analyzed overlap at 12 s. Scale the user's speed by `clamp(currentBpm / nextBpm, 0.96, 1.04)` on the incoming player. When vocal overlap exceeds 0.55, shorten a sufficiently long blend to 60%. If overlap still exceeds 0.8, use the filter plan. |
| `DJ_FILTER` | With usable analyses, either beat confidence reaching 0.20 permits a filter transition when beat matching fails. Maintain the user's speed. The two PCM filters apply separate low-pass and high-pass cutoffs. The outgoing sweep can descend from 20 kHz to 300 Hz, and the incoming high-pass opens from 7 kHz toward 10 Hz by 60% of the transition. |
| `EQUAL_POWER` | Missing, partial or low-confidence analysis falls back to a timed overlap with zero cue and unit playback-rate multiplier. The service supplies a 6 s fallback when no ordinary duration is active. This remains an AutoMix plan, so the fade loop uses the squared incoming sine. |
| `GAPLESS` | A same-album sequence plays through the primary timeline at the natural boundary. |

The planner is inlined into `l00.invokeSuspend`, including the 14 s limit on the earliest outgoing anchor (`0x2602aa`), confidence and tempo tests (`0x2604e0` through `0x260522`), and filter/fallback choices (`0x260876` through `0x260a34`). The beatmatch branch scores vocal overlap using both tracks (`0x26062a`). The generic filter-ride branch passes the outgoing analysis in both slots (`0x2608d8` through `0x2608e4`), and its sweep uses the plan's filter strength. `e61.invokeSuspend` applies exponential cutoff interpolation (`f61.a`), exchanges low frequencies around 200 Hz at a quiet beat, and adjusts vocal separation (`0x32428c` through `0x3245a6`). The per-player processor `k20.a` (`0x269fec`) accepts 16-bit and float PCM. `AudioPlaybackService.x0` (`0x8568be` through `0x8568d4`) applies the temporary rate with the existing pitch. During promotion, `dz.invoke` restores the configured speed and pitch (`0x25888e` through `0x2588e0`).

## Why the integrated branch produced silence

At `4cc02cff`, `PlayerSharedViewModel.playNextSong`, `playPreviousSong` and queue selections converged on `playSongAtIndex`, which published the new selection and called `AudioPlaybackService.loadAndPlay`. Service and media-session commands delegated back to the same VM methods. `beginSelection` immediately called `invalidateNextPreparation`, which released the warmed standby and removed the queued successor. It then executed `player.pause()`, `stop()` and `clearMediaItems()` **before** `resolveAndLoad`. Even a prepared local successor had to start over. An online selection added download lookup, stream resolution and decoder startup to the silent interval.

Only the end-of-track timer and AutoMix scheduler called `startCrossfadeOut`. `PlaybackPolicy.canCrossfade` also rejected streams with unknown incoming duration, and the animator lowered outgoing gain as soon as its standby reported ready. It did not verify incoming position advancement. The settings UI could leave both crossfade and AutoMix enabled. These differences affected automatic fidelity and mode choice, but the direct-load call chain alone explains the manual gap.

The requested manual behavior extends the release's prepared-Next path to arbitrary queue targets. A track-changing skip can retain the audible player through resolution and buffering, reuse a standby only for the chosen queue entry, and fade after the target actually advances. Natural same-album transitions retain their gapless policy. Restarting the current song with Previous remains a seek.

## Changes on v182/integrated

Next, track-changing Previous and queue taps now request a particular queue entry before publishing a new current song. The service reuses a matching standby or resolves the selected track while the outgoing player continues at its current gain. Further taps advance from the pending entry. The service cancels superseded work and checks both the preparation generation and the standby instance before promotion. It commits the selected song, its actual playhead and the media session together, then prepares the following track.

An explicit skip bypasses the background preloader's outgoing-buffer threshold. The incoming player still has to advance while muted. For a stream that stays ready with a limited reserve, a manual skip can shorten the fade after the five-second readiness deadline if at least one second is buffered. A failed standby restores the outgoing gain. Manual preparation gets two retries, after one and two seconds. An exhausted target leaves the current song playing and reports the failure. If the outgoing audio has already ended or failed, the normal selected-track loader handles recovery. Authenticated remote resume positions are applied to the standby before it starts.

The port keeps the branch's download-first resolver and Media3 cache. For ordinary background preloading, the outgoing network track first builds a 15 s reserve or buffers its remaining audio. Each overlap player gets its own PCM DSP, balance and transition-filter processors. Android audio-session effects follow the promoted player. USB bit-perfect playback uses the existing direct output path. Pause, seek, route changes and service teardown all silence or release the standby before it can take ownership.

| Files changed | Responsibility |
| --- | --- |
| `service/AudioPlaybackService.kt`, `service/CrossfadePlayback.kt`, `service/PlaybackPolicy.kt` | Resolve and prepare the selected occurrence, enforce the buffer and playback-clock checks, drive both gains, and transfer ownership of the player and audio processors. |
| `service/automix/CrossfadePolicy.kt`, `service/automix/AutoMixAnalyzer.kt` | Apply the release's gain, tempo and filter curves. Distinguish waiting for stream duration from a failed analysis and use the decoder's duration when available. |
| `viewmodel/PlayerSharedViewModel.kt`, `viewmodel/PlaybackQueue.kt`, `data/innertube/YouTubeMusic.kt` | Commit metadata after handoff, navigate rapid skips and repeated entries, reuse the predicted shuffle entry, and cancel stale related-track lookups. |
| `ui/SettingsFragment.kt`, `ui/player/AudioOutputSheet.kt`, `app/src/main/res/values/strings.xml` | Keep the two mode switches mutually exclusive, preserve custom durations saved by older versions, and report a failed manual selection. |
| JVM `service/CrossfadePlaybackTest.kt`, `service/IntelligentCrossfadeTest.kt`, `service/PlaybackPolicyTest.kt`, `viewmodel/PlaybackQueueTest.kt` | Exercise stream delays, clock stalls, cancellation, short clips, intelligent gain/filter curves, buffering and queue navigation. |
| Android `service/PlaybackRecoveryTest.kt` | Exercise a superseded manual skip into a delayed HTTP stream and a natural local AutoMix handoff with real ExoPlayers. |
| `docs/CROSSFADE_1_8_2.md` | Record the release evidence, behavioral differences and verification. |

Kotlin paths in the table begin at `app/src/main/java/com/codetrio/spatialflow/`, `app/src/test/java/com/codetrio/spatialflow/` or `app/src/androidTest/java/com/codetrio/spatialflow/`, as indicated.

## Verification

On December 8, 2026, with `ANDROID_HOME` set to `$env:LOCALAPPDATA\Android\Sdk` and the project's JetBrains JDK 21, `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest` completed successfully in 27 seconds. The XML results contain **686 tests across 93 suites, with zero failures, errors or skips**. The APK is `app/build/outputs/apk/debug/app-debug.apk`.

The Android test APK also built successfully. **All 12 selected instrumentation tests passed** on an isolated API 36 x86_64 emulator in 24.075 seconds.

- The manual-skip test superseded a local skip with a selection of the second occurrence of a streaming track. It held URL resolution and the loopback HTTP response separately. The outgoing player's position continued advancing at its original gain and its title stayed current through both delays. Both real ExoPlayers then advanced together at nonzero gain. The selected occurrence became current and the outgoing player reached idle.
- The automatic AutoMix test used two generated local tracks. The analyzer reported 120.2 BPM and confidence 1.00 for both. The standby waited at its planned cue, and the test measured the squared-sine incoming gain against the outgoing cosine during the overlap. It verified the promoted player's URI, position and gain, and the outgoing player's teardown.
- The other ten cases covered buffering and pause, delayed resolution, network error recovery, cold binding, restore, rotation, teardown and metadata refresh. Device verification measured Media3 playback positions and gains. Physical speaker, Bluetooth and USB output were outside this run.
