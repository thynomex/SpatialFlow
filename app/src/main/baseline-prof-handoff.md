# Lane 5 release/profile handoff

Based on checkpoint 6e78cae. Measurements use AGP 9.1.1, unsigned release APKs, R8 minification and resource shrinking. No adb, emulator, device test, or startup timing was run. A 3x-10x startup improvement has not been measured.

| Artifact, bytes | Checkpoint | Lane 5 | Reduction |
| --- | ---: | ---: | ---: |
| classes.dex | 10,196,320 | 8,129,772 | |
| classes2.dex | 2,769,920 | 0, removed | |
| Total DEX | 12,966,240 | 8,129,772 | 37.30% |
| seeds.txt | 6,923,367 | 337,509 | 95.13% |
| Universal APK | 106,150,582 | 101,339,683 | 4.53% |
| google_sans_flex.ttf | 4,153,208 | 321,916 | 92.25% |

All four native ABI payloads are unchanged. Their uncompressed totals remain arm64-v8a 17,848,992; armeabi-v7a 35,450,388; x86 18,755,984; x86_64 22,870,624 bytes. Native libraries dominate the universal APK.

## Verification

The required command passed after the final code/rule changes:

~~~powershell
$env:ANDROID_HOME='C:\Users\momo\AppData\Local\Android\Sdk'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin :app:assembleRelease -x lintVitalAnalyzeRelease --console=plain
~~~

145 JVM tests passed, with zero failures, errors or skips. Android instrumentation sources compiled; device tests remain for the merge lane. R8 completed without missing-class warnings. Existing native-symbol stripping and deprecation messages are unchanged.

The lintDebug task still exits unsuccessfully for the same 86 checkpoint errors. Comparing issue ID, message and source locations produced zero new errors. Warnings changed from 141 to 216: 77 additional unused-resource warnings and two fewer dependency warnings. The staged vectors account for 76 unused resources until their callers are migrated; the removed splash makes its old layout unused.

KSP 2.3.8 with Hilt 2.59.2 and Room 2.8.4 passed a source-change rebuild after a Type.kt edit with ksp.incremental=true. KSP and Kotlin compilation completed in a 9-second Gradle build with two tasks executed and nine up-to-date. The final default verification reused both debug KSP and Kotlin outputs. No configuration-cache or heap change was made across the shared Gradle environment.

A temporary host smoke test minified the real compiled DTOs, NewPipe's JavaScript entry point, Rhino 1.8.1, Gson 2.13.1 and Jaudiotagger 3.0.1 with the AGP-bundled R8 9.1.31 and the same app/Gson rules. Both unminified and minified executions passed:

- NewPipe decipher-style string manipulation and regular expressions.
- Rhino ES6 typed arrays, ArrayBuffer.isView, lazy Continuation and JSR-223 evaluation.
- 106 reflectively constructible ID3 frame bodies, 104 copy constructors and 104 ByteBuffer/int constructors; ID3 tag/datatype copying and ASF reader registry initialization.
- Playback SongItem, five online search/speed-dial DTOs, lyrics cache, both annotated lyrics API DTOs and both playlist backup DTOs, including generic TypeToken decoding.

The actual release DEX was also inspected to verify persisted field names and Rhino class/constructor/init entry points. This host smoke check complements the Android build; release playback and device startup still need post-merge verification. Local logs and temporary smoke sources are in %TEMP%/spatialflow-lane5-audit.

## Baseline profile

app/src/main/baseline-prof.txt supplements library profiles with application/activity/Hilt startup, restored playback state, Compose slot/recomposition/layout and lazy-list paths, Material3 text/surface/icon paths, Coil and LocalArtwork request paths, and Media3 player/audio/data-source construction. The rules target named classes and methods rather than entire dependency packages. Regenerate a measured Baseline Profile on the shared device after merge.

