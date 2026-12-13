package com.nuvio.tv.lisyx

import com.nuvio.app.features.lisy.LisyCatalog
import com.nuvio.app.features.lisy.LisyEntry
import com.nuvio.app.features.lisy.LisyPortal
import com.nuvio.app.features.lisy.LisyServer
import com.nuvio.app.features.lisy.matchesLisyTitle
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.mediaserver.ServerStreamSource
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Films and series from the IPTV server's VOD, as Lisyx Desktop plays them: the title is looked up in
 * the portal by its TMDB id or its title and year, and each match becomes a stream of the server.
 */
@Singleton
class LisyxVodSource @Inject constructor(
    store: LisyxPortalStore,
    private val tmdbService: TmdbService,
    private val tmdbApi: TmdbApi,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server: StateFlow<LisyServer?> = store.server.stateIn(scope, SharingStarted.Eagerly, null)
    private val mutex = Mutex()
    private var portal: Pair<LisyServer, LisyPortal>? = null
    private val matches = object : LinkedHashMap<String, List<LisyEntry>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<LisyEntry>>?) = size > 200
    }

    private val checked = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** What the server's VOD holds, by title: false once it is known to have nothing. */
    val availability: StateFlow<Map<String, Boolean>> = checked
    private val probing = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    init {
        // Lisyx: a new server starts from scratch. What the previous one had, or lacked, says nothing about it.
        scope.launch {
            server.collect {
                checked.value = emptyMap()
                mutex.withLock {
                    portal = null
                    matches.clear()
                }
            }
        }
    }

    private fun handles(type: String, videoId: String) =
        type in setOf("movie", "series") && (videoId.startsWith("tmdb:") || videoId.startsWith("tt"))

    /** The title a video belongs to: an episode's id names its series first. */
    private fun titleKey(type: String, videoId: String): String {
        val parts = videoId.split(':')
        val base = if (parts.first() == "tmdb") parts.take(2).joinToString(":") else parts.first()
        return "$type|$base"
    }

    /** True while the title is not known to be missing: the play button stays on until the check ends. */
    fun canServe(type: String, videoId: String): Boolean =
        server.value != null && (LisyxLiveSources.isLiveId(videoId) ||
            handles(type, videoId) && checked.value[titleKey(type, videoId)] != false)

    /**
     * Looks the title up in the server's VOD as soon as its page opens, so that the play button says
     * when there is nothing to play, and the lookup is done by the time the user presses it.
     */
    fun probe(type: String, videoId: String) {
        val current = server.value ?: return
        if (!handles(type, videoId)) return
        val key = titleKey(type, videoId)
        if (key in checked.value || !probing.add(key)) return
        scope.launch {
            val found = try {
                withTimeout(40_000) {
                    mutex.withLock {
                        val tmdbId = tmdbService.ensureTmdbId(videoId, type) ?: return@withLock false
                        val catalog = if (type == "movie") LisyCatalog.Movies else LisyCatalog.Series
                        portalFor(current).findMatches(catalog, tmdbId).isNotEmpty()
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                null
            } finally {
                probing.remove(key)
            }
            if (found != null && server.value == current) checked.value = checked.value + (key to found)
        }
    }

    fun sources(type: String, videoId: String, season: Int?, episode: Int?): List<ServerStreamSource> {
        if (LisyxLiveSources.isLiveId(videoId)) {
            val current = server.value ?: return emptyList()
            return LisyxLiveSources.sources(current.name, videoId) { mutex.withLock { portalFor(current) } }
        }
        if (!canServe(type, videoId)) return emptyList()
        val current = server.value ?: return emptyList()
        return listOf(ServerStreamSource(current.name, preferred = true) {
            withTimeout(35_000) {
                mutex.withLock {
                    try {
                        portalFor(current).resolve(current.name, type, videoId, season, episode)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        portal = null
                        throw error
                    }
                }
            }
        })
    }

    private fun portalFor(server: LisyServer): LisyPortal {
        portal?.takeIf { it.first == server }?.let { return it.second }
        matches.clear()
        checked.value = emptyMap()
        return LisyxPortals.portal(server).also { portal = server to it }
    }

    private suspend fun LisyPortal.resolve(
        providerName: String, type: String, videoId: String, season: Int?, episode: Int?,
    ): List<Stream> {
        val catalog = if (type == "movie") LisyCatalog.Movies else LisyCatalog.Series
        val identity = videoId.removePrefix("tmdb:").split(':')
        val requestedSeason = season ?: identity.getOrNull(1)?.toIntOrNull()
        val episodeNumber = episode ?: identity.getOrNull(2)?.toIntOrNull()
        if (catalog == LisyCatalog.Series && (requestedSeason == null || episodeNumber == null)) return emptyList()
        val tmdbId = tmdbService.ensureTmdbId(videoId, type) ?: return emptyList()

        var failed = false
        val streams = mutableListOf<Stream>()
        for (match in findMatches(catalog, tmdbId).take(6)) {
            try {
                val entry = if (catalog == LisyCatalog.Series) {
                    var found: LisyEntry? = null
                    for (page in 1..30) {
                        val seasons = list(catalog, page, "", seriesId = match.id)
                        found = seasons.entries.firstOrNull {
                            seasonNumber(it) == requestedSeason && episodeNumber in it.episodes && !it.command.isNullOrBlank()
                        }
                        if (found != null || !seasons.hasMore) break
                    }
                    found ?: continue
                } else match
                val url = stream(catalog, entry, episodeNumber)
                streams += Stream(
                    name = providerName,
                    title = null,
                    description = match.title,
                    url = url,
                    ytId = null,
                    infoHash = null,
                    fileIdx = null,
                    externalUrl = null,
                    behaviorHints = StreamBehaviorHints(
                        notWebReady = true,
                        bingeGroup = null,
                        countryWhitelist = null,
                        proxyHeaders = ProxyHeaders(request = LisyxPortals.streamHeaders, response = null),
                    ),
                    addonName = providerName,
                    addonLogo = null,
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                failed = true
            }
        }
        if (failed && streams.isEmpty()) error("IPTV playback link unavailable")
        return streams
    }

    private suspend fun LisyPortal.findMatches(catalog: LisyCatalog, tmdbId: String): List<LisyEntry> {
        val key = "${catalog.mediaType}:$tmdbId"
        matches[key]?.let { return it }
        val id = tmdbId.toIntOrNull() ?: return emptyList()
        // French and original titles: portals name their VOD either way.
        val french = details(catalog, id, "fr-FR")
        val original = details(catalog, id, null)
        val titles = listOfNotNull(
            french?.title, french?.name, original?.originalTitle, original?.originalName, original?.title, original?.name,
        ).filter { it.isNotBlank() }.distinct()
        val year = (french?.releaseDate ?: french?.firstAirDate ?: original?.releaseDate ?: original?.firstAirDate)?.take(4)
        val found = linkedMapOf<String, LisyEntry>()
        for (title in titles) {
            for (page in 1..3) {
                val result = list(catalog, page, title)
                for (entry in result.entries) {
                    if (matchesLisyTitle(entry, tmdbId, titles, year)) found[entry.id] = entry
                }
                if (!result.hasMore) break
            }
        }
        return found.values.toList().also { matches[key] = it }
    }

    private suspend fun details(catalog: LisyCatalog, id: Int, language: String?) = runCatching {
        if (catalog == LisyCatalog.Movies) tmdbApi.getMovieDetails(id, BuildConfig.TMDB_API_KEY, language).body()
        else tmdbApi.getTvDetails(id, BuildConfig.TMDB_API_KEY, language).body()
    }.getOrNull()

    private fun seasonNumber(row: LisyEntry): Int =
        row.season ?: seasonInTitle.find(row.title)?.groupValues?.get(1)?.toIntOrNull() ?: 1

    private val seasonInTitle = Regex("(?:season|saison)\\s*(\\d+)", RegexOption.IGNORE_CASE)
}
