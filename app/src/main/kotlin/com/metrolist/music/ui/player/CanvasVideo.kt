package com.metrolist.music.ui.player

import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.metrolist.music.utils.InnerTubeXPlayer
import com.metrolist.music.utils.VideoStream
import timber.log.Timber

private const val TAG = "CanvasVideo"

/**
 * Resolves the music video for [mediaId] while [enabled]. Extraction only runs while
 * the now-playing screen is open, so no data or battery is spent in the background.
 * Returns null when no directly playable video exists (the UI then shows artwork).
 */
@Composable
fun rememberCanvasVideo(mediaId: String?, enabled: Boolean): VideoStream? =
    produceState<VideoStream?>(initialValue = null, mediaId, enabled) {
        value = null
        if (mediaId == null || !enabled) return@produceState
        val stream = InnerTubeXPlayer.videoStreamForPlayback(mediaId)
        Timber.tag(TAG).d("canvas for %s: %s", mediaId, stream?.let { "${it.width}x${it.height} ${it.mimeType}" } ?: "none")
        value = stream
    }.value

/**
 * Plays [video] muted and on loop, like a Spotify Canvas, inside the artwork area.
 * A TextureView is used (rather than a SurfaceView) so the video follows the same
 * clipping and size animations as the album art it replaces.
 */
@Composable
fun CanvasVideo(
    video: VideoStream,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onFailed: () -> Unit = {},
) {
    val context = LocalContext.current
    var firstFrameRendered by remember { mutableStateOf(false) }
    val exoPlayer =
        remember(video.url) {
            firstFrameRendered = false
            val httpFactory =
                DefaultHttpDataSource.Factory()
                    .setDefaultRequestProperties(video.headers)
                    .setAllowCrossProtocolRedirects(true)
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory)),
                )
                .build()
                .apply {
                    volume = 0f
                    repeatMode = Player.REPEAT_MODE_ONE
                    addListener(
                        object : Player.Listener {
                            override fun onRenderedFirstFrame() {
                                firstFrameRendered = true
                                Timber.tag(TAG).i("first frame rendered")
                            }

                            override fun onVideoSizeChanged(videoSize: VideoSize) {
                                Timber.tag(TAG).i("video size %dx%d", videoSize.width, videoSize.height)
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                Timber.tag(TAG).e(error, "player error: %s", error.errorCodeName)
                                onFailed()
                            }

                            override fun onPlaybackStateChanged(playbackState: Int) {
                                Timber.tag(TAG).d("state changed: %d", playbackState)
                            }
                        },
                    )
                }
        }

    DisposableEffect(exoPlayer) {
        onDispose { exoPlayer.release() }
    }

    LaunchedEffect(exoPlayer, video) {
        val mimeType = video.mimeType?.substringBefore(';')?.trim()?.ifEmpty { null }
        Timber.tag(TAG).i("preparing %s (%s) headers=%s", video.url.take(60), mimeType, video.headers)
        exoPlayer.setMediaItem(
            MediaItem.Builder()
                .setUri(video.url)
                .setMimeType(mimeType)
                .build(),
        )
        exoPlayer.prepare()
    }

    // Fall back to static artwork if the video stalls too long on slow networks.
    LaunchedEffect(firstFrameRendered) {
        if (firstFrameRendered) return@LaunchedEffect
        kotlinx.coroutines.delay(12000)
        if (!firstFrameRendered) {
            Timber.tag(TAG).w("first frame timeout; falling back to artwork")
            onFailed()
        }
    }

    LaunchedEffect(exoPlayer, isPlaying) {
        exoPlayer.playWhenReady = true
    }

    AndroidView(
        modifier = modifier,
        factory = { view ->
            TextureView(view).also { exoPlayer.setVideoTextureView(it) }
        },
    )
}
