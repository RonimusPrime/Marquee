package com.ronimus.marquee.data

/**
 * The in-app Help (Settings → Help). Plain data so it can be searched and unit-tested; the wording
 * names settings exactly as they appear on screen, so keep the two in step when a setting is renamed.
 */
object Help {
    data class Item(val question: String, val answer: String)
    data class Topic(val id: String, val title: String, val summary: String, val items: List<Item>)

    val topics: List<Topic> = listOf(
        Topic(
            "start", "Getting started", "Folders, the TMDB key and the first scan",
            listOf(
                Item(
                    "How do I add my movies and shows?",
                    "Settings → Media folders → Add a folder. Choose the SMB share on your NAS, sign in (or use guest access), " +
                        "pick the folder and say whether it holds Movies or TV. Add each folder once; Marquee scans them all.",
                ),
                Item(
                    "Why are there no posters or descriptions?",
                    "Marquee gets artwork and details from TMDB, which needs a free API key. Enter it in Settings → Library → TMDB API key, " +
                        "then press Rescan. Titles keep the information they found even if the key is removed later.",
                ),
                Item(
                    "How often does Marquee look for new files?",
                    "A full scan runs every 6 hours and whenever you press Rescan (side menu on the TV). With Settings → Library → " +
                        "Spot new files on the NAS turned on, new files show up within minutes instead.",
                ),
                Item(
                    "How should files be named?",
                    "Movies: \"Title (Year).mkv\", ideally in a folder of the same name. Shows: \"Show/Season 01/Show - S01E01.mkv\". " +
                        "Marquee copes with most other names, and Settings → Library → Organize library into folders can tidy them " +
                        "for you after showing a preview.",
                ),
                Item(
                    "Where are ratings from IMDb and Rotten Tomatoes?",
                    "Those need a free OMDb key: Settings → Ratings. Scores fill in over the following days (OMDb allows 1,000 lookups a day).",
                ),
            ),
        ),
        Topic(
            "remote", "Remote buttons", "What each button does on the TV",
            listOf(
                Item(
                    "Browsing",
                    "Arrows move, OK opens. Press Left from the posters to open the side menu; it widens with labels and tucks away " +
                        "when you move back to the posters (Settings → Library → Side menu labels keeps it icons-only). Back steps back one screen and returns you to the poster you came from.",
                ),
                Item(
                    "Hold OK on a poster",
                    "Opens the title menu: Play or Resume, Play from the beginning, Mark watched, My List, Add to collection, " +
                        "Fix Info / artwork, Hide and Delete. Hold OK on an episode for the same kind of menu. Let go of OK before choosing.",
                ),
                Item(
                    "In the player",
                    "OK pauses and shows the controls. Left/Right skip back and forward; keep pressing to move further, with a preview, " +
                        "then OK to jump there or Back to cancel. Hold Right to play at 2× while held. Down or the Menu button opens Options. " +
                        "Back leaves the player and remembers where you stopped.",
                ),
                Item(
                    "Media buttons",
                    "Play/Pause, Fast-forward and Rewind on the remote work in the player at any time, with or without the controls showing.",
                ),
            ),
        ),
        Topic(
            "home", "Home and browsing", "Rows, collections, My List, Surprise me",
            listOf(
                Item(
                    "Can I change the rows on Home?",
                    "Settings → Library → Home rows: show, hide and reorder rows for the current profile. Optional rows include Watch It Again " +
                        "and New Episodes This Week. You can also build your own rows there.",
                ),
                Item(
                    "What are collections?",
                    "Film series such as The Matrix are grouped automatically from TMDB. To put a film in a series or your own collection, " +
                        "hold OK on it → Add to collection…. Settings → Library → Missing from collections lists the films you don't have yet.",
                ),
                Item(
                    "What order are collections in?",
                    "By default your own collections come first (A–Z), then film series with the most films first. " +
                        "Settings → Library → Collections order offers five choices: the default, Yours first, then alphabetical (both groups A–Z), A–Z across all collections, Most titles first and Newest additions first. " +
                        "Inside a collection, film series are in release order and your own collections in the order you added titles.",
                ),
                Item(
                    "Cinema Mode",
                    "Open a collection with at least two movies and select Cinema Mode. It plays the unwatched movies in the displayed order, or all movies if everything is watched. It uses the built-in player. Back exits the session.",
                ),
                Item(
                    "Making a Favorites row",
                    "Make a collection (hold OK on a film → Add to collection… → New collection), call it Favorites, and add titles to it. " +
                        "Open the collection and press Show on Home: it becomes its own row on Home, right after My List. Any collection can be shown this way.",
                ),
                Item(
                    "Changing a collection's artwork",
                    "Open the collection and press Artwork. Choose Poster or Backdrop, then pick Automatic, Mosaic (four posters in a grid), " +
                        "any of its films' artwork, or your own picture. For your own, copy JPG or PNG files into the .marquee\\collections folder " +
                        "at the top of your NAS share (Marquee creates it the first time you open Artwork), then open Artwork again. " +
                        "This works for film series like The Matrix too, and the choice is shared with the tablet.",
                ),
                Item(
                    "How does My List work?",
                    "Add titles from the title menu or the Details page. Each profile has its own list. With Trakt, your Trakt watchlist can be imported too.",
                ),
                Item(
                    "What is Surprise me?",
                    "It picks something unwatched for you. Use it from the side menu, or from the toolbar on Movies and Shows to choose within your current filters.",
                ),
                Item(
                    "Jumping to a letter",
                    "On Movies or Shows, switch the view to Poster grid or Detailed list with the toolbar. A column of letters appears at the right edge: " +
                        "press Right to reach it, pick a letter and press OK. If the sort isn't A–Z, it changes to A–Z first. \"The\" and \"A\" are ignored, so The Matrix is under M; numbers are under #.",
                ),
                Item(
                    "How do I filter or sort?",
                    "On Movies and Shows, the toolbar at the top switches grid or rows view, and filters by genre or watched state and sorts.",
                ),
                Item(
                    "The picture and sound labels on a film's page",
                    "Labels such as 4K, Dolby Vision, HDR10, Atmos and TrueHD 7.1 are read from the file itself the first time you open its page, " +
                        "so they're exact rather than guessed from the file name. Until then, and for files that can't be read, the file name's tags are shown.",
                ),
                Item(
                    "Logos instead of titles",
                    "The banner at the top of Home and each film's page show the title's logo artwork from TMDB when there is one. " +
                        "Settings → Library → Title logos switches back to plain text; Moving banner turns off the slow drift of the Home picture.",
                ),
                Item(
                    "What does the NEW badge mean?",
                    "The file appeared on the NAS recently. New arrivals also show up first in Recently Added.",
                ),
            ),
        ),
        Topic(
            "search", "Search and voice", "Finding titles, people and voice commands",
            listOf(
                Item(
                    "What can I search for?",
                    "Titles, actors and directors. Your recent searches are kept for quick reuse. Results you don't own can be added to the Wanted list.",
                ),
                Item(
                    "Smart search filters",
                    "Open Filters in Search to combine media type, resolution, viewing status and genre. Apply filters without typing to browse matching library titles. Resolution can match any available copy; unknown resolution is not assumed to be 4K. Reset filters returns to normal search.",
                ),
                Item(
                    "How are results arranged?",
                    "In groups: Films, Shows, Collections (film series and your own) and People whose name matches. Selecting a person shows their films and shows in your library.",
                ),
                Item(
                    "Can I use voice?",
                    "Yes, inside Marquee: press the mic key on the on-screen keyboard and say the title. " +
                        "Asking the Shield's Assistant to play something \"on Marquee\" from the home screen doesn't work, because Google doesn't pass those requests to Marquee.",
                ),
                Item(
                    "Can I type from the tablet?",
                    "Yes. With the tablet paired as a remote, type in its search box and the text goes to the TV. Marquee must be open on the TV.",
                ),
            ),
        ),
        Topic(
            "playback", "Playing", "Resume, Up Next, intros, time left, players",
            listOf(
                Item(
                    "Resume and Continue Watching",
                    "Marquee remembers where you stopped in every film and episode, per profile. Play or Resume starts the player without a second Play press. Hold OK to remove a title from Continue Watching; use Restore to Continue Watching to bring it back.",
                ),
                Item(
                    "Choosing a movie version",
                    "Select version on the movie page opens Compare editions. It shows available copies, resolution, file size, source and estimated average bitrate when known. Choose the copy using the remote. Resume normally uses the version with saved progress.",
                ),
                Item(
                    "Skipping intros and credits",
                    "Skip Intro and Skip Recap buttons appear on their own for shows the community has timed: Marquee looks up each episode's times in IntroDB, a free community database " +
                        "(Settings → Playback → Community skip times). The same data starts Up Next when the credits roll. To skip without pressing anything, " +
                        "turn on Settings → Playback → Skip intros automatically. If a show isn't in IntroDB or its times are off, open Options in the player " +
                        "and mark where this season's intro starts and ends, or where the credits begin; your own marks always win.",
                ),
                Item(
                    "Up Next",
                    "Near the end of an episode, the next one is offered with a countdown. For film series, Settings → Playback → Next film in a collection does the same.",
                ),
                Item(
                    "How much is left?",
                    "With the controls showing, the top of the screen shows the time left and when it will end. Turn it off in Settings → Playback → Time left or in the player's Options.",
                ),
                Item(
                    "Options in the player",
                    "Audio track, Subtitles, Chapters, Playback speed, Sleep timer, Aspect ratio and Zoom, Night mode for quieter peaks, picture adjustments, " +
                        "intro and credits marks, Playback Doctor, and Open in another player.",
                ),
                Item(
                    "Using another player",
                    "Settings → Playback → Default player can send everything to an external player such as Kodi or VLC. " +
                        "If the built-in player can't play a file, \"When the built-in player can't play a file\" decides what happens.",
                ),
                Item(
                    "Surround sound and Atmos",
                    "Dolby and DTS are sent to the receiver untouched when it supports them (bitstream), including TrueHD and Atmos. Options show which is happening. " +
                        "If the receiver misbehaves, Settings → Playback → Surround sound can decode everything on the Shield instead.",
                ),
                Item(
                    "The picture judders or the TV blinks when a film starts",
                    "Settings → Playback → Match the TV's refresh rate to the video switches the TV to the film's frame rate. That makes motion smooth " +
                        "but the TV may blank for a second while it switches. Turn it off if that bothers you.",
                ),
            ),
        ),
        Topic(
            "subtitles", "Subtitles and audio", "Languages, downloading, always-on",
            listOf(
                Item(
                    "Choosing languages",
                    "Settings → Playback → Audio language and Settings → Subtitles → Subtitle languages set what is picked by default. You can always change track in Options.",
                ),
                Item(
                    "Subtitles on for everything",
                    "Settings → Subtitles → Subtitles by default. Set it to Always to turn subtitles on for every film and episode.",
                ),
                Item(
                    "Getting missing subtitles",
                    "Add your OpenSubtitles username and password in Settings → Subtitles, then use Download subtitles in the player's Options. " +
                        "Fetch missing subtitles automatically does it when playback starts. Downloaded files are saved next to the video on the NAS.",
                ),
                Item(
                    "Preparing subtitles in the background",
                    "On the TV, Prepare subtitles in the background fetches subtitles overnight for titles that lack them, up to the daily limit you set, " +
                        "so they're ready before you press Play. It stays within your OpenSubtitles download allowance.",
                ),
                Item(
                    "Subtitles are out of sync",
                    "In Options → Subtitles, move them earlier or later in 0.25 s or 1 s steps until they line up.",
                ),
                Item(
                    "Which files lack English audio or subtitles?",
                    "Settings → Library → Audio & subtitles check reads the tracks inside every file and lists the gaps, with a button to fetch subtitles for them.",
                ),
            ),
        ),
        Topic(
            "fix", "Fixing titles", "Wrong match, wrong artwork, collections",
            listOf(
                Item(
                    "A film shows the wrong poster or details",
                    "Hold OK on it → Fix Info / artwork…. Search for the right title, or choose a different poster or backdrop. " +
                        "The fix is saved to the NAS, so it applies on every device.",
                ),
                Item(
                    "Review matches",
                    "Settings → Library → Review matches lists titles Marquee wasn't sure about. Confirm or fix each one.",
                ),
                Item(
                    "Which titles are missing artwork?",
                    "Settings → Library → Artwork check finds missing, tiny or wrongly shaped posters and can replace them with TMDB's.",
                ),
                Item(
                    "A title has no backdrop and Fix doesn't offer one",
                    "TMDB simply has no backdrop for some titles, often small documentaries and old films. In Settings → Library → Artwork check, " +
                        "choose From the video next to the title and pick a moment from the film; it's saved beside the video as a new \"-fanart.jpg\" picture. " +
                        "You can also put your own picture there named like the video with -fanart, -backdrop or -landscape at the end, or fanart.jpg in a film's own folder, then Rescan.",
                ),
                Item(
                    "Hiding a title",
                    "Hold OK → Hide. Bring hidden titles back with Settings → Playback → Show hidden titles again (listed only while something is hidden).",
                ),
            ),
        ),
        Topic(
            "nas", "Managing files on the NAS", "Organize, Tidy, Delete, new arrivals",
            listOf(
                Item(
                    "Does Marquee ever move or delete files by itself?",
                    "Library organization and movie deletion require confirmation. Other enabled features, such as saving metadata, downloading subtitles and synchronization, may write files automatically.",
                ),
                Item(
                    "Organize library into folders",
                    "Settings → Library → Organize library into folders gives each title its own folder (Title (Year), Show/Season 01), " +
                        "moves subtitles and artwork with it, and writes .nfo files. Items it isn't sure about are listed separately for you to confirm.",
                ),
                Item(
                    "When I add a new movie",
                    "Marquee notices it, shows it in Recently Added with a NEW badge, and if its name or folder doesn't fit the pattern, " +
                        "offers to tidy it with a preview. Nothing moves unless you accept.",
                ),
                Item(
                    "Tidy leftover files",
                    "Settings → Library → Tidy leftover files finds stray subtitles, artwork, .nfo files, junk such as Thumbs.db, and files left behind by other apps, " +
                        "and offers to move or remove them.",
                ),
                Item(
                    "Deleting and restoring a movie",
                    "Hold OK → Delete…. Review the file list before confirming. Confirmed movie files on the selected share move to .marquee/trash with a recovery map; folders are retained. " +
                        "Settings → Library → NAS recycle bin lists recoverable batches. Select one and confirm restoration. Original folders must exist; existing files are never overwritten. " +
                        "A partial restore can be retried. There is no automatic purge. Tidy leftover files is separate and can permanently delete files.",
                ),
                Item(
                    "Library Intelligence Center",
                    "Settings → Library → Library Intelligence Center summarizes indexed storage, editions, resolution, missing metadata and artwork. It also links to maintenance reports. Storage totals are not NAS free-space measurements; missing sidecar subtitles do not prove embedded subtitles are absent.",
                ),
                Item(
                    "Quality, duplicates and folder audits",
                    "Quality & duplicates report lists low-resolution copies and titles you have twice. Audit NAS folders checks folders against the naming pattern.",
                ),
            ),
        ),
        Topic(
            "shows", "TV shows", "Episodes, new episodes, show status",
            listOf(
                Item(
                    "Is a show still running?",
                    "The show's Details page says whether it's returning or ended, the network, and when the next episode airs.",
                ),
                Item(
                    "New episodes",
                    "The New Episodes This Week row (add it in Home rows) lists upcoming episodes of your shows. Settings → Library → New episodes out " +
                        "lists aired episodes you don't have yet.",
                ),
                Item(
                    "Shuffle a show",
                    "On a show's Details page, Shuffle plays its episodes in a random order, in the built-in player.",
                ),
            ),
        ),
        Topic(
            "profiles", "Profiles and kids", "Separate progress, kids limits, PIN",
            listOf(
                Item(
                    "Profiles",
                    "Settings → Profiles → Add a profile. Each person gets their own Continue Watching, My List, collections and Home rows. " +
                        "Switch by selecting the avatar at the top of the side menu.",
                ),
                Item(
                    "Kids profiles",
                    "A kids profile only shows titles up to its rating (G, PG or PG-13). Set a Parental PIN to restrict leaving the kids profile or opening Settings. Existing PINs migrate after successful entry; five failed attempts cause a temporary cooldown. This is an in-app restriction, not an operating-system security boundary.",
                ),
                Item(
                    "Ask who's watching",
                    "Settings → Profiles → Ask who's watching at start shows the profile picker each time Marquee opens.",
                ),
            ),
        ),
        Topic(
            "tablet", "Tablet and phone", "Remote control, Play on TV, downloads",
            listOf(
                Item(
                    "Using the tablet as a remote",
                    "On the tablet: Settings → TV remote, pick the TV and enter the code shown on the TV. If the TV isn't found, type the address shown in the TV's " +
                        "Settings → Phones and tablets. Enable LAN remote access under Settings → Phones and tablets on the TV first. Keep an adult profile visible during pairing. Pairing requests have a cooldown; use only a trusted home network because remote traffic is not encrypted.",
                ),
                Item(
                    "Play on TV",
                    "Browse on the tablet and choose Play on TV on any film; it starts on the TV.",
                ),
                Item(
                    "Downloads for away from home",
                    "On the tablet, download a film or episode from its Details page. Manage them in Settings → Downloads; Download location decides whether " +
                        "they're private to Marquee or visible to other apps.",
                ),
                Item(
                    "Keeping devices in step",
                    "Settings → Sync → Sync progress and My List through the NAS shares watch progress and lists between the TV and the tablet. " +
                        "Trakt does the same if you use it.",
                ),
            ),
        ),
        Topic(
            "extras", "Extras", "Trakt, stats, history, screensaver, backup",
            listOf(
                Item(
                    "Trakt",
                    "Settings → Trakt → Sign in to Trakt shows a web address and a code; enter the code there on your phone. Then Marquee can record what you watch (Scrobble playback), sync watched history and import your watchlist.",
                ),
                Item(
                    "Stats and history",
                    "Settings → Library → Your stats and Watch history show what you've watched and how much.",
                ),
                Item(
                    "Wanted list",
                    "Titles you'd like to get, added from Search or Missing from collections. When one turns up on the NAS, it's listed as arrived at the top of the Wanted list.",
                ),
                Item(
                    "Screensaver",
                    "Marquee can be the Shield's screensaver with artwork from your library: in the TV's Settings → Device Preferences → Screen saver, choose Marquee.",
                ),
                Item(
                    "Marquee on the Google TV home screen",
                    "Settings → TV home screen → Marquee row on the home screen adds a Recently Added row to the Shield's home screen.",
                ),
                Item(
                    "Backup",
                    "Settings → Backup → Back up settings to the NAS saves settings and profiles. New configuration backups require encryption; keep the passphrase safe. Restore settings from the NAS brings them back. Back up media separately.",
                ),
            ),
        ),
        Topic(
            "updates", "Updates", "Getting new builds",
            listOf(
                Item(
                    "How do I update?",
                    "Settings → Updates → Check for updates checks for the newest build. If an update is available, select it to download and follow Android installation prompts. Install over the existing app to preserve data; keep a backup. " +
                        "Public releases need no token. If the repository is private, set a read-only GitHub token in Settings → Updates.",
                ),
                Item(
                    "What changed?",
                    "After an update, What's new appears once. See it again any time in Settings → About → What's new.",
                ),
            ),
        ),
        Topic(
            "trouble", "Troubleshooting", "NAS offline, missing titles, playback problems",
            listOf(
                Item(
                    "A red banner says the NAS can't be reached",
                    "The NAS is off, asleep, or the device is off the home network. Marquee checks again every few seconds and the banner goes away by itself; Check now retries immediately. Downloads on the tablet still play.",
                ),
                Item(
                    "A new film isn't showing",
                    "Press Rescan in the side menu. If it still doesn't appear, check it's in one of the folders in Settings → Media folders and that the file has " +
                        "finished copying. Then look in Review matches in case it matched the wrong title.",
                ),
                Item(
                    "A file won't play or stutters",
                    "Open Options → Playback Doctor to see codecs, buffer, bitrate and dropped frames. Save playback diagnostics writes a report to the NAS. " +
                        "Advisory hints can be disabled in Settings → Playback → Playback Doctor warnings without hiding actual errors. Hints are estimates, not proof of the cause. Check wired networking, decoding and receiver compatibility; use Open in another player if needed.",
                ),
                Item(
                    "No sound",
                    "Check the receiver input, then Options → Audio track. If the receiver has trouble with Dolby or DTS, set Settings → Playback → Surround sound to always decode on this device.",
                ),
                Item(
                    "Something looks out of date on the tablet",
                    "Open Settings → Sync and check the last sync didn't fail. Settings → Library → Rescan library refreshes the tablet's library.",
                ),
                Item(
                    "Settings look different after reinstalling",
                    "Use Settings → Backup → Restore settings from the NAS. To keep everything, always install updates over the top rather than uninstalling.",
                ),
            ),
        ),
    )

    fun topic(id: String): Topic? = topics.firstOrNull { it.id == id }

    /** Items whose question or answer contains every word of [query] (case-insensitive), with their topic. */
    fun search(query: String): List<Pair<Topic, Item>> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return topics.flatMap { t ->
            t.items.filter { item ->
                val text = (t.title + " " + item.question + " " + item.answer).lowercase()
                words.all { it in text }
            }.map { t to it }
        }
    }
}
