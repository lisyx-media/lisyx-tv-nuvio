@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.lisyx

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.LiveTvProgram
import com.nuvio.app.features.lisy.LiveTvReplayProgram
import com.nuvio.app.features.lisy.scheduleFrom
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val HalfHour = 1800L
private const val Ticks = 4
private const val Span = HalfHour * Ticks
private val ChannelColumn = 180.dp
private val RowHeight = 62.dp
private val LiveCell = Color(0xFF3A242B)
private val GuideAccent = Color(0xFFFF6475)

private fun localDate(epochSeconds: Long): LocalDate =
    Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).toLocalDate()

private fun startOfDay(date: LocalDate): Long = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()

/**
 * Lisyx Desktop's programme guide: two hours of the channels' programmes, a day at a time. The days,
 * "now" and earlier / later sit above the grid; at the edge of the window the remote moves it by an
 * hour. A programme opens its sheet, from which it plays live or as a replay.
 */
@Composable
internal fun LiveTvGuidePage(
    channels: List<LiveTvChannel>,
    guide: Map<String, List<LiveTvProgram>>,
    viewModel: LiveTvViewModel,
    nowSeconds: Long,
    opening: String?,
    emptyText: String,
    categories: @Composable () -> Unit,
    onPlayLive: (LiveTvChannel) -> Unit,
    onPlay: (LiveTvPlayback) -> Unit,
    onLongClick: (LiveTvChannel) -> Unit,
) {
    var userStart by rememberSaveable { mutableStateOf<Long?>(null) }
    val start = userStart ?: (nowSeconds / HalfHour * HalfHour)
    val end = start + Span
    var days by remember { mutableStateOf(listOf(LocalDate.now().toString())) }
    LaunchedEffect(Unit) { days = viewModel.guideDays() }
    val daySchedules by viewModel.daySchedules.collectAsStateWithLifecycle()
    var selection by remember { mutableStateOf<Pair<LiveTvChannel, LiveTvProgram>?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(channels.firstOrNull()?.id, channels.size) { listState.scrollToItem(0) }

    val day = localDate(start)
    val dayIndex = days.indexOf(day.toString())
    val earliest = days.firstOrNull()?.let { startOfDay(LocalDate.parse(it)) } ?: start
    val latest = days.lastOrNull()?.let { startOfDay(LocalDate.parse(it).plusDays(1)) } ?: end
    fun move(to: Long) {
        userStart = to.coerceIn(earliest, maxOf(earliest, latest - Span))
    }
    fun selectDay(date: String) {
        move(startOfDay(LocalDate.parse(date)) + (start - startOfDay(day)).coerceIn(0, 86_399))
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GuideButton(
                label = null,
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                enabled = dayIndex > 0,
                onClick = { days.getOrNull(dayIndex - 1)?.let(::selectDay) },
            )
            Text(
                text = dayLabel(day.toString(), LocalDate.now().toString()),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = NuvioTheme.colors.TextPrimary,
            )
            GuideButton(
                label = null,
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                enabled = dayIndex in 0 until days.lastIndex,
                onClick = { days.getOrNull(dayIndex + 1)?.let(::selectDay) },
            )
            Spacer(Modifier.weight(1f))
            GuideButton(label = stringResource(R.string.lisyx_tv_now), dot = true, onClick = { userStart = null })
            GuideButton(
                label = stringResource(R.string.lisyx_tv_earlier),
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                enabled = start > earliest,
                onClick = { move(start - Span) },
            )
            GuideButton(
                label = stringResource(R.string.lisyx_tv_later),
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                enabled = end < latest,
                onClick = { move(start + Span) },
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val trackWidth = (maxWidth - ChannelColumn - 8.dp).coerceAtLeast(0.dp)
            Column {
                Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.lisyx_tv_channel_column),
                        style = MaterialTheme.typography.labelMedium,
                        color = NuvioTheme.colors.TextTertiary,
                        modifier = Modifier.width(ChannelColumn + 8.dp),
                    )
                    repeat(Ticks) { tick ->
                        Text(
                            text = formatTime(start + HalfHour * tick),
                            style = MaterialTheme.typography.labelMedium,
                            color = NuvioTheme.colors.TextTertiary,
                            modifier = Modifier.weight(1f).padding(start = 4.dp),
                        )
                    }
                }
                if (channels.isEmpty()) {
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.titleMedium,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.padding(vertical = 40.dp),
                    )
                }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 40.dp, top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(channels, key = { it.id }) { channel ->
                        GuideRow(
                            channel = channel,
                            guide = guide,
                            daySchedules = daySchedules,
                            viewModel = viewModel,
                            start = start,
                            end = end,
                            trackWidth = trackWidth,
                            nowSeconds = nowSeconds,
                            opening = opening == channel.id,
                            canGoEarlier = userStart != null && start > earliest,
                            canGoLater = end < latest,
                            onShift = { move(start + it) },
                            onChannel = { onPlayLive(channel) },
                            onChannelLongClick = { onLongClick(channel) },
                            onProgramme = { selection = channel to it },
                        )
                    }
                }
            }
            if (nowSeconds in start until end) {
                val offset = ChannelColumn + 8.dp + trackWidth * ((nowSeconds - start).toFloat() / Span)
                Box(Modifier.offset(x = offset, y = 24.dp).width(2.dp).fillMaxHeight().background(GuideAccent.copy(alpha = 0.7f)))
            }
        }
    }

    selection?.let { (channel, program) ->
        ProgrammeSheet(
            channel = channel,
            program = program,
            nowSeconds = nowSeconds,
            viewModel = viewModel,
            onDismiss = { selection = null },
            onPlayLive = { selection = null; onPlayLive(channel) },
            onPlay = { selection = null; onPlay(it) },
        )
    }
}

