# Marquee 1.0 readiness

Baseline: Build 191 (CI run 50372931818; automated validation gates passed). Candidate: Build 192. The checklist applies to the candidate, not earlier builds.

## Automated gates

- [ ] Candidate compiles and all JVM tests pass.
- [ ] Android and Android TV emulator launch smoke tests pass.
- [ ] Candidate APK is published and update discovery reports the expected build.
- [ ] No known failed CI step.
- [ ] Release APK signature verifies; latest release includes SHA-256 checksum.
- [ ] Android TV emulator D-pad navigation between first-run Home and Settings passes. This is a limited smoke test, not physical Shield acceptance.

## Physical acceptance (Shield and paired devices)

- [ ] Install over Build 167 or earlier supported version; library, PIN, profiles and history survive.
- [ ] Play starts without a second press; Resume uses the correct position and edition.
- [ ] D-pad moves through Settings, details, version picker, collections and search without lost focus.
- [ ] Confirm only the focused action appears selected on TV.
- [ ] In a multi-season show, move across season posters without changing the selection, then press OK on another season. Verify its header and episodes, first-episode focus, playback of the selected episode, and D-pad Up back to the season controls. Repeat for the same season, Specials and a nonconsecutive season; verify watched actions apply to the displayed season. On touch, tap the poster and label and confirm the episode list opens.
- [ ] Test representative 1080p, 4K HDR, Dolby Vision and surround-sound files supported by the actual equipment; verify seek, pause, subtitles and external fallback.
- [ ] Disconnect/reconnect NAS during scan and playback; verify existing library and progress are preserved.
- [ ] Test trash recovery using disposable copies, collision refusal and interrupted restoration. Never use irreplaceable media as a test fixture.
- [ ] Verify two-device viewing history, collection edits, pairing and PIN migration.
- [ ] On the Shield confirm LAN remote Off closes the listener, removes discovery advertisement and cancels a pending pairing prompt. Turn it On again and verify existing paired devices can reconnect, including manual address entry. Repeat across activity recreation.
- [ ] Verify Cinema Mode ends at the final queued movie, and Back exits.
- [ ] Test encrypted settings backup and restoration with a known passphrase.
- [ ] Confirm extended browsing/playback does not produce unacceptable memory growth or stutter.
- [ ] Verify Options text at Shield resolution, track labels, subtitle delay/stretch on embedded text, bitmap and separate subtitles, pause/resume, seek, resets and episode transitions; compare audio against lip movements and subtitles at early/late movie positions. A large correction may require playback from the beginning; the cue history memory bound can limit dense bitmap tracks.

- [ ] On the same Alien: Romulus file, reset timing, identify the exact embedded or separate subtitle track, compare the same track in another player at early and late positions, and verify that selection survives reopening and edition changes. This is a physical timing investigation, not a proven timing regression fix.
- [ ] Download a hash-matched subtitle when offered; confirm it is actually selected, survives reopening, and remains in sync. Test title-only search when a fingerprint is unavailable; rescan a folder containing two similarly named video editions and confirm their separate subtitle associations.

- [ ] On Shield reproduce rapid seek scrubbing, decoder refusal, stalled NAS reads, seek cancellation, and navigation away during preview decoding. Verify playback remains available and failed previews do not crash the app; repeat one-off backdrop capture after a failed frame.
- [ ] Save two playback diagnostics and a crash report to the NAS; verify distinct Windows-safe filenames with UTC timestamps and correct recorded crash time where available.

- [ ] With a movie playing from the NAS, add matching subtitle files externally and use Options → Subtitles → Refresh subtitles. Confirm that all supported files appear without leaving playback, and that new tracks are individually selectable. Repeat with a manual OpenSubtitles download and an automatic download; confirm the track menu updates if already open.
- [ ] Test download completion after switching episodes or selecting Off. Confirm no selection changes on the wrong episode, that saved files remain discoverable, and that Off remains in effect. Test paused playback, positive/negative delay and stretch, duplicate-language downloads, and an unreachable NAS. Verify saved Playback Doctor diagnostics report discovery status without logging subtitle content.

