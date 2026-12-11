<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="120" alt="Lumen Logo" />
</p>

<h1 align="center">Lumen</h1>

<p align="center">
  A modern, unified Android music player built with Jetpack Compose, Material Design 3 Expressive, and advanced audio processing for local libraries and online streaming.
</p>

<p align="center">
  <b>Hybrid Streaming | New Expressive UI | Material You | Dynamic Theming | Volume Normalization | Open Source</b>
</p>

<p align="center">
  <a href="#about-lumen"><b>About</b></a> •
  <a href="#features"><b>Features</b></a> •
  <a href="#screenshots"><b>Screenshots</b></a> •
  <a href="#tech-stack--architecture"><b>Architecture</b></a> •
  <a href="#installation"><b>Download</b></a> •
  <a href="#contributing"><b>Contributing</b></a>
</p>

<p align="center">
  <a href="https://github.com/thynomex/lumen/releases"><img src="https://shieldcn.dev/github/release/thynomex/lumen.svg?theme=dark" alt="Release" /></a>
  <a href="https://github.com/thynomex/lumen/releases"><img src="https://shieldcn.dev/github/downloads/thynomex/lumen.svg?theme=dark" alt="Downloads" /></a>
  <a href="https://github.com/thynomex/lumen/actions"><img src="https://shieldcn.dev/github/ci/thynomex/lumen.svg?theme=dark" alt="Build Status" /></a>
  <a href="https://github.com/thynomex/lumen/stargazers"><img src="https://shieldcn.dev/github/stars/thynomex/lumen.svg?theme=dark" alt="Stars" /></a>
  <a href="LICENSE"><img src="https://shieldcn.dev/github/license/thynomex/lumen.svg?theme=dark" alt="License" /></a>
</p>

<p align="center">
  <a href="https://skillicons.dev">
    <img src="https://skillicons.dev/icons?i=androidstudio,kotlin,java,gradle,materialui,git,github" alt="Tech Stack" />
  </a>
</p>

---

## About Lumen

**Lumen** is a next-generation Android audio experience designed to seamlessly unify local music collections and online streaming into a single, cohesive application. Built natively with Kotlin and Jetpack Compose, it features an adaptive user interface that dynamically extracts colors from album artwork in real time to generate custom Material Design 3 Expressive themes.

Whether playing high-fidelity offline files from internal storage or streaming directly from YouTube Music, Lumen delivers high-performance playback through AndroidX Media3 (ExoPlayer), integrated with studio-grade volume normalization, custom crossfading, multi-provider lyrics, and responsive system haptics.

---

## Features

### Hybrid Playback System
- **Local Storage Library:** High-speed storage scanner supporting MP3, FLAC, AAC, WAV, and standard Android audio formats.
- **Online Streaming & Hi-Fi Source Pool:** Built-in InnerTube API (WebRemix) and optional Spotify, Deezer, TIDAL, Qobuz, and JioSaavn integration without requiring accounts to start listening.
- **SponsorBlock for YouTube Streams:** High-performance, hash-prefix CDN lookup with LRU caching and prefetching that automatically skips non-music intros, skits, and outros with wave-integrated seekbar rendering and one-tap Undo.
- **Unified Queue Management:** Combine local audio files and online streams into a single playback queue.

### Advanced Audio Engineering
- **Real-Time Volume Normalization (LUFS):** On-the-fly gain analysis and calculation ensuring uniform loudness across offline and online tracks (Default target: -14 LUFS).
- **AutoMix & Custom Crossfade:** Smooth, beat-aware transitions, configurable gapless playback, and overlapping fades between tracks.
- **Native USB DAC & 10-Band Parametric DSP:** Bit-perfect Oboe USB output, 10-band parametric EQ with custom presets, multi-space reverb, binaural spatializer, and real-time 8D audio.

### Synchronized Lyrics & Player Canvas
- **Multi-Provider Lyrics Engine:** Automatic lyric fetching across multiple sources including YouLyPlus, LRCLIB, Paxsenix, and BetterLyrics.
- **Word-by-Word Karaoke:** High-precision TTML and LRC syllable sync rendering for line-by-line and word-by-word karaoke visualization.
- **Interactive Player Canvas:** Dynamic background visualizer and smooth canvas animations synced to audio playback.

### Premium Material Design 3 Expressive UI
- **Dynamic Color Engine:** Real-time color palette generation derived from active track artwork.
- **Modern UI Components:** Custom glassmorphism panels, spring-physics animations, fluid skeleton shimmers, and responsive layouts.
- **Appearance Customization:** Full support for pure dark (AMOLED) mode, custom accent themes, and dynamic navigation labels.

---

## Screenshots

<p align="center">
  <img src="AppScreenShot/1.png" width="30%" />
  <img src="AppScreenShot/2.png" width="30%" />
  <img src="AppScreenShot/3.png" width="30%" />
</p>
<p align="center">
  <img src="AppScreenShot/4.png" width="30%" />
  <img src="AppScreenShot/5.png" width="30%" />
  <img src="AppScreenShot/6.png" width="30%" />
</p>
<p align="center">
  <img src="AppScreenShot/7.png" width="30%" />
  <img src="AppScreenShot/8.png" width="30%" />
  <img src="AppScreenShot/9.png" width="30%" />
</p>
<p align="center">
  <img src="AppScreenShot/10.png" width="30%" />
  <img src="AppScreenShot/11.png" width="30%" />
  <img src="AppScreenShot/12.png" width="30%" />
</p>
<p align="center">
  <img src="AppScreenShot/13.png" width="30%" />
</p>

