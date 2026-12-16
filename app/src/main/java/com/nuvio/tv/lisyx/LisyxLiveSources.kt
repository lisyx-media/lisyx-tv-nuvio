package com.nuvio.tv.lisyx

import com.nuvio.app.features.lisy.LisyCatalog
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.tv.data.mediaserver.ServerStreamSource
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The feeds of the channel being watched, as sources of the player: each quality of the channel is a
 * stream the user can switch to, as on Lisyx Desktop's source menu.
 */
object LisyxLiveSources {
    private const val PREFIX = "lisyxtv:"
    private val channels = ConcurrentHashMap<String, LiveTvChannel>()
    private val variants = ConcurrentHashMap<String, com.nuvio.app.features.lisy.LiveTvVariant>()
    private val fresh = ConcurrentHashMap.newKeySet<String>()
    /** Live links handed to the player, with their feed: they play through [LiveTsReconnectDataSource]. */
    private val liveUrls = ConcurrentHashMap<String, com.nuvio.app.features.lisy.LiveTvVariant>()
    @Volatile private var lastPortal: (suspend () -> com.nuvio.app.features.lisy.LisyPortal)? = null

    /** Portal links expire quickly: a feed picked in the sources panel asks for a new one first. */
    fun needsRefresh(stream: Stream): Boolean {
        val url = stream.url ?: return false
        return variants.containsKey(url) && !fresh.remove(url)
    }

    suspend fun refresh(stream: Stream): Stream? {
        val variant = stream.url?.let(variants::get) ?: return null
        val portal = lastPortal ?: return null
        val url = try {
            withTimeoutOrNull(10_000) { portal().stream(LisyCatalog.Live, variant.entry) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }?.takeIf { it.isNotBlank() } ?: return null
        variants[url] = variant
        liveUrls[url] = variant
        fresh += url
        return stream.copy(url = url)
    }

    fun registerLive(url: String, variant: com.nuvio.app.features.lisy.LiveTvVariant) {
        liveUrls[url] = variant
    }

    fun isLiveUrl(url: String): Boolean = liveUrls.containsKey(url)

    /** A new link for the feed of [url], for a player whose link the stream server no longer accepts. */
    fun renew(url: String): String? {
        val variant = liveUrls[url] ?: return null
        val portal = LisyxPortals.current() ?: return null
        val fresh = runCatching {
            runBlocking { withTimeoutOrNull(10_000) { portal.stream(LisyCatalog.Live, variant.entry) } }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        liveUrls[fresh] = variant
        return fresh
    }

    fun isLiveId(id: String?): Boolean = id?.startsWith(PREFIX) == true

    /** Registers [channel] for the player and returns the id that names it there. */
    fun idFor(channel: LiveTvChannel): String {
        channels[channel.id] = channel
        return PREFIX + channel.id
    }

    fun sources(serverName: String, videoId: String, portal: suspend () -> com.nuvio.app.features.lisy.LisyPortal): List<ServerStreamSource> {
        val channel = channels[videoId.removePrefix(PREFIX)] ?: return emptyList()
        lastPortal = portal
        return listOf(ServerStreamSource(serverName, preferred = true) {
            val client = portal()
            val labels = LiveTvViewModel.feedLabels(channel).toMap()
            coroutineScope {
                channel.variants.map { variant ->
                    async {
                        val url = try {
                            withTimeoutOrNull(10_000) { client.stream(LisyCatalog.Live, variant.entry) }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Throwable) {
                            null
                        }
                        url?.takeIf { it.isNotBlank() }?.let {
                            variants[it] = variant
                            liveUrls[it] = variant
                            Stream(
                                name = labels[variant.entry.id] ?: variant.entry.title,
                                title = null,
                                description = variant.entry.title,
                                url = it,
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
                                addonName = serverName,
                                addonLogo = null,
                            )
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        })
    }
}
