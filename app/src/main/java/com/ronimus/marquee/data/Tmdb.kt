package com.ronimus.marquee.data

import com.ronimus.marquee.model.CastMember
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
        @SerialName("original_language") val language: String? = null,
    )
    @Serializable private data class TvHit(
        val id: Int, val name: String = "", @SerialName("first_air_date") val firstAir: String? = null,
        val overview: String = "", @SerialName("poster_path") val poster: String? = null,
        @SerialName("backdrop_path") val backdrop: String? = null, @SerialName("vote_average") val rating: Double? = null,
        @SerialName("vote_count") val votes: Int = 0, @SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
        @SerialName("original_language") val language: String? = null,
    )
    @Serializable private data class Genre(val id: Int, val name: String)
    @Serializable private data class Genres(val genres: List<Genre> = emptyList())
    @Serializable data class TmdbEpisode(
        @SerialName("episode_number") val number: Int, val name: String? = null, val overview: String? = null,
        @SerialName("still_path") val still: String? = null,
        @SerialName("air_date") val airDate: String? = null,
    )
    @Serializable private data class Season(val episodes: List<TmdbEpisode> = emptyList())

    fun movie(title: String, year: Int?): Meta? {
        val genres = movieGenres ?: fetchGenres("genre/movie/list").also { movieGenres = it }
        val hits = get<Page<MovieHit>>("search/movie", "query" to title, "year" to year?.toString()).results
            .ifEmpty { if (year != null) get<Page<MovieHit>>("search/movie", "query" to title).results else emptyList() }
        val best = hits.maxByOrNull { scoreHit(it.title, it.releaseDate, it.votes, title, year, it.language) } ?: return null
        return Meta(
            tmdbId = best.id, overview = best.overview, poster = image(best.poster, "w500"),
            backdrop = image(best.backdrop, "w1280"), rating = best.rating?.takeIf { best.votes >= 20 },
            genres = best.genreIds.mapNotNull { genres[it] }, tmdbTitle = best.title.ifBlank { null },
            year = best.releaseDate?.take(4)?.toIntOrNull(),
        )
    }

    fun show(title: String, year: Int?): Meta? = showCandidates(title, year).firstOrNull()

    /** Best guesses first. The caller checks episodes against TMDB's seasons to pick the right one. */
    fun showCandidates(title: String, year: Int?, limit: Int = 4): List<Meta> {
        val genres = tvGenres ?: fetchGenres("genre/tv/list").also { tvGenres = it }
        val hits = get<Page<TvHit>>("search/tv", "query" to title, "first_air_date_year" to year?.toString()).results
            .ifEmpty { if (year != null) get<Page<TvHit>>("search/tv", "query" to title).results else emptyList() }
        return hits.sortedByDescending { scoreHit(it.name, it.firstAir, it.votes, title, year, it.language) }.take(limit).map { best ->
            Meta(
                tmdbId = best.id, overview = best.overview, poster = image(best.poster, "w500"),
                backdrop = image(best.backdrop, "w1280"), rating = best.rating?.takeIf { best.votes >= 20 },
                genres = best.genreIds.mapNotNull { genres[it] }, tmdbTitle = best.name.ifBlank { null },
                year = best.firstAir?.take(4)?.toIntOrNull(),
            )
        }
    }

    @Serializable data class Candidate(val id: Int, val title: String, val year: Int?, val poster: String?, val overview: String, val releaseDate: String = "")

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
            .sortedByDescending { scoreHit(it.title, it.releaseDate, it.votes, query, year, it.language) }
            .map { Candidate(it.id, it.title, it.releaseDate?.take(4)?.toIntOrNull(), image(it.poster, "w185"), it.overview, it.releaseDate.orEmpty()) }

    fun searchShows(query: String, year: Int?): List<Candidate> =
        get<Page<TvHit>>("search/tv", "query" to query, "first_air_date_year" to year?.toString()).results
            .sortedByDescending { scoreHit(it.name, it.firstAir, it.votes, query, year, it.language) }
            .map { Candidate(it.id, it.name, it.firstAir?.take(4)?.toIntOrNull(), image(it.poster, "w185"), it.overview, it.firstAir.orEmpty()) }

    /**
     * TMDB ids recommended for a film or show: its "recommendations" (two pages), then "similar" to
     * fill out. Most relevant first.
     */
    fun recommendations(id: Int, isShow: Boolean): List<Int> {
        val base = if (isShow) "tv" else "movie"
        fun page(kind: String, p: Int): List<Int> = runCatching {
            if (isShow) get<Page<TvHit>>("$base/$id/$kind", "page" to p.toString()).results.map { it.id }
            else get<Page<MovieHit>>("$base/$id/$kind", "page" to p.toString()).results.map { it.id }
        }.getOrDefault(emptyList())
        return (page("recommendations", 1) + page("recommendations", 2) + page("similar", 1)).distinct()
    }

    @Serializable private data class CollectionDetails(val parts: List<MovieHit> = emptyList())

    /** Every film in a TMDB collection (released or announced), oldest first; release date "" if unknown. */
    fun collectionParts(id: Int): List<CollectionPart> =
        get<CollectionDetails>("collection/$id").parts
            .map { CollectionPart(it.id, it.title, it.releaseDate.orEmpty(), image(it.poster, "w342"), it.overview) }
            .sortedBy { it.releaseDate.ifEmpty { "9999" } }

    @Serializable private data class ExternalIds(@SerialName("imdb_id") val imdbId: String? = null)

    /** The IMDb id ("tt0078748") for a film or show, or null if TMDB doesn't know it. */
    fun imdbId(tmdbId: Int, isShow: Boolean): String? =
        get<ExternalIds>(if (isShow) "tv/$tmdbId/external_ids" else "movie/$tmdbId/external_ids").imdbId?.takeIf { it.startsWith("tt") }

    fun movieById(id: Int): Meta = get<Details>("movie/$id").toMeta()
    fun showById(id: Int): Meta = get<Details>("tv/$id").toMeta()

    private fun Details.toMeta() = Meta(
        tmdbId = id, overview = overview, poster = image(poster, "w500"), backdrop = image(backdrop, "w1280"),
        rating = rating?.takeIf { votes >= 20 }, genres = genres.map { it.name },
        tmdbTitle = (title ?: name)?.ifBlank { null }, year = (releaseDate ?: firstAir)?.take(4)?.toIntOrNull(),
    )

    @Serializable private data class Person(
        val id: Int = 0, val name: String = "", val job: String? = null, val order: Int = 999,
        val character: String? = null, @SerialName("profile_path") val profile: String? = null,
    )
    @Serializable private data class Credits(val cast: List<Person> = emptyList(), val crew: List<Person> = emptyList())
    @Serializable private data class Video(val site: String = "", val type: String = "", val key: String = "", val official: Boolean = false)
    @Serializable private data class Videos(val results: List<Video> = emptyList())
    @Serializable private data class Rd(val certification: String = "")
    @Serializable private data class RdCountry(@SerialName("iso_3166_1") val country: String = "", @SerialName("release_dates") val dates: List<Rd> = emptyList())
    @Serializable private data class ReleaseDates(val results: List<RdCountry> = emptyList())
    @Serializable private data class Cr(@SerialName("iso_3166_1") val country: String = "", val rating: String = "")
    @Serializable private data class ContentRatings(val results: List<Cr> = emptyList())
    @Serializable private data class Extras(
        val runtime: Int? = null,
        @SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(),
        val tagline: String? = null,
        val credits: Credits? = null,
        val videos: Videos? = null,
        @SerialName("release_dates") val releaseDates: ReleaseDates? = null,
        @SerialName("content_ratings") val contentRatings: ContentRatings? = null,
        @SerialName("created_by") val createdBy: List<Person> = emptyList(),
        @SerialName("belongs_to_collection") val collection: Collection? = null,
    )
    @Serializable private data class Collection(
        val id: Int, val name: String = "",
        @SerialName("poster_path") val poster: String? = null, @SerialName("backdrop_path") val backdrop: String? = null,
    )

    /** Runtime, rating certificate, director/creator, top cast and a trailer, merged into [meta]. */
    fun extras(meta: Meta, isShow: Boolean): Meta {
        val e = if (isShow) get<Extras>("tv/${meta.tmdbId}", "append_to_response" to "credits,videos,content_ratings")
        else get<Extras>("movie/${meta.tmdbId}", "append_to_response" to "credits,videos,release_dates")
        val cert = if (isShow) {
            val list = e.contentRatings?.results.orEmpty()
            (list.firstOrNull { it.country == "US" } ?: list.firstOrNull { it.rating.isNotBlank() })?.rating
        } else {
            val list = e.releaseDates?.results.orEmpty()
            (list.firstOrNull { it.country == "US" } ?: list.firstOrNull())?.dates?.map { it.certification }?.firstOrNull { it.isNotBlank() }
        }
        val trailer = e.videos?.results.orEmpty()
            .filter { it.site == "YouTube" && (it.type == "Trailer" || it.type == "Teaser") }
            .sortedWith(compareByDescending<Video> { it.type == "Trailer" }.thenByDescending { it.official })
            .firstOrNull()?.key
        return meta.copy(
            extrasLoaded = true,
            runtimeMin = e.runtime?.takeIf { it > 0 } ?: e.episodeRunTime.firstOrNull(),
            certification = cert?.ifBlank { null },
            tagline = e.tagline?.ifBlank { null },
            director = if (isShow) e.createdBy.joinToString { it.name }.ifBlank { null }
            else e.credits?.crew.orEmpty().filter { it.job == "Director" }.joinToString { it.name }.ifBlank { null },
            cast = e.credits?.cast.orEmpty().sortedBy { it.order }.take(8).map { it.name },
            people = e.credits?.cast.orEmpty().sortedBy { it.order }.take(15).filter { it.id > 0 }
                .map { CastMember(it.id, it.name, it.character?.ifBlank { null }, image(it.profile, "w185")) },
            trailerKey = trailer,
            collectionId = e.collection?.id,
            collectionName = e.collection?.name?.ifBlank { null },
            collectionPoster = image(e.collection?.poster, "w500"),
            collectionBackdrop = image(e.collection?.backdrop, "w1280"),
        )
    }

    @Serializable private data class Image(
        @SerialName("file_path") val path: String = "", @SerialName("vote_average") val votes: Double = 0.0,
        @SerialName("iso_639_1") val language: String? = null,
    )
    @Serializable private data class Images(
        val posters: List<Image> = emptyList(), val backdrops: List<Image> = emptyList(), val logos: List<Image> = emptyList(),
    )

    /** The title's logo (transparent PNG), English first, then language-neutral; null if TMDB has none. */
    fun logo(tmdbId: Int, isShow: Boolean): String? {
        val i = get<Images>(if (isShow) "tv/$tmdbId/images" else "movie/$tmdbId/images", "include_image_language" to "en,null")
        return i.logos.filter { it.path.endsWith(".png", ignoreCase = true) }
            .sortedWith(compareBy<Image> { if (it.language == "en") 0 else 1 }.thenByDescending { it.votes })
            .firstOrNull()?.let { image(it.path, "w500") }
    }

    /** Alternative artwork for the picker: (posters, backdrops) as full URLs. */
    fun images(tmdbId: Int, isShow: Boolean): Pair<List<String>, List<String>> {
        val i = get<Images>(if (isShow) "tv/$tmdbId/images" else "movie/$tmdbId/images", "include_image_language" to "en,null")
        return i.posters.sortedByDescending { it.votes }.take(30).mapNotNull { image(it.path, "w500") } to
            i.backdrops.sortedByDescending { it.votes }.take(20).mapNotNull { image(it.path, "w1280") }
    }

    // --- People: an actor's films and shows, to match against the library.
    @Serializable private data class Credit(val id: Int = 0, @SerialName("media_type") val mediaType: String = "")
    @Serializable private data class CombinedCredits(val cast: List<Credit> = emptyList(), val crew: List<Credit> = emptyList())
    @Serializable private data class PersonDetails(
        val id: Int = 0, val name: String = "", val biography: String = "",
        @SerialName("profile_path") val profile: String? = null,
        @SerialName("known_for_department") val department: String? = null,
        @SerialName("combined_credits") val credits: CombinedCredits? = null,
    )
    @Serializable private data class PersonHit(val id: Int = 0, val name: String = "", val popularity: Double = 0.0)
    @Serializable private data class PersonSearch(val results: List<PersonHit> = emptyList())

    data class PersonCredits(val id: Int, val name: String, val bio: String, val photo: String?, val department: String?, val movieIds: Set<Int>, val tvIds: Set<Int>)

    fun person(id: Int): PersonCredits {
        val p = get<PersonDetails>("person/$id", "append_to_response" to "combined_credits")
        val all = p.credits?.cast.orEmpty() + p.credits?.crew.orEmpty()
        return PersonCredits(p.id, p.name, p.biography, image(p.profile, "w342"), p.department,
            all.filter { it.mediaType == "movie" }.map { it.id }.toSet(), all.filter { it.mediaType == "tv" }.map { it.id }.toSet())
    }

    /** For cast saved before person ids were kept: the most popular person with that exact name. */
    fun findPerson(name: String): Int? =
        get<PersonSearch>("search/person", "query" to name).results.filter { it.name.equals(name, true) }.maxByOrNull { it.popularity }?.id

    @Serializable private data class SeasonSummary(
        @SerialName("season_number") val number: Int = 0, @SerialName("episode_count") val count: Int = 0,
        @SerialName("poster_path") val poster: String? = null,
    )
    @Serializable private data class ShowSeasons(val seasons: List<SeasonSummary> = emptyList())

    @Serializable data class NextEpisode(
        @SerialName("season_number") val season: Int = 0, @SerialName("episode_number") val episode: Int = 0,
        val name: String? = null, @SerialName("air_date") val airDate: String? = null,
    )
    /** Whether a show is still going, and when its next episode airs. */
    @Serializable data class ShowStatus(
        val status: String? = null,
        @SerialName("next_episode_to_air") val next: NextEpisode? = null,
        @SerialName("last_air_date") val lastAirDate: String? = null,
        val networks: List<Network> = emptyList(),
    )
    @Serializable data class Network(val name: String = "")

    fun showStatus(tvId: Int): ShowStatus = get("tv/$tvId")

    /** Episode count per regular season (specials, season 0, left out). */
    fun seasonCounts(tvId: Int): Map<Int, Int> =
        get<ShowSeasons>("tv/$tvId").seasons.filter { it.number > 0 }.associate { it.number to it.count }

    /** Each season's poster (Specials = 0), from the show's details. */
    fun seasonPosters(tvId: Int): Map<Int, String> =
        get<ShowSeasons>("tv/$tvId").seasons.mapNotNull { s -> image(s.poster, "w342")?.let { s.number to it } }.toMap()

    fun season(tvId: Int, season: Int): List<TmdbEpisode> =
        runCatching { get<Season>("tv/$tvId/season/$season").episodes }.getOrElse { if (it is TmdbAuthException) throw it else emptyList() }

    /** Prefer exact normalized title, then matching year, then popularity. */
    private fun scoreHit(hitTitle: String, date: String?, votes: Int, want: String, year: Int?, language: String? = null): Double {
        var s = kotlin.math.ln(1.0 + votes)
        // Same title in several countries ("Into the Dark"): prefer the device's language.
        if (language != null && language == java.util.Locale.getDefault().language) s += 6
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
