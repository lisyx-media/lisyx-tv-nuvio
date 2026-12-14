package com.nuvio.tv.lisyx

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.features.lisy.LisyCatalog
import com.nuvio.app.features.lisy.LisyPortal
import com.nuvio.app.features.lisy.LisyServer
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.LiveTvProgram
import com.nuvio.app.features.lisy.LiveTvReplayProgram
import com.nuvio.app.features.lisy.foldLisyAccents
import com.nuvio.app.features.lisy.scheduleFrom
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import javax.inject.Inject

data class LiveTvGroup(val name: String, val channels: List<LiveTvChannel>)

sealed interface LiveTvState {
    data object Loading : LiveTvState
    data object NoPortal : LiveTvState
    data object Failed : LiveTvState
    data class Ready(
        val portalName: String,
        /** Categories of the channels that pass the country, favourites and search filters. */
        val groups: List<LiveTvGroup>,
        val guide: Map<String, List<LiveTvProgram>> = emptyMap(),
        val countries: List<String> = emptyList(),
        val country: String = "",
        val favoritesOnly: Boolean = false,
        val favorites: Set<String> = emptySet(),
        /** Feed ids chosen by the user, see [LisyxPortalStore.streams]. */
        val streams: Set<String> = emptySet(),
        val query: String = "",
    ) : LiveTvState
}

/** A resolved stream, ready for the player: the channel live, or one of its replays. */
data class LiveTvPlayback(
    val channel: LiveTvChannel,
    val url: String,
    val title: String = channel.name,
    /** The player's id for the channel's other qualities; null for a replay. */
    val sourcesId: String? = LisyxLiveSources.idFor(channel),
)

/** The focused channel's muted preview: [url] is null while it resolves. */
data class LiveTvPreview(val channelId: String, val url: String? = null, val failed: Boolean = false)

