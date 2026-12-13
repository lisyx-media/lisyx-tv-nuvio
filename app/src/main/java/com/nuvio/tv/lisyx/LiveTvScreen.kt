@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.lisyx

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.app.features.lisy.scheduleFrom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarViewDay
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.toBitmap
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.LiveTvProgram
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.TrailerPlayer
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val cardShape = RoundedCornerShape(12.dp)
internal val pillShape = RoundedCornerShape(50)
internal val LisyxRed = com.nuvio.tv.ui.theme.LisyxColors.Red
private val clock = DateTimeFormatter.ofPattern("HH:mm")

internal fun formatTime(epochSeconds: Long): String =
    Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).format(clock)

/** The TV tab: the portal's live channels by category, opened in the Lisyx player. */
@Composable
fun LiveTvScreen(
    onPlay: (LiveTvPlayback) -> Unit,
    viewModel: LiveTvViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { viewModel.stopPreview() } }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background),
    ) {
        when (val current = state) {
            LiveTvState.Loading -> CenteredMessage(stringResource(R.string.lisyx_tv_loading))
            // No portal yet: set it up right here, the channels load as soon as it is saved.
            LiveTvState.NoPortal -> {
                val firstField = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { firstField.requestFocus() } }
                Box(modifier = Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)) {
                    IptvSettingsContent(initialFocusRequester = firstField)
                }
            }
            LiveTvState.Failed -> CenteredMessage(
                text = stringResource(R.string.lisyx_tv_failed),
                action = stringResource(R.string.action_retry),
                onAction = viewModel::retry,
            )
            is LiveTvState.Ready -> ChannelBrowser(current, viewModel, onPlay)
        }
    }
}

/** Lisyx Desktop's three TV pages. */
internal enum class TvPage { Live, Guide, Replay }

/**
 * Lisyx Desktop's TV page for the remote: Direct, Guide and Replay at the top, with the search,
 * country and favourites filters; then the categories and the page itself. On Direct, the focused
 * channel plays muted in its card; a long press opens its quality, replay and favourite actions.
 */
