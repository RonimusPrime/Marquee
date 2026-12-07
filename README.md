# Marquee

Netflix-style player for movies and TV shows on your NAS. It reads SMB shares directly. One APK covers Android TV, Google TV, phones and tablets. There are no accounts, subscriptions or cloud services.

## Features
- **Library:** scans SMB folders (SMB2/3) and works out titles, years, seasons and episodes from file and folder names.
- **Artwork:** uses `poster.jpg` / `fanart.jpg` / `Name-poster.jpg` from your folders first, then TMDB (free API key) for posters, backdrops, descriptions, ratings, genres and episode names/thumbnails.
- **Home:** rows for Continue Watching, My List, Recently Added, Top Rated, genres and A–Z, with separate Movies and Shows tabs.
- **Search:** covers titles, years, genres and episode names, and tolerates typos.
- **Built-in player (Media3):** resume, auto next episode, external .srt/.ass/.vtt subtitles, audio and subtitle track pickers, speed 0.5–2×, subtitle size, aspect ratio, equalizer, volume boost, brightness/contrast/saturation, sleep timer, screenshots, and picture-in-picture on phones.
- **External players:** VLC, MX Player and Just Player get your resume position and send it back. "Other app" uses the system picker. Files go out through a loopback-only HTTP stream, so the NAS password never leaves Marquee.
- **Fallback:** when the built-in player can't decode a file (e.g. TrueHD/DTS-HD on many TVs), Marquee asks, or switches automatically to your external player.
- **Sync:** progress and My List are kept in `.marquee/state.json` on your first share, so every TV and phone in the house stays in step.
- **NAS discovery:** finds servers via mDNS. NAS passwords are stored encrypted with the Android Keystore.

## Build
Pushing to `main` makes GitHub Actions run the unit tests and build a release APK (artifact `marquee-apk`). Tagging `vX.Y.Z` also publishes a GitHub Release.

Builds are signed with `signing/marquee-shared.jks` (committed to this private repo), so each new APK installs over the previous one. Don't run `scripts\setup-signing.ps1` unless you want a private key: switching keys means uninstalling once.

Install on a TV or phone with network ADB enabled:
```powershell
powershell -ExecutionPolicy Bypass -File scripts\install-tv.ps1 -Device 192.168.1.50
```

## Remote (Android TV)
- With the controls hidden, Left/Right skips and OK pauses.
- Down or Menu opens **Options**.
- Up shows the controls.
