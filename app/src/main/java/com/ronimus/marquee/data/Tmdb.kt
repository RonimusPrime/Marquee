package com.ronimus.marquee.data

import com.ronimus.marquee.model.Meta
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class TmdbAuthException : IOException("TMDB rejected the API key")

/** Minimal TMDB v3 client. Accepts either a v3 API key or a v4 read-access token. */
class Tmdb(private val http: OkHttpClient, private val key: String) {
    private val json = Json { ignoreUnknownKeys = true }
    private var movieGenres: Map<Int, String>? = null
    private var tvGenres: Map<Int, String>? = null

    @Serializable private data class Page<T>(val results: List<T> = emptyList())
    @Serializable private data class MovieHit(
        val id: Int, val title: String = "", @SerialName("release_date") val releaseDate: String? = null,
        val overview: String = "", @SerialName("poster_path") val poster: String? = null,
        @SerialName("backdrop_path") val backdrop: String? = null, @SerialName("vote_average") val rating: Double? = null,
        @SerialName("vote_count") val votes: Int = 0, @SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
    )
    @Serializable private data class TvHit(
        val id: Int, val name: String = "", @SerialName("first_air_date") val firstAir: String? = null,
        val overview: String = "", @SerialName("poster_path") val poster: String? = null,
        @SerialName("backdrop_path") val backdrop: String? = null, @SerialName("vote_average") val rating: Double? = null,
        @SerialName("vote_count") val votes: Int = 0, @SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
    )
    @Serializable private data class Genre(val id: Int, val name: String)
    @Serializable private data class Genres(val genres: List<Genre> = emptyList())
    @Serializable data class TmdbEpisode(
        @SerialName("episode_number") val number: Int, val name: String? = null, val overview: String? = null,
        @SerialName("still_path") val still: String? = null,
    )
    @Serializable private data class Season(val episodes: List<TmdbEpisode> = emptyList())

    fun movie(title: String, year: Int?): Meta? {
        val genres = movieGenres ?: fetchGenres("genre/movie/list").also { movieGenres = it }
        val hits = get<Page<MovieHit>>("search/movie", "query" to title, "year" to year?.toString()).results
            .ifEmpty { if (year != null) get<Page<MovieHit>>("search/movie", "query" to title).results else emptyList() }
        val best = hits.maxByOrNull { scoreHit(it.title, it.releaseDate, it.votes, title, year) } ?: return null
        return Meta(
            tmdbId = best.id, overview = best.overview, poster = image(best.poster, "w500"),
            backdrop = image(best.backdrop, "w1280"), rating = best.rating?.takeIf { best.votes >= 20 },
            genres = best.genreIds.mapNotNull { genres[it] }, tmdbTitle = best.title.ifBlank { null },
            year = best.releaseDate?.take(4)?.toIntOrNull(),
        )
    }

    fun show(title: String, year: Int?): Meta? {
        val genres = tvGenres ?: fetchGenres("genre/tv/list").also { tvGenres = it }
        val hits = get<Page<TvHit>>("search/tv", "query" to title, "first_air_date_year" to year?.toString()).results
            .ifEmpty { if (year != null) get<Page<TvHit>>("search/tv", "query" to title).results else emptyList() }
        val best = hits.maxByOrNull { scoreHit(it.name, it.firstAir, it.votes, title, year) } ?: return null
        return Meta(
            tmdbId = best.id, overview = best.overview, poster = image(best.poster, "w500"),
            backdrop = image(best.backdrop, "w1280"), rating = best.rating?.takeIf { best.votes >= 20 },
            genres = best.genreIds.mapNotNull { genres[it] }, tmdbTitle = best.name.ifBlank { null },
            year = best.firstAir?.take(4)?.toIntOrNull(),
        )
    }

    @Serializable data class Candidate(val id: Int, val title: String, val year: Int?, val poster: String?, val overview: String)

    @Serializable private data class Details(
        val id: Int, val title: String? = null, val name: String? = null,
        @SerialName("release_date") val releaseDate: String? = null, @SerialName("first_air_date") val firstAir: String? = null,
        val overview: String = "", @SerialName("poster_path") val poster: String? = null,
        @SerialName("backdrop_path") val backdrop: String? = null, @SerialName("vote_average") val rating: Double? = null,
        @SerialName("vote_count") val votes: Int = 0, val genres: List<Genre> = emptyList(),
    )

    /** Candidates for the Fix Match dialog, best first. */
    fun searchMovies(query: String, year: Int?): List<Candidate> =
        get<Page<MovieHit>>("search/movie", "query" to query, "year" to year?.toString()).results
            .sortedByDescending { scoreHit(it.title, it.releaseDate, it.votes, query, year) }
            .map { Candidate(it.id, it.title, it.releaseDate?.take(4)?.toIntOrNull(), image(it.poster, "w185"), it.overview) }

    fun searchShows(query: String, year: Int?): List<Candidate> =
        get<Page<TvHit>>("search/tv", "query" to query, "first_air_date_year" to year?.toString()).results
            .sortedByDescending { scoreHit(it.name, it.firstAir, it.votes, query, year) }
            .map { Candidate(it.id, it.name, it.firstAir?.take(4)?.toIntOrNull(), image(it.poster, "w185"), it.overview) }

    fun movieById(id: Int): Meta = get<Details>("movie/$id").toMeta()
    fun showById(id: Int): Meta = get<Details>("tv/$id").toMeta()

    private fun Details.toMeta() = Meta(
        tmdbId = id, overview = overview, poster = image(poster, "w500"), backdrop = image(backdrop, "w1280"),
        rating = rating?.takeIf { votes >= 20 }, genres = genres.map { it.name },
        tmdbTitle = (title ?: name)?.ifBlank { null }, year = (releaseDate ?: firstAir)?.take(4)?.toIntOrNull(),
    )

    fun season(tvId: Int, season: Int): List<TmdbEpisode> =
        runCatching { get<Season>("tv/$tvId/season/$season").episodes }.getOrElse { if (it is TmdbAuthException) throw it else emptyList() }

    /** Prefer exact normalized title, then matching year, then popularity. */
    private fun scoreHit(hitTitle: String, date: String?, votes: Int, want: String, year: Int?): Double {
        var s = kotlin.math.ln(1.0 + votes)
        if (FilenameParser.normalize(hitTitle) == FilenameParser.normalize(want)) s += 20
        val y = date?.take(4)?.toIntOrNull()
        if (year != null && y != null) s += if (y == year) 15.0 else if (kotlin.math.abs(y - year) == 1) 5.0 else 0.0
        return s
    }

    private fun fetchGenres(path: String): Map<Int, String> = get<Genres>(path).genres.associate { it.id to it.name }

    private fun image(path: String?, size: String) = path?.let { "https://image.tmdb.org/t/p/$size$it" }

    private inline fun <reified T> get(path: String, vararg params: Pair<String, String?>): T {
        val url = "https://api.themoviedb.org/3/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) }
            if (!isBearer) addQueryParameter("api_key", key)
        }.build()
        val req = Request.Builder().url(url).apply { if (isBearer) header("Authorization", "Bearer $key") }.build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw TmdbAuthException()
            if (!resp.isSuccessful) throw IOException("TMDB ${resp.code} for $path")
            return json.decodeFromString(resp.body!!.string())
        }
    }

    // v4 read-access tokens are JWTs (long, dotted); v3 keys are 32 hex chars.
    private val isBearer: Boolean get() = key.length > 40 && key.count { it == '.' } == 2
}