@Composable
private fun ChannelBrowser(
    state: LiveTvState.Ready,
    viewModel: LiveTvViewModel,
    onPlay: (LiveTvPlayback) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(TvPage.Live) }
    var selected by rememberSaveable { mutableStateOf(LiveTvViewModel.ALL) }
    var countryMenu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<LiveTvChannel?>(null) }
    var qualityFor by remember { mutableStateOf<LiveTvChannel?>(null) }
    // Kept by id so that the channel's replays are still open when a recording ends.
    var archiveForId by rememberSaveable { mutableStateOf<String?>(null) }
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val openFailed by viewModel.openFailed.collectAsStateWithLifecycle()
    var nowSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    val tabFocus = remember { FocusRequester() }
    // The channel played last gets the focus back when the player closes.
    var lastPlayedId by rememberSaveable { mutableStateOf<String?>(null) }
    val latestOnPlay by androidx.compose.runtime.rememberUpdatedState(onPlay)
    // Stable callbacks: moving the focus redraws the hero, not the whole grid.
    val play: (LiveTvChannel) -> Unit = remember(viewModel) { { lastPlayedId = it.id; viewModel.open(it) { p -> latestOnPlay(p) } } }
    // The channel the hero shows: the focused one, else the first of the list.
    var focusedId by rememberSaveable { mutableStateOf<String?>(null) }
    val onFocusChannel: (LiveTvChannel) -> Unit = remember(viewModel) {
        { channel -> focusedId = channel.id; viewModel.preview(channel) }
    }
    val onLongClickChannel: (LiveTvChannel) -> Unit = remember { { actionsFor = it } }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowSeconds = System.currentTimeMillis() / 1000
        }
    }
    LaunchedEffect(page) { if (page != TvPage.Live) viewModel.stopPreview() }

    // Replay lists only the channels the server records.
    val groups = remember(state.groups, page) {
        if (page != TvPage.Replay) state.groups else state.groups.mapIndexedNotNull { index, group ->
            group.copy(channels = group.channels.filter { channel -> channel.variants.any { it.replayAvailable } })
                .takeIf { index == 0 || it.channels.isNotEmpty() }
        }
    }
    val group = groups.firstOrNull { it.name == selected } ?: groups.first()
    val everyChannel = state.groups.first().channels
    val archiveFor = archiveForId?.let { id -> everyChannel.firstOrNull { it.id == id } }
    val empty = stringResource(
        when {
            state.query.isNotEmpty() -> R.string.lisyx_tv_no_results
            state.favoritesOnly -> R.string.lisyx_tv_no_favorites
            page == TvPage.Replay -> R.string.lisyx_tv_no_replay_channels
            else -> R.string.lisyx_tv_empty
        }
    )
    val categories: @Composable () -> Unit = {
        val firstCategory = remember { FocusRequester() }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 2.dp),
        ) {
            itemsIndexed(groups, key = { _, it -> it.name }) { index, item ->
                CategoryPill(
                    label = categoryLabel(item.name),
                    count = item.channels.size,
                    selected = item.name == group.name,
                    onClick = { selected = item.name },
                    modifier = if (index == 0) Modifier.focusRequester(firstCategory) else Modifier,
                )
            }
        }
    }

    if (archiveFor != null) {
        LiveTvArchivePage(
            channel = archiveFor,
            viewModel = viewModel,
            onBack = { archiveForId = null },
            onPlay = onPlay,
        )
    } else {
        Column(modifier = Modifier.fillMaxSize().padding(start = 48.dp, top = 6.dp, end = 48.dp)) {
            if (page == TvPage.Live) {
                val heroChannel = group.channels.firstOrNull { it.id == focusedId } ?: group.channels.firstOrNull()
                LiveHero(
                    channel = heroChannel,
                    state = state,
                    viewModel = viewModel,
                    nowSeconds = nowSeconds,
                )
                Spacer(Modifier.height(12.dp))
            }
            TopRow(
                state = state,
                page = page,
                tabFocus = tabFocus,
                onPage = { page = it },
                onSearch = { searching = true },
                onCountry = { countryMenu = true },
                onFavorites = { viewModel.setFavoritesOnly(!state.favoritesOnly) },
            )
            Spacer(Modifier.height(6.dp))
            categories()
            Spacer(Modifier.height(6.dp))
            when (page) {
                TvPage.Live -> LivePage(
                    channels = group.channels,
                    state = state,
                    viewModel = viewModel,
                    nowSeconds = nowSeconds,
                    opening = opening,
                    openFailed = openFailed,
                    emptyText = empty,
                    filterKey = "${group.name}|${state.country}|${state.favoritesOnly}|${state.query}",
                    lastPlayedId = lastPlayedId,
                    onFocusChannel = onFocusChannel,
                    onPlay = play,
                    onLongClick = onLongClickChannel,
                )
                TvPage.Guide -> LiveTvGuidePage(
                    channels = group.channels,
                    guide = state.guide,
                    viewModel = viewModel,
                    nowSeconds = nowSeconds,
                    opening = opening,
                    emptyText = empty,
                    categories = {},
                    onPlayLive = play,
                    onPlay = onPlay,
                    onLongClick = { actionsFor = it },
                )
                TvPage.Replay -> LiveTvReplayChannels(
                    channels = group.channels,
                    favorites = state.favorites,
                    viewModel = viewModel,
                    emptyText = empty,
                    categories = {},
                    onOpen = { archiveForId = it.id },
                    onLongClick = { actionsFor = it },
                )
            }
        }
    }

    actionsFor?.let { channel ->
        ChannelActions(
            channel = channel,
            favorite = channel.id in state.favorites,
            onDismiss = { actionsFor = null },
            onWatch = { actionsFor = null; play(channel) },
            onReplay = { actionsFor = null; archiveForId = channel.id },
            onQuality = { actionsFor = null; qualityFor = channel },
            onFavorite = { actionsFor = null; viewModel.toggleFavorite(channel) },
        )
    }
    qualityFor?.let { channel ->
        QualityDialog(
            channel = channel,
            selected = viewModel.selectedFeed(channel),
            onDismiss = { qualityFor = null },
            onSelect = { feed -> qualityFor = null; viewModel.setStream(channel, feed) },
        )
    }
    if (searching) {
        LisyxTextDialog(
            title = stringResource(R.string.lisyx_tv_search_title),
            initialValue = state.query,
            placeholder = stringResource(R.string.lisyx_tv_search_hint),
            keyboardType = KeyboardType.Text,
            onDismiss = { searching = false },
            onConfirm = { value ->
                searching = false
                viewModel.setQuery(value)
                selected = LiveTvViewModel.ALL
            },
        )
    }
    if (countryMenu) {
        CountryDialog(
            state = state,
            onDismiss = { countryMenu = false },
            onSelect = { option ->
                viewModel.setCountry(option)
                selected = LiveTvViewModel.ALL
                countryMenu = false
            },
        )
    }
}

