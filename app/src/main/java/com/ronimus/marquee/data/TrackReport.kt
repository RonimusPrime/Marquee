package com.ronimus.marquee.data

/** Audio/subtitle facts about one video, from its MKV header, for Settings → Library → Audio & subtitles check. */
object TrackReport {
    /** The audio track a player starts with: the default one, else the first. */
    fun mainAudio(tracks: List<MkvChapters.Track>): MkvChapters.Track? =
        tracks.filter { it.isAudio }.let { a -> a.firstOrNull { it.isDefault } ?: a.firstOrNull() }

    /**
     * The subtitle language to get (as written in [preferred]) when the film's main audio isn't in the
     * user's languages and neither full embedded subtitles nor sidecar files are; else null.
     */
    fun neededSubtitles(tracks: List<MkvChapters.Track>, sidecars: List<String>, preferred: List<String>): String? {
        val audio = mainAudio(tracks) ?: return null
        // Forced tracks only cover the odd foreign line, so they don't count as subtitles for the film.
        val embedded = tracks.filter { it.isSubtitle && !it.forced }.map { it.language }
        val side = sidecars.map { it.substringAfterLast('/').substringBeforeLast('.').substringAfterLast('.') }
        return AutoSubs.needed(audio.language, embedded + side, preferred)
    }

    /** Every audio track is mono or stereo: nothing for a surround system. */
    fun stereoOnly(tracks: List<MkvChapters.Track>): Boolean =
        tracks.filter { it.isAudio }.let { a -> a.isNotEmpty() && a.all { it.channels in 1..2 } }

    /** "TrueHD 7.1", "DTS 5.1", "AAC 2.0": the best audio track, for the report. */
    fun bestAudioLabel(tracks: List<MkvChapters.Track>): String? {
        val best = tracks.filter { it.isAudio }.maxByOrNull { it.channels * 10 + codecRank(it.codec) } ?: return null
        val layout = when (best.channels) { 8 -> "7.1"; 6 -> "5.1"; 2 -> "2.0"; 1 -> "mono"; 0 -> ""; else -> "${best.channels} ch" }
        return (codecName(best.codec) + " " + layout).trim()
    }

    private fun codecRank(c: String) = when {
        c.startsWith("A_TRUEHD") -> 6; c.startsWith("A_DTS") -> 5; c.startsWith("A_FLAC") || c.startsWith("A_PCM") -> 4
        c.startsWith("A_EAC3") -> 3; c.startsWith("A_AC3") -> 2; else -> 1
    }

    fun codecName(c: String): String = when {
        c.startsWith("A_TRUEHD") -> "TrueHD"; c.startsWith("A_DTS") -> if (c.contains("MA") || c.contains("HD")) "DTS-HD" else "DTS"
        c.startsWith("A_EAC3") -> "E-AC-3"; c.startsWith("A_AC3") -> "AC-3"; c.startsWith("A_AAC") -> "AAC"
        c.startsWith("A_FLAC") -> "FLAC"; c.startsWith("A_OPUS") -> "Opus"; c.startsWith("A_PCM") -> "PCM"
        c.startsWith("A_MPEG/L3") -> "MP3"; else -> c.removePrefix("A_")
    }
}
