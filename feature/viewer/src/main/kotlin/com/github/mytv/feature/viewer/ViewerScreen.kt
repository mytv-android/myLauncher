package com.github.mytv.feature.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.github.mytv.core.designsystem.Glyphs
import com.github.mytv.core.harness.JObject
import com.github.mytv.data.harness.PlaybackEventRecorder
import com.github.mytv.core.designsystem.LauncherCardFocused
import com.github.mytv.core.designsystem.LauncherGlyph
import com.github.mytv.core.designsystem.LauncherWavyProgress
import com.github.mytv.core.designsystem.LocalLauncherColors
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.tvfocus.LocalTvFocus
import com.github.mytv.core.tvfocus.TvFocusable
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 查看页与播放页（v3 §14「查看与播放」）。
 *
 * 按键由桌面统一路由：查看页的左右键换图、上下键与 OK 显示信息条、菜单键打开菜单；
 * 播放页控制层收起时左右键 ±10 秒、上下键唤出控制层、OK 播放 / 暂停。
 * 这里只负责显示与把按钮动作交给 [PlayerHandle]。
 */

/** 页面上方的信息条最多 1 亿像素（超过时显示「无法显示这张图片」）。 */
private const val MAX_PIXELS = 100_000_000L
private const val SUBTITLE_ABOVE_CONTROLS = 0.33f

private val InfoShape = RoundedCornerShape(20.dp)
private val InfoBackground = Color(0xD91C1B20)