ProfileInstaller 1.4.1 is explicit in the catalog and app dependency list. The merged manifest contains ProfileInstallerInitializer and its install receiver through the library manifest. AGP's expandReleaseArtProfileWildcards and compileReleaseArtProfile both pass; app startup, LocalArtwork, LazyList and ExoPlayer rules have concrete matches before R8 rewriting.

The final APK contains assets/dexopt/baseline.prof, 15,127 bytes, and assets/dexopt/baseline.profm, 1,701 bytes. Both decode and combine using the profgen library bundled in AGP 9.1.1. The decoded profile has 2,961 classes and 10,471 methods, including 10,246 hot methods. Its classes.dex checksum, 585787370, matches that APK entry's CRC32. Dependency profiles also existed at the checkpoint; these additions extend their coverage to app code. Packaging does not prove a measured launch-time gain or that every supported device has already AOT compiled the profile.

## Keep-rule maintenance

All app-level blanket { *; } keeps were removed. Material, Navigation, Lifecycle/ViewModel constructors, Retrofit proxies, OkHttp, Gson, Glide and FFmpegKit use their shipped consumer rules. Manifest/XML entry points and Android framework MediaStore classes require no package-wide keep.

Explicit application rules retain persisted, unannotated Gson fields without pinning their methods. SongItem covers PlaybackStateManager; OnlineSong/Album/Artist/ArtistRef/Playlist cover FileSearchResultStore and SpeedDialStore; LyricsResult covers the lyrics disk cache; PlaylistEntity and PlaylistSongEntity cover exported backups. LrcLibResponse and SyncLrcResponse retain allocation/generic type information and use Gson's @SerializedName rules. InnerTube request payloads are maps/JSON objects, and parser-only models need no reflection keep. If another lane introduces a new unannotated persisted DTO, add its fields here or annotate its serialized fields.

Jaudiotagger keeps ID3 frame-body constructors/names, tag/datatype constructors and all visibility variants of ASF reader no-arg constructors. Rhino keeps VMBridge_jdk18, Interpreter, RegExpImpl, ScriptRuntime's cached Context/ContextFactory/Function/ScriptableObject class names, lazy typed-array/Continuation init methods, the reflected external-array-length method, and the optional JSR-223 provider/print entry points. Only optional javax.script and java.beans Android absences are suppressed. NewPipe/Jsoup code otherwise shrinks normally.

## Dependency and class audit

Entire-repository scans covered Kotlin, Java, tests, manifests and XML. Liquid, viewpager2, swiperefreshlayout, navigation-fragment, navigation-ui, preference and dynamicanimation had no app/test/XML references and their direct dependency declarations and unused catalog entries were removed. Some historical references remain in gradle/project_details.md, an inactive source snapshot. Transitively required library modules may remain in the resolved graph.

SplashActivity and AnimatedMeshGradientView had zero references outside their own definitions, including in AndroidManifest.xml, and were deleted. No UI, service, InnerTube or lyrics files belonging to other lanes were edited.

Media3 OkHttp is already wired as libs.media3.datasource.okhttp at 1.10.1. The release graph resolves all Media3 modules to 1.10.1 and OkHttp to the checkpoint's 5.3.2, without duplicate classes or unresolved dependencies. The service lane can use OkHttpDataSource.Factory after merge without changing the catalog.

## Font

FontTools 4.63.0 pinned only unused opsz=18, wdth=100, GRAD=0 and slnt=0 axes at the original defaults. The complete wght 1..1000 and ROND 0..100 ranges remain, as do all 682 glyphs, 535 Unicode mappings and font license metadata. The file shrank by 3,831,292 bytes. Outline/advance comparisons across all glyphs at eight weights and three roundness values checked 16,368 instances; maximum difference was 0.5 units on a 2,000-unit em from instancing rounding. No character/script subset was applied.

