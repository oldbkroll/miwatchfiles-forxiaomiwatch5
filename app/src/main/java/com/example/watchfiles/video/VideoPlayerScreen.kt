package com.example.watchfiles.video

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.widget.SeekBar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.wear.compose.material.Text
import com.example.watchfiles.data.FileEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
@SuppressLint("UnsafeOptInUsageError") // PlayerView's buffering API is unstable in Media3 1.4.1.
internal fun VideoPlayerScreen(
    entry: FileEntry,
    keepScreenOnWhilePlaying: Boolean,
    onOpenExternal: () -> String?,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var failureMessage by remember(entry.path) { mutableStateOf<String?>(null) }
    var resumePositionMs by remember(entry.path) { mutableLongStateOf(0L) }
    var resumeWhenForegrounded by remember(entry.path) { mutableStateOf(true) }
    var recreateWhenForegrounded by remember(entry.path) { mutableStateOf(false) }
    var player by remember(entry.path) {
        mutableStateOf<ExoPlayer?>(
            createVideoPlayer(context, entry, startPositionMs = 0L, playWhenReady = true),
        )
    }
    var positionMs by remember(entry.path) { mutableLongStateOf(0L) }
    var durationMs by remember(entry.path) { mutableLongStateOf(0L) }
    var isPlaying by remember(entry.path) { mutableStateOf(false) }
    var controlsVisible by remember(entry.path) { mutableStateOf(true) }
    val activePlayer = player

    DisposableEffect(activePlayer) {
        if (activePlayer == null) {
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    failureMessage = videoPlaybackFailureMessage()
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
            }
            activePlayer.addListener(listener)
            onDispose {
                activePlayer.removeListener(listener)
                activePlayer.release()
            }
        }
    }

    LaunchedEffect(activePlayer) {
        if (activePlayer == null) return@LaunchedEffect
        controlsVisible = true
        while (isActive) {
            positionMs = activePlayer.currentPosition.coerceAtLeast(0L)
            durationMs = activePlayer.duration.takeIf { it > 0L } ?: 0L
            isPlaying = activePlayer.isPlaying
            delay(250)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying) {
        if (controlsVisible && isPlaying) {
            delay(CONTROLS_HIDE_DELAY_MS)
            controlsVisible = false
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    player?.let { active ->
                        resumeWhenForegrounded = active.isPlaying
                        resumePositionMs = active.currentPosition.coerceAtLeast(0L)
                        recreateWhenForegrounded = true
                        player = null
                    }
                }

                Lifecycle.Event.ON_RESUME -> {
                    if (recreateWhenForegrounded && failureMessage == null) {
                        player = createVideoPlayer(
                            context = context,
                            entry = entry,
                            startPositionMs = resumePositionMs,
                            playWhenReady = resumeWhenForegrounded,
                        )
                    }
                    recreateWhenForegrounded = false
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    setUseController(false)
                    setControllerAutoShow(false)
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    keepScreenOn = shouldKeepScreenOnDuringVideoPlayback(
                        keepScreenOnWhilePlaying = keepScreenOnWhilePlaying,
                        isPlaying = isPlaying,
                    )
                    player = activePlayer
                    hideController()
                }
            },
            update = {
                it.player = activePlayer
                it.keepScreenOn = shouldKeepScreenOnDuringVideoPlayback(
                    keepScreenOnWhilePlaying = keepScreenOnWhilePlaying,
                    isPlaying = isPlaying,
                )
                it.hideController()
            },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable { controlsVisible = !controlsVisible },
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.64f))
                .clickable(role = Role.Button, onClick = onNavigateBack)
                .semantics { contentDescription = "返回文件详情" }
                .padding(1.dp),
            contentAlignment = Alignment.Center,
        ) { Text(text = "←", color = Color.White, fontSize = 18.sp) }
        if (failureMessage == null && controlsVisible && activePlayer != null) {
            CompactVideoControls(
                positionMs = positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
                onTogglePlayback = {
                    if (activePlayer.isPlaying) activePlayer.pause() else activePlayer.play()
                    controlsVisible = true
                },
                onSeekTo = activePlayer::seekTo,
            )
        }
        failureMessage?.let { message ->
            VideoFailureOverlay(
                message = message,
                onOpenExternal = { failureMessage = onOpenExternal() ?: message },
            )
        }
    }
}

@Composable
private fun CompactVideoControls(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onTogglePlayback: () -> Unit,
    onSeekTo: (Long) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(68.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(role = Role.Button, onClick = onTogglePlayback)
                .semantics { contentDescription = if (isPlaying) "暂停视频" else "播放视频" },
            contentAlignment = Alignment.Center,
        ) { Text(text = if (isPlaying) "Ⅱ" else "▶", color = Color.White, fontSize = 26.sp) }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(0.72f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            VideoSeekBar(
                positionMs = positionMs,
                durationMs = durationMs,
                onSeekTo = onSeekTo,
            )
            Text(
                text = "${formatPlaybackTime(positionMs)} / " +
                    formatPlaybackTime(durationMs.takeIf { it > 0L }),
                modifier = Modifier.fillMaxWidth(),
                color = Color.White,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun VideoSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
) {
    val currentOnSeekTo by rememberUpdatedState(onSeekTo)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val progress = if (durationMs > 0L) {
        ((positionMs * SEEK_BAR_MAX) / durationMs).toInt().coerceIn(0, SEEK_BAR_MAX)
    } else {
        0
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(24.dp),
        factory = { viewContext ->
            SeekBar(viewContext).apply {
                max = SEEK_BAR_MAX
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar, value: Int, fromUser: Boolean) {
                        if (fromUser && currentDurationMs > 0L) {
                            currentOnSeekTo((currentDurationMs * value) / SEEK_BAR_MAX)
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

                    override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                })
            }
        },
        update = { seekBar ->
            seekBar.isEnabled = durationMs > 0L
            seekBar.progress = progress
        },
    )
}

private fun createVideoPlayer(
    context: Context,
    entry: FileEntry,
    startPositionMs: Long,
    playWhenReady: Boolean,
): ExoPlayer = ExoPlayer.Builder(context.applicationContext).build().apply {
    setMediaItem(MediaItem.fromUri(Uri.fromFile(entry.path.toFile())))
    seekTo(startPositionMs)
    this.playWhenReady = playWhenReady
    prepare()
}

@Composable
private fun VideoFailureOverlay(
    message: String,
    onOpenExternal: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.88f))
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$message\n\n轻点此处使用其他应用打开",
            modifier = Modifier
                .wrapContentSize()
                .clickable(role = Role.Button, onClick = onOpenExternal)
                .semantics { contentDescription = "使用其他应用打开视频" },
            color = Color.White,
            fontSize = 13.sp,
        )
    }
}

private const val CONTROLS_HIDE_DELAY_MS = 3_000L
private const val SEEK_BAR_MAX = 1_000
