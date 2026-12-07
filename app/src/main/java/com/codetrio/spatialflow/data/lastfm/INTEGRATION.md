# Last.fm and recap integration

## Plan

- [x] Inspect database, shared HTTP client, ViewModel conventions and recap SQL.
- [x] Implement Room queue, migration and encrypted user-owned credentials.
- [x] Implement signed API, tolerant parsing, batch acknowledgement and retries.
- [x] Implement cache, ViewModel, Last.fm UI and SQL-backed recap stories.
- [x] Run required JVM build/tests, review security and audit owned paths.
- [x] Prepare the verified change on `v182/lane-lastfm-recap` and record integration hooks.

## Decisions

The brief is the approved design. All changes stay inside its ownership list.
Work runs in one agent thread following the user's concurrency constraint.
`ExploreViewModel` uses `AndroidViewModel`, so Last.fm follows that convention.
Secrets use injectable Android Keystore AES-256-GCM and atomic no-backup storage.
Account changes clear accountless pending rows before activating another account.
Reauthentication to the same account preserves its queue.
Remote error strings never reach logs, disk errors, or UI.
The source manifest lacks `ACCESS_NETWORK_STATE`, but the debug merged manifest
contains it through an existing dependency. No manifest edit is needed in this build.
Existing recap queries are all-time only and omit per-song duration and diversity.
Use those queries for all-time summaries, and bounded SQL aggregate queries for
period filtering and additional metrics. Never load history rows into Kotlin.
Performance targets are design goals, not measured speedup claims.

## Validation

On December 7, 2026, this command passed with 353 tests, no failures, and no skips:

```text
./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --max-workers=2
```

The local command used the installed Gradle-managed JetBrains JDK 21 and Android
SDK through process-local `JAVA_HOME` and `ANDROID_HOME`. No build file changed.

New test counts:

| Suite | Tests |
| --- | ---: |
| LastFmSignerTest | 6 |
| LastFmJsonParserTest | 13 |
| LastFmApiClientTest | 8 |
| LastFmScrobbleEngineTest | 24 |
| LastFmStorageTest | 10 |
| LastFmHttpCancellationTest | 3 |
| RecapStoryModelTest | 9 |
| New total | 73 |
| Existing total | 280 |

The generated Room table and index match `MIGRATION_4_5`. Both previous migration
blocks compare unchanged against HEAD. Ownership and whitespace checks pass.
No WorkManager, security-crypto, private API credentials, or Kotlin history scans
were introduced. No device commands or instrumentation tests ran.

Security review fixes include response-body cancellation, a 2 MB response limit,
redirect rejection, encrypted storage authentication failures, stale profile
responses during account changes, serial queue flushes, same-account queue
preservation, and coalescing rapid love/unlove changes.

## PlayerSharedViewModel hooks

Use the application singleton, not a screen-owned engine:

```kotlin
val engine = LastFmRepository.getInstance(application).engine
engine.onTrackStarted(trackKey, title, artist, album, durationMs)
engine.onPlaybackTick(trackKey, playedDeltaMs, totalDurationMs)
engine.onTrackLovedChanged(title, artist, loved)
engine.onTrackStopped()
```

Call `onTrackStarted` once per actual play, including repeats of the same track,
not on every metadata emission. Pass only actively played deltas to ticks. Do not
pass the seek position or wall-clock time spent paused or buffering. The engine
also clamps deltas to elapsed monotonic time. `onTrackStopped` discards the active
playback tracker but does not discard queued scrobbles.

The callback flushes on an allowed default network. A Wi-Fi-only queue stays
offline on cellular and unvalidated/captive networks. Transient failures use one
delayed retry coroutine, not a polling service. Attempts survive process death;
rows reaching eight attempts are pruned. Now Playing is debounced by 750 ms.
Love/unlove writes respect Wi-Fi-only and sync settings; failed offline changes
show an error and are not persisted as scrobbles. Reapply the favorite change when
connected. Lists load up to 50 recent, loved, or top tracks per selected period.

## SettingsFragment hook

