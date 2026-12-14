package com.nuvio.tv.lisyx

import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Text
import com.nuvio.tv.R
import kotlinx.coroutines.delay

/** Shown once per launch, as on Lisyx Desktop. */
private var introPlayed = false

/**
 * The Lisyx startup ident: the red L unfolds, dissolves into light and the camera travels
 * into it, with its sound. It is a pre-rendered video (res/raw/lisyx_intro.mp4) so the
 * hardware decoder plays it smoothly while the app loads behind. OK or Back skips it.
 */
@Composable
fun LisyxLaunchIntro() {
    var finished by remember { mutableStateOf(introPlayed) }
    if (finished) return
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var ended by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf<VideoView?>(null) }
    val fade = remember { Animatable(1f) }
    val finish = {
        video?.stopPlayback()
        introPlayed = true
        finished = true
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Never keep the user waiting if the video cannot play.
    LaunchedEffect(Unit) {
        delay(7_000)
        ended = true
    }
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        // The video ends on black: fade that black away to reveal the app.
        fade.animateTo(0f, tween(280))
        finish()
    }
    DisposableEffect(Unit) { onDispose { video?.stopPlayback() } }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .background(Color.Black)
            .focusRequester(focus)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyUp && it.key in skipKeys) finish()
                true
            }
            .focusable()
            .semantics { contentDescription = "Lisyx" },
        contentAlignment = Alignment.Center,
    ) {
        if (!ended) {
            AndroidView(
                factory = {
                    VideoView(it).apply {
                        setOnPreparedListener { player -> player.setVolume(1f, 1f) }
                        setOnCompletionListener { ended = true }
                        setOnErrorListener { _, _, _ -> ended = true; true }
                        setVideoURI(Uri.parse("android.resource://${context.packageName}/${R.raw.lisyx_intro}"))
                        start()
                        video = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = stringResource(R.string.lisyx_skip_intro),
            color = Color(0xFF999999),
            fontSize = 14.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(40.dp),
        )
    }
}

private val skipKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back, Key.Escape, Key.Spacebar)
