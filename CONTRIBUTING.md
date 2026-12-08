# Contributing to RetroDrome

Contributions to RetroDrome should preserve its patch-first philosophy: keep the diff above upstream Retro Music Player clean, simple, and free of proprietary Google dependencies.

## Scope

- Bug fixes for **upstream Retro Music Player core features** should normally be contributed upstream at [RetroMusicPlayer/RetroMusicPlayer](https://github.com/RetroMusicPlayer/RetroMusicPlayer) unless the fix belongs to RetroDrome's degoogling, Navidrome, lyrics/Romaji, or dual-credit patches.
- Fork changes live in focused topic commits so `scripts/export-patches` produces clean, non-overlapping diffs in `patches/`.

## Guidelines

1. **Pure F-Droid Only**: Never add Google Play Services, Chromecast/MediaRouter, Play Billing, Firebase, or analytics/telemetry SDKs.
2. **Simplicity & Modularity**: Keep database, repository, and UI changes straightforward and localized to existing patterns (`MainModule`, `Repository`, `MusicCatalogSyncEngine`, `LyricsRepository`).
3. **Do Not Hand-Edit `patches/`**: Always edit source files cleanly, run verification checks, and regenerate `patches/` via `./scripts/export-patches.ps1` or `./scripts/export-patches.sh`.
4. **Update `version.properties` When Appropriate**: Bump `retrodromePatch` (or `retrodromeMinor`) only in `version.properties` when preparing a release.

## Pull Request Checklist

Before opening a Pull Request targeting `dev`:

- [ ] `./gradlew testFdroidDebugUnitTest` passes
- [ ] `./gradlew lint` passes without new errors
- [ ] `./gradlew :app:assembleFdroidRelease` succeeds cleanly
- [ ] `./scripts/export-patches.sh` (or `.ps1`) has been run and updated patches are committed
- [ ] New user-facing strings are localized cleanly in `app/src/main/res/values/strings.xml`
- [ ] Unrelated upstream formatting or files remain untouched
