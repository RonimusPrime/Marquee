package com.ronimus.marquee.data

import com.ronimus.marquee.model.*

object SmartSearch {
    data class Filters(val kind: String = "All", val quality: String = "Any", val watch: String = "All", val genre: String = "Any") {
        val active get() = kind != "All" || quality != "Any" || watch != "All" || genre != "Any"
    }
    fun apply(titles: List<Title>, state: UserState, filters: Filters, heightOf: (VideoFile) -> Int?): List<Title> =
        titles.filter { title ->
            val files = when (title) { is Movie -> title.allFiles; is Show -> title.episodes.map { it.file } }
            val kindOk = when (filters.kind) { "Movies" -> title is Movie; "Shows" -> title is Show; else -> true }
            val qualityOk = filters.quality == "Any" || files.any { QualityReport.tier(heightOf(it)).label == filters.quality }
            val watchOk = when (filters.watch) {
                "Watched" -> Rows.watched(title, state)
                "Unwatched" -> !Rows.watched(title, state)
                "In progress" -> !Rows.watched(title, state) && files.any { state.progress[it.key]?.inProgress == true }
                else -> true
            }
            kindOk && qualityOk && watchOk && (filters.genre == "Any" || title.meta?.genres.orEmpty().any { it.equals(filters.genre, true) })
        }
}
