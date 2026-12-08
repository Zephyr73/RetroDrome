<div align="center">
  <img src="app/src/main/ic_launcher-web.png" height="128" alt="RetroDrome icon">
  <h1>RetroDrome</h1>
  <p>A clean, degoogled Android music player built as modular patches on top of Retro Music Player, adding native Navidrome / Subsonic integration and smart lyrics with Hepburn Romaji support.</p>
</div>

<p align="center">
  <a href="https://github.com/Zephyr73/RetroDrome/actions/workflows/android.yml" style="text-decoration:none" aria-label="Android CI">
    <img src="https://github.com/Zephyr73/RetroDrome/actions/workflows/android.yml/badge.svg?branch=dev" alt="Android CI">
  </a>
  <a href="https://github.com/Zephyr73/RetroDrome/actions/workflows/upstream-sync-and-build.yml" style="text-decoration:none" aria-label="Upstream Sync">
    <img src="https://github.com/Zephyr73/RetroDrome/actions/workflows/upstream-sync-and-build.yml/badge.svg" alt="Upstream Sync">
  </a>
  <a href="https://github.com/Zephyr73/RetroDrome/releases" style="text-decoration:none" aria-label="Latest Release">
    <img src="https://img.shields.io/github/v/release/Zephyr73/RetroDrome?label=Release" alt="Latest Release">
  </a>
  <a href="https://github.com/Zephyr73/RetroDrome" style="text-decoration:none" aria-label="API 24+">
    <img src="https://img.shields.io/badge/API-24%2B-brightgreen.svg" alt="API 24+">
  </a>
  <a href="https://github.com/Zephyr73/RetroDrome/blob/dev/LICENSE.md" style="text-decoration:none" aria-label="License: GPL v3">
    <img src="https://img.shields.io/badge/License-GPL%20v3-blue.svg" alt="License GPL v3">
  </a>
  <a href="https://github.com/Zephyr73/RetroDrome/releases" style="text-decoration:none" aria-label="Pure F-Droid Build">
    <img src="https://img.shields.io/badge/Build-Pure%20F--Droid-2088FF.svg" alt="Pure F-Droid Build">
  </a>
</p>

___

## Key Changes Over Upstream

- **Pure Degoogled F-Droid Build**: Removes Google Play Services, Google Cast, Play Billing, Play Core Review, Firebase/GMS manifest entries, and proprietary store dependencies. Built solely from the `fdroid` flavor with no telemetry.
- **Unified Local + Navidrome Catalog**: Merges local MediaStore tracks and remote Navidrome/Subsonic libraries into a single Room index with normalized artist/album keys so songs from the same album never split across sources, album/artist cover art loads reliably with stable Glide cache keys, and search queries match both sources seamlessly.
- **Deduplicated Lyrics & Multi-Library Picker**: Auto-fetches lyrics from Navidrome, LRCLIB, and NetEase with strict title/artist/duration scoring and content deduplication; users can search supported libraries, switch sources, adjust sync offsets, and reset back to automatic resolution at any time.
- **Proper Japanese Romaji Support**: Uses Kuromoji morphological analysis and WanaKana Hepburn conversion for natural grammatical spacing, particle readings (`は -> wa`, `へ -> e`), sokuon doubling, and instant native-to-Romaji toggling for Japanese tracks.
- **Automated Upstream Sync & Patch Pipeline**: Modular diffs stored in `patches/` can be applied on top of upstream Retro Music Player releases automatically via GitHub Actions or local sync scripts.

___

## Screenshots

### App Themes
| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpg" width="200"/> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.jpg" width="200"/> | <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.jpg" width="200"/> |
|:---:|:---:|:---:|
| Clearly white | Kinda dark | Just black (AMOLED) |

### Library & Navigation
| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpg" width="200"/>| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.jpg" width="200"/>| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.jpg" width="200"/>| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.jpg" width="200"/>| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.jpg" width="200"/>|
|:---:|:---:|:---:|:---:|:---:|
| Home | Songs | Albums | Artists | Settings |

### Synced Lyrics
| <img src="screenshots/synced_over_light.jpg" width="200"/>| <img src="screenshots/synced_over_dark.jpg" width="200"/>| <img src="screenshots/synced_over_black.jpg" width="200"/>|
|:---:|:---:|:---:|
| Synced Light | Synced Dark | Synced Black |

### 10+ Now Playing Themes
| <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.jpg" width="200"/> | <img src="screenshots/fit.jpg" width="200"/> | <img src="screenshots/flat.jpg" width="200"/> | <img src="screenshots/color.jpg" width="200"/> | <img src="screenshots/material.jpg" width="200"/> |
|:---:|:---:|:---:|:---:|:---:|
| Normal | Fit | Flat | Color | Material |

| <img src="screenshots/classic.jpg" width="200"/> | <img src="screenshots/adaptive.jpg" width="200"/> | <img src="screenshots/blur.jpg" width="200"/> | <img src="screenshots/tiny.jpg" width="200"/> | <img src="screenshots/peek.jpg" width="200"/> |
|:---:|:---:|:---:|:---:|:---:|
| Classic | Adaptive | Blur | Tiny | Peek |

___

## Features Overview

- **Unified Library**: Browse local files and Navidrome/Subsonic streams side by side in Songs, Albums, Artists, Album Artists, Genres, Search, and Playlists.
- **Navidrome Integration**: Full album pagination, Subsonic cover art caching with optional self-signed SSL support, embedded server credentials handling, and automatic fallback for offline local playback.
- **Smart Lyrics**: Synced LRC and plain lyrics resolution across local `.lrc` sidecars, embedded tags, Navidrome structured lyrics, LRCLIB, and NetEase, with per-song user overrides and persistent sync offsets.
- **Kuromoji + WanaKana Romaji**: Accurate Hepburn Romanization for Japanese tracks with persistent preference and instant toolbar toggling.
- **Playback & UI Customization**: Material You theming (White, Dark, AMOLED Black), 10+ Now Playing styles, gapless playback, Crossfade, Sleep Timer, Folder browser, Tag editor, and Android Auto compatibility.

___

## Building From Source

Requires JDK 21 and the Android SDK (API 36).

```bash
git clone https://github.com/Zephyr73/RetroDrome.git
cd RetroDrome
./gradlew :app:assembleFdroidRelease
```

To verify unit tests and lint checks:

```bash
./gradlew testFdroidDebugUnitTest lint
```

Prebuilt signed or release APKs are published on [GitHub Releases](https://github.com/Zephyr73/RetroDrome/releases).

___

## Patch Architecture & Upstream Sync

RetroDrome keeps its changes organized as sequential patch files inside `patches/`. Upstream documentation and CI workflows live only on the fork branch (`dev`) so source patches apply cleanly onto upstream Retro Music Player updates.

- Apply all patches cleanly against an upstream base tree:
  ```bash
  ./scripts/apply-patches.sh
  ```
- Re-export clean patches from your feature commits:
  ```bash
  ./scripts/export-patches.sh
  ```
- Test compatibility and rebase onto an upstream release tag or branch:
  ```bash
  ./scripts/sync-upstream.sh v7.0.4 --rebase
  ```

PowerShell equivalents (`*.ps1`) are provided in `scripts/` for Windows hosts.

___

## Credits

- **RetroDrome & Patches**: Maintained by [Zephyr (Zephyr73)](https://github.com/Zephyr73/RetroDrome).
- **Upstream Base**: Built on top of [Retro Music Player](https://github.com/RetroMusicPlayer/RetroMusicPlayer) by Hemanth Savarla and contributors.

## License

RetroDrome is licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE.md](LICENSE.md) for details.