/** Direct, Guide and Replay, then the filters: search, country and favourites. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TopRow(
    state: LiveTvState.Ready,
    page: TvPage,
    tabFocus: FocusRequester,
    onPage: (TvPage) -> Unit,
    onSearch: () -> Unit,
    onCountry: () -> Unit,
    onFavorites: () -> Unit,
) {
    val requesters = remember { TvPage.entries.associateWith { FocusRequester() } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .background(NuvioTheme.colors.BackgroundElevated, pillShape)
                .padding(4.dp)
                // Coming from below lands on the page shown, not on the nearest tab.
                .focusProperties { enter = { requesters.getValue(page) } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TvPage.entries.forEach { tab ->
                PageTab(
                    label = stringResource(
                        when (tab) {
                            TvPage.Live -> R.string.lisyx_tv_tab_live
                            TvPage.Guide -> R.string.lisyx_tv_tab_guide
                            TvPage.Replay -> R.string.lisyx_tv_tab_replay
                        }
                    ),
                    selected = tab == page,
                    onSelect = { if (tab != page) onPage(tab) },
                    modifier = Modifier
                        .focusRequester(requesters.getValue(tab))
                        .then(if (tab == page) Modifier.focusRequester(tabFocus) else Modifier),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        FilterPill(
            label = state.query.takeIf { it.isNotEmpty() }?.let { "« $it »" } ?: stringResource(R.string.lisyx_tv_search),
            icon = Icons.Default.Search,
            active = state.query.isNotEmpty(),
            onClick = onSearch,
        )
        FilterPill(
            label = state.country.ifEmpty { stringResource(R.string.lisyx_tv_all_countries) },
            icon = Icons.Default.Public,
            active = false,
            onClick = onCountry,
        )
        FilterPill(
            label = stringResource(if (state.favoritesOnly) R.string.lisyx_tv_favorites_only else R.string.lisyx_tv_favorites),
            icon = if (state.favoritesOnly) Icons.Default.Star else Icons.Default.StarBorder,
            active = state.favoritesOnly,
            onClick = onFavorites,
        )
    }
}

/** A tab of the TV page: like the header's tabs, moving onto it opens it. */
@Composable
private fun PageTab(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(onSelect)
    LaunchedEffect(focused) {
        if (focused) {
            delay(300)
            latest()
        }
    }
    Card(
        onClick = onSelect,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        shape = CardDefaults.shape(pillShape),
        colors = CardDefaults.colors(
            containerColor = if (selected) Color.White.copy(alpha = 0.92f) else Color.Transparent,
            contentColor = if (selected) Color.Black else NuvioTheme.colors.TextSecondary,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        scale = CardDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
        )
    }
}

