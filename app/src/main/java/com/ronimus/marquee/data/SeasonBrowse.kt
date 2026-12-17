package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Show

/** One coherent season selection for the poster highlight, episode list and season actions. */
internal data class SeasonBrowse(val season: Int, val episodes: List<Episode>) {
    companion object {
        fun resolve(show: Show, requested: Int?, resume: Int?): SeasonBrowse? {
            val seasons = show.seasons
            val season = requested?.takeIf { it in seasons }
                ?: resume?.takeIf { it in seasons }
                ?: seasons.firstOrNull()
                ?: return null
            return SeasonBrowse(season, show.episodes.filter { it.season == season })
        }
    }
}
