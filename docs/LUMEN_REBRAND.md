# Lumen branding and upgrade compatibility

The Android namespace and application ID are `com.lumen.audio`. Application code,
tests, Compose themes, widget rendering, and the native `lumen_audio` library use
Lumen names. New downloads go to the Lumen folder, new automatic backups use
`lumen_backup_`, and music links accept `lumen://`.

Some identifiers retain their original spelling because existing installations
or deployed services depend on them:

- Launcher, main-activity, and external-player aliases plus three forwarding
  widget receivers retain their Android component names so pinned icons,
  preferred intent handlers, and placed widgets survive an upgrade. Their
  labels and implementations use Lumen.
- Preference files, Room database names, encryption aliases, audio cache keys,
  notification channel IDs, and the periodic update job name remain stable.
  The scheduler updates the saved worker class to the Lumen namespace.
- Existing `spatialflow://` links, backup filenames, and downloaded folders
  remain readable alongside the new Lumen forms.
- GitHub, Telegram, sharing, gateway, supporter, and live-presence addresses
  continue to point to the existing deployed services.
- Historical APK audits and raw performance results retain original package
  names and artifact details as evidence of what was measured.

Performance and review notes are grouped under [reports](reports/); plans are
under [plans](plans/). Generated Kotlin state and build outputs are ignored.

Validation commands:

```powershell
./gradlew clean :app:testDebugUnitTest :app:assembleRelease
./gradlew :app:compileDebugAndroidTestJavaWithJavac
```

A clean build is needed after switching namespaces to remove generated Hilt
classes from the previous namespace. Running Android instrumentation tests also
requires a connected device or emulator.