/** Direct: the channels with what they show now; the focused one plays muted in its card. */
@Composable
private fun LivePage(
    channels: List<LiveTvChannel>,
    state: LiveTvState.Ready,
    viewModel: LiveTvViewModel,
    nowSeconds: Long,
    opening: String?,
    openFailed: String?,
    emptyText: String,
    filterKey: String,
    lastPlayedId: String?,
    onFocusChannel: (LiveTvChannel) -> Unit,
    onPlay: (LiveTvChannel) -> Unit,
    onLongClick: (LiveTvChannel) -> Unit,
) {
    val gridState = rememberLazyGridState()
    // Back to the top when the list changes, but not when the page comes back from the player.
    val listKey = "$filterKey|${channels.size}"
    var shownList by rememberSaveable { mutableStateOf(listKey) }
    LaunchedEffect(listKey) {
        if (listKey != shownList) {
            shownList = listKey
            gridState.scrollToItem(0)
        }
    }
    val playedFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (lastPlayedId != null && channels.any { it.id == lastPlayedId }) {
            delay(150)
            runCatching { playedFocus.requestFocus() }
        }
    }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(6),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp, start = 2.dp, end = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (channels.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextSecondary,
                    modifier = Modifier.padding(vertical = 40.dp),
                )
            }
        }
        items(channels, key = { it.id }, contentType = { "channel" }) { channel ->
            val schedule = remember(channel, state.guide) { channel.scheduleFrom(state.guide) }
            val program = schedule.firstOrNull { nowSeconds >= it.start && nowSeconds < it.end }
            val next = schedule.firstOrNull { it.start >= nowSeconds }
            val chosen = channel.variants.firstOrNull { it.entry.id in state.streams }?.entry?.id
            ChannelCard(
                channel = channel,
                program = program,
                next = next,
                nowSeconds = nowSeconds,
                favorite = channel.id in state.favorites,
                quality = chosen?.let { id -> LiveTvViewModel.feedLabels(channel).firstOrNull { it.first == id }?.second },
                viewModel = viewModel,
                opening = opening == channel.id,
                failed = openFailed == channel.id,
                modifier = if (channel.id == lastPlayedId) Modifier.focusRequester(playedFocus) else Modifier,
                onFocused = { onFocusChannel(channel) },
                onClick = { onPlay(channel) },
                onLongClick = { onLongClick(channel) },
            )
        }
    }
}