---

## Tech Stack & Architecture

| Layer | Technology |
| :--- | :--- |
| **Platform** | <img src="https://img.shields.io/badge/Android-17-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android" /> |
| **Language** | <img src="https://img.shields.io/badge/Kotlin-2.3.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" /> |
| **UI Toolkit** | <img src="https://img.shields.io/badge/Jetpack_Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Compose" /> <img src="https://img.shields.io/badge/Material_Design-3_Expressive-FF4081?style=flat-square&logo=materialdesign&logoColor=white" alt="Material Design" /> |
| **Architecture** | <img src="https://img.shields.io/badge/Pattern-MVI-18181b?style=flat-square" alt="MVI" /> Model-View-Intent Presentation Layer |
| **Media Engine** | <img src="https://img.shields.io/badge/AndroidX-Media3_(ExoPlayer)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Media3" /> |
| **Dependency Injection** | <img src="https://img.shields.io/badge/DI-Hilt-F59E0B?style=flat-square&logo=kotlin&logoColor=white" alt="Hilt" /> Hilt for Android |
| **Networking** | <img src="https://img.shields.io/badge/Networking-Retrofit-087CFA?style=flat-square&logo=square&logoColor=white" alt="Retrofit" /> Retrofit + OkHttp + Coroutines & StateFlow |
| **Data Extraction** | <img src="https://img.shields.io/badge/Extractor-NewPipe-E62117?style=flat-square&logo=youtube&logoColor=white" alt="NewPipe" /> InnerTube Models + NewPipe Extractor |
| **Build System** | <img src="https://img.shields.io/badge/Gradle-02303A?style=flat-square&logo=gradle&logoColor=white" alt="Gradle" /> <img src="https://img.shields.io/badge/Android_Studio-3DDC84?style=flat-square&logo=androidstudio&logoColor=white" alt="Android Studio" /> |

---

## Requirements

| Parameter | Minimum / Required |
| :--- | :--- |
| **Minimum SDK** | API 25 (Android 7.1 Nougat) |
| **Target SDK** | API 37 (Android 17) |
| **JDK Version** | Java Development Kit 17 |

---

## Installation

### Download Pre-Built APK
Download the latest APK release directly from GitHub:
[Download Lumen Releases](https://github.com/thynomex/lumen/releases)

### Build from Source Code
```bash
git clone https://github.com/thynomex/lumen.git
cd lumen
```
1. Open the project in Android Studio (Koala edition or newer recommended).
2. Allow Gradle sync to download dependencies and setup the workspace.
3. Select an active device or emulator and run the `app` target.

---

## In-App Auto Updater

Lumen includes an integrated update manager backed by `thynomex/lumen` GitHub Releases:
- Automatically checks GitHub Releases for new updates on launch.
- Provides one-tap direct APK download within the app.
- Seamless installation managed via Android Package Installer.

---

## Contributing

Contributions, bug reports, and feature requests are welcome:
1. Review open issues on [thynomex/lumen/issues](https://github.com/thynomex/lumen/issues).
2. Fork the project repository and create a feature branch.
3. Submit a Pull Request detailing your changes.

---

## Credits & Acknowledgements

Lumen is built upon open-source software and community projects:

- **[SpatialFlow](https://github.com/MythicalSHUB/SpatialFlow):** Upstream project by Shubham Karande that Lumen forks and builds upon.
- **[ArchiveTune 4nx3b's Fork](https://github.com/4nx3b/ArchiveTune):** Foundation for the lyrics engine, player canvas, UI animations, and lyrics providers.
- **[InnerTune](https://github.com/z-huang/InnerTune):** Foundational architecture and core player model design.
- **[OuterTune](https://github.com/OuterTune/OuterTune):** Logic and structure for InnerTube API calls and streaming metadata retrieval.
- **[PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer):** Design inspiration for the mini player layout and onboarding interface.
- **[Material Design 3](https://m3.material.io/):** Google's design system providing expressive UI components.

---
## License
This project is licensed under the Apache License 2.0 License - see the [LICENSE](LICENSE) file for details.
---

## Keywords

Lumen, Lumen Android App, Android Audio Player, Jetpack Compose Music Player, Material Design 3 Expressive, Material You Audio Player, Dynamic Color Theming, YouTube Music Streaming App, InnerTube API Client, YouTube Music Player Android, AndroidX Media3 Player, ExoPlayer Android, Open Source Spotify Alternative, Open Source YouTube Music Alternative, InnerTune Alternative, OuterTune Alternative, ViMusic Alternative, ArchiveTune, PixelPlayer, Kotlin Music Player, LUFS Normalization, ReplayGain Android, Audio Gain Calculation, Real-time Volume Normalizer, Custom Audio Crossfade, Gapless Playback, 5-Band Audio Equalizer, Bass Boost Android, Environmental Reverb, Loudness Enhancer, Word-by-Word Karaoke Lyrics, Syllable Synced Lyrics, TTML Lyrics Parser, LRC Lyrics Parser, YouLyPlus Provider, LRCLIB Lyrics, Paxsenix Lyrics, BetterLyrics Provider, Multi-Provider Lyrics Engine, Animated Player Canvas, Audio Visualizer Canvas, AMOLED Pure Black Dark Mode, Glassmorphism UI Android, Spring Physics Animations, MVI Architecture Compose, Hilt Dependency Injection, Retrofit HTTP Client, Offline Music Scanner, FLAC Lossless Player, MP3 Audio Player, AAC Audio Player, Unified Playback Queue, In-App Auto Updater, Android 17 Audio App, Open Source Android Media Player.
