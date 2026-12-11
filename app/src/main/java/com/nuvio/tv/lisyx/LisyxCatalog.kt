package com.nuvio.tv.lisyx

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogExtra
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lisyx's home catalogs, the same TMDB shelves as Lisyx Desktop, in French.
 * It is exposed as a virtual addon so NuvioTV's home, Films/Séries and "See all" load it as any catalog.
 */
@Singleton
class LisyxCatalog @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdbApi: TmdbApi,
) {
    private data class Shelf(val id: String, val movieTitle: Int?, val seriesTitle: Int?)

    private val shelves = listOf(
        Shelf("trending", R.string.lisyx_catalog_trending_movies, R.string.lisyx_catalog_trending_series),
        Shelf("popular", R.string.lisyx_catalog_popular_movies, R.string.lisyx_catalog_popular_series),
        Shelf("airing_today", null, R.string.lisyx_catalog_airing_today),
        Shelf("top_rated", R.string.lisyx_catalog_acclaimed_movies, R.string.lisyx_catalog_acclaimed_series),
        Shelf("new", R.string.lisyx_catalog_new_movies, R.string.lisyx_catalog_new_series),
        Shelf("year", R.string.lisyx_catalog_year_movies, R.string.lisyx_catalog_year_series),
        Shelf("language", R.string.lisyx_catalog_language_movies, R.string.lisyx_catalog_language_series),
        Shelf("netflix", R.string.lisyx_catalog_netflix_movies, R.string.lisyx_catalog_netflix_series),
        Shelf("disney", R.string.lisyx_catalog_disney_movies, R.string.lisyx_catalog_disney_series),
        Shelf("prime", R.string.lisyx_catalog_prime_movies, R.string.lisyx_catalog_prime_series),
        Shelf("international", R.string.lisyx_catalog_international_movies, R.string.lisyx_catalog_international_series),
        Shelf("independent", R.string.lisyx_catalog_independent_movies, null),
        Shelf("limited", null, R.string.lisyx_catalog_limited_series),
        Shelf("documentary", R.string.lisyx_catalog_documentary_movies, R.string.lisyx_catalog_documentary_series),
        Shelf("family", R.string.lisyx_catalog_family_movies, R.string.lisyx_catalog_family_series),
        Shelf("action", R.string.lisyx_catalog_action_movies, R.string.lisyx_catalog_action_series),
        Shelf("comedy", R.string.lisyx_catalog_comedy, R.string.lisyx_catalog_comedy),
        Shelf("drama", R.string.lisyx_catalog_drama, R.string.lisyx_catalog_drama),
    )

    /** Desktop interleaves a movie shelf and a series shelf of the same kind. */
    val addon: Addon by lazy {
        val catalogs = shelves.flatMap { shelf ->
            listOfNotNull(
                shelf.movieTitle?.let { descriptor(ContentType.MOVIE, shelf.id, it) },
                shelf.seriesTitle?.let { descriptor(ContentType.SERIES, shelf.id, it) },
            )
        }
        Addon(
            id = ADDON_ID,
            name = "Lisyx",
            version = "1.0.0",
            description = null,
            logo = null,
            baseUrl = BASE_URL,
            catalogs = catalogs,
            types = listOf(ContentType.MOVIE, ContentType.SERIES),
            resources = listOf(AddonResource("catalog", listOf("movie", "series"), null)),
        )
    }

    /** Lisyx Desktop's search: TMDB, in French, films then series. It replaces the addons' search. */
    val searchAddon: Addon by lazy {
        fun search(type: ContentType, title: Int) = CatalogDescriptor(
            type = type,
            id = SEARCH_ID,
            name = context.getString(title),
            extra = listOf(CatalogExtra(name = "search", isRequired = true), CatalogExtra(name = "skip")),
            showInHome = false,
            hasExplicitShowInHome = true,
        )
        addon.copy(
            catalogs = listOf(
                search(ContentType.MOVIE, R.string.lisyx_nav_films),
                search(ContentType.SERIES, R.string.lisyx_nav_series),
            ),
            resources = listOf(AddonResource("catalog", listOf("movie", "series"), null)),
        )
    }

    private fun descriptor(type: ContentType, id: String, title: Int) = CatalogDescriptor(
        type = type,
        id = id,
        name = context.getString(title),
        extra = listOf(CatalogExtra(name = "skip")),
        showInHome = true,
        hasExplicitShowInHome = true,
    )

    suspend fun catalog(catalogId: String, type: String, skip: Int, extraArgs: Map<String, String> = emptyMap()): CatalogRow {
        val movie = type.equals("movie", ignoreCase = true)
        val contentType = if (movie) ContentType.MOVIE else ContentType.SERIES
        val today = LocalDate.now().toString()
        val search = extraArgs["search"]?.trim().orEmpty()
        val (path, query) = if (catalogId == SEARCH_ID) {
            "search/${if (movie) "movie" else "tv"}" to mapOf("query" to search, "include_adult" to "false")
        } else request(catalogId, movie, today)
        val page = skip / PAGE_SIZE + 1
        val response = tmdbApi.lisyxList(
            path,
            query + mapOf("api_key" to BuildConfig.TMDB_API_KEY, "language" to LANGUAGE, "page" to page.toString())
        )
        val body = response.body() ?: error("TMDB ${response.code()}")
        val items = body.results.orEmpty()
            .filter {
                it.id > 0 && !it.posterPath.isNullOrBlank() &&
                    (catalogId == SEARCH_ID || released(if (movie) it.releaseDate else it.firstAirDate, today))
            }
            .map { it.toPreview(contentType) }
        val title = descriptorTitle(catalogId, contentType)
        return CatalogRow(
            addonId = ADDON_ID,
            addonName = "Lisyx",
            addonBaseUrl = BASE_URL,
            catalogId = catalogId,
            catalogName = title,
            type = contentType,
            items = items,
            hasMore = page < minOf(body.totalPages ?: page, 20),
            currentPage = page - 1,
            supportsSkip = true,
            skipStep = PAGE_SIZE,
            nextSkip = page * PAGE_SIZE,
        )
    }

    private fun descriptorTitle(catalogId: String, type: ContentType): String =
        (addon.catalogs + searchAddon.catalogs).firstOrNull { it.id == catalogId && it.type == type }?.name ?: catalogId

    private data class Artwork(val image: String?, val at: Long)
    private val artwork = object : LinkedHashMap<String, Artwork>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Artwork>?) = size > 400
    }
    private val artworkRequests = kotlinx.coroutines.sync.Semaphore(3)

    /**
     * Lisyx Desktop's programme pictures: the TMDB backdrop of a film or series whose French title is
     * exactly the programme's, and only when a single one matches (or the guide gives its year).
     */
    suspend fun programmeArtwork(title: String, category: String?): String? {
        val query = artworkQuery(title) ?: return null
        val year = programYear.find(title)?.value
        val key = "${category.orEmpty()}|$query|${year.orEmpty()}"
        synchronized(artwork) { artwork[key] }?.takeIf { System.currentTimeMillis() - it.at < 6 * 3600_000L }?.let { return it.image }
        val image = artworkRequests.withPermit {
            kotlinx.coroutines.withTimeoutOrNull(7_000) {
                val genre = normalizeTitle(category.orEmpty())
                val media = when {
                    genre in setOf("film", "films", "cinema", "movie", "movies") -> listOf("movie")
                    genre in setOf("serie", "series", "tvseries") -> listOf("tv")
                    else -> listOf("tv", "movie")
                }
                val expected = normalizeTitle(query)
                val matches = media.flatMap { kind ->
                    runCatching {
                        tmdbApi.lisyxList(
                            "search/$kind",
                            mapOf("api_key" to BuildConfig.TMDB_API_KEY, "language" to LANGUAGE, "query" to query),
                        ).body()?.results.orEmpty()
                    }.getOrDefault(emptyList()).map { kind to it }
                }.filter { (_, item) ->
                    normalizeTitle(item.title ?: item.name.orEmpty()) == expected &&
                        (year == null || (item.releaseDate ?: item.firstAirDate)?.take(4) == year)
                }.distinctBy { (kind, item) -> kind to item.id }
                matches.singleOrNull()?.second?.backdropPath?.let { "$IMAGE_BASE/w780$it" }
            }
        }
        synchronized(artwork) { artwork[key] = Artwork(image, System.currentTimeMillis()) }
        return image
    }

    private val programYear = Regex("""\b(?:19|20)\d{2}\b""")
    private val episodeSuffix = Regex(
        """\s*[-–:]?\s*(?:s\d+\s*e\d+|saison\s+\d+|épisode\s+\d+|episode\s+\d+).*$""", RegexOption.IGNORE_CASE
    )
    private val excludedProgrammes = Regex(
        """^(?:programmes? (?:de nuit|a venir)|fin des programmes|météo|meteo|journal|téléachat|teleachat|direct|publicité|publicite|le jt|jt)(?:\b|$)""",
        RegexOption.IGNORE_CASE,
    )

    private fun artworkQuery(title: String): String? {
        if (title.length !in 4..180 || excludedProgrammes.containsMatchIn(title.trim())) return null
        return title.replace(episodeSuffix, "").replace(Regex("""\s*\((?:19|20)\d{2}\)\s*$"""), "")
            .trim().takeIf { it.length >= 4 }
    }

    private fun normalizeTitle(value: String): String =
        java.text.Normalizer.normalize(value.lowercase(), java.text.Normalizer.Form.NFD)
            .filter(Char::isLetterOrDigit)

    private fun request(id: String, movie: Boolean, today: String): Pair<String, Map<String, String>> {
        val media = if (movie) "movie" else "tv"
        val released = mapOf(
            (if (movie) "primary_release_date.lte" else "first_air_date.lte") to today,
            "include_adult" to "false",
        )
        fun discover(vararg extra: Pair<String, String>) =
            "discover/$media" to released + mapOf("sort_by" to "popularity.desc") + mapOf(*extra)
        fun provider(id: String) = discover(
            "with_watch_providers" to id, "watch_region" to "FR", "with_watch_monetization_types" to "flatrate"
        )
        return when (id) {
            "trending" -> "trending/$media/week" to emptyMap()
            "airing_today" -> "tv/airing_today" to mapOf("timezone" to "Europe/Paris")
            "top_rated" -> "$media/top_rated" to emptyMap()
            "new" -> "$media/${if (movie) "now_playing" else "on_the_air"}" to mapOf("region" to "FR")
            "year" -> discover((if (movie) "primary_release_year" else "first_air_date_year") to today.take(4))
            "language" -> discover("with_original_language" to "fr")
            "netflix" -> provider("8")
            "disney" -> provider("337")
            "prime" -> provider("119")
            "international" -> discover("with_origin_country" to "FR|DE|IT|ES|KR|JP|IN")
            "independent" -> discover("with_keywords" to "281237")
            "limited" -> discover("with_type" to "2")
            "documentary" -> discover("with_genres" to "99")
            "family" -> discover("with_genres" to "10751")
            "action" -> discover("with_genres" to if (movie) "28" else "10759")
            "comedy" -> discover("with_genres" to "35")
            "drama" -> discover("with_genres" to "18")
            else -> discover()
        }
    }

    private fun released(date: String?, today: String): Boolean =
        !date.isNullOrBlank() && date <= today

    private fun TmdbDiscoverResult.toPreview(type: ContentType) = MetaPreview(
        id = "tmdb:$id",
        type = type,
        name = (title ?: name ?: originalTitle ?: originalName).orEmpty(),
        poster = posterPath?.let { "$IMAGE_BASE/w500$it" },
        posterShape = PosterShape.POSTER,
        background = backdropPath?.let { "$IMAGE_BASE/w1280$it" },
        logo = null,
        description = overview?.takeIf { it.isNotBlank() },
        releaseInfo = (releaseDate ?: firstAirDate)?.take(4),
        imdbRating = voteAverage?.takeIf { it > 0 }?.toFloat(),
        genres = emptyList(),
        released = releaseDate ?: firstAirDate,
        voteCount = voteCount,
        sourceAddonBaseUrl = BASE_URL,
    )

    companion object {
        const val ADDON_ID = "media.lisyx.catalog"
        const val SEARCH_ID = "search"
        const val BASE_URL = "lisyx://catalog"
        const val LANGUAGE = "fr-FR"
        private const val PAGE_SIZE = 20
        private const val IMAGE_BASE = "https://image.tmdb.org/t/p"

        fun isLisyxAddon(baseUrl: String?): Boolean = baseUrl == BASE_URL
    }
}
