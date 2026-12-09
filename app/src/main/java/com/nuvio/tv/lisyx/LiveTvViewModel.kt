package com.nuvio.tv.lisyx

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.features.lisy.LisyCatalog
import com.nuvio.app.features.lisy.LisyPortal
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.LiveTvProgram
import com.nuvio.app.features.lisy.requiresParentalPin
import com.nuvio.app.features.lisy.scheduleFrom
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LiveTvGroup(val name: String, val channels: List<LiveTvChannel>)

sealed interface LiveTvState {
    data object Loading : LiveTvState
    data object NoPortal : LiveTvState
    data object Failed : LiveTvState
    data class Ready(
        val portalName: String,
        val groups: List<LiveTvGroup>,
        val guide: Map<String, List<LiveTvProgram>> = emptyMap(),
    ) : LiveTvState
}

/** A resolved live stream, ready for the player. */
data class LiveTvPlayback(val channel: LiveTvChannel, val url: String)

@HiltViewModel
class LiveTvViewModel @Inject constructor(
    private val store: LisyxPortalStore,
) : ViewModel() {
    private val mutableState = MutableStateFlow<LiveTvState>(LiveTvState.Loading)
    val state: StateFlow<LiveTvState> = mutableState.asStateFlow()

    private val mutableOpening = MutableStateFlow<String?>(null)
    /** Id of the channel whose stream is being resolved. */
    val opening: StateFlow<String?> = mutableOpening.asStateFlow()

    private val mutableOpenFailed = MutableStateFlow<String?>(null)
    val openFailed: StateFlow<String?> = mutableOpenFailed.asStateFlow()

    private var portal: LisyPortal? = null
    private var loadJob: Job? = null
    private val reload = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            store.server.collectLatest { server ->
                if (server == null) {
                    portal = null
                    mutableState.value = LiveTvState.NoPortal
                    return@collectLatest
                }
                reload.collectLatest {
                    val client = LisyxPortals.portal(server)
                    portal = client
                    mutableState.value = LiveTvState.Loading
                    val channels = try {
                        client.liveChannels().filterNot { it.requiresParentalPin }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        null
                    }
                    if (channels == null) {
                        mutableState.value = LiveTvState.Failed
                        return@collectLatest
                    }
                    mutableState.value = LiveTvState.Ready(server.name, group(channels))
                    // The guide is a large download: show the channels first, then fill in what is on.
                    val guide = try {
                        client.liveGuide()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        emptyMap()
                    }
                    mutableState.update { current ->
                        if (current is LiveTvState.Ready) current.copy(guide = guide) else current
                    }
                }
            }
        }
    }

    fun retry() {
        reload.value++
    }

    fun clearOpenFailure() {
        mutableOpenFailed.value = null
    }

    /** Resolves the channel's stream, trying each feed until one answers. */
    fun open(channel: LiveTvChannel, onReady: (LiveTvPlayback) -> Unit) {
        val client = portal ?: return
        if (mutableOpening.value != null) return
        mutableOpening.value = channel.id
        mutableOpenFailed.value = null
        viewModelScope.launch {
            var url: String? = null
            for (variant in channel.variants) {
                url = try {
                    client.stream(LisyCatalog.Live, variant.entry)
                } catch (cancel: CancellationException) {
                    mutableOpening.value = null
                    throw cancel
                } catch (_: Throwable) {
                    null
                }
                if (url != null) break
            }
            mutableOpening.value = null
            if (url != null) onReady(LiveTvPlayback(channel, url)) else mutableOpenFailed.value = channel.id
        }
    }

    companion object {
        const val ALL = "\u0000all"
        private const val UNSORTED = "\u0000none"

        private val order = listOf(
            "Généralistes", "Cinéma", "Séries", "Sport", "Actualités", "Jeunesse", "Découverte",
            "Divertissement", "Musique", "Événements", "Régionales",
        ).withIndex().associate { it.value to it.index }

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
    }
}
