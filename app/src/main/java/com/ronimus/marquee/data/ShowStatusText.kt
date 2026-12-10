package com.ronimus.marquee.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One line for a show's page: "Returning · Next: S03E05 “Name” — Friday, Dec 12 (in 2 days)", or "Ended in 2019". */
object ShowStatusText {
    fun line(status: String?, nextSeason: Int?, nextEpisode: Int?, nextName: String?, nextDate: String?, lastAirDate: String?, network: String?, today: LocalDate): String? {
        val on = network?.takeIf { it.isNotBlank() }?.let { " on $it" } ?: ""
        val date = nextDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return when {
            date != null && nextSeason != null && nextEpisode != null -> {
                val days = ChronoUnit.DAYS.between(today, date)
                val whenText = when {
                    days < 0 -> "aired ${date.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))}"
                    days == 0L -> "today"
                    days == 1L -> "tomorrow"
                    days < 7 -> date.format(DateTimeFormatter.ofPattern("EEEE", Locale.US)) + " (in $days days)"
                    else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d" + if (date.year != today.year) ", yyyy" else "", Locale.US))
                }
                "Next episode: S%02dE%02d".format(nextSeason, nextEpisode) + (nextName?.takeIf { it.isNotBlank() && !it.startsWith("Episode ") }?.let { " “$it”" } ?: "") + " — $whenText$on"
            }
            status.equals("Ended", true) || status.equals("Canceled", true) ->
                "${if (status.equals("Canceled", true)) "Cancelled" else "Ended"}" + (lastAirDate?.take(4)?.let { " in $it" } ?: "")
            status.equals("Returning Series", true) -> "Returning series$on — no date for the next episode yet"
            status.equals("In Production", true) || status.equals("Planned", true) -> "In production$on"
            else -> null
        }
    }
}
