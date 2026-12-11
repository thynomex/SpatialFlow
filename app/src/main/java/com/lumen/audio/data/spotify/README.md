# Spotify integration

Implemented on `v182/lane-spotify`, based on `perf/integrated-v2`.
The lane changes only its assigned Spotify source and test paths. No dependency,
build, navigation, playback service, database, or existing screen changes are required here.
The orchestrator owns navigation and host playback wiring.

## Compose entry points

All callbacks run on the ViewModel's UI scope. `SongItem.videoId` contains the
matched YouTube ID. Let the existing player resolve the stream; these components
do not create a second player or playback service.

```kotlin
@Composable
fun SpotifyExploreScreen(
    onPlaySong: (SongItem) -> Unit,
    onPlayQueue: (List<SongItem>, Int) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onSignIn: () -> Unit,
    viewModel: SpotifyViewModel = viewModel(),
)

@Composable
fun SpotifyLoginWebViewScreen(
    onBack: () -> Unit,
    viewModel: SpotifyViewModel = viewModel(),
)

@Composable
fun SpotifyPlaylistDetailScreen(
    playlistId: String,
    onPlaySong: (SongItem) -> Unit,
    onPlayQueue: (List<SongItem>, Int) -> Unit,
    onBack: () -> Unit,
    viewModel: SpotifyPlaylistViewModel = viewModel(),
)
```

Route `onSignIn` to the login screen, and route `onOpenPlaylist(id)` to detail.
The reserved ID `SpotifyPlaylistViewModel.LIKED_SONGS_ID`, equal to `liked`, opens
liked songs without treating them as a Spotify playlist API resource.
Default AndroidViewModel construction shares `SpotifyRuntime.get(application)`.
A login from a separate navigation-scoped ViewModel updates the existing Explore
screen. A logout also clears an already-open detail screen.

## ViewModel contract

`SpotifyViewModel` exposes `authState`, `accountName`, `accountAvatarUrl`,
`homeFeed`, `homeError`, `isLoadingHome`, `playlists`, `likedTracks`,
`errorMessage`, `matchingTrackId`, and `matchCacheRevision` as StateFlows.

```kotlin
fun connectWithCookies(cookieHeader: String)
fun connectWithDirectToken(bearerToken: String, expiresInSec: Long = 3600L)
fun loginWithManualToken(input: String)
fun authenticateAndLoad()
fun loadLibrary(forceRefresh: Boolean = false)
fun restoreSession()
fun refreshTokenSilently()
fun logout()
fun reload()
fun cachedMatch(track: SpotifyTrack): SongItem?
fun prefetchMatches(tracks: List<SpotifyTrack>, limit: Int = 8): Job
fun resolveAndPlayTrack(
    track: SpotifyTrack,
    queue: List<SpotifyTrack>,
    onResolved: (List<SongItem>, Int) -> Unit,
)
```

`SpotifyPlaylistViewModel` exposes `playlist`, `tracks`, `isLoading`,
`errorMessage`, `matchingTrackId`, `matchCacheRevision`, and `isMatchingQueue`.
It provides `load(playlistId: String)`, `reload()`, `clearError()`, the same cache
and prefetch methods, and:

```kotlin
fun resolveAndPlayTrack(
    track: SpotifyTrack,
    queue: List<SpotifyTrack> = tracks.value,
    onResolved: (List<SongItem>, Int) -> Unit,
)
fun playAll(
    shuffle: Boolean = false,
    onResolved: (List<SongItem>, Int) -> Unit,
)
```

A row tap resolves only the selected uncached song before invoking playback.
Its queue includes that song and already-matched entries in the supplied order.
Unmatched entries are prefetched but are not silently appended to an active
player queue. Play all and Shuffle explicitly resolve the full playlist in
bounded batches before delivering their queue, omitting failed matches.
The preparing button state remains visible during this operation.

## Authentication and protocol changes

The token store is injectable. Production uses Android Keystore AES-256-GCM,
a fresh random nonce per write, authenticated versioned data, atomic persistence,
and the application's no-backup directory. Logout deletes the Keystore alias
and stored ciphertext. Once started, logout completes durable clearing even if
the calling UI coroutine is cancelled. In-memory reads do not open files or keys.

The WebView enables the JavaScript required by Spotify, but has no JavaScript
bridge, file access, content access, mixed-content allowance, or SSL-error bypass.
Top-level navigation stays on the HTTPS Spotify account/player hosts. Use email
login or the manual sheet when another identity provider requires a separate host.
Only the `sp_dc` cookie is passed to the token exchange. The WebView is destroyed
and its root-path Spotify cookies are expired on disposal, without clearing the
unrelated YouTube cookie jar.