- [ ] Use disposable movie fixtures with a missing or unreadable external subtitle, then a healthy second subtitle. Verify only the confirmed failing source is omitted, playback retries at the same position, and the library/files/saved track choice are unchanged. Test a true video IO failure: it must still present normal recovery rather than being misidentified as a subtitle failure. Verify the automatic recovery limit and explicit Refresh subtitles retry.
- [ ] Play an offline downloaded video where associated NAS subtitles are absent locally and disconnect the network. Verify playback remains local; Refresh subtitles should only use local copies. Repeat negative delay, timing reset, rapid timing adjustments, seeking and paused NAS error retry. Confirm remaining subtitles and audio/video play correctly on the Shield.

- [ ] Upgrade from 187 with multiple SMB media folders (including movies and TV) and saved viewing history. Open Settings → NAS connections, confirm existing addresses appear, test login, reconnect and sign-in failure. Replace the old address after testing the new IP and credentials; verify all source IDs, media paths, playback, progress and collections. If one folder is inaccessible, Test & save must leave settings unchanged. Repeat when one media folder already points at the new address and ensure all affected folders are tested. Remove only the unused old connection; verify its password is forgotten and current folders/media files remain unchanged.
- [ ] Test a NAS that permits direct SMB folder access but denies SRVSVC share enumeration. Confirm successful direct-folder checks and manual share-name entry. A failed folder listing must not allow selecting the inaccessible folder; retry and Up must work. Check actual Shield D-pad and touch navigation in the manager and dialogs.

- [ ] Play a movie while optional missing/denied artwork or subtitle files are requested and while a NAS folder listing encounters a missing/denied path. These server file errors must not reset an otherwise healthy SMB session. Unplug the NAS during playback and restore it; confirm normal reconnect/recovery, seek, and retained viewing progress.
- [ ] Enable folder watching, verify new media appears, then change only the password through Manage NAS connections, edit an address/folder and reconnect. Confirm watching uses the new login and old watches retire. Repeat with multiple watched folders, an external player, and activity background/foreground cycles; monitor for stranded SMB sessions, duplicate or lost change notifications and slow shutdown. Watch cancellation depends on the SMB wait/close behavior of the actual NAS.
- [ ] Browse a large library containing oversized poster/backdrop images, extreme aspect ratios, and invalid artwork on NAS and USB. Confirm ordinary art loads, files over 16 MB fall back to another available image or placeholder, and originals stay intact. Cache version changes trigger one-time local artwork re-fetch; compare memory and scroll performance after cache warm-up. Verify 4K playback remains responsive during browsing and artwork prefetch. Measure peak and sustained memory rather than assuming improvement.

- [ ] With two NAS units, take one offline during a media scan, then browse, start playback, seek and read artwork on the healthy NAS. Confirm connection establishment and session recovery on one host do not block the other host's cache. Real hardware/network timing still requires measurement.
- [ ] Disconnect and reconnect a NAS while video, optional subtitles, artwork and a background scan have outstanding reads. Verify a late error from the old generation cannot invalidate the replacement, and actual interruption still supports normal recovery. Test internal player, external streaming and offline download reads. Explicit user reconnect and credential changes intentionally retire the currently cached session; resume using the normal retry flow.
- [ ] Change an unreachable NAS address while the reachability banner is present. Verify obsolete addresses disappear and the correct host status returns; repeat with several hosts and an explicit reconnect. Port 445 reachability is not proof of authentication or share access.

