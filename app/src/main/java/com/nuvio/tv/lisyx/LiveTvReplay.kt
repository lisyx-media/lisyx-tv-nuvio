@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.lisyx

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.nuvio.app.features.lisy.LiveTvReplayProgram
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Replay: the channels the server records. Resting on one starts loading its recordings. */
@Composable
internal fun LiveTvReplayChannels(
    channels: List<LiveTvChannel>,
    favorites: Set<String>,
    viewModel: LiveTvViewModel,
    emptyText: String,
    categories: @Composable () -> Unit,
    onOpen: (LiveTvChannel) -> Unit,
    onLongClick: (LiveTvChannel) -> Unit,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(channels.firstOrNull()?.id, channels.size) { gridState.scrollToItem(0) }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 40.dp, start = 2.dp, end = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
        items(channels, key = { it.id }) { channel ->
            var focused by remember { mutableStateOf(false) }
            LaunchedEffect(focused) {
                if (focused) {
                    delay(600)
                    viewModel.loadArchive(channel)
                }
            }
            Card(
                onClick = { onOpen(channel) },
                onLongClick = { onLongClick(channel) },
                modifier = Modifier.fillMaxWidth().height(72.dp).onFocusChanged { focused = it.isFocused },
                shape = CardDefaults.shape(cardShape),
                colors = CardDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundElevated,
                    focusedContainerColor = Color.White,
                    contentColor = NuvioTheme.colors.TextPrimary,
                    focusedContentColor = Color.Black,
                ),
                scale = CardDefaults.scale(focusedScale = 1.04f),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ChannelLogoTile(channel, Modifier.size(width = 76.dp, height = 48.dp).clip(RoundedCornerShape(9.dp)), logoFraction = 0.8f)
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = channel.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val info = listOfNotNull(channel.country, channel.categories.firstOrNull()).joinToString(" · ")
                        if (info.isNotBlank()) {
                            Text(text = info, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (channel.id in favorites) Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** A channel's recordings, as on Lisyx Desktop: its days on top, the programmes of the chosen day below. */
@Composable
internal fun LiveTvArchivePage(
    channel: LiveTvChannel,
    viewModel: LiveTvViewModel,
    onBack: () -> Unit,
    onPlay: (LiveTvPlayback) -> Unit,
) {
    BackHandler(onBack = onBack)
    LaunchedEffect(channel.id) { viewModel.loadArchive(channel) }
    val archives by viewModel.archives.collectAsStateWithLifecycle()
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val openFailed by viewModel.openFailed.collectAsStateWithLifecycle()
    val archive = archives[channel.id]
    var chosen by rememberSaveable(channel.id) { mutableStateOf<String?>(null) }
    val days = archive?.days.orEmpty()
    val day = chosen?.takeIf { it in days } ?: days.firstOrNull()
    val today = LocalDate.now().toString()
    val dayFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(days.isNotEmpty()) { if (days.isNotEmpty()) runCatching { dayFocus.requestFocus() } }
    LaunchedEffect(archive?.failed) { if (archive?.failed == true && days.isEmpty()) runCatching { retryFocus.requestFocus() } }

    val programs = remember(archive, day) {
        archive?.programs?.get(day).orEmpty().sortedByDescending { program ->
            program.startEpochSeconds ?: ((program.startLabel.substringBefore(':').toLongOrNull() ?: 0) * 60 +
                (program.startLabel.substringAfter(':').take(2).toLongOrNull() ?: 0))
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 48.dp, top = 8.dp, end = 48.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChannelLogoTile(channel, Modifier.size(width = 84.dp, height = 52.dp).clip(RoundedCornerShape(10.dp)), logoFraction = 0.8f)
            Column {
                Text(
                    text = channel.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(R.string.lisyx_tv_tab_replay),
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextTertiary,
                )
            }
        }
        if (days.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp, horizontal = 2.dp),
            ) {
                items(days, key = { it }) { date ->
                    CategoryPill(
                        label = dayLabel(date, today),
                        count = archive?.programs?.get(date)?.size,
                        selected = date == day,
                        onClick = { chosen = date },
                        modifier = if (date == day) Modifier.focusRequester(dayFocus) else Modifier,
                    )
                }
            }
        }
        when {
            archive?.loading != false && days.isEmpty() -> Text(
                text = stringResource(R.string.lisyx_tv_archive_loading),
                style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextSecondary,
                modifier = Modifier.padding(vertical = 30.dp),
            )
            archive?.failed == true && days.isEmpty() -> Column(
                modifier = Modifier.padding(vertical = 30.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(stringResource(R.string.lisyx_tv_archive_failed), color = NuvioTheme.colors.TextSecondary)
                Button(onClick = { viewModel.loadArchive(channel, force = true) }, modifier = Modifier.focusRequester(retryFocus)) {
                    Text(stringResource(R.string.lisyx_tv_retry))
                }
            }
            programs.isEmpty() -> Text(
                text = stringResource(R.string.lisyx_tv_archive_empty),
                style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextSecondary,
                modifier = Modifier.padding(vertical = 30.dp),
            )
            else -> {
                if (archive?.loading == true) {
                    Text(
                        text = stringResource(R.string.lisyx_tv_archive_loading),
                        style = MaterialTheme.typography.labelMedium,
                        color = NuvioTheme.colors.TextTertiary,
                    )
                }
                val gridState = rememberLazyGridState()
                LaunchedEffect(day) { gridState.scrollToItem(0) }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 40.dp, start = 2.dp, end = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(programs, key = { it.id }) { program ->
                        ArchiveCard(
                            channel = channel,
                            program = program,
                            viewModel = viewModel,
                            opening = opening == program.id,
                            failed = openFailed == program.id,
                            onClick = { viewModel.playReplay(channel, program, onPlay) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveCard(
    channel: LiveTvChannel,
    program: LiveTvReplayProgram,
    viewModel: LiveTvViewModel,
    opening: Boolean,
    failed: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).onFocusChanged { focused = it.isFocused },
            shape = CardDefaults.shape(cardShape),
            colors = CardDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
            border = CardDefaults.border(
                border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), shape = cardShape),
                focusedBorder = Border(BorderStroke(2.dp, Color.White.copy(alpha = 0.9f)), shape = cardShape),
            ),
            scale = CardDefaults.scale(focusedScale = 1.05f),
        ) {
            ChannelLogoTile(channel, Modifier.fillMaxSize()) {
                ProgrammeArtwork(viewModel, program.title, program.category, program.imageUrl, channel, Modifier.fillMaxSize())
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(26.dp)
                        .background(Color.Black.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                if (opening || failed) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(if (opening) R.string.lisyx_tv_opening else R.string.lisyx_tv_replay_failed),
                            style = MaterialTheme.typography.labelLarge,
                            color = NuvioTheme.colors.TextPrimary,
                        )
                    }
                }
            }
        }
        val time = listOf(program.startLabel, program.endLabel).filter { it.isNotBlank() }.joinToString(" – ")
        val info = listOfNotNull(time.takeIf { it.isNotEmpty() }, program.category?.takeIf { it.isNotBlank() }).joinToString("  ·  ")
        if (info.isNotEmpty()) {
            Text(
                text = info,
                style = MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = program.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (focused && program.description.isNotBlank()) {
            Text(
                text = program.description,
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
