package com.ronimus.marquee.data

import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.VideoFile

/** Resolution and duplicate summary of the library, built from known video heights. */
object QualityReport {
    enum class Tier(val label: String) { UHD("4K"), FHD("1080p"), HD("720p"), SD("SD"), UNKNOWN("Not checked") }

    /** Same thresholds as the version labels: a scope 3840×1600 film is stored as 2160 and counts as 4K. */
    fun tier(height: Int?): Tier = when {
        height == null || height <= 0 -> Tier.UNKNOWN
        height >= 1600 -> Tier.UHD
        height >= 1000 -> Tier.FHD
        height >= 700 -> Tier.HD
        else -> Tier.SD
    }

    data class Copy(val path: String, val edition: String?, val tier: Tier, val size: Long)
    data class Film(val name: String, val copies: List<Copy>) {
        /** The best copy decides the film's quality. */
        val tier: Tier get() = copies.map { it.tier }.filter { it != Tier.UNKNOWN }.minOrNull() ?: Tier.UNKNOWN
        val size: Long get() = copies.sumOf { it.size }
        /** Two copies of the same cut at the same quality: one is probably not needed. */
        val redundant: Boolean get() = copies.filter { it.tier != Tier.UNKNOWN }
            .groupBy { (it.edition ?: "") to it.tier }.values.any { it.size > 1 }
    }

    data class Report(
        val films: List<Film>,
        /** "Show — S01E02" for each episode that has more than one file. */
        val episodeDuplicates: List<Pair<String, List<String>>>,
    ) {
        val counts: Map<Tier, Int> get() = Tier.entries.associateWith { t -> films.count { it.tier == t } }
        val totalBytes: Long get() = films.sumOf { it.size }
        val belowHd: List<Film> get() = films.filter { it.tier == Tier.HD || it.tier == Tier.SD }.sortedBy { it.name.lowercase() }
        val multiCopy: List<Film> get() = films.filter { it.copies.size > 1 }.sortedByDescending { it.size }
        val unchecked: Int get() = films.sumOf { f -> f.copies.count { it.tier == Tier.UNKNOWN } }
        val largest: List<Film> get() = films.sortedByDescending { it.size }.take(15)
    }

    fun build(movies: List<Movie>, shows: List<Show>, heightOf: (VideoFile) -> Int?): Report {
        val films = movies.map { m ->
            Film(
                m.displayTitle + (m.displayYear?.let { " ($it)" } ?: ""),
                m.allFiles.map { f -> Copy(f.path, f.edition, tier(heightOf(f)), f.size) },
            )
        }
        val episodeDupes = shows.flatMap { s ->
            s.episodes.groupBy { it.season to it.episode }.filterValues { it.size > 1 }
                .map { (_, eps) -> "${s.displayTitle} — ${eps.first().code}" to eps.map { it.file.path } }
        }.sortedBy { it.first.lowercase() }
        return Report(films, episodeDupes)
    }

    fun text(r: Report, size: (Long) -> String): String = buildString {
        appendLine("Marquee quality & duplicates report")
        appendLine()
        appendLine("Films: ${r.films.size}   Space: ${size(r.totalBytes)}")
        r.counts.filterValues { it > 0 }.forEach { (t, n) -> appendLine("  ${t.label}: $n") }
        if (r.unchecked > 0) appendLine("  (${r.unchecked} files not checked yet: run \"Check resolutions\")")
        appendLine()
        appendLine("== Below 1080p (${r.belowHd.size}) ==")
        r.belowHd.forEach { appendLine("${it.name}  [${it.tier.label}]  ${size(it.size)}") }
        appendLine()
        appendLine("== More than one copy (${r.multiCopy.size}) ==")
        r.multiCopy.forEach { f ->
            appendLine(f.name + if (f.redundant) "   <- same cut and quality twice" else "")
            f.copies.forEach { c -> appendLine("    ${listOfNotNull(c.edition, c.tier.label).joinToString(" · ")}  ${size(c.size)}  ${c.path}") }
        }
        appendLine()
        appendLine("== Episodes with more than one file (${r.episodeDuplicates.size}) ==")
        r.episodeDuplicates.forEach { (name, paths) -> appendLine(name); paths.forEach { appendLine("    $it") } }
        appendLine()
        appendLine("== Largest films ==")
        r.largest.forEach { appendLine("${it.name}  ${size(it.size)}  [${it.tier.label}]") }
    }
}