@Composable
private fun GuideRow(
    channel: LiveTvChannel,
    guide: Map<String, List<LiveTvProgram>>,
    daySchedules: Map<String, List<LiveTvProgram>>,
    viewModel: LiveTvViewModel,
    start: Long,
    end: Long,
    trackWidth: Dp,
    nowSeconds: Long,
    opening: Boolean,
    canGoEarlier: Boolean,
    canGoLater: Boolean,
    onShift: (Long) -> Unit,
    onChannel: () -> Unit,
    onChannelLongClick: () -> Unit,
    onProgramme: (LiveTvProgram) -> Unit,
) {
    val live = remember(channel, guide) { channel.scheduleFrom(guide) }
    // The next three hours come with the channels; any other window is asked per channel and day.
    val covered = live.isNotEmpty() && live.first().start <= start && live.last().end >= end
    val dates = remember(start, end) { listOf(localDate(start), localDate(end - 1)).distinct().map { it.toString() } }
    LaunchedEffect(channel.id, dates, covered) {
        if (!covered) dates.forEach { viewModel.requestDay(channel, it) }
    }
    val loaded = covered || dates.all { "${channel.id}|$it" in daySchedules }
    val programmes = remember(live, daySchedules, dates, start, end) {
        val merged = (live + dates.flatMap { daySchedules["${channel.id}|$it"].orEmpty() }).sortedBy { it.start }
        val distinct = mutableListOf<LiveTvProgram>()
        for (program in merged) if (distinct.lastOrNull()?.let { program.start < it.end } != true) distinct += program
        distinct.filter { it.end > start && it.start < end }
    }
    Row(Modifier.fillMaxWidth().height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
        Card(
            onClick = onChannel,
            onLongClick = onChannelLongClick,
            modifier = Modifier.width(ChannelColumn).fillMaxHeight(),
            shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
            colors = CardDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundElevated,
                focusedContainerColor = Color.White,
                contentColor = NuvioTheme.colors.TextPrimary,
                focusedContentColor = Color.Black,
            ),
            scale = CardDefaults.scale(focusedScale = 1.03f),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChannelLogoTile(channel, Modifier.size(width = 58.dp, height = 40.dp).clip(RoundedCornerShape(8.dp)), logoFraction = 0.8f)
                Text(
                    text = if (opening) stringResource(R.string.lisyx_tv_opening) else channel.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .width(trackWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .background(NuvioTheme.colors.BackgroundElevated.copy(alpha = 0.5f))
        ) {
            if (programmes.isEmpty()) {
                GuideCell(
                    title = stringResource(if (loaded) R.string.lisyx_tv_no_programme else R.string.lisyx_tv_guide_loading),
                    time = null,
                    live = false,
                    modifier = Modifier.fillMaxSize(),
                    onClick = onChannel,
                    onKey = { right ->
                        when {
                            right && canGoLater -> { onShift(3600); true }
                            !right && canGoEarlier -> { onShift(-3600); true }
                            else -> false
                        }
                    },
                )
            }
            programmes.forEach { program ->
                val left = trackWidth * ((maxOf(program.start, start) - start).toFloat() / Span)
                val width = trackWidth * ((minOf(program.end, end) - maxOf(program.start, start)).toFloat() / Span)
                GuideCell(
                    title = program.name,
                    time = formatTime(program.start),
                    live = nowSeconds >= program.start && nowSeconds < program.end,
                    modifier = Modifier.offset(x = left).width(width).fillMaxHeight().padding(end = 3.dp),
                    onClick = { onProgramme(program) },
                    onKey = { right ->
                        when {
                            right && program.end >= end && canGoLater -> { onShift(3600); true }
                            !right && program.start <= start && canGoEarlier -> { onShift(-3600); true }
                            else -> false
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun GuideCell(
    title: String,
    time: String?,
    live: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onKey: (right: Boolean) -> Boolean,
) {
    val shape = RoundedCornerShape(8.dp)
    Card(
        onClick = onClick,
        modifier = modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionRight -> onKey(true)
                Key.DirectionLeft -> onKey(false)
                else -> false
            }
        },
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = if (live) LiveCell else NuvioTheme.colors.BackgroundElevated,
            focusedContainerColor = Color.White,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = Color.Black,
        ),
        border = CardDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)),
        scale = CardDefaults.scale(focusedScale = 1f),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 9.dp, vertical = 5.dp), verticalArrangement = Arrangement.Center) {
            if (time != null) {
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (live) Color(0xFFFFB6BE) else NuvioTheme.colors.TextTertiary,
                    maxLines = 1,
                )
            }
            Text(text = title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun GuideButton(
    label: String?,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    dot: Boolean = false,
    onClick: () -> Unit,
) {
    Card(
        onClick = { if (enabled) onClick() },
        shape = CardDefaults.shape(pillShape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundElevated,
            contentColor = if (enabled) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        scale = CardDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (label == null) 8.dp else 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (dot) Box(Modifier.size(8.dp).background(GuideAccent, CircleShape))
            if (icon != null) Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
            if (label != null) Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private enum class Airing { Past, Live, Future }

private sealed interface ReplayLookup {
    data object Checking : ReplayLookup
    data object Missing : ReplayLookup
    data class Ready(val program: LiveTvReplayProgram) : ReplayLookup
}

/** Lisyx Desktop's programme sheet: what it is, and how to watch it now. */
@Composable
private fun ProgrammeSheet(
    channel: LiveTvChannel,
    program: LiveTvProgram,
    nowSeconds: Long,
    viewModel: LiveTvViewModel,
    onDismiss: () -> Unit,
    onPlayLive: () -> Unit,
    onPlay: (LiveTvPlayback) -> Unit,
) {
    val airing = when {
        nowSeconds >= program.start && nowSeconds < program.end -> Airing.Live
        nowSeconds < program.start -> Airing.Future
        else -> Airing.Past
    }
    val records = channel.variants.any { it.replayAvailable }
    var replay by remember(program) {
        mutableStateOf<ReplayLookup>(if (airing == Airing.Past && records) ReplayLookup.Checking else ReplayLookup.Missing)
    }
    LaunchedEffect(program) {
        if (airing == Airing.Past && records) {
            replay = viewModel.lookupReplay(channel, program)?.let(ReplayLookup::Ready) ?: ReplayLookup.Missing
        }
    }
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val openFailed by viewModel.openFailed.collectAsStateWithLifecycle()
    NuvioDialog(onDismiss = onDismiss, title = program.name, subtitle = channel.displayName, width = 680.dp) {
        val action = remember { FocusRequester() }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                ChannelLogoTile(
                    channel = channel,
                    modifier = Modifier.width(220.dp).height(124.dp).clip(RoundedCornerShape(12.dp)),
                ) {
                    ProgrammeArtwork(viewModel, program.name, program.category, program.imageUrl, channel, Modifier.fillMaxSize())
                    if (airing == Airing.Live) ProgressLine(program, nowSeconds, Modifier.align(Alignment.BottomStart).fillMaxWidth())
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Badge(
                        text = stringResource(
                            when (airing) {
                                Airing.Live -> R.string.lisyx_tv_live
                                Airing.Past -> R.string.lisyx_tv_aired
                                Airing.Future -> R.string.lisyx_tv_upcoming
                            }
                        ),
                        color = if (airing == Airing.Live) LisyxRed else NuvioTheme.colors.BackgroundCard,
                    )
                    val minutes = ((program.end - program.start + 59) / 60).takeIf { it > 0 }?.let { "$it min" }
                    Text(
                        text = listOfNotNull(
                            dayLabel(localDate(program.start).toString(), LocalDate.now().toString()),
                            "${formatTime(program.start)} – ${formatTime(program.end)}",
                            minutes,
                            program.category?.takeIf { it.isNotBlank() },
                        ).joinToString("  ·  "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary,
                    )
                }
            }
            if (program.description.isNotBlank()) {
                Text(
                    text = program.description.trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val current = replay
                when {
                    airing == Airing.Live -> {
                        Button(onClick = onPlayLive, modifier = Modifier.focusRequester(action)) {
                            Text(stringResource(R.string.lisyx_tv_watch_live))
                        }
                        LaunchedEffect(Unit) { runCatching { action.requestFocus() } }
                    }
                    current is ReplayLookup.Ready -> {
                        val recording = current.program
                        Button(
                            onClick = { viewModel.playReplay(channel, recording, onPlay) },
                            modifier = Modifier.focusRequester(action),
                        ) {
                            Text(stringResource(if (opening == recording.id) R.string.lisyx_tv_opening else R.string.lisyx_tv_replay_watch))
                        }
                        LaunchedEffect(Unit) { runCatching { action.requestFocus() } }
                        if (openFailed == recording.id) {
                            Text(stringResource(R.string.lisyx_tv_replay_failed), color = NuvioTheme.colors.TextSecondary)
                        }
                    }
                    else -> Text(
                        text = stringResource(
                            when {
                                airing == Airing.Future -> R.string.lisyx_tv_upcoming
                                current == ReplayLookup.Checking -> R.string.lisyx_tv_replay_checking
                                else -> R.string.lisyx_tv_replay_missing
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextTertiary,
                    )
                }
            }
        }
    }
}

private val shortDay = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH)
private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)

/** "Aujourd'hui · 11 déc.", "Hier · 10 déc.", "Lun. 8 déc." */
@Composable
internal fun dayLabel(date: String, today: String): String {
    val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return date
    val reference = runCatching { LocalDate.parse(today) }.getOrNull() ?: LocalDate.now()
    val prefix = when (day) {
        reference -> stringResource(R.string.lisyx_tv_today)
        reference.minusDays(1) -> stringResource(R.string.lisyx_tv_yesterday)
        reference.plusDays(1) -> stringResource(R.string.lisyx_tv_tomorrow)
        else -> null
    }
    return if (prefix != null) "$prefix · ${day.format(dayMonth)}"
    else day.format(shortDay).replaceFirstChar { it.titlecase(Locale.FRENCH) }
}
