# RetroDrome Operational & AI Playbook

This guide documents the standard workflows for maintaining RetroDrome, bumping versions, exporting clean patches, syncing with upstream Retro Music Player updates, and deploying builds to a physical device.

---

## 1. Deterministic Versioning (`version.properties`)

Version numbers are managed exclusively in `version.properties` at the repository root:

```properties
retrodromeMajor=1
retrodromeMinor=0
retrodromePatch=1
upstreamRetroVersion=7.0.3
```

`app/build.gradle.kts` derives everything automatically:
- `versionCode`: `1_000_000 + (retrodromeMajor * 10_000) + (retrodromeMinor * 100) + retrodromePatch` (e.g. `1.0.1` -> `1010001`).
- `versionName`: `1.0.1 (based on 7.0.3)`.

### Bump Rules
- **Hotfix, bugfix, or upstream rebase**: Increment `retrodromePatch` (and update `upstreamRetroVersion` to match the upstream release tag/version).
- **New feature release**: Increment `retrodromeMinor` and set `retrodromePatch=0`.
- **Major overhaul**: Increment `retrodromeMajor`, set `retrodromeMinor=0` and `retrodromePatch=0`.

---

## 2. Clean Patch Workflow

RetroDrome operates as a small set of single-purpose patch layers above `upstream/dev`. Docs, CI workflows, and scripts stay on `dev` without polluting `patches/`.

### Export Updated Patches After Source Commits

**Windows (PowerShell):**
```powershell
.\scripts\export-patches.ps1
git add patches/
git commit -m "chore: update exported patches"
```

**Linux / macOS:**
```bash
./scripts/export-patches.sh
git add patches/
git commit -m "chore: update exported patches"
```

### Build Directly From Clean Upstream + Patches

```powershell
.\scripts\build-patched-apk.ps1
```
(Or `./scripts/build-patched-apk.sh` on Linux/macOS.)

---

## 3. Automated & Manual Upstream Sync

### Automated CI Sync (`.github/workflows/upstream-sync-and-build.yml`)
- Runs daily at 06:00 UTC (or manually via `Actions -> Upstream Sync & Auto-Patch -> Run workflow`).
- Detects the latest `v*` release tag on `RetroMusicPlayer/RetroMusicPlayer` (or uses `inputs.upstream_ref`).
- Applies `patches/*.patch` onto the upstream release commit via `git am --3way`, updates `version.properties` (`upstreamRetroVersion` + increments `retrodromePatch`), re-exports `patches/`, runs unit tests, lint, and `:app:assembleFdroidRelease`, and opens a Pull Request to `dev`.
- If any patch conflicts with upstream changes, the workflow opens a tagged `upstream-sync` GitHub issue identifying the exact failing patch file.

### Local Manual Upstream Sync

1. Preview upstream changes and test whether existing patches apply cleanly:
   ```powershell
   .\scripts\sync-upstream.ps1 -UpstreamBranch v7.0.4
   ```
2. If clean, rebase directly onto upstream:
   ```powershell
   .\scripts\sync-upstream.ps1 -UpstreamBranch v7.0.4 -Rebase
   ```
3. Update `version.properties` (`upstreamRetroVersion` and increment `retrodromePatch`), run verification, and re-export patches:
   ```powershell
   ./gradlew testFdroidDebugUnitTest lint :app:assembleFdroidRelease
   .\scripts\export-patches.ps1 v7.0.4
   ```

---

## 4. Verification & Device Deployment (ADB)

Always run all verification checks with Java 21 before shipping:

```powershell
./gradlew testFdroidDebugUnitTest lint :app:assembleFdroidRelease
```

To build and deploy directly over wireless ADB:

```powershell
adb connect <phone-ip>:<port>
adb devices
./gradlew :app:assembleFdroidRelease
adb install -r app\build\outputs\apk\fdroid\release\app-fdroid-release.apk
```

---

## 5. Cutting a Release

1. Update `version.properties` to the target `X.Y.Z` version.
2. Verify `./gradlew testFdroidDebugUnitTest lint :app:assembleFdroidRelease` passes.
3. Commit code + refreshed `patches/`, push `dev`.
4. Tag and push the matching `vX.Y.Z` tag:
   ```bash
   git tag -a v1.0.1 -m "Release RetroDrome v1.0.1"
   git push origin dev --tags
   ```
   `.github/workflows/release.yml` verifies that the tag matches `version.properties`, builds the signed F-Droid release APK, and publishes the GitHub Release with attached APK and patch files.
