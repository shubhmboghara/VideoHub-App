package com.videhub.ui.screens

import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun ExoPlayerView(
    modifier: Modifier = Modifier,
    mediaPlayer: Player?,
    isFullscreen: Boolean,
    isPipActive: Boolean = false,
    isMusicMode: Boolean,
    isScreenLocked: Boolean = false,
    showCaptions: Boolean,
    scale: Float = 1f,
    offsetX: Float = 0f,
    offsetY: Float = 0f,
    onToggleFullscreen: () -> Unit,
    onControllerVisibilityChanged: (Boolean) -> Unit,
    onCaptionsRequested: () -> Unit,
    onActiveCaptionsChanged: (List<String>) -> Unit
) {
    val currentShowCaptions = rememberUpdatedState(showCaptions)
    val currentOnActiveCaptionsChanged = rememberUpdatedState(onActiveCaptionsChanged)
    val currentOnCaptionsRequested = rememberUpdatedState(onCaptionsRequested)
    val currentOnControllerVisibilityChanged = rememberUpdatedState(onControllerVisibilityChanged)
    val currentOnToggleFullscreen = rememberUpdatedState(onToggleFullscreen)

    LaunchedEffect(mediaPlayer) {
        mediaPlayer?.let { player ->
            val params = player.trackSelectionParameters
            if (params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                player.trackSelectionParameters = params.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .build()
            }
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        modifier = modifier
            .clipToBounds()
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                val rect = android.graphics.Rect(
                    bounds.left.toInt(),
                    bounds.top.toInt(),
                    bounds.right.toInt(),
                    bounds.bottom.toInt()
                )
                if (!rect.isEmpty && rect != com.videhub.PipState.sourceRectHint) {
                    com.videhub.PipState.sourceRectHint = rect
                    var ctx: android.content.Context? = context
                    while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) {
                        ctx = ctx.baseContext
                    }
                    com.videhub.PipState.applyPipParams(ctx as? android.app.Activity)
                }
            }
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                },
            factory = { ctx ->
                (android.view.LayoutInflater.from(ctx)
                    .inflate(com.videhub.R.layout.video_player_view, android.widget.FrameLayout(ctx), false) as PlayerView).apply {
                    useController = false
                    player = mediaPlayer
                    useArtwork = false
                    keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowSubtitleButton(false)
                    subtitleView?.visibility = android.view.View.INVISIBLE
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view ->
                if (view.player != mediaPlayer) {
                    view.player = mediaPlayer
                }
                if (view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            onRelease = { view ->
                view.player = null
            }
        )
    }
}