@Composable
fun ImageViewerPage(
    file: File,
    name: String,
    index: Int,
    count: Int,
    infoVisible: Boolean,
    enabled: Boolean,
    onToggleInfo: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val metrics = context.resources.displayMetrics
    val decoded by produceState<DecodedImage?>(null, file.path, file.lastModified()) {
        value = null
        value = withContext(Dispatchers.IO) {
            decodeImage(file, metrics.widthPixels, metrics.heightPixels)
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // 整页是一个焦点元素：OK 显示 / 隐藏信息条，长按 OK 打开菜单（与菜单键相同）
        TvFocusable(
            tag = "viewer",
            enabled = enabled,
            shape = RoundedCornerShape(0.dp),
            onClick = onToggleInfo,
            onLongClick = onMenu,
            modifier = Modifier.fillMaxSize(),
        ) {
            when (val image = decoded) {
                is DecodedImage.Still -> Image(
                    bitmap = image.bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
                is DecodedImage.Animated -> AndroidView(
                    factory = { viewContext ->
                        ImageView(viewContext).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        }
                    },
                    update = { view ->
                        if (view.drawable !== image.drawable) {
                            view.setImageDrawable(image.drawable)
                            if (Build.VERSION.SDK_INT >= 28) {
                                (image.drawable as? AnimatedImageDrawable)?.start()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                is DecodedImage.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.viewer_image_error),
                        color = Color(0xFFC5C6D0),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                null -> Unit
            }
        }
        val infoAlpha by animateFloatAsState(if (infoVisible) 1f else 0f, tween(500))
        if (infoAlpha > 0f) {
            Column(
                modifier = Modifier
                    .padding(start = 32.dp, top = 26.dp)
                    .alpha(infoAlpha)
                    .clip(InfoShape)
                    .background(InfoBackground)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 420.dp),
                )
                val size = (decoded as? DecodedImage.Shown)?.let { it.width to it.height }
                if (size != null) {
                    Text(
                        text = "${index + 1} / $count · ${size.first} × ${size.second}",
                        color = Color(0xFFC9C5D0),
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

private sealed interface DecodedImage {
    sealed interface Shown : DecodedImage {
        val width: Int
        val height: Int
    }

    class Still(val bitmap: ImageBitmap, override val width: Int, override val height: Int) : Shown
    class Animated(val drawable: Drawable, override val width: Int, override val height: Int) : Shown
    data object Failed : DecodedImage
}

private class TooLarge : RuntimeException()

/** Android 9+ 用 ImageDecoder（动图、EXIF 方向由系统处理），更低版本用 BitmapFactory；按屏幕分辨率降采样。 */
private fun decodeImage(file: File, screenWidth: Int, screenHeight: Int): DecodedImage = try {
    if (Build.VERSION.SDK_INT >= 28) {
        decodeWithImageDecoder(file, screenWidth, screenHeight)
    } else {
        decodeWithBitmapFactory(file, screenWidth, screenHeight)
    }
} catch (_: Throwable) {
    DecodedImage.Failed
}

@androidx.annotation.RequiresApi(28)
private fun decodeWithImageDecoder(file: File, screenWidth: Int, screenHeight: Int): DecodedImage {
    var width = 0
    var height = 0
    val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
        width = info.size.width
        height = info.size.height
        if (width.toLong() * height.toLong() > MAX_PIXELS) throw TooLarge()
        val sample = sampleSize(width, height, screenWidth, screenHeight)
        if (sample > 1) decoder.setTargetSampleSize(sample)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    if (width <= 0 || height <= 0) return DecodedImage.Failed
    return when (drawable) {
        is AnimatedImageDrawable -> DecodedImage.Animated(drawable, width, height)
        is BitmapDrawable -> DecodedImage.Still(drawable.bitmap.asImageBitmap(), width, height)
        else -> DecodedImage.Failed
    }
}

private fun decodeWithBitmapFactory(file: File, screenWidth: Int, screenHeight: Int): DecodedImage {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return DecodedImage.Failed
    if (bounds.outWidth.toLong() * bounds.outHeight.toLong() > MAX_PIXELS) return DecodedImage.Failed
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, screenWidth, screenHeight)
    }
    val decoded = BitmapFactory.decodeFile(file.path, options) ?: return DecodedImage.Failed
    val rotation = exifRotation(file)
    val bitmap = if (rotation == 0f) {
        decoded
    } else {
        val matrix = Matrix().apply { postRotate(rotation) }
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            .also { if (it !== decoded) decoded.recycle() }
    }
    val swapped = rotation == 90f || rotation == 270f
    val width = if (swapped) bounds.outHeight else bounds.outWidth
    val height = if (swapped) bounds.outWidth else bounds.outHeight
    return DecodedImage.Still(bitmap.asImageBitmap(), width, height)
}

/** 2 的幂次降采样，降到不小于屏幕（任一方向）为止。 */
private fun sampleSize(width: Int, height: Int, screenWidth: Int, screenHeight: Int): Int {
    val targetW = screenWidth.coerceAtLeast(1)
    val targetH = screenHeight.coerceAtLeast(1)
    var sample = 1
    while (width / (sample * 2) >= targetW && height / (sample * 2) >= targetH) sample *= 2
    return sample
}

private fun exifRotation(file: File): Float = try {
    when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
} catch (_: Exception) {
    0f
}

/** 播放状态（状态接口的 `player`）。 */
data class PlayerStatus(
    val state: String = "idle",
    val name: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

/**
 * 桌面与播放页之间的把手：按键路由（控制层收起时的 ±10 秒、OK）经它操作播放器，
 * 状态接口从 [status] 读取（任意线程）。
 */
class PlayerHandle {
    internal var player: ExoPlayer? = null

    @Volatile
    var status: PlayerStatus = PlayerStatus()
        internal set

    fun togglePlay() {
        val player = player ?: return
        when {
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0)
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    fun seekBy(deltaMs: Long) {
        val player = player ?: return
        val duration = player.duration
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        player.seekTo(if (duration != C.TIME_UNSET && duration > 0) target.coerceAtMost(duration) else target)
    }
}

@Composable
fun PlayerPage(
    file: File,
    name: String,
    mime: String,
    handle: PlayerHandle,
    controlsVisible: Boolean,
    enabled: Boolean,
    onControl: () -> Unit,
    onOpenOther: (() -> Unit)?,
    modifier: Modifier = Modifier,
    recorder: PlaybackEventRecorder? = null,
    owner: String = "viewer",
    mediaId: String = name,
    sourceUrl: String? = null,
    quality: String = "",
) {
    val context = LocalContext.current
    val audio = mime.startsWith("audio/")
    val player = remember(file.path) { buildPlayer(context, file) }
    var playing by remember(file.path) { mutableStateOf(true) }
    var failed by remember(file.path) { mutableStateOf(false) }
    var position by remember(file.path) { mutableLongStateOf(0L) }
    var duration by remember(file.path) { mutableLongStateOf(0L) }
    var metadata by remember(file.path) { mutableStateOf(MediaMetadata.EMPTY) }

    fun recordedDuration(): Long = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L

    fun publish() {
        val state = when {
            failed -> "error"
            player.playbackState == Player.STATE_IDLE -> "idle"
            player.playbackState == Player.STATE_BUFFERING -> "buffering"
            player.playbackState == Player.STATE_ENDED -> "ended"
            player.isPlaying -> "playing"
            else -> "paused"
        }
        position = player.currentPosition.coerceAtLeast(0L)
        duration = recordedDuration()
        handle.status = PlayerStatus(state, name, position, duration)
    }

    DisposableEffect(player) {
        handle.player = player
        val session = recorder?.let { target ->
            PlaybackSessionRecorder(
                recorder = target,
                owner = owner,
                mediaId = mediaId,
                title = name,
                sourceUrl = sourceUrl,
                quality = quality,
            )
        }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                publish()
                session?.record(
                    type = if (isPlaying) "playing" else "paused",
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = recordedDuration(),
                )
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady && player.playbackState != Player.STATE_ENDED
                publish()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                playing = player.playWhenReady && playbackState != Player.STATE_ENDED
                publish()
                val type = when (playbackState) {
                    Player.STATE_BUFFERING -> "buffering"
                    Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"
                    else -> null
                }
                if (type != null) {
                    session?.record(
                        type = type,
                        positionMs = player.currentPosition.coerceAtLeast(0L),
                        durationMs = recordedDuration(),
                        details = JObject().put("playWhenReady", player.playWhenReady),
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
                publish()
                session?.record(
                    type = "error",
                    code = error.errorCodeName,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = recordedDuration(),
                    details = JObject()
                        .put("errorCode", error.errorCode)
                        .put("errorCodeName", error.errorCodeName)
                        .put("causeType", error.cause?.javaClass?.simpleName ?: ""),
                )
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                session?.record(
                    type = "video_size",
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = recordedDuration(),
                    details = JObject()
                        .put("width", videoSize.width)
                        .put("height", videoSize.height)
                        .put("pixelWidthHeightRatio", videoSize.pixelWidthHeightRatio.toDouble()),
                )
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val reasonName = when (reason) {
                    Player.DISCONTINUITY_REASON_SEEK -> "seek"
                    Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> "seek_adjustment"
                    Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> "auto_transition"
                    Player.DISCONTINUITY_REASON_SKIP -> "skip"
                    Player.DISCONTINUITY_REASON_INTERNAL -> "internal"
                    else -> "reason_$reason"
                }
                val isSeek = reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                session?.record(
                    type = if (isSeek) "seek" else "discontinuity",
                    code = reasonName,
                    positionMs = newPosition.positionMs.coerceAtLeast(0L),
                    durationMs = recordedDuration(),
                    details = JObject()
                        .put("reason", reasonName)
                        .put("fromPositionMs", oldPosition.positionMs.coerceAtLeast(0L))
                        .put("toPositionMs", newPosition.positionMs.coerceAtLeast(0L)),
                )
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                metadata = mediaMetadata
            }
        }
        player.addListener(listener)
        publish()
        onDispose {
            player.removeListener(listener)
            val finalPosition = player.currentPosition.coerceAtLeast(0L)
            val finalDuration = recordedDuration()
            session?.finish(finalPosition, finalDuration)
            if (handle.player === player) {
                handle.player = null
                handle.status = PlayerStatus()
            }
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            publish()
            delay(500)
        }
    }

    val focus = LocalTvFocus.current
    LaunchedEffect(failed) {
        if (failed && onOpenOther != null) focus.request("player:open_other")
    }

    val colors = LocalLauncherColors.current.value
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (audio) {
            MusicBackdrop(name = name, metadata = metadata)
        } else {
            AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    view.subtitleView?.setBottomPaddingFraction(
                        if (controlsVisible) SUBTITLE_ABOVE_CONTROLS else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION,
                    )
                },
                onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (failed) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text(
                    text = stringResource(R.string.viewer_media_error),
                    color = Color(0xFFC5C6D0),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (onOpenOther != null) {
                    val shape = RoundedCornerShape(23.dp)
                    TvFocusable(
                        tag = "player:open_other",
                        enabled = enabled,
                        shape = shape,
                        onClick = onOpenOther,
                    ) { focused ->
                        Text(
                            text = stringResource(R.string.viewer_open_other),
                            color = if (focused) Color(0xFF101014) else Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .launcherFocusRing(focused, shape)
                                .clip(shape)
                                .background(if (focused) Color(0xFFE6E1E9) else LauncherCardFocused)
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                        )
                    }
                }
            }
        }

        // 控制层：音乐始终显示；视频播放中 4 秒无操作后收起（计时在桌面一侧）
        val showControls = (controlsVisible || audio) && !failed
        val controlsAlpha by animateFloatAsState(if (showControls) 1f else 0f, tween(500))
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .alpha(controlsAlpha)
                .then(
                    if (audio) {
                        Modifier
                    } else {
                        Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB8000000))))
                    },
                )
                .padding(start = 48.dp, end = 48.dp, top = 70.dp, bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!audio) {
                Text(
                    text = name,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            ) {
                Text(text = formatTime(position), color = Color(0xFFE2E2E8), fontSize = 12.5.sp)
                val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                LauncherWavyProgress(
                    progress = fraction,
                    color = colors.primary,
                    trackColor = Color(0x52FFFFFF),
                    modifier = Modifier
                        .width(if (audio) 420.dp else 720.dp)
                        .height(8.dp),
                )
                Text(text = formatTime(duration), color = Color(0xFFE2E2E8), fontSize = 12.5.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                // 控制层收起时 OK 一律播放 / 暂停（原型 plOk）
                ControlButton(
                    tag = "player:back10",
                    index = 0,
                    glyph = Glyphs.BACK_10,
                    label = stringResource(R.string.player_back10),
                    enabled = enabled && !failed,
                    onClick = {
                        if (showControls) handle.seekBy(-10_000L) else handle.togglePlay()
                        onControl()
                    },
                )
                ControlButton(
                    tag = "player:toggle",
                    index = 1,
                    glyph = if (playing) Glyphs.PAUSE else Glyphs.PLAY,
                    label = stringResource(if (playing) R.string.player_pause else R.string.player_play),
                    enabled = enabled && !failed,
                    onClick = {
                        handle.togglePlay()
                        onControl()
                    },
                )
                ControlButton(
                    tag = "player:fwd10",
                    index = 2,
                    glyph = Glyphs.FORWARD_10,
                    label = stringResource(R.string.player_forward10),
                    enabled = enabled && !failed,
                    onClick = {
                        if (showControls) handle.seekBy(10_000L) else handle.togglePlay()
                        onControl()
                    },
                )
            }
        }
    }
}

@Composable
private fun ControlButton(
    tag: String,
    index: Int,
    glyph: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TvFocusable(
        tag = tag,
        rowId = "player",
        index = index,
        enabled = enabled,
        scaleOnFocus = 1.05f,
        shape = CircleShape,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = label },
    ) { focused ->
        Box(
            modifier = Modifier
                .size(46.dp)
                .launcherFocusRing(focused, CircleShape)
                .clip(CircleShape)
                .background(if (focused) Color(0xFFE6E1E9) else Color(0x33FFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            LauncherGlyph(
                path = glyph,
                color = if (focused) Color(0xFF101014) else Color.White,
                size = 18.dp,
            )
        }
    }
}

/** 音乐：内嵌封面，没有时用文件名生成的渐变（原型 .pl-music）。 */
@Composable
private fun MusicBackdrop(name: String, metadata: MediaMetadata) {
    val cover by produceState<ImageBitmap?>(null, metadata.artworkData) {
        val bytes = metadata.artworkData
        value = if (bytes == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    val gradient = remember(name) { nameGradient(name) }
    Box(modifier = Modifier.fillMaxSize().background(Brush.linearGradient(gradient))) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 70.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val coverShape = RoundedCornerShape(32.dp)
            val art = cover
            if (art != null) {
                Image(
                    bitmap = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(220.dp).clip(coverShape),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .clip(coverShape)
                        .background(Brush.linearGradient(gradient.reversed())),
                )
            }
            Text(
                text = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: name,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 14.dp).widthIn(max = 640.dp),
            )
            val artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
            if (artist != null) {
                Text(text = artist, color = Color(0xFFC9C5D0), fontSize = 13.5.sp)
            }
        }
    }
}

private fun nameGradient(name: String): List<Color> {
    val hue = ((name.hashCode() and 0x7fffffff) % 360).toFloat()
    return listOf(
        Color.hsv(hue, 0.55f, 0.42f),
        Color.hsv((hue + 40f) % 360f, 0.6f, 0.18f),
    )
}

private fun buildPlayer(context: Context, file: File): ExoPlayer {
    val item = MediaItem.Builder()
        .setUri(android.net.Uri.fromFile(file))
        .setSubtitleConfigurations(sidecarSubtitles(file))
        .build()
    return ExoPlayer.Builder(context).build().apply {
        setMediaItem(item)
        prepare()
        playWhenReady = true
    }
}

/** 同目录同名的 .srt / .ass / .vtt 作为外挂字幕。 */
private fun sidecarSubtitles(file: File): List<MediaItem.SubtitleConfiguration> {
    val dir = file.parentFile ?: return emptyList()
    val base = file.nameWithoutExtension
    val types = listOf(
        "srt" to MimeTypes.APPLICATION_SUBRIP,
        "ass" to MimeTypes.TEXT_SSA,
        "ssa" to MimeTypes.TEXT_SSA,
        "vtt" to MimeTypes.TEXT_VTT,
    )
    return types.mapNotNull { (extension, mime) ->
        val candidate = File(dir, "$base.$extension")
        if (!candidate.isFile) return@mapNotNull null
        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(candidate))
            .setMimeType(mime)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
    }.take(1)
}

/** 「m:ss」，一小时以上为「h:mm:ss」。 */
fun formatTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}
