package com.ronimus.marquee.data

/**
 * "What's new" after an update: a few lines per build, newest first. Add an entry with each build
 * that changes something a user would notice. Build number = versionCode − 100.
 */
object WhatsNew {
    data class Entry(val build: Int, val lines: List<String>)

    val entries: List<Entry> = listOf(
        Entry(192, listOf(
            "Fix Info and artwork changes are protected from an in-progress library scan. A slow match or cast lookup cannot replace a newer selection; newly found movie editions and TV episodes remain in the library.",
            "Changing a show's match clears episode information from the old match. Refresh Metadata queues a scan even when one is already running.",
            "NAS .nfo writes are serialized and recheck the current title and file before writing. A late write updates sidecar references without replacing newly scanned media.",
        )),
        Entry(191, listOf(
            "Partial scans keep earlier titles in unreadable folders while continuing to discover and refresh accessible siblings. A failed NAS transport stops that root's walk, but preserves files already found and previous entries.",
            "Unreadable subtitle and extras folders keep their previous file references. Incomplete sources are not reused as complete scan results, and automatic .nfo writes wait for a complete scan.",
            "Changing or removing media folders during a scan restarts with the current definitions. Retained files follow replaced NAS addresses without changing their viewing-history keys; a NAS returning online schedules a playback-aware rescan.",
        )),
        Entry(190, listOf(
            "SMB connections and recovery locks are now isolated per NAS address. An unreachable NAS no longer holds the connection-cache lock for healthy NAS units.",
            "Playback, external streaming, artwork and other read handles track the exact SMB session generation they used. Multiple late errors from an old connection cannot reset a newer session.",
            "NAS reachability checks run in parallel (up to four hosts), refresh after explicit reconnect, and stop reporting replaced addresses. The 16 MB artwork limit is treated as a local limit, not a NAS failure.",
        )),
        Entry(189, listOf(
            "Missing, locked, or denied NAS files no longer reset the shared SMB session. Genuine stale connections still receive a reconnect retry.",
            "NAS folder monitors restart when an address, login, folder, or password changes; their long notification waits are interruptible when stopping. Share repair no longer reconnects on the UI thread.",
            "NAS and USB artwork cache misses now limit encoded images to 16 MB, sample large dimensions in both directions, and process no more than two uncached images at once. Artwork is rebuilt lazily in a new cache version; originals are not modified.",
        )),
        Entry(188, listOf(
            "Settings → NAS connections → Manage NAS connections: add, test, reconnect, edit or remove saved NAS logins, including old addresses with no media folders.",
            "Replace NAS address tests every linked folder on the new NAS before switching settings. Folder IDs, shares, paths, viewing history and collections are retained; passwords are not copied to another address.",
            "Connection tests distinguish sign-in, share-listing and media-folder access. Reconnect clears cached SMB sessions; the folder picker cannot select a folder it failed to open.",
        )),
        Entry(187, listOf(
            "If a confirmed external subtitle source fails, Marquee retries the same video at its current position without that source. The file, library record, saved selection and other subtitles are retained; Refresh subtitles retries skipped files.",
            "Downloaded videos only use locally available subtitle copies, avoiding NAS reads for unavailable sidecars. Automatic subtitle checks no longer repeat for the same video within a playback session.",
            "Negative subtitle timing rebuilds the source reliably; shifted files are written atomically, stale cues are cleared on seek/track change, and read-error retries preserve play/pause intent. Playback Doctor reports skipped subtitle sources.",
        )),
        Entry(186, listOf(
            "Downloaded subtitles are added to the live player and its track menu as soon as their sources are available. No full library rescan or app restart is needed.",
            "Playback Options → Subtitles → Refresh subtitles checks only the current video's folder. Existing subtitle choices, delay/stretch and playback position are preserved; loading new tracks may briefly buffer.",
            "Subtitle refresh and track discovery status are included in Playback Doctor reports. Numbered subtitle files now retain their language, and downloads cannot overwrite another download's library record.",
        )),
        Entry(185, listOf(
            "Selecting a TV season now opens its episode list. On Android TV, pressing OK moves focus to the first episode; moving across posters alone does not switch seasons.",
            "Season posters and labels are selectable, and the episode header identifies the selected season. Season actions follow the same selection.",
            "Added season-selection regression tests, including specials and nonconsecutive seasons. Physical Shield navigation still needs verification.",
        )),
        Entry(184, listOf(
            "Seek preview decoding retires the secondary decoder after every failed, timed-out or cancelled frame; avoids cancelling Media3's underlying future and removes speculative look-ahead.",
            "Crash and playback reports now use unique UTC date/time-stamped filenames in the NAS .marquee folder, with the original crash time where available.",
            "Added decoder lifetime and report filename regression tests. Physical Shield scrubbing and NAS report export still need verification.",
        )),
        Entry(183, listOf(
            "Subtitle selection now identifies embedded and separate tracks and remembers the exact track for each video edition where its ID is available.",
            "OpenSubtitles search uses the video's content fingerprint when available and prioritizes file-hash matches. Title-only results are marked timing unverified.",
            "Library scans prefer the longest matching video filename when associating separate subtitles. Playback diagnostics identify the actual selected track, source and playback position.",
        )),
        Entry(182, listOf(
            "Fixed the TV playback Options layout: long descriptions now use a separate line, and compact values leave room for the label.",
            "Subtitle timing can now delay embedded and separate subtitle cues, and stretch their timeline to compensate for progressive lead. Adjust using Playback Options → Subtitle timing; audio/video playback speed is unchanged.",
            "Timing corrections are saved per video. Subtitle track descriptions use the original format where available. Added timing and cue history regression tests; physical playback testing remains required.",
        )),
        Entry(181, listOf(
            "LAN remote access now opens and closes the TV listener and network advertisement with the setting. Disabling closes accepted connections and clears pending pairing prompts.",
            "The TV remote address updates when the listener becomes available. Existing paired devices stay paired when the setting is turned off and back on.",
            "Added listener shutdown, late-accept and connection-capacity regression tests. Remote transport still requires a trusted LAN.",
        )),
        Entry(180, listOf(
            "Bounded loopback streaming connections and request headers; incomplete reads now terminate explicitly rather than silently declaring success.",
            "Seek-preview cleanup is idempotent, releases the decoder on its owning thread, and reuses its media URL. Timed-out metadata probes cancel outstanding futures.",
            "Updated release-readiness evidence. Built-in autoplay behavior is unchanged.",
        )),
        Entry(179, listOf(
            "Periodic library refresh, automatic configuration backups and background subtitle preparation defer new work during built-in playback.",
            "Configuration writes are serialized and unchanged settings no longer trigger storage writes. Manual and automatic backups cannot overlap on this device.",
            "Version probing stops starting new file reads during playback; canceled subtitle preparation no longer counts as a completed attempt.",
        )),
        Entry(177, listOf(
            "Seek thumbnails now decode only on demand. The secondary frame extractor releases its decoder after inactivity, with less speculative look-ahead.",
            "Playback diagnostics report subtitle cue updates, bitmap cues and the actual NAS or local source. Subtitle text is not recorded.",
            "Preserved the verified Build 176 TV autoplay correction; subtitle smoothness still needs physical acceptance testing.",
        )),
        Entry(176, listOf(
            "Fixed the identified automatic-pause mechanism on TV: Android audio-route-change events no longer pause playback by default. Normal audio focus remains enabled.",
            "Added a TV Playback setting to restore pause-on-audio-output-change behavior for headphone users. Phone and tablet behavior is unchanged.",
            "Startup reports now label audio-route and audio-focus events explicitly.",
        )),
        Entry(175, listOf(
            "Removed cross-container focus links between the movie version badge and the action row, which could reference a detached Compose focus target. Play and Select Version retain their direct horizontal navigation.",
            "Playback diagnostics now save separately as last-playback.txt, so a crash report cannot overwrite the requested playback evidence.",
        )),
        Entry(174, listOf(
            "Reverted the Build 173 deferred startup sequence that caused controls to appear over normally playing movies. Player controls are hidden when the video view is first attached.",
            "Startup event collection now begins before the initial autoplay request, preserving evidence of an unexpected pause or audio-focus suppression.",
            "The recurring media-specific autoplay failure still requires a saved Playback Doctor report from an affected movie.",
        )),
        Entry(173, listOf(
            "Player startup now attaches the video view and listeners before preparing and requesting autoplay; orphan remote activation releases are discarded.",
            "Playback Doctor shows selected subtitle format, playback intent and suppression state; saved reports include bounded startup event history.",
            "Investigating repeatable autoplay failures and subtitle judder; physical playback verification remains required.",
        )),
        Entry(172, listOf(
            "LAN remote access is now opt-in. Enable it under Settings → Phones and tablets if you use a paired phone or tablet. Existing pairings are retained.",
            "Updated the release acceptance record with Build 171 evidence and remaining security gates.",
        )),
        Entry(171, listOf(
            "Updates now verify the GitHub APK SHA-256 digest when supplied and compare the downloaded APK signer set with the installed app before installation.",
            "Invalid release build numbers and malformed asset digests are rejected. Existing signing identity is unchanged.",
        )),
        Entry(170, listOf(
            "Remote control and pairing require a visible adult profile; child profiles cannot be controlled through the LAN remote.",
            "Remote requests reject duplicate headers, invalid credentials, oversized searches and unsafe seek values.",
            "Added remote input validation regression tests. Encrypted transport remains a separate release gate.",
        )),
        Entry(169, listOf(
            "Expanded Android TV release checks to exercise remote navigation between first-run Home and Settings, with screen assertions and crash detection.",
            "Release workflow checks the APK signing certificate and publishes a SHA-256 checksum for the downloadable APK.",
        )),
        Entry(168, listOf(
            "Integrated Help now covers edition selection, smart search, Cinema Mode, NAS recycle bin, Library Intelligence Center and Playback Doctor.",
            "Updated backup, PIN, pairing and update guidance; corrected the outdated permanent movie deletion warning.",
            "Added a release-readiness checklist and current feature documentation.",
        )),
        Entry(167, listOf(
            "NAS restoration waits for an active scan and requests a fresh scan even after a partial restore.",
            "Deleted files are filtered from pending rename records, and search no longer displays results from a previous query while computing new matches.",
            "Added recovery-map regression tests.",
        )),
        Entry(166, listOf(
            "Parental PIN protection now uses a random salt and PBKDF2; existing PINs migrate on successful entry. Repeated failures trigger a temporary cooldown.",
            "Remote pairing is limited to a visible TV session and the requesting address, with cooldown and bounded request handling.",
        )),
        Entry(165, listOf(
            "Play and Resume request playback immediately; remote activation keys carried over from the previous screen no longer toggle playback during startup.",
            "Play/pause respects the requested playback state while buffering.",
            "Added regression tests for remote key handover.",
        )),
        Entry(164, listOf(
            "Viewing progress, collections, intro marks, history and Wanted list synchronization now resolve equal timestamps consistently across devices.",
            "Added regression tests for synchronization convergence and preservation of collection removal records.",
        )),
        Entry(163, listOf(
            "Update downloads validate their source, respect cancellation and clean temporary APKs and failed installer sessions.",
            "NAS trash restoration validates batch IDs and configured media roots; local trash moves and restoration are serialized.",
            "Scan failures no longer leave the progress indicator stuck.",
        )),
        Entry(162, listOf(
            "Reduced unnecessary library snapshot writes and repeated NFO lookups during a scan.",
            "Bounded retained navigation history and reduced unnecessary search filtering and people lookups.",
            "Artwork cache warming runs off the UI thread.",
        )),
        Entry(161, listOf(
            "NAS recycle bin in Settings → Library lists recoverable movies and restores them without overwriting existing originals.",
            "Recovery maps are validated, partial restores can be retried, and the library rescans after restoration.",
            "Corrected duplicate collection-order test class from Build 160.",
        )),
        Entry(160, listOf(
            "New collection order: Yours first, then alphabetical. Personal collections stay first, with both groups sorted A–Z.",
            "Cinema Mode starts a collection movie session in displayed order, playing unwatched films first (or all films if all are watched). Uses the built-in player.",
            "Collection playback handover preserves the correct resume version.",
        )),
        Entry(159, listOf(
            "Search now supports combined media type, resolution, viewing status and genre filters, including browsing without typing a query.",
            "Filtered searches remain within your library; search computation runs off the UI thread.",
        )),
        Entry(158, listOf(
            "Playback Doctor advisory warnings can be disabled in Settings or player Options. Statistics and critical errors remain available.",
            "Movie deletion now moves confirmed files to a hidden NAS trash folder with a recovery map. Restore manually using the map; no automatic purge.",
        )),
        Entry(157, listOf(
            "Edition comparison shows estimated average bitrate, source, highest resolution and smallest file without changing version selection.",
            "Playback Doctor adds diagnostic hints to the live overlay and can save a playback report to the NAS.",
        )),
        Entry(156, listOf(
            "Fixed TV Settings navigation: each section opens with its own scroll position and restores focus after the target row is composed.",
            "Returning to All settings restores the selected section.",
            "TV action buttons highlight only when focused; Play and Resume no longer look selected while navigating other buttons.",
        )),
        Entry(155, listOf(
            "Automatic NAS scans reuse unchanged source listings; manual scans still reconcile the complete library.",
            "Playback takes priority over automatic scans, downloads and artwork warming; network retries no longer block the UI.",
            "Reduced artwork request bursts and unnecessary SMB buffer allocation.",
            "New Library Intelligence Center in Settings → Library, with storage, quality, metadata and maintenance tools.",
        )),
        Entry(154, listOf(
            "NAS state updates coordinate across updated devices, reducing simultaneous sync conflicts.",
            "Library scans retain alternate movie versions when a source is unavailable; failed movie metadata requests retry on later scans.",
            "Offline downloads check source size, modification time when available, and final file length before completion.",
        )),
        Entry(153, listOf(
            "Fixed TV version navigation: Right from Play/Resume reaches Select Version, with a dedicated remote-friendly picker.",
            "Opening an alternate copy briefly no longer hides another copy with saved progress. Failed playback no longer saves an empty position.",
            "Removing from Continue Watching asks for confirmation; Restore to Continue brings dismissed titles back with their saved progress.",
        )),
        Entry(151, listOf(
            "Fixed: movie version badges are selectable, and Select Version is always available beside Play or Resume.",
            "Version picker has visible remote focus, file details and separate resume progress for each copy.",
        )),
        Entry(150, listOf(
            "Public release updates no longer need a GitHub token; APK package, version and size are checked.",
            "New NAS configuration backups require encryption. Existing backups can still be restored.",
            "Safer local and NAS state writes; unreadable remote progress is no longer overwritten.",
            "Rename failures now report incomplete recovery instead of claiming all changes were undone.",
        )),
        Entry(149, listOf(
            "Fixed: build 148 could leave Home not responding to the remote.",
            "Fixed: the side menu jumped as if to open when you came back to Home.",
        )),
        Entry(147, listOf(
            "Show pages pick seasons by their posters, with a progress bar and how many episodes you've seen under each.",
        )),
        Entry(146, listOf(
            "Skip Intro, Skip Recap and Up Next at the credits now work without marking anything, using community times from IntroDB (Settings → Playback → Community skip times). Your own marks still win.",
            "Trailers open in SmartTube when it's installed, otherwise the YouTube app; if neither can, you're told instead of nothing happening.",
        )),
        Entry(145, listOf(
            "Fixed: a stripe of the banner picture showed across the posters in the row under it.",
        )),
        Entry(144, listOf(
            "Film pages show picture and sound labels read from the file itself: 4K, Dolby Vision, HDR10, Atmos, TrueHD 7.1, DTS-HD MA and so on, instead of guessing from the file name.",
            "Search results are grouped: Films, Shows, Collections and People.",
        )),
        Entry(142, listOf(
            "Title logos: the Home banner and film pages show each title's logo artwork instead of plain text, where TMDB has one (Settings → Library → Title logos).",
            "The picture at the top of Home now drifts slowly (Settings → Library → Moving banner).",
        )),
        Entry(141, listOf(
            "Back to Home is instant: Home now stays ready underneath while you're on a film's page, a collection, Search or Settings, instead of being rebuilt every time you come back.",
        )),
        Entry(140, listOf(
            "A–Z jump bar: on Movies and Shows in Poster grid or Detailed list view, a column of letters on the right takes you straight to that letter (and switches the sort to A–Z if needed).",
        )),
        Entry(139, listOf(
            "Settings → Library → Collections order: yours first (as before), A–Z, most titles first, or newest additions first.",
        )),
        Entry(138, listOf(
            "Mosaic collection tiles now show the collection's name and count in a fade along the bottom.",
        )),
        Entry(137, listOf(
            "Collections can now be their own row on Home: open a collection (for example a Favorites one) and press Show on Home.",
            "Collection artwork: open any collection and press Artwork to choose its poster and backdrop: a 4-poster mosaic, a film's artwork, or your own picture from the NAS's .marquee\\collections folder.",
            "Your own collections now show a 4-poster mosaic by default once they hold four titles.",
        )),
        Entry(136, listOf(
            "Artwork check: titles with no backdrop now have From the video. Pick a moment from the film and it becomes the backdrop, saved beside the video as a new -fanart.jpg. For titles TMDB has no backdrop for.",
            "Backdrop pictures named -background, -landscape or -art (and landscape.jpg in a film's folder) are now recognised too.",
        )),
        Entry(135, listOf(
            "TV side menu: smaller labels, so it opens narrower. Settings → Library → Side menu labels turns the labels off and keeps the menu as icons only.",
            "Help now says voice works with the mic key inside Marquee, not through the Shield's Assistant.",
        )),
        Entry(134, listOf(
            "Help: Settings → Help explains every feature, what each remote button does, and fixes for common problems, in 14 topics. On the tablet you can search it.",
        )),
        Entry(133, listOf(
            "New TV side menu: outline icons, and the menu widens with labels (Search, Home, Movies, Shows, My List…) whenever you move into it, then tucks back to icons when you go back to the posters.",
        )),
        Entry(132, listOf(
            "Player: time left and when it ends (\"1 h 12 min left · ends 10:47 PM\") at the top whenever the controls show, and \"52 min left from here\" while skipping. Turn it off in Settings → Playback → Time left, or in the player's Options.",
        )),
        Entry(131, listOf(
            "Settings → Subtitles → Prepare subtitles in the background (TV, off by default): while Marquee is open it fetches missing subtitles for your films a few a day, newest first, so films start with them ready. Choose how many a day; 2 OpenSubtitles downloads are always left for films you start.",
        )),
        Entry(130, listOf(
            "Subtitles by default → Always on (Settings → Subtitles or Playback): every film starts with subtitles. If a film has none in your language, Marquee fetches them from OpenSubtitles (when Fetch missing subtitles automatically is on). Turning them off in the player for one film is remembered for that film.",
        )),
        Entry(129, listOf(
            "Settings → Library → Audio & subtitles check: reads each MKV film's track list and lists foreign-language films without subtitles in your languages (Fetch gets them from OpenSubtitles) and films with stereo-only audio.",
        )),
        Entry(128, listOf(
            "New optional row: Watch It Again — films you've finished, most recent first. Switch it on in Settings → Library → Home rows.",
        )),
        Entry(127, listOf(
            "Voice from outside the app: \"Play Aliens on Marquee\" starts it (or resumes it) when it's clear which film you mean; otherwise Marquee opens Search with your words.",
        )),
        Entry(126, listOf(
            "New row: New Episodes This Week — your shows with an episode airing in the next 7 days, soonest first (on Home and the TV tab; move or hide it in Home rows). Each show's page says the exact day.",
        )),
        Entry(125, listOf(
            "Show pages say whether the show is still going: \"Next episode: S03E05 — Friday (in 2 days) on HBO\", \"Returning series\", or \"Ended in 2019\".",
        )),
        Entry(124, listOf(
            "Artwork check: one button switches every wrong-shaped NAS poster to the TMDB poster (the NAS files aren't touched; Fix Info can change any of them back).",
        )),
        Entry(123, listOf(
            "Settings → Library → Artwork check: lists titles with no poster, a NAS poster that's really a film still (wrong shape), or no backdrop, each with a Fix button. Save to NAS, or Print on the tablet.",
        )),
        Entry(122, listOf(
            "TV search keyboard fits on screen: smaller keys, and the microphone is now a key in the bottom row.",
        )),
        Entry(121, listOf(
            "Poster menu (hold OK): Fix Info / artwork… for a wrong match or poster, and Add to collection….",
            "Add to collection now lists your film series too (e.g. add Hellboy 2019 to the Hellboy Collection). The film joins that series on Home and in marathons.",
        )),
        Entry(120, listOf(
            "Back to the same poster everywhere else too: a collection's page, an actor's page, and search results all keep your place when you come back from a film.",
        )),
        Entry(119, listOf(
            "Back from a collection returns to the Collections row with that collection selected, instead of the top of Home.",
        )),
        Entry(117, listOf(
            "Tidy leftover files now also finds artwork and subtitles left behind by earlier moves (moved to their film, or deleted if an identical copy is already there), Thumbs.db and .sfv files, and hidden Archos resume files. Anything it can't place is listed, not touched.",
            "Organize preview: Confirm a skipped film's match right there, then Plan again. Confirmed matches are now shared between the TV and tablet through the NAS.",
            "Delete… in the poster menu (hold OK): removes the film's folder with everything in it, every version and its leftovers, after showing the files and asking twice.",
            "Organize now carries .svg artwork and .idx subtitles along with the film.",
        )),
        Entry(116, listOf(
            "If the NAS doesn't answer (asleep, off, or you're away from home), Home shows a banner saying so, and it clears by itself once the NAS is back. Check now looks again straight away.",
        )),
        Entry(115, listOf(
            "What's new: this screen appears once after each update, listing what changed since the version you had. Settings → About → What's new shows it again.",
        )),
        Entry(114, listOf(
            "New films that aren't named like the rest of your library: Marquee asks once whether to tidy them up, then shows the usual Organize preview for just those. Nothing moves until you confirm.",
        )),
        Entry(113, listOf(
            "Tablet remote: type a search on the tablet and it opens on the TV.",
        )),
        Entry(111, listOf(
            "Surprise me (Movies and TV tabs): a random well-rated title you haven't started, with Play, Another and Details.",
        )),
        Entry(110, listOf(
            "Hold OK on an episode: Play, Play from the beginning, Watched up to here, Unwatched from here.",
        )),
        Entry(109, listOf(
            "Skip intros automatically (Settings → Playback, off by default).",
            "Recent searches when the search box is empty.",
            "Fix: holding OK for the poster menu no longer picks Play by itself.",
        )),
        Entry(107, listOf(
            "Hold OK on any poster for quick actions: Play/Resume, Details, Mark watched, My List, Remove from Continue Watching, Hide.",
        )),
        Entry(105, listOf("Print reports from the tablet (quality, missing from collections, Wanted list).")),
        Entry(104, listOf("Seasons show watched progress; Mark season watched; offer to mark earlier episodes when you tick one.")),
        Entry(103, listOf("Settings opens on a list of sections.")),
    )

    /** What to show after updating from [lastSeen] to [current]; empty on a fresh install or no change. */
    fun since(lastSeen: Int?, current: Int, max: Int = 6): List<Entry> =
        if (lastSeen == null || current <= lastSeen) emptyList()
        else entries.filter { it.build in (lastSeen + 1)..current }.sortedByDescending { it.build }.take(max)
}