- [ ] Scan a disposable NAS fixture with accessible sibling directories, one inaccessible child folder, and a newly added title. Verify other accessible media refreshes (including confirmed deletions), earlier files from the inaccessible subtree are retained, and a later complete scan reconciles the subtree. Repeat with multiple sources, USB provider failure, denied subtitle/extras subfolders and an interrupted transport. Incomplete source data must not be cached as complete; automatic .nfo writes wait until complete.
- [ ] Replace a NAS address or remove a media folder while a deep scan or metadata refresh is in progress. Verify the scan restarts with current definitions, retained files on a partially reachable replacement NAS use its new address and the same history keys, and old removed folders are absent after the resulting scan. Never treat inaccessible folders as confirmed media deletion.
- [ ] Take a NAS offline, verify the library is retained, then restore it while watching a movie. Confirm the reachability recovery schedules a debounced rescan after playback, the previous complete-scan timestamp is retained while coverage is partial, and the subsequent complete scan updates it. Physical NAS/provider behavior still requires acceptance.

- [ ] Start a deep metadata scan, then change a movie match or custom artwork. Verify the explicit choice remains after partial and final scan publication and restart, including discovery of another edition. Repeat with a slow match lookup and a later selection, and confirm the older response cannot replace it.
- [ ] Fix a multi-season show's match while its episode list is being refreshed. Verify new seasons remain visible, removed files stay absent, the old show's descriptions and stills are cleared, and only the correct show's metadata is used. Open Details while matching and verify stale cast/runtime does not reappear.
- [ ] Request Refresh Metadata during a scan; verify a subsequent scan runs. Restore a backup with different matches or artwork during scanning; confirm the scan restarts and the restored choices are used. On a disposable NAS fixture, test overlapping Fix Info and automatic .nfo writes and verify the resulting sidecar matches the final selection.

## Signing continuity

The in-app updater checks the APK package, version, size, SHA-256 when GitHub provides an asset digest, and exact current signer set before invoking Android PackageInstaller. A signing mismatch stops the update; do not uninstall to bypass it. Exact signer matching intentionally does not support a new signing lineage until a migration is approved and tested. These checks do not make the exposed existing key trustworthy.

## Open release risks

1. Signing key committed to repository history: treat as exposed. Resolve through an explicitly approved migration and verify upgrade/data preservation. Do not rotate automatically.
2. Remote pairing and commands use unencrypted LAN transport. Build 172 disables remote requests by default; enable only on a trusted LAN if needed. Build 181 changes the listener and discovery advertisement to follow the opt-in; verify shutdown and re-enable on physical devices. Authenticated encrypted transport remains unresolved.
3. JVM regression tests and emulator launch tests do not establish physical device compatibility or complete remote navigation coverage.
4. Recycle bin is not a substitute for an independent backup. Leftover cleanup may permanently remove files.

## Playback regression evidence

Build 176: user confirmed the previously reproducible autoplay failures for Alien: Romulus and Godzilla Minus One were corrected; other tested movies also played normally. Subtitle stutter/blur remains open. Build 181 user reported broken Options row text and progressive subtitle lead. Build 182 fixes row constraints and adds playback-clock-based subtitle delay/stretch, pending device verification; timing is manual, not automatic lip-sync detection. Cue history is bounded and seek/track changes discard old cues, so large corrections may not render immediately after a seek. Build 177 reduces seek-preview decoder contention and adds subtitle diagnostics; it is not a verified subtitle-rendering fix.

## Baseline evidence

Build 179 completed successfully: https://github.com/RonimusPrime/Marquee/actions/runs/49560280974 . Automated build, test, APK verification and emulator smoke checks passed. Build 178 failed compilation; Build 179 corrected the duplicate annotation. Build 180 completed successfully: https://github.com/RonimusPrime/Marquee/actions/runs/49595401613 . Its APK and checksum were published. Build 181 completed successfully: https://github.com/RonimusPrime/Marquee/actions/runs/49639044526 . Build 182 must independently pass CI. Physical acceptance beyond the recorded autoplay confirmation remains outstanding. Build 180 bounds loopback connections and request headers; idle or stalled clients can still occupy an allowed connection, and registered stream tokens remain valid until server stop.

## Decision

Do not designate 1.0 stable until the candidate passes agreed acceptance gates and the signing and remote-security risks are resolved or explicitly accepted for personal use. Record evidence, device/OS, build, test results and any remaining exceptions.
