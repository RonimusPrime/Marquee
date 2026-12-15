# Marquee

Personal media library and player for Android TV, Google TV, phones and tablets. Marquee reads SMB2/3 NAS shares directly and supports local media folders. No Marquee account or subscription is required; optional metadata, subtitle and watch-history integrations use external services.

## Install and update

Use the [latest GitHub APK](https://github.com/RonimusPrime/Marquee/releases/latest) or Settings → Updates → Check for updates inside Marquee. Select an available update and follow Android's installation prompts. Install over the existing app; do not uninstall or clear data merely to update. Back up settings and media first.

## Features

- NAS discovery, library scanning, local artwork/NFO, optional TMDB and OMDb metadata.
- Configurable Home rows, personal and automatic collections, five collection sort modes, profiles and viewing history.
- Smart search by title, person, media type, resolution, viewing status and genre.
- Multiple movie editions with explicit version selection, resume tracking and comparison.
- Media3 playback, audio/subtitle tracks, refresh-rate matching, surround sound options, picture controls, intro/credits handling, and external player fallback. Actual format support depends on hardware and codecs.
- Cinema Mode for collection movies and shuffled show episodes.
- Playback Doctor statistics, optional advisory warnings and NAS diagnostic report.
- Library Intelligence Center, quality/artwork audits and recoverable movie deletion.
- NAS synchronization, optional Trakt, paired phone/tablet remote and offline downloads.

## Safe library operations

Movie deletion moves confirmed files on the selected NAS share to `.marquee/trash/<batch-id>` with a restoration map. Settings → Library → NAS recycle bin restores files if their original folders exist and the destinations are free. No automatic purge. Tidy leftover files is separate and may permanently delete files. Keep independent media backups.

The integrated Settings → Help covers day-to-day operation, recovery and troubleshooting.

## Security and release status

The current signing identity is retained for compatibility, but its key is committed to repository history. Treat that key as exposed; migration must preserve update continuity or include a tested backup/reinstall/restore procedure. Do not assume the repository or signing material is private. Remote access is disabled by default in Build 172. Enable it in Settings → Phones and tablets only on a trusted LAN; traffic is not encrypted. Parental PINs are application restrictions, not device-wide access controls. Configuration backups require encryption for new exports.

Build 172 is a pre-1.0 candidate, not an unconditional stable release. See [release readiness](docs/RELEASE_READINESS.md).

## Build

GitHub Actions tests, assembles a release APK, performs Android and Android TV emulator launch smoke tests, and publishes the current successful main build to the latest release. Tagged builds also support versioned releases. Automated launch smoke tests are not equivalent to physical-device playback and D-pad testing.

Use JDK 17 and the repository Gradle wrapper:
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease
```

For network ADB installation, use the existing `scripts/install-tv.ps1` with the device address after enabling ADB on your own device.

## Android TV controls

Arrows move focus, OK selects, Back returns. In playback, OK toggles playback when controls are hidden; Left/Right seek, Down/Menu opens Options. Playback should begin directly from Play or Resume.