Navigate to `LastFmScreen(onBack = ...)`. The default ViewModel comes from the
standard AndroidViewModel factory. It exposes every StateFlow and action listed
in the brief. API keys and shared secrets belong to the user and can be created at
`https://www.last.fm/api/account/create`.

Passwords are transient, sent in signed HTTPS form POSTs, and never saved.
Secret entry dialogs request `FLAG_SECURE`; secret inputs are not saved-instance
state. API credentials and session keys use AES-256-GCM with randomized IVs and
authenticated version context. Their atomic encrypted file lives under
`noBackupFilesDir`. The public profile cache contains no authentication material.

Web auth opens the Last.fm consent page with a Last.fm-hosted callback. Copy the
token query parameter from the redirected URL into the app. No deep-link manifest
registration is assumed. Direct session login verifies signed `user.getInfo`
without trusting a caller-supplied username.

## HistoryScreen hook

```kotlin
RecapStoriesScreen(
    onClose = closeRecap,
    onSharePng = sharePngBytes,
    initialPeriod = RecapPeriod.MONTH
)
```

`onSharePng` receives PNG bytes on the UI coroutine after background bitmap
rendering and compression. The integrating UI can write those bytes on IO to a
temporary cache file and share an `image/png` content URI using the existing
`${applicationId}.fileprovider` provider and `FLAG_GRANT_READ_URI_PERMISSION`.
Never share a `file://` URI. Use `RecapStoryViewer` directly for preloaded slides.

`RecapStorySource` observes Room invalidations. All Time consumes the exact four
existing PlaylistDao aggregates. The period-aware queries preserve their SQL
ordering and bounded results. Two extra SQL aggregates provide distinct-track
count and actual per-track listening duration. The protected DAO is unchanged.
Seven and 30 days are rolling elapsed windows. This Year starts at local midnight
on January 1. Slides are immutable copies; no history events are materialized.

The timer reads progress in Canvas draw only. Hold pauses without advancing on
release, explicit controls support navigation/pause, and lifecycle backgrounding
stops time accumulation. Artwork palettes are sampled at 128 pixels off-main.

## Added and edited files

Only existing files edited:

- `data/db/MusicDatabase.kt`
- `di/DatabaseModule.kt`

Files added under `app/src/main/java/com/codetrio/spatialflow/`:

- `data/db/PendingScrobbleEntity.kt`, `data/db/PendingScrobbleDao.kt`
- `data/lastfm/LastFmSigner.kt`, `LastFmModels.kt`, `LastFmJsonParser.kt`
- `data/lastfm/LastFmGateway.kt`, `LastFmApiClient.kt`
- `data/lastfm/LastFmCredentialStore.kt`, `LastFmNetworkMonitor.kt`
- `data/lastfm/LastFmScrobbleEngine.kt`, `LastFmCache.kt`, `LastFmRepository.kt`
- `data/lastfm/INTEGRATION.md`
- `viewmodel/LastFmViewModel.kt`
- `ui/lastfm/LastFmScreen.kt`
- `ui/recap/RecapStoryModel.kt`, `RecapStorySource.kt`, `RecapStoryCards.kt`
- `ui/recap/RecapStoriesScreen.kt`, `RecapShareRenderer.kt`

Tests added under `app/src/test/java/com/codetrio/spatialflow/`:

- `data/lastfm/LastFmSignerTest.kt`, `LastFmJsonParserTest.kt`
- `data/lastfm/LastFmApiClientTest.kt`, `LastFmScrobbleEngineTest.kt`
- `data/lastfm/LastFmStorageTest.kt`, `LastFmHttpCancellationTest.kt`
- `data/lastfm/LastFmTestFakes.kt`
- `ui/recap/RecapStoryModelTest.kt`

## Integration-owned and unverified work

The integrating lane owns playback/favorite hooks, navigation, and PNG intent
dispatch. These protected files remain unchanged. Live Last.fm login, hardware
Keystore, UI gestures, and bitmap rendering were not device-tested. JVM tests use
injected storage/ciphers and fake HTTP transports. No speedup benchmark was run;
sub-5ms cold disk loading and a 100x end-to-end gain are not claimed.
