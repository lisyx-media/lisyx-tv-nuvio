@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.lisyx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.LiveTvProgram
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

private val cardShape = RoundedCornerShape(12.dp)
private val pillShape = RoundedCornerShape(50)

/** The TV tab: the portal's live channels by category, opened in the Lisyx player. */
@Composable
fun LiveTvScreen(
    onPlay: (LiveTvPlayback) -> Unit,
    viewModel: LiveTvViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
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

@Composable
private fun ChannelBrowser(
    state: LiveTvState.Ready,
    viewModel: LiveTvViewModel,
    onPlay: (LiveTvPlayback) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(LiveTvViewModel.ALL) }
    val group = state.groups.firstOrNull { it.name == selected } ?: state.groups.first()
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val openFailed by viewModel.openFailed.collectAsStateWithLifecycle()
    val firstCategory = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    var nowSeconds by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }

    LaunchedEffect(Unit) {
        runCatching { firstCategory.requestFocus() }
        while (true) {
            delay(60_000)
            nowSeconds = System.currentTimeMillis() / 1000
        }
    }
    LaunchedEffect(group.name) { gridState.scrollToItem(0) }

    Row(modifier = Modifier.fillMaxSize().padding(start = 32.dp, top = 28.dp, end = 40.dp)) {
        Column(modifier = Modifier.width(230.dp).fillMaxHeight()) {
            Text(
                text = stringResource(R.string.lisyx_tv_title),
                style = MaterialTheme.typography.headlineMedium,
                color = NuvioTheme.colors.TextPrimary,
            )
            Text(
                text = state.portalName,
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextTertiary,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
            ) {
                itemsIndexed(state.groups, key = { _, it -> it.name }) { index, item ->
                    CategoryPill(
                        label = categoryLabel(item.name),
                        count = item.channels.size,
                        selected = item.name == group.name,
                        onFocused = { selected = item.name },
                        modifier = if (index == 0) Modifier.focusRequester(firstCategory) else Modifier,
                    )
                }
            }
        }

        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 190.dp),
            modifier = Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(start = 24.dp, top = 8.dp, end = 8.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(group.channels, key = { it.id }) { channel ->
                ChannelCard(
                    channel = channel,
                    program = LiveTvViewModel.nowPlaying(channel, state.guide, nowSeconds),
                    nowSeconds = nowSeconds,
                    opening = opening == channel.id,
                    failed = openFailed == channel.id,
                    onClick = { viewModel.open(channel, onPlay) },
                )
            }
        }
    }
}

@Composable
private fun categoryLabel(name: String): String = when {
    name == LiveTvViewModel.ALL -> stringResource(R.string.lisyx_tv_all_channels)
    LiveTvViewModel.isUnsorted(name) -> stringResource(R.string.lisyx_tv_other_channels)
    else -> name
}

@Composable
private fun CategoryPill(
    label: String,
    count: Int,
    selected: Boolean,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onFocused,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { if (it.isFocused) onFocused() },
        shape = CardDefaults.shape(pillShape),
        colors = CardDefaults.colors(
            containerColor = if (selected) NuvioTheme.colors.BackgroundCard else Color.Transparent,
            focusedContainerColor = NuvioTheme.colors.TextPrimary,
        ),
        scale = CardDefaults.scale(focusedScale = 1.03f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun ChannelCard(
    channel: LiveTvChannel,
    program: LiveTvProgram?,
    nowSeconds: Long,
    opening: Boolean,
    failed: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .onFocusChanged { focused = it.isFocused },
            shape = CardDefaults.shape(cardShape),
            colors = CardDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                focusedContainerColor = NuvioTheme.colors.BackgroundElevated,
            ),
            border = CardDefaults.border(
                focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = cardShape),
            ),
            scale = CardDefaults.scale(focusedScale = 1.06f),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (channel.logo != null) {
                    AsyncImage(
                        model = channel.logo,
                        contentDescription = channel.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 20.dp),
                    )
                } else {
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = NuvioTheme.colors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                if (opening || failed) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(if (opening) R.string.lisyx_tv_opening else R.string.lisyx_tv_unavailable),
                            style = MaterialTheme.typography.labelLarge,
                            color = NuvioTheme.colors.TextPrimary,
                        )
                    }
                }
                if (program != null) {
                    val span = (program.end - program.start).coerceAtLeast(1)
                    val progress = ((nowSeconds - program.start).toFloat() / span).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(10.dp)
                            .background(Color.White.copy(alpha = 0.25f), pillShape),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .background(Color.White, pillShape)
                                .padding(vertical = 1.5.dp),
                        )
                    }
                }
            }
        }
        Text(
            text = channel.name,
            style = MaterialTheme.typography.titleSmall,
            color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = program?.name ?: " ",
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CenteredMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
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