Type.kt keeps both FontFamily instances cached at top level and loads the TTF resource directly. This removes the Compose path through the View font-family XML and its fixed ROND override. Rounded UI and non-rounded lyrics keep their explicit axes. View styles retain the existing google_flex.xml wrapper. Font load-time change was not measured on a device.

Reproduce the partial instancing from the checkpoint font using fontTools.varLib.instancer.instantiateVariableFont(font, {"opsz": 18, "wdth": 100, "GRAD": 0, "slnt": 0}, inplace=True), then save the result.

## Optional ABI APKs

Default debug/release and connected-test build configuration remains universal. Opt in only for a release packaging invocation:

~~~powershell
.\gradlew.bat :app:assembleRelease '-PreleaseAbiSplits=true' -x lintVitalAnalyzeRelease --console=plain
~~~

The tested opt-in build produced these APK sizes and retained both profile assets in every APK:

| APK ABI | Bytes |
| --- | ---: |
| arm64-v8a | 23,874,898 |
| armeabi-v7a | 41,610,014 |
| universal | 101,339,683 |
| x86 | 24,794,472 |
| x86_64 | 28,902,889 |

The property defaults to false. It enables the Android ABI-splits DSL for that invocation, so omit it when building debug or connected tests. Split APKs share the app version code and serve as per-device sideload artifacts. Use an App Bundle for store distribution. Running the default required verification afterwards produced output metadata with only app-release-unsigned.apk.

## Post-merge Glide and icon removal

Glide and material-icons-extended remain present because the checkpoint still imports them. After all lanes are merged:

1. Replace every Compose icon call with the corresponding staged drawable and painterResource, preserving contentDescription, tint and size. The automirrored resources preserve RTL mirroring; unmirrored imports have separate resources.
2. Search all app/src Kotlin/Java/XML/tests for androidx.compose.material.icons and com.bumptech.glide. Remove the extended-icons and Glide dependency/catalog entries only once their imports and fully qualified calls are zero. Also check any Glide module/XML references. Preserve any core-icon dependency if an unmigrated core icon remains.
3. Run the same debug/unit/Android-test-compile/release checks and compare lint errors again. Rebuild the measured device profile and run release startup, scroll, playback/decipher, lyrics, restore-state and tag-writing checks after merge.

The checkpoint contains 76 distinct imported icon variants, 45 from extended and 31 from core. All 76 are staged to allow a complete migration, exceeding the original estimate of 25-30. Paths were converted directly from AndroidX 1.7.8 sources under Apache-2.0, preserving geometry, fill alpha and auto-mirroring. The 61,975 bytes of static vector source are all removed from the release APK by resource shrinking until callers use them. UI call sites are unchanged in this lane.

Exact mapping below. Prefix each source suffix with androidx.compose.material.icons. and each drawable name with R.drawable.:

