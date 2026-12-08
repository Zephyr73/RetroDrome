# RetroDrome Frequently Asked Questions

### How does RetroDrome differ from Retro Music Player?
RetroDrome is a fork maintained as clean patches on top of upstream Retro Music Player. It removes all Google Play Services, Cast, Play Billing, and telemetry code (pure F-Droid build) and adds integrated Navidrome/Subsonic library merging, multi-source lyrics fetching, and Japanese Romaji toggling.

---

### Which Android version is supported?
RetroDrome supports **Android 7.0 Nougat (API 24) and higher**, up to Android 16 (API 36).

---

### Does RetroDrome collect telemetry or require Google Play Services?
No. All Google Play Services, Google Cast, Play Billing, and automated external metadata downloads are disabled/removed by default. Online network requests occur only for features you enable or trigger (such as connecting your Navidrome server, fetching lyrics, or optional artist/album art download settings).

---

### How do I connect my Navidrome / Subsonic server?
1. Open **Settings -> Subsonic / Navidrome**.
2. Enable Subsonic integration and enter your server URL (including `http://` or `https://`), username, and password.
3. If your self-hosted server uses a self-signed TLS certificate on a local or VPN network, enable **Allow self-signed SSL**.
4. Tap **Test Connection** to verify connectivity. Once enabled, RetroDrome syncs your server catalog into the unified database alongside local music files.

---

### Why do local and Navidrome songs share the same album?
RetroDrome normalizes album titles, album artists, and track metadata across both MediaStore and Subsonic (`CatalogKeyNormalizer`) so tracks from the same album appear together instead of splitting across sources. When both a local copy and a remote Navidrome copy exist for the same track, the unified entry prefers local playback and local artwork.

---

### Why am I not seeing lyrics, or getting wrong lyrics?
RetroDrome resolves lyrics in order:
1. User-selected overrides (manual selection)
2. Local `.lrc` sidecar files matching the audio path/title
3. Embedded synchronized lyrics (`SYLT` / `USLT`)
4. Navidrome structured lyrics (for Subsonic tracks, preferring synced)
5. Enabled online lyrics libraries (`LRCLIB`, `NetEase`)
6. Embedded plain lyrics

If automatic matching chooses the wrong version, tap the **Search / Change lyrics** action on the Lyrics screen to search all supported libraries (LRCLIB, NetEase, and Navidrome), pick the right candidate, or paste LRC text/URL directly. Your choice and sync offset are remembered across sessions. Use **Reset to automatic lyrics** inside the same menu to revert anytime.

---

### How does Japanese Romaji toggling work?
RetroDrome uses Kuromoji morphological segmentation paired with WanaKana Hepburn conversion rather than manual phrase tables. You can set your default preference in **Settings -> Now Playing -> Prefer Romaji lyrics**, and toggle anytime between original Japanese script and Romaji from the Lyrics toolbar menu when Japanese lyrics are loaded.

---

### Why can't I delete or edit ID3 tags on a Navidrome track?
Tag editing and file deletion operate only on local audio files stored on your device. Remote-only Navidrome streams cannot have their server files deleted or rewritten from the Android client.

---

### How does RetroDrome receive upstream Retro Music Player bug fixes?
An automated GitHub Actions workflow (`Upstream Sync & Auto-Patch`) checks upstream releases, applies RetroDrome's clean `patches/` onto upstream updates, verifies tests and release builds, updates `version.properties`, and opens a Pull Request against `dev`.

---

### How can I report a bug or contribute?
Open an issue on the [RetroDrome Issue Tracker](https://github.com/Zephyr73/RetroDrome/issues) with your device model, Android version, app version from the About screen (e.g. `1.0.1 (based on 7.0.3)`), and reproduction steps. For code patches, see [CONTRIBUTING.md](CONTRIBUTING.md).