/** The focused channel, large at the top left: its muted live picture, and what it shows now and next. */
@Composable
private fun LiveHero(
    channel: LiveTvChannel?,
    state: LiveTvState.Ready,
    viewModel: LiveTvViewModel,
    nowSeconds: Long,
) {
    val height = 200.dp
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val schedule = remember(channel, state.guide) { channel?.scheduleFrom(state.guide).orEmpty() }
    val now = schedule.firstOrNull { nowSeconds >= it.start && nowSeconds < it.end }
    val next = schedule.firstOrNull { it.start >= nowSeconds }
    Row(modifier = Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Box(
            modifier = Modifier
                .height(height)
                .aspectRatio(16f / 9f)
                .clip(cardShape)
                .background(Brush.linearGradient(listOf(Color(0xFF262626), Color(0xFF161616)))),
            contentAlignment = Alignment.Center,
        ) {
            if (channel != null) {
                ChannelLogoTile(channel, Modifier.fillMaxSize()) {
                    if (now != null) {
                        ProgrammeArtwork(viewModel, now.name, now.category, now.imageUrl, channel, Modifier.fillMaxSize())
                    }
                }
            }
            val shown = preview?.takeIf { it.channelId == channel?.id }
            var playbackFailed by remember(shown?.url) { mutableStateOf(false) }
            if (shown?.url != null && !playbackFailed) {
                TrailerPlayer(
                    trailerUrl = shown.url,
                    isPlaying = true,
                    muted = true,
                    onEnded = {},
                    onError = { playbackFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (shown != null && (shown.failed || playbackFailed)) {
                Text(
                    text = stringResource(R.string.lisyx_tv_preview_unavailable),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.7f), pillShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        if (channel == null) return@Row
        Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = channel.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (channel.id in state.favorites) {
                    Icon(Icons.Default.Star, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            if (now != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Badge(stringResource(R.string.lisyx_tv_live), LisyxRed)
                    Text(
                        text = "${formatTime(now.start)} – ${formatTime(now.end)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.colors.TextSecondary,
                    )
                    ProgressLine(now, nowSeconds, Modifier.width(160.dp))
                }
                Text(
                    text = now.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (now.description.isNotBlank()) {
                    Text(
                        text = now.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.lisyx_tv_no_programme),
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextTertiary,
                )
            }
            if (next != null) {
                Text(
                    text = "${stringResource(R.string.lisyx_tv_next)} · ${formatTime(next.start)}  ${next.name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (channel.variants.size > 1) {
                    val chosen = channel.variants.firstOrNull { it.entry.id in state.streams }?.entry?.id
                    val label = chosen?.let { id -> LiveTvViewModel.feedLabels(channel).firstOrNull { it.first == id }?.second }
                    Badge(
                        "${stringResource(R.string.lisyx_tv_quality)} : ${label ?: stringResource(R.string.lisyx_tv_quality_auto)}",
                        NuvioTheme.colors.BackgroundElevated,
                    )
                }
                Text(
                    text = stringResource(R.string.lisyx_tv_hold_hint_short),
                    style = MaterialTheme.typography.labelMedium,
                    color = NuvioTheme.colors.TextTertiary,
                )
            }
        }
    }
}

@Composable
private fun ChannelActions(
    channel: LiveTvChannel,
    favorite: Boolean,
    onDismiss: () -> Unit,
    onWatch: () -> Unit,
    onReplay: () -> Unit,
    onQuality: () -> Unit,
    onFavorite: () -> Unit,
) {
    NuvioDialog(onDismiss = onDismiss, title = channel.displayName, width = 520.dp) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OptionRow(stringResource(R.string.lisyx_tv_watch_live), Modifier.focusRequester(first), onClick = onWatch)
            if (channel.variants.any { it.replayAvailable }) {
                OptionRow(stringResource(R.string.lisyx_tv_view_replays), onClick = onReplay)
            }
            if (channel.variants.size > 1) OptionRow(stringResource(R.string.lisyx_tv_quality), onClick = onQuality)
            OptionRow(
                stringResource(if (favorite) R.string.lisyx_tv_remove_favorite else R.string.lisyx_tv_add_favorite),
                onClick = onFavorite,
            )
        }
    }
}

/**
 * The picture of a programme, as on Lisyx Desktop's cards: the guide's own, else the backdrop of the
 * film or series it matches exactly on TMDB. Nothing is drawn while there is none, so the channel's
 * logo beneath stays visible.
 */
@Composable
internal fun ProgrammeArtwork(
    viewModel: LiveTvViewModel,
    title: String,
    category: String?,
    imageUrl: String?,
    channel: LiveTvChannel?,
    modifier: Modifier = Modifier,
) {
    var image by remember(title, imageUrl) { mutableStateOf<String?>(null) }
    LaunchedEffect(title, imageUrl) { image = viewModel.artwork(title, category, imageUrl) }
    val url = image ?: return
    var loaded by remember(url) { mutableStateOf(false) }
    Box(modifier) {
        AsyncImage(
            model = url,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            onError = { image = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (loaded && channel?.logo != null) {
            ChannelLogoTile(
                channel = channel,
                logoFraction = 0.8f,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .size(width = 46.dp, height = 30.dp)
                    .clip(RoundedCornerShape(7.dp)),
            )
        }
    }
}

@Composable
private fun FilterPill(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = CardDefaults.shape(pillShape),
        colors = CardDefaults.colors(
            // An active filter is red, so that a filtered list is never mistaken for the full one.
            containerColor = if (active) LisyxRed else NuvioTheme.colors.BackgroundElevated,
            contentColor = if (active) Color.White else NuvioTheme.colors.TextPrimary,
            focusedContainerColor = Color.White,
            focusedContentColor = if (active) LisyxRed else Color.Black,
        ),
        scale = CardDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.Bold else null, maxLines = 1)
        }
    }
}

@Composable
private fun ChannelCard(
    channel: LiveTvChannel,
    program: LiveTvProgram?,
    next: LiveTvProgram?,
    nowSeconds: Long,
    favorite: Boolean,
    quality: String?,
    viewModel: LiveTvViewModel,
    opening: Boolean,
    failed: Boolean,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Card(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocused()
                },
            shape = CardDefaults.shape(cardShape),
            colors = CardDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
            border = CardDefaults.border(
                border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), shape = cardShape),
                focusedBorder = Border(BorderStroke(2.dp, Color.White.copy(alpha = 0.9f)), shape = cardShape),
            ),
            scale = CardDefaults.scale(focusedScale = 1.05f),
        ) {
            ChannelLogoTile(channel, Modifier.fillMaxSize()) {
                if (program != null) {
                    ProgrammeArtwork(viewModel, program.name, program.category, program.imageUrl, channel, Modifier.fillMaxSize())
                }
                if (favorite) {
                    Icon(
                        Icons.Default.Star,
                        contentDescription = stringResource(R.string.lisyx_tv_favorites),
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                            .padding(3.dp)
                            .size(14.dp),
                    )
                }
                if (quality != null) {
                    Text(
                        text = quality,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(Color.Black.copy(alpha = 0.65f), pillShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(24.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
                if (opening || failed) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(if (opening) R.string.lisyx_tv_opening else R.string.lisyx_tv_unavailable),
                            style = MaterialTheme.typography.labelMedium,
                            color = NuvioTheme.colors.TextPrimary,
                            modifier = Modifier
                                .padding(6.dp)
                                .background(Color.Black.copy(alpha = 0.6f), pillShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                if (program != null) ProgressLine(program, nowSeconds, Modifier.align(Alignment.BottomStart).fillMaxWidth())
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = channel.displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (program != null) {
                Text(
                    text = "${formatTime(program.start)} – ${formatTime(program.end)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NuvioTheme.colors.TextTertiary,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = program?.name ?: stringResource(R.string.lisyx_tv_no_programme),
            style = MaterialTheme.typography.bodySmall,
            color = if (focused) NuvioTheme.colors.TextSecondary else NuvioTheme.colors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Badge(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        maxLines = 1,
        modifier = Modifier.background(color, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
internal fun ProgressLine(program: LiveTvProgram, nowSeconds: Long, modifier: Modifier = Modifier) {
    val span = (program.end - program.start).coerceAtLeast(1)
    val progress = ((nowSeconds - program.start).toFloat() / span).coerceIn(0f, 1f)
    Box(modifier = modifier.height(3.dp).background(Color.White.copy(alpha = 0.18f))) {
        Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(progress).background(LisyxRed))
    }
}

@Composable
private fun QualityDialog(
    channel: LiveTvChannel,
    selected: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.lisyx_tv_quality), subtitle = channel.displayName, width = 520.dp) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        val options = listOf<Pair<String?, String>>(null to stringResource(R.string.lisyx_tv_quality_auto)) +
            LiveTvViewModel.feedLabels(channel)
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(options) { _, (id, label) ->
                CategoryPill(
                    label = label,
                    count = null,
                    selected = id == selected,
                    onClick = { onSelect(id) },
                    modifier = Modifier.fillMaxWidth().then(if (id == selected) Modifier.focusRequester(first) else Modifier),
                )
            }
        }
    }
}

@Composable
private fun CountryDialog(state: LiveTvState.Ready, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val allCountries = stringResource(R.string.lisyx_tv_all_countries)
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.lisyx_tv_country), width = 520.dp) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val options = listOf("") + state.countries
            itemsIndexed(options) { index, option ->
                CategoryPill(
                    label = option.ifEmpty { allCountries },
                    count = null,
                    selected = option == state.country,
                    onClick = { onSelect(option) },
                    modifier = Modifier.fillMaxWidth()
                        .then(if (option == state.country || (index == 0 && state.country !in options)) Modifier.focusRequester(first) else Modifier),
                )
            }
        }
    }
}

@Composable
internal fun OptionRow(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    CategoryPill(label = label, count = null, selected = false, onClick = onClick, modifier = modifier.fillMaxWidth())
}

@Composable
private fun categoryLabel(name: String): String = when {
    name == LiveTvViewModel.ALL -> stringResource(R.string.lisyx_tv_all_channels)
    name == LiveTvViewModel.SEARCH -> stringResource(R.string.lisyx_tv_search_results)
    LiveTvViewModel.isUnsorted(name) -> stringResource(R.string.lisyx_tv_other_channels)
    else -> name
}

@Composable
internal fun CategoryPill(
    label: String,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = CardDefaults.shape(pillShape),
        colors = CardDefaults.colors(
            containerColor = if (selected) LisyxRed else NuvioTheme.colors.BackgroundElevated,
            contentColor = if (selected) Color.White else NuvioTheme.colors.TextSecondary,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        scale = CardDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (count == null) Modifier.weight(1f, fill = false) else Modifier,
            )
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

/** The channel's logo on a tile; dark wordmarks get a light tile, as on Lisyx Desktop. */
@Composable
internal fun ChannelLogoTile(
    channel: LiveTvChannel,
    modifier: Modifier = Modifier,
    logoFraction: Float = 0.55f,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {},
) {
    var logoLoaded by remember(channel.logo) { mutableStateOf(false) }
    var lightPlate by remember(channel.logo) { mutableStateOf(false) }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                if (lightPlate) listOf(Color(0xFFDFE1E6), Color(0xFFB9BFCA))
                else listOf(Color(0xFF262626), Color(0xFF161616))
            )
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (!logoLoaded) {
            Text(
                text = channel.displayName,
                style = MaterialTheme.typography.labelLarge,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(8.dp),
            )
        }
        if (channel.logo != null) {
            AsyncImage(
                model = channel.logo,
                contentDescription = channel.name,
                contentScale = ContentScale.Fit,
                onSuccess = { success ->
                    logoLoaded = true
                    lightPlate = runCatching { needsLightPlate(success.result.image.toBitmap()) }.getOrDefault(false)
                },
                onError = { logoLoaded = false; lightPlate = false },
                modifier = Modifier.fillMaxSize(logoFraction),
            )
        }
        content()
    }
}

/** True when the logo's visible pixels are mostly dark, so a dark tile would hide it. */
private fun needsLightPlate(source: android.graphics.Bitmap): Boolean {
    val bitmap = if (source.config == android.graphics.Bitmap.Config.HARDWARE) {
        source.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
    } else source
    var visible = 0
    var luminance = 0.0
    val steps = 24
    for (y in 0 until steps) for (x in 0 until steps) {
        val pixel = bitmap.getPixel(x * (bitmap.width - 1) / (steps - 1), y * (bitmap.height - 1) / (steps - 1))
        if (android.graphics.Color.alpha(pixel) < 128) continue
        visible++
        luminance += (0.2126 * android.graphics.Color.red(pixel) + 0.7152 * android.graphics.Color.green(pixel) +
            0.0722 * android.graphics.Color.blue(pixel)) / 255.0
    }
    return visible > 0 && luminance / visible < 0.28
}

@Composable
internal fun CenteredMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    val actionFocus = remember { FocusRequester() }
    LaunchedEffect(action) { if (action != null) runCatching { actionFocus.requestFocus() } }
    Column(
        modifier = Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary)
        if (action != null) {
            Button(onClick = onAction, modifier = Modifier.focusRequester(actionFocus)) { Text(action) }
        }
    }
}