| Compose import suffix | Drawable | Artifact |
| --- | --- | --- |
| automirrored.filled.ArrowBack | ic_material_automirrored_filled_arrow_back | core |
| automirrored.filled.Login | ic_material_automirrored_filled_login | extended |
| automirrored.filled.PlaylistAdd | ic_material_automirrored_filled_playlist_add | extended |
| automirrored.filled.PlaylistPlay | ic_material_automirrored_filled_playlist_play | extended |
| automirrored.filled.QueueMusic | ic_material_automirrored_filled_queue_music | extended |
| filled.AccountCircle | ic_material_filled_account_circle | core |
| filled.Add | ic_material_filled_add | core |
| filled.Album | ic_material_filled_album | extended |
| filled.ArrowBack | ic_material_filled_arrow_back | core |
| filled.ArrowForward | ic_material_filled_arrow_forward | core |
| filled.BarChart | ic_material_filled_bar_chart | extended |
| filled.Block | ic_material_filled_block | extended |
| filled.Check | ic_material_filled_check | core |
| filled.CheckCircle | ic_material_filled_check_circle | core |
| filled.ChevronRight | ic_material_filled_chevron_right | extended |
| filled.Clear | ic_material_filled_clear | core |
| filled.Close | ic_material_filled_close | core |
| filled.CloudSync | ic_material_filled_cloud_sync | extended |
| filled.DarkMode | ic_material_filled_dark_mode | extended |
| filled.DateRange | ic_material_filled_date_range | core |
| filled.Delete | ic_material_filled_delete | core |
| filled.DeleteOutline | ic_material_filled_delete_outline | extended |
| filled.Done | ic_material_filled_done | core |
| filled.Download | ic_material_filled_download | extended |
| filled.Edit | ic_material_filled_edit | core |
| filled.Face | ic_material_filled_face | core |
| filled.Favorite | ic_material_filled_favorite | core |
| filled.FavoriteBorder | ic_material_filled_favorite_border | core |
| filled.Groups | ic_material_filled_groups | extended |
| filled.Headset | ic_material_filled_headset | extended |
| filled.History | ic_material_filled_history | extended |
| filled.Home | ic_material_filled_home | core |
| filled.Info | ic_material_filled_info | core |
| filled.LibraryMusic | ic_material_filled_library_music | extended |
| filled.LightMode | ic_material_filled_light_mode | extended |
| filled.Menu | ic_material_filled_menu | core |
| filled.Mic | ic_material_filled_mic | extended |
| filled.MoreVert | ic_material_filled_more_vert | core |
| filled.MusicNote | ic_material_filled_music_note | extended |
| filled.NightsStay | ic_material_filled_nights_stay | extended |
| filled.Notifications | ic_material_filled_notifications | core |
| filled.Pause | ic_material_filled_pause | extended |
| filled.Person | ic_material_filled_person | core |
| filled.PersonOutline | ic_material_filled_person_outline | extended |
| filled.PlayArrow | ic_material_filled_play_arrow | core |
| filled.PlaylistAdd | ic_material_filled_playlist_add | extended |
| filled.PlaylistPlay | ic_material_filled_playlist_play | extended |
| filled.Podcasts | ic_material_filled_podcasts | extended |
| filled.PowerSettingsNew | ic_material_filled_power_settings_new | extended |
| filled.PushPin | ic_material_filled_push_pin | extended |
| filled.Radio | ic_material_filled_radio | extended |
| filled.Refresh | ic_material_filled_refresh | core |
| filled.Search | ic_material_filled_search | core |
| filled.Settings | ic_material_filled_settings | core |
| filled.Share | ic_material_filled_share | core |
| filled.Shuffle | ic_material_filled_shuffle | extended |
| filled.SkipNext | ic_material_filled_skip_next | extended |
| filled.Stop | ic_material_filled_stop | extended |
| filled.ThumbUp | ic_material_filled_thumb_up | core |
| filled.ThumbUpOffAlt | ic_material_filled_thumb_up_off_alt | extended |
| filled.Timer | ic_material_filled_timer | extended |
| filled.VpnKey | ic_material_filled_vpn_key | extended |
| filled.Warning | ic_material_filled_warning | core |
| filled.WbSunny | ic_material_filled_wb_sunny | extended |
| rounded.AccountCircle | ic_material_rounded_account_circle | core |
| rounded.BugReport | ic_material_rounded_bug_report | extended |
| rounded.ContentCopy | ic_material_rounded_content_copy | extended |
| rounded.Description | ic_material_rounded_description | extended |
| rounded.Info | ic_material_rounded_info | core |
| rounded.LibraryMusic | ic_material_rounded_library_music | extended |
| rounded.OpenInNew | ic_material_rounded_open_in_new | extended |
| rounded.Palette | ic_material_rounded_palette | extended |
| rounded.PlayCircle | ic_material_rounded_play_circle | extended |
| rounded.SettingsBackupRestore | ic_material_rounded_settings_backup_restore | extended |
| rounded.Update | ic_material_rounded_update | extended |
| rounded.Vibration | ic_material_rounded_vibration | extended |
