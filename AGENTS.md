# AGENTS.md

Guidance for coding agents and AI harnesses working in this repository.

## Project Overview

- **RetroDrome** (`Zephyr73/RetroDrome`) is a patch-maintained, degoogled fork of [Retro Music Player](https://github.com/RetroMusicPlayer/RetroMusicPlayer).
- This is an Android XML + Fragments + ViewBinding + Material Components music player (not Jetpack Compose).
- Work from the repository root using the checked-in Gradle wrapper.
- Main modules are `:app` and `:appthemehelper`.
- Only the `fdroid` product flavor exists (`app/src/normal` has been removed). Do not introduce Google Play Services, Cast, Play Billing, GMS manifest metadata, or telemetry dependencies.

## Deterministic Versioning Protocol (Important for AI Harnesses)

All version metadata comes from a single source of truth: **`version.properties`** at the repository root:

```properties
retrodromeMajor=1
retrodromeMinor=0
retrodromePatch=1
upstreamRetroVersion=7.0.3
```

`app/build.gradle.kts` reads `version.properties` and computes:
- `versionCode = 1_000_000 + (retrodromeMajor * 10_000) + (retrodromeMinor * 100) + retrodromePatch`
- `versionName = "$retrodromeMajor.$retrodromeMinor.$retrodromePatch (based on $upstreamRetroVersion)"`
- `BuildConfig.RETRODROME_VERSION` and `BuildConfig.UPSTREAM_RETRO_VERSION`

Rules for AI harnesses:
1. Never hardcode version numbers or `versionCode` in `app/build.gradle.kts`, XML, docs, or Kotlin files.
2. Always update `version.properties` when bumping a version or syncing an upstream release:
   - Bugfix / patch tweak / upstream rebase: increment `retrodromePatch` (and update `upstreamRetroVersion` when rebasing).
   - Feature release: increment `retrodromeMinor`, reset `retrodromePatch=0`.
   - Breaking/major release: increment `retrodromeMajor`, reset `retrodromeMinor=0`, `retrodromePatch=0`.
3. Only tag releases (`v<Major>.<Minor>.<Patch>`) matching `version.properties` — `.github/workflows/release.yml` enforces exact equality.

## Build And Verification

- Use Java 21.
- Standard checks before committing or exporting patches:
  - `./gradlew testFdroidDebugUnitTest`
  - `./gradlew lint`
  - `./gradlew :app:assembleFdroidRelease`
- Faster local debug loop:
  - `./gradlew :app:assembleFdroidDebug`

## Architecture & Patch Boundaries

- **Keep changes simple, focused, and patch-clean**: RetroDrome maintains clear layered commits (`degoogle`, `navidrome-catalog`, `lyrics-romaji`, `about-dual-credits`) on top of `upstream/dev`.
- **Dependency Injection**: `MainModule.kt` wires Retrofit services (`LrclibService`, `NeteaseService`), Room DBs (`RetroDatabase`, `MusicCatalogDatabase` v2, `LyricsCacheDatabase` v7), `LyricsRepository`, `MusicCatalogSyncEngine`, and ViewModels.
- **Navidrome & Unified Catalog**:
  - `MusicCatalogDatabase` (`UnifiedSongEntity`, `UnifiedAlbumEntity`, `UnifiedArtistEntity`, `UnifiedMusicDao`) merges local MediaStore and Subsonic server data using `CatalogKeyNormalizer` so tracks/albums never split across sources.
  - Artwork uses `SubsonicCoverArt` + `SubsonicCoverArtLoader` registered in `RetroMusicGlideModule` with deterministic cache keys and optional self-signed SSL via `SubsonicClientFactory`.
  - Keep database writes, MediaStore queries, and Subsonic network I/O on `Dispatchers.IO`. Never wipe cached server rows when offline or experiencing network errors.
- **Lyrics & Romaji**:
  - `LyricsRepository` caches under one canonical normalized key (`LyricsCacheDatabase` v7, `isManualSelection`, `offsetMs`) and deduplicates search results across Navidrome, LRCLIB, and NetEase via `LyricsScorer`.
  - `RomajiConverter` uses Kuromoji (`com.atilika.kuromoji:kuromoji-ipadic`) + WanaKana (`dev.esnault.wanakana:wanakana-core`). Do not re-add homemade kana lookup tables.
- **Patch Hygiene**:
  - Never hand-edit `.patch` files under `patches/`. Edit source files cleanly and run `./scripts/export-patches.ps1` (Windows) or `./scripts/export-patches.sh` (Linux/macOS).
  - Fork-only meta files (`README.md`, `AGENTS.md`, `INSTRUCTIONS.md`, `CONTRIBUTING.md`, `FAQ.md`, `.github/`, `scripts/`) are excluded from `patches/*.patch` so source patches apply cleanly onto upstream releases.
  - Validate patch cleanliness onto upstream before finishing major work using `.\scripts\apply-patches.ps1 -CheckOnly` on an upstream worktree or `.\scripts\sync-upstream.ps1`.
- **Secrets**: Never commit `retro.properties`, `public.properties`, keystores, or credentials.
