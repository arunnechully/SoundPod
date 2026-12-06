<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon_round.webp" width="84" alt="SoundPod">
</p>

<h1 align="center">SoundPod</h1>

<p align="center">
  A clean, ad-free YouTube Music &amp; local audio player for Android, crafted with Jetpack Compose.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat&logo=android&logoColor=white" alt="Android 7.0+">
  <a href="https://spdx.org/licenses/GPL-3.0-only.html"><img src="https://img.shields.io/badge/License-GPL--3.0--only-2563EB?style=flat" alt="License"></a>
  <a href="https://crowdin.com/project/soundpod"><img src="https://badges.crowdin.net/soundpod/localized.svg" alt="Crowdin"></a>
  <a href="https://github.com/arunnechully/SoundPod/releases"><img src="https://img.shields.io/github/downloads/arunnechully/SoundPod/total?style=flat&color=16A34A" alt="Downloads"></a>
  <img src="https://img.shields.io/github/last-commit/arunnechully/SoundPod?style=flat&color=4F46E5" alt="Last Commit">
</p>

<p align="center">
  <a href="#preview">Preview</a> •
  <a href="#highlights">Highlights</a> •
  <a href="#releases--builds">Releases &amp; Builds</a> •
  <a href="#under-the-hood">Under the Hood</a> •
  <a href="#community--credits">Community &amp; Credits</a>
</p>

---

## Preview

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/Home.png" width="30%" alt="Home">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/Player.png" width="30%" alt="Player">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/Search.png" width="30%" alt="Search">
</p>

<details>
<summary>More screenshots (Queue, Artist, Album)</summary>
<br>
<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/Queue.png" width="30%" alt="Queue">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/Artist.png" width="30%" alt="Artist">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/Album.png" width="30%" alt="Album">
</p>
</details>

---

## Highlights

### Playback & Audio
- **Stream + Local Together** — Play YouTube Music tracks and device audio files from one library.
- **Audio Tuning** — Playback speed & pitch sliders, skip silence, and volume normalization.
- **Queue & Sleep Timer** — Persistent queue across restarts, countdown or "stop after current track" timer, and Bluetooth/headset resume.
- **Everywhere You Listen** — Background playback, Android Auto support, Glance home screen widget, and deep-link opening for YouTube links.

### Library, Lyrics & Offline
- **Synced Lyrics** — Fetch, follow, and edit time-synced lyrics directly in the player.
- **Offline & Smart Cache** — Save tracks for offline listening or auto-cache playback with configurable audio and artwork limits.
- **Smart Discovery** — Search tracks, albums, artists, and playlists via Innertube & NewPipeExtractor; customize Quick Picks by history or genre; hide unwanted tracks with a blacklist.

### Appearance & Control
- **Your Style** — Material 3 light/dark/system themes, custom accent colors, adaptive themed app icons, and selectable player/home/progress bar styles.
- **Animated Backgrounds** — Cross-fading album art colors or Lottie animations behind the player.
- **Data Ownership** — Scheduled automatic database backups (daily, weekly, or monthly) to any folder, one-tap restore, and on-demand session log export for bug reports.

---

## Releases & Builds