/** A channel's recordings, day by day, newest day first; filled in as each day answers. */
data class LiveTvArchive(
    val days: List<String> = emptyList(),
    val programs: Map<String, List<LiveTvReplayProgram>> = emptyMap(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val loadedAt: Long = 0,
)

@HiltViewModel
class LiveTvViewModel @Inject constructor(
    private val store: LisyxPortalStore,
    private val repository: LiveTvRepository,
    private val catalog: LisyxCatalog,
) : ViewModel() {
    private val mutableState = MutableStateFlow<LiveTvState>(LiveTvState.Loading)
    val state: StateFlow<LiveTvState> = mutableState.asStateFlow()

    private val mutableOpening = MutableStateFlow<String?>(null)
    /** Id of the channel (or replay) whose stream is being resolved. */
    val opening: StateFlow<String?> = mutableOpening.asStateFlow()

    private val mutableOpenFailed = MutableStateFlow<String?>(null)
    val openFailed: StateFlow<String?> = mutableOpenFailed.asStateFlow()

    private val mutablePreview = MutableStateFlow<LiveTvPreview?>(null)
    val preview: StateFlow<LiveTvPreview?> = mutablePreview.asStateFlow()

    private var portals: Portals? = null
    private val reload = MutableStateFlow(0)
    private val favoritesOnly = MutableStateFlow(false)
    private val query = MutableStateFlow("")
    private var previewJob: Job? = null

    /** One client per use, as on Lisyx Desktop: a long guide request never delays a channel. */
    private class Portals(val server: LisyServer) {
        val main: LisyPortal = LisyxPortals.portal(server)
        val preview: LisyPortal = LisyxPortals.portal(server)
        val guide: LisyPortal = LisyxPortals.portal(server)
        val refresh: LisyPortal = LisyxPortals.portal(server)
    }

    init {
        viewModelScope.launch {
            store.server.collectLatest { server ->
                stopPreview()
                if (server == null) {
                    portals = null
                    mutableState.value = LiveTvState.NoPortal
                    return@collectLatest
                }
                // A new server must not show the previous one's channels while its own load.
                mutableState.value = LiveTvState.Loading
                val clients = Portals(server).also { portals = it }
                reload.collectLatest {
                    store.country.collectLatest { country -> show(clients, country) }
                }
            }
        }
    }

    private suspend fun show(clients: Portals, country: String) {
        val server = clients.server
        if (mutableState.value !is LiveTvState.Ready) mutableState.value = LiveTvState.Loading
        val lineup = try {
            repository.lineup(server, country, clients.main)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            mutableState.value = LiveTvState.Failed
            return
        }
        val current = MutableStateFlow(lineup)
        val guide = MutableStateFlow(repository.cachedGuide(server, country).orEmpty())
        coroutineScope {
            // A lineup older than six hours is shown at once and replaced when the new one is in.
            launch {
                try {
                    if (repository.refreshIfStale(server, clients.refresh)) {
                        current.value = repository.lineup(server, country, clients.main)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                }
            }
            // What is on now, refreshed every fifteen minutes.
            launch {
                // Programmes on now taken from the channels' short guides, kept across refreshes while they last.
                var found = emptyMap<String, List<LiveTvProgram>>()
                val unanswered = mutableMapOf<String, Long>()
                while (true) {
                    val loaded = try {
                        guide.value = withFound(repository.guide(server, country, current.value.channels, clients.guide), found)
                        true
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        false
                    }
                    found = fillNowPlaying(current.value.channels, guide, clients.guide, found, unanswered)
                    // A failed or empty guide is asked again a minute later.
                    delay(if (loaded) 15 * 60_000L else 60_000L)
                }
            }
            val filters = combine(store.favorites, favoritesOnly, query, store.streams) { favorites, onlyFavorites, search, streams ->
                Filters(favorites, onlyFavorites, search.trim(), streams)
            }
            combine(current, guide, filters) { channels, programmes, filter ->
                val nowSeconds = System.currentTimeMillis() / 1000
                val needle = filter.query.fold()
                val matching = channels.channels.filter { channel ->
                    (!filter.favoritesOnly || channel.id in filter.favorites) &&
                        (needle.isEmpty() || channel.name.fold().contains(needle) ||
                            nowPlaying(channel, programmes, nowSeconds)?.name?.fold()?.contains(needle) == true)
                }
                // As on Lisyx Desktop: the channels with a programme on now first, each part in the portal's order.
                val visible = if (programmes.isEmpty()) matching else {
                    val (listed, unlisted) = matching.partition { nowPlaying(it, programmes, nowSeconds) != null }
                    listed + unlisted
                }
                LiveTvState.Ready(
                    portalName = server.name,
                    groups = if (needle.isEmpty()) group(visible) else listOf(LiveTvGroup(SEARCH, visible)),
                    guide = programmes,
                    countries = channels.countries,
                    country = country,
                    favoritesOnly = filter.favoritesOnly,
                    favorites = filter.favorites,
                    streams = filter.streams,
                    query = filter.query,
                )
            }.flowOn(Dispatchers.Default).collect { mutableState.value = it }
        }
    }

    private fun withFound(
        guide: Map<String, List<LiveTvProgram>>,
        found: Map<String, List<LiveTvProgram>>,
    ): Map<String, List<LiveTvProgram>> =
        if (found.isEmpty()) guide else guide + found.mapValues { (id, programmes) -> guide[id].orEmpty() + programmes }

    /**
     * Some portals' guide leaves out the programme on now, or whole channels. For every channel with
     * nothing on now, it is read in the channel's short guide, which every quality is tried for.
     * A channel whose qualities have none is asked again an hour later only.
     */
    private suspend fun fillNowPlaying(
        channels: List<LiveTvChannel>,
        guide: MutableStateFlow<Map<String, List<LiveTvProgram>>>,
        portal: LisyPortal,
        previous: Map<String, List<LiveTvProgram>>,
        unanswered: MutableMap<String, Long>,
    ): Map<String, List<LiveTvProgram>> {
        val startSeconds = System.currentTimeMillis() / 1000
        val found = previous.mapValues { (_, programmes) -> programmes.filter { it.end > startSeconds } }
            .filterValues { it.isNotEmpty() }.toMutableMap()
        val batch = mutableMapOf<String, List<LiveTvProgram>>()
        fun publish() {
            if (batch.isEmpty()) return
            guide.update { withFound(it, batch) }
            batch.clear()
        }
        for (channel in channels) {
            val now = System.currentTimeMillis() / 1000
            val schedule = channel.scheduleFrom(guide.value)
            if (schedule.any { now >= it.start && now < it.end }) continue
            if (unanswered[channel.id]?.let { now - it < 3600 } == true) continue
            val programmes = try {
                portal.nowAndNext(channel)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                continue
            }.filter { it.end > now }
            if (programmes.none { now >= it.start }) {
                unanswered[channel.id] = now
                continue
            }
            val id = channel.variants.first().entry.id
            found[id] = programmes
            batch[id] = programmes
            // The cards fill in as the answers come, without a new screen for every channel.
            if (batch.size >= 12) publish()
        }
        publish()
        return found
    }

    private data class Filters(val favorites: Set<String>, val favoritesOnly: Boolean, val query: String, val streams: Set<String>)

    fun setFavoritesOnly(value: Boolean) {
        favoritesOnly.value = value
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setCountry(country: String) {
        viewModelScope.launch { store.setCountry(country) }
    }

    fun toggleFavorite(channel: LiveTvChannel) {
        viewModelScope.launch { store.toggleFavorite(channel.id) }
    }

    /** Chooses the channel's feed, or automatic with null. The preview follows the choice. */
    fun setStream(channel: LiveTvChannel, feedId: String?) {
        viewModelScope.launch {
            store.setStream(channel.variants.map { it.entry.id }.toSet(), feedId)
            if (mutablePreview.value?.channelId == channel.id) {
                stopPreview()
                preview(channel, delayMs = 0, preferred = feedId)
            }
        }
    }

    fun retry() {
        reload.value++
    }

    fun clearOpenFailure() {
        mutableOpenFailed.value = null
    }

    /** The feed the user chose for [channel], if any. */
    fun selectedFeed(channel: LiveTvChannel): String? {
        val streams = (mutableState.value as? LiveTvState.Ready)?.streams.orEmpty()
        return channel.variants.firstOrNull { it.entry.id in streams }?.entry?.id
    }

    /** Starts the focused channel's preview after a second on it; null stops it. */
    fun preview(channel: LiveTvChannel?, delayMs: Long = 1_000, preferred: String? = channel?.let(::selectedFeed)) {
        if (channel == null) {
            stopPreview()
            return
        }
        if (mutablePreview.value?.channelId == channel.id) return
        previewJob?.cancel()
        val client = portals?.preview ?: return
        mutablePreview.value = LiveTvPreview(channel.id)
        previewJob = viewModelScope.launch {
            delay(delayMs)
            val url = resolve(client, channel, preferred)
            mutablePreview.value = LiveTvPreview(channel.id, url, failed = url == null)
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        mutablePreview.value = null
    }

    /** Resolves the channel's stream: the chosen feed first, then each other feed until one answers. */
    fun open(channel: LiveTvChannel, onReady: (LiveTvPlayback) -> Unit) {
        val client = portals?.main ?: return
        if (mutableOpening.value != null) return
        // Portals often allow one stream per device: the preview must end before the channel opens.
        stopPreview()
        mutableOpening.value = channel.id
        mutableOpenFailed.value = null
        viewModelScope.launch {
            val url = try {
                resolve(client, channel, selectedFeed(channel))
            } finally {
                mutableOpening.value = null
            }
            if (url != null) onReady(LiveTvPlayback(channel, url)) else mutableOpenFailed.value = channel.id
        }
    }

    private suspend fun resolve(client: LisyPortal, channel: LiveTvChannel, preferred: String?): String? {
        val feeds = channel.variants.sortedByDescending { it.entry.id == preferred }
        for (feed in feeds) {
            val url = try {
                withTimeoutOrNull(12_000) { client.stream(LisyCatalog.Live, feed.entry) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            }
            if (!url.isNullOrBlank()) return url
        }
        return null
    }

    fun playReplay(channel: LiveTvChannel, replay: LiveTvReplayProgram, onReady: (LiveTvPlayback) -> Unit) {
        val client = portals?.guide ?: return
        if (mutableOpening.value != null) return
        stopPreview()
        mutableOpening.value = replay.id
        mutableOpenFailed.value = null
        viewModelScope.launch {
            val url = try {
                attempt { client.replayStream(replay) }
            } finally {
                mutableOpening.value = null
            }
            if (!url.isNullOrBlank()) onReady(LiveTvPlayback(channel, url, "${channel.name} · ${replay.title}", sourcesId = null))
            else mutableOpenFailed.value = replay.id
        }
    }

    // ---- Guide by day -------------------------------------------------------------------------

    private val mutableDaySchedules = MutableStateFlow<Map<String, List<LiveTvProgram>>>(emptyMap())
    /** Programmes by "channel id|date", for the guide away from the next three hours. */
    val daySchedules: StateFlow<Map<String, List<LiveTvProgram>>> = mutableDaySchedules.asStateFlow()
    private val dayRequests = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val dayPermits = kotlinx.coroutines.sync.Semaphore(4)

    /** Loads [channel]'s programmes of [date] once; the guide rows ask for what they show. */
    fun requestDay(channel: LiveTvChannel, date: String) {
        val key = "${channel.id}|$date"
        if (key in mutableDaySchedules.value || !dayRequests.add(key)) return
        val client = portals?.guide ?: run { dayRequests.remove(key); return }
        viewModelScope.launch {
            val programmes = dayPermits.withPermit {
                try {
                    client.guideForDay(channel, date)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    null
                }
            }
            dayRequests.remove(key)
            // A failed day shows as empty rather than loading forever; it is asked again next visit.
            mutableDaySchedules.update { current ->
                // A few hundred rows at most: the oldest requests go first.
                val trimmed = if (current.size >= 600) current.entries.drop(100).associate { it.toPair() } else current
                trimmed + (key to programmes.orEmpty())
            }
            if (programmes == null) {
                delay(120_000)
                mutableDaySchedules.update { it - key }
            }
        }
    }

    /** The days the guide covers, oldest first, kept for the session. */
    private var knownGuideDays: List<String>? = null

    suspend fun guideDays(): List<String> {
        knownGuideDays?.let { return it }
        val client = portals?.guide ?: return listOf(LocalDate.now().toString())
        val days = (attempt { client.guideDays() }.orEmpty() + LocalDate.now().toString()).distinct().sorted()
        return days.also { if (it.size > 1) knownGuideDays = it }
    }

    /** The recording of a programme that has aired, when the server keeps one. */
    suspend fun lookupReplay(channel: LiveTvChannel, program: LiveTvProgram): LiveTvReplayProgram? {
        if (channel.variants.none { it.replayAvailable }) return null
        val client = portals?.guide ?: return null
        return attempt { client.guideReplay(channel, program) }
    }

    // ---- Replay ---------------------------------------------------------------------------------

    private val mutableArchives = MutableStateFlow<Map<String, LiveTvArchive>>(emptyMap())
    /** The channels' recordings by channel id, as far as they are loaded. */
    val archives: StateFlow<Map<String, LiveTvArchive>> = mutableArchives.asStateFlow()
    private val archiveJobs = mutableMapOf<String, Job>()

    /**
     * Lists [channel]'s recordings, three days at a time and newest first, as Lisyx Desktop does.
     * What is loaded stays ten minutes, so going back to a channel is instant; focusing a channel in
     * the replay list starts this early.
     */
    fun loadArchive(channel: LiveTvChannel, force: Boolean = false) {
        if (channel.variants.none { it.replayAvailable }) return
        val known = mutableArchives.value[channel.id]
        if (!force && known != null && (known.loading || System.currentTimeMillis() - known.loadedAt < 10 * 60_000L && !known.failed)) return
        val client = portals?.guide ?: return
        archiveJobs[channel.id]?.cancel()
        fun edit(change: (LiveTvArchive) -> LiveTvArchive) = mutableArchives.update { all ->
            val trimmed = if (all.size >= 24 && channel.id !in all) all.entries.drop(1).associate { it.toPair() } else all
            trimmed + (channel.id to change(trimmed[channel.id] ?: LiveTvArchive()))
        }
        edit { it.copy(loading = true, failed = false) }
        archiveJobs[channel.id] = viewModelScope.launch {
            try {
                val checked = mutableSetOf<String>()
                client.discoverReplayDays(channel) { day, programmes ->
                    checked += day
                    edit { archive ->
                        val programs = if (programmes.isEmpty()) archive.programs - day else archive.programs + (day to programmes)
                        archive.copy(programs = programs, days = programs.keys.sortedDescending())
                    }
                }
                edit { archive ->
                    val programs = archive.programs.filterKeys { it in checked }
                    archive.copy(programs = programs, days = programs.keys.sortedDescending(), loading = false, loadedAt = System.currentTimeMillis())
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                edit { it.copy(loading = false, failed = true, loadedAt = System.currentTimeMillis()) }
            }
        }
    }

    // ---- Pictures -------------------------------------------------------------------------------

    /** The programme's picture: the guide's own, else Lisyx Desktop's exact TMDB match. */
    suspend fun artwork(title: String, category: String?, imageUrl: String?): String? =
        imageUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            ?: attempt { catalog.programmeArtwork(title, category) }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Throwable) {
        null
    }

    companion object {
        const val ALL = "\u0000all"
        const val SEARCH = "\u0000search"
        private const val UNSORTED = "\u0000none"

        private val order = listOf(
            "Généralistes", "Cinéma", "Séries", "Sport", "Actualités", "Jeunesse", "Découverte",
            "Divertissement", "Musique", "Événements", "Régionales",
        ).withIndex().associate { it.value to it.index }

        private fun String.fold() = lowercase().foldLisyAccents()

        /** All channels first, then Lisyx Desktop's editorial categories, then the rest by name. */
        fun group(channels: List<LiveTvChannel>): List<LiveTvGroup> {
            val byCategory = channels
                .flatMap { channel -> channel.categories.ifEmpty { setOf(UNSORTED) }.map { it to channel } }
                .groupBy({ it.first }, { it.second })
            val categories = byCategory.keys.sortedWith(
                compareBy<String> { if (it == UNSORTED) Int.MAX_VALUE else order[it] ?: order.size }.thenBy { it }
            )
            return listOf(LiveTvGroup(ALL, channels)) + categories.map { LiveTvGroup(it, byCategory.getValue(it)) }
        }

        fun isUnsorted(name: String) = name == UNSORTED

        /** The programme on now, if the guide has it. */
        fun nowPlaying(channel: LiveTvChannel, guide: Map<String, List<LiveTvProgram>>, nowSeconds: Long): LiveTvProgram? =
            channel.scheduleFrom(guide).firstOrNull { nowSeconds >= it.start && nowSeconds < it.end }

        /** The programme after the one on now. */
        fun nextUp(channel: LiveTvChannel, guide: Map<String, List<LiveTvProgram>>, nowSeconds: Long): LiveTvProgram? =
            channel.scheduleFrom(guide).firstOrNull { it.start >= nowSeconds }

        private val qualityTokens = Regex(
            """(?<![A-Z0-9])(FULL[ -]?HD|FHD|UHD|[48]K|HD|SD|HDR10\+?|HDR|HEVC?|[HX]\.?26[45]|(?:2160|1080|720)[PI]|\d{2}\s?FPS|RAW)(?![A-Z0-9])"""
        )

        /** Lisyx Desktop's names for a channel's feeds: their quality, and language when they differ. */
        fun feedLabels(channel: LiveTvChannel): List<Pair<String, String>> {
            val showLanguages = channel.country == null ||
                channel.variants.mapNotNull { it.language?.uppercase() }.distinct().size > 1
            val names = channel.variants.map { variant ->
                val name = variant.entry.title.uppercase().replace("ᴴᴰ", " HD").replace("ᶠᴴᴰ", " FHD").replace("ᵁᴴᴰ", " UHD")
                val quality = qualityTokens.findAll(name).map { if (it.value == "HEV") "HEVC" else it.value }
                    .distinct().joinToString(" · ").ifBlank { "Source" }
                val language = variant.language?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && showLanguages }
                listOfNotNull(quality, language).joinToString(" · ")
            }
            val counts = names.groupingBy { it }.eachCount()
            val seen = mutableMapOf<String, Int>()
            return channel.variants.mapIndexed { index, variant ->
                val name = names[index]
                val number = (seen[name] ?: 0) + 1
                seen[name] = number
                variant.entry.id to if (name == "Source" || counts.getValue(name) > 1) "$name · $number" else name
            }
        }
    }
}