No private key, OAuth secret, external token worker, web-player TOTP secret, or
unverified persisted-query hash is bundled. The default transport first requests
Spotify server time, then attempts the public transport endpoint. If Spotify
requires TOTP parameters not supplied by the host, it displays the manual bearer
fallback. Raw `sp_dc`, Cookie headers, Bearer headers, and JWTs are accepted by
the manual parser. Direct tokens cannot be silently renewed without a cookie.

The host can supply verified current web-player protocol parameters without
changing HTTP endpoints or adding a dependency:

```kotlin
SpotifyRuntime.configureWebPlayer(
    totpParameters = publicTotpParametersProvider,
    homeQueryHash = currentHomeQueryHashProvider,
)
```

The provider types are `suspend () -> SpotifyTotpParameters?` and `() -> String?`.
`SpotifyTotpParameters(secret: ByteArray, version: Int)` supports the server-time
synchronized six-digit TOTP transport. Missing or changed Pathfinder parameters
fall back to Web API liked songs, user playlists, and a public playlist search
for the Focus and unwind section. No retired featured-categories endpoint is used.
Availability still depends on the supplied Spotify session's endpoint permissions.

## Performance and resource bounds

- One active token refresh per auth manager; five concurrent expiry requests share it.
- Account-keyed repository single-flight requests and stale-while-revalidate flows.
- Warm cache emissions reuse decoded values. Home/liked TTL is five minutes;
  playlist TTL is ten minutes. ETags are sent on revalidation and renewed on 304.
- Cold disk loads, encryption, parsing of repository network responses, and file
  writes run off the main thread. Disk replacement uses fsync and same-directory rename.
- Matcher LRU retains at most 1,024 key entries and 1,024 precomputed key sets.
  Matching uses normalized ISRC and title/artist/five-second-duration signatures.
- Thirty-day match TTL, atomic coalesced saves, four concurrent searches maximum,
  eight visible tracks prefetched by default, and single-flight resolution by key.
- Feed cache is bounded to 32 files and memory entries. HTTP bodies are limited to
  4 MiB, cache reads to 8 MiB, and paginated reads to 200 pages. Pagination never
  sends a bearer to a different host or resource path. Redirects are disabled.
- Repository and matcher failures are returned as Results inside shared jobs,
  preventing a failed request from cancelling sibling work or a caller-owned scope.

On the development JVM, the verified 10,000-lookup warm-cache loops averaged
62 ns for the feed cache and 250 ns for a restored match cache. Both tests remove
the on-disk file after warming and check that no disk/network path is needed.
These measurements are not Android frame-time guarantees, cold-start timings,
or proof of a universal 100x speedup over upstream. Warm lookup tests enforce
an average below 5 ms; screen rendering and network latency require device testing.

## Verification

Run with JDK 21 and the existing Android SDK:

```powershell
.\gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --max-workers=2
```

Verified 361 JVM tests passing, including 81 new Spotify tests and all 280
existing tests. Coverage includes credential parsing, transport/TOTP vectors,
refresh and logout races, HTTP cancellation/redirect protection/body limits,
GCM confidentiality/authentication/nonces, R8 annotations, malformed JSON,
pagination, fallback feeds, TTL/ETag/atomic caches, account isolation, matcher
scoring/persistence/LRU/concurrency, and both ViewModels' transitions.

Live Spotify-account behavior, Android Keystore hardware behavior, WebView visuals,
and device frame times are not verified. No adb, connected Android tests, subagents,
new libraries, or edits outside the lane were used. Navigation integration remains
with the orchestrator. Tests use only injected stores, transports, clocks, and search.

## Added files

- Data: SpotifyApiClient, SpotifyAtomicFiles, SpotifyAuthManager, SpotifyDiskCache,
  SpotifyHttp, SpotifyJson, SpotifyModels, SpotifyRepository, SpotifyRepositorySource,
  SpotifyRuntime, SpotifySessionCipher, SpotifyTokenStore, SpotifyTrackMatcher,
  and SpotifyWebTokenExchange, all as `.kt` files in this directory.
- UI: `ui/spotify/SpotifyExploreScreen.kt`, `SpotifyLoginWebViewScreen.kt`,
  and `SpotifyPlaylistDetailScreen.kt`.
- ViewModels: `viewmodel/SpotifyViewModel.kt` and `SpotifyPlaylistViewModel.kt`.
- Tests: seven `data/spotify/Spotify*Test.kt` suites and two
  `viewmodel/Spotify*Test.kt` suites. This README is the integration reference.