| Track | Package ID | Updates | Version &amp; Date | CI Status |
| :--- | :--- | :--- | :--- | :--- |
| **F-Droid** | `com.github.soundpod` | Managed by F-Droid | [![F-Droid](https://img.shields.io/f-droid/v/com.github.soundpod?style=flat&logo=f-droid&label=F-Droid&color=1976d2)](https://f-droid.org/packages/com.github.soundpod/) | Reproducible build |
| **GitHub Stable** | `com.github.soundpod` | In-app (`Stable` / `Beta`) | [![Stable](https://img.shields.io/github/v/release/arunnechully/SoundPod?style=flat&label=version&color=2ea44f)](https://github.com/arunnechully/SoundPod/releases/latest) [![Date](https://img.shields.io/github/release-date/arunnechully/SoundPod?style=flat&label=released&color=3b82f6)](https://github.com/arunnechully/SoundPod/releases/latest) | [![Stable CI](https://img.shields.io/github/actions/workflow/status/arunnechully/SoundPod/release-apk.yml?style=flat&label=build)](https://github.com/arunnechully/SoundPod/actions/workflows/release-apk.yml) |
| **GitHub Nightly** | `com.github.soundpod.nightly` | Daily builds from `main` | [![Nightly](https://img.shields.io/github/v/release/arunnechully/SoundPod?include_prereleases&sort=date&style=flat&label=version&color=fb8500)](https://github.com/arunnechully/SoundPod/releases) [![Built](https://img.shields.io/github/release-date-pre/arunnechully/SoundPod?style=flat&label=built&color=fb8500)](https://github.com/arunnechully/SoundPod/releases) | [![Nightly CI](https://img.shields.io/github/actions/workflow/status/arunnechully/SoundPod/build-apk.yml?style=flat&label=build)](https://github.com/arunnechully/SoundPod/actions/workflows/build-apk.yml) |

<p>
  <a href="https://f-droid.org/packages/com.github.soundpod/"><img src="https://img.shields.io/badge/Get_it_on-F--Droid-1976D2?style=for-the-badge&logo=f-droid&logoColor=white" alt="Get it on F-Droid"></a>
  <a href="https://github.com/arunnechully/SoundPod/releases/latest"><img src="https://img.shields.io/badge/Download_Stable-GitHub-2EA44F?style=for-the-badge&logo=github&logoColor=white" alt="Download Stable on GitHub"></a>
  <a href="https://github.com/arunnechully/SoundPod/releases"><img src="https://img.shields.io/badge/Download_Nightly-GitHub-FB8500?style=for-the-badge&logo=github&logoColor=white" alt="Download Nightly on GitHub"></a>
</p>

> [!NOTE]
> Nightly builds use a `.nightly` package suffix so they install side-by-side with Stable without touching your existing library. On `github` builds, you can switch between `Stable`, `Beta`, and `Nightly` channels in **Settings → About → Update channel**.

---

## Under the Hood

| Layer | Technologies |
| :--- | :--- |
| **UI** | Kotlin, Jetpack Compose, Material 3, Jetpack Glance, Lottie |
| **Media & Network** | AndroidX Media3 (ExoPlayer &amp; MediaSession), Innertube, NewPipeExtractor, Ktor, Coil 3 |
| **Persistence & Jobs** | Room, Preferences DataStore, WorkManager |

---

## Community & Credits

* **Current Translations:** English, German, Spanish, French, Italian, Portuguese, and Turkish — contribute or request new languages on [Crowdin](https://crowdin.com/project/soundpod).
* **Issues & Ideas:** Report bugs or request features on [GitHub Issues](https://github.com/arunnechully/SoundPod/issues).
* **Open-Source Inspiration:** Built with ideas and foundations from [NewPipe](https://github.com/TeamNewPipe/NewPipe), [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), [ViMusic](https://github.com/vfsfitvnm/ViMusic), [ViTune](https://github.com/25huizengek1/ViTune), [RiMusic](https://github.com/fast4x/RiMusic), [InnerTune](https://github.com/z-huang/InnerTune), [OuterTune](https://github.com/OuterTune/OuterTune), [music-you](https://github.com/DanielSevillano/music-you), and [Symphony](https://github.com/zyrouge/symphony).
* **Design & Assets:** UI inspired by Samsung Music; icons from [SVG Repo](https://www.svgrepo.com/); animations from the Lottie community.

---

<sub>SoundPod is licensed under <a href="https://spdx.org/licenses/GPL-3.0-only.html">GPL-3.0-only</a>. This is an independent open-source project and is not affiliated with, endorsed by, or sponsored by Google LLC or YouTube. YouTube, YouTube Music, and Android are registered trademarks of Google LLC; all trademarks, service marks, and copyrights belong to their respective owners.</sub>
