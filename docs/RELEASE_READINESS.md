# Marquee 1.0 readiness

Baseline: Build 171 (successful CI run 49413734062 and published, 46 JVM test source files). Candidate: Build 172. This checklist records release gates, not results of physical testing.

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
- [ ] Test representative 1080p, 4K HDR, Dolby Vision and surround-sound files supported by the actual equipment; verify seek, pause, subtitles and external fallback.
- [ ] Disconnect/reconnect NAS during scan and playback; verify existing library and progress are preserved.
- [ ] Test trash recovery using disposable copies, collision refusal and interrupted restoration. Never use irreplaceable media as a test fixture.
- [ ] Verify two-device viewing history, collection edits, pairing and PIN migration.
- [ ] Verify Cinema Mode ends at the final queued movie, and Back exits.
- [ ] Test encrypted settings backup and restoration with a known passphrase.
- [ ] Confirm extended browsing/playback does not produce unacceptable memory growth or stutter.

## Signing continuity

The in-app updater checks the APK package, version, size, SHA-256 when GitHub provides an asset digest, and exact current signer set before invoking Android PackageInstaller. A signing mismatch stops the update; do not uninstall to bypass it. Exact signer matching intentionally does not support a new signing lineage until a migration is approved and tested. These checks do not make the exposed existing key trustworthy.

## Open release risks

1. Signing key committed to repository history: treat as exposed. Resolve through an explicitly approved migration and verify upgrade/data preservation. Do not rotate automatically.
2. Remote pairing and commands use unencrypted LAN transport. Build 172 disables remote requests by default; enable only on a trusted LAN if needed. Discovery/listening may remain active while requests are disabled. Authenticated encrypted transport remains unresolved.
3. JVM regression tests and emulator launch tests do not establish physical device compatibility or complete remote navigation coverage.
4. Recycle bin is not a substitute for an independent backup. Leftover cleanup may permanently remove files.

## Playback regression evidence

Build 176: user confirmed the previously reproducible autoplay failures for Alien: Romulus and Godzilla Minus One were corrected; other tested movies also played normally. Subtitle stutter/blur remains open. Build 177 reduces seek-preview decoder contention and adds subtitle diagnostics; it is not a verified subtitle-rendering fix.

## Baseline evidence

Build 171 completed successfully: https://github.com/RonimusPrime/Marquee/actions/runs/49413734062 . Automated build, test, APK verification and emulator smoke checks passed. Physical acceptance and in-app installation were not verified. Build 172 must independently pass CI.

## Decision

Do not designate 1.0 stable until the candidate passes agreed acceptance gates and the signing and remote-security risks are resolved or explicitly accepted for personal use. Record evidence, device/OS, build, test results and any remaining exceptions.
