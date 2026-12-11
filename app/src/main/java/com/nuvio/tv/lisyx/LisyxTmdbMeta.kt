package com.nuvio.tv.lisyx

import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Video
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Title pages built from TMDB alone, in the user's language, as Lisyx Desktop does: no Cinemeta.
 * Series get their episode list from TMDB seasons, with episode ids in the usual
 * `imdbId:season:episode` form so watch progress and IPTV matching keep working.
 */
@Singleton
class LisyxTmdbMeta @Inject constructor(
    private val tmdbService: TmdbService,
    private val tmdbMetadataService: TmdbMetadataService,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
) {
    private val cache = ConcurrentHashMap<String, Meta>()

    /** Whether [id] names a title TMDB can describe: a TMDB or IMDb id. */
    fun handles(id: String): Boolean {
        val base = id.trim()
        return base.startsWith("tmdb:", ignoreCase = true) || base.startsWith("tt")
    }

    suspend fun meta(type: String, id: String): Meta? {
        if (!handles(id)) return null
        val series = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
        val lookupType = if (series) "tv" else "movie"
        val baseId = if (id.startsWith("tmdb:", ignoreCase = true)) {
            "tmdb:" + id.substringAfter(':').substringBefore(':')
        } else {
            id.substringBefore(':')
        }
        val language = tmdbSettingsDataStore.settings.first().language
        val cacheKey = "$lookupType:$baseId:$language"
        cache[cacheKey]?.let { return it }

        val tmdbId = tmdbService.ensureTmdbId(baseId, lookupType) ?: return null
        val imdbId = if (baseId.startsWith("tt")) baseId else {
            tmdbId.toIntOrNull()?.let { tmdbService.tmdbToImdb(it, lookupType) }
        }
        val contentType = if (series) ContentType.SERIES else ContentType.MOVIE
        val enrichment = tmdbMetadataService.fetchEnrichment(
            tmdbId = tmdbId,
            contentType = contentType,
            language = language
        ) ?: return null
        val metaId = imdbId ?: "tmdb:$tmdbId"

        val videos = if (series && enrichment.seasonNumbers.isNotEmpty()) {
            tmdbMetadataService.fetchEpisodeEnrichment(
                tmdbId = tmdbId,
                seasonNumbers = enrichment.seasonNumbers,
                language = language
            ).entries
                .sortedWith(compareBy({ it.key.first }, { it.key.second }))
                .map { (key, episode) ->
                    val (season, number) = key
                    Video(
                        id = "$metaId:$season:$number",
                        title = episode.title?.takeIf { it.isNotBlank() } ?: "Épisode $number",
                        released = episode.airDate,
                        thumbnail = episode.thumbnail,
                        season = season,
                        episode = number,
                        overview = episode.overview,
                        runtime = episode.runtimeMinutes,
                        seasonPoster = episode.seasonPoster
                    )
                }
        } else {
            emptyList()
        }

        val meta = Meta(
            id = metaId,
            type = contentType,
            name = enrichment.localizedTitle ?: enrichment.originalTitle ?: return null,
            poster = enrichment.poster,
            posterShape = PosterShape.POSTER,
            background = enrichment.backdrop,
            logo = enrichment.logo,
            description = enrichment.description,
            releaseInfo = enrichment.releaseInfo,
            status = enrichment.status,
            imdbRating = enrichment.rating?.toFloat(),
            genres = enrichment.genres,
            runtime = enrichment.runtimeMinutes?.toString(),
            director = enrichment.director,
            writer = enrichment.writer,
            cast = enrichment.castMembers.map { it.name },
            castMembers = enrichment.castMembers,
            videos = videos,
            productionCompanies = enrichment.productionCompanies,
            networks = enrichment.networks,
            ageRating = enrichment.ageRating,
            country = enrichment.countries?.joinToString(", "),
            awards = null,
            language = enrichment.language,
            links = emptyList(),
            imdbId = imdbId,
            released = enrichment.released,
            trailers = enrichment.trailers,
        )
        cache[cacheKey] = meta
        return meta
    }
}
