package com.ronimus.marquee.data

/**
 * "What's new" after an update: a few lines per build, newest first. Add an entry with each build
 * that changes something a user would notice. Build number = versionCode − 100.
 */
object WhatsNew {
    data class Entry(val build: Int, val lines: List<String>)

    val entries: List<Entry> = listOf(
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
