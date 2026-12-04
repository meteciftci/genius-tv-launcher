package dev.evim.tv.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.DefaultTrackNameProvider
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dev.evim.tv.R
import dev.evim.tv.data.FileKind
import dev.evim.tv.data.FileStore
import dev.evim.tv.data.PlaybackPositions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/**
 * Video ve müzik, tam ekran. TV'de oynatıcı uygulaması olmadığı için dosyalar launcher'ın içinde
 * Media3 ile açılır. Videoda kumanda kontrolleri Media3'ün kendi düğmeleri; müzikte görüntü olmadığı için
 * sade bir ekran: OK duraklatır, sol/sağ 10 saniye sarar.
 */
@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerDialog(file: File, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val audio = remember(file) { FileStore.kindOf(file) == FileKind.AUDIO }
    val positions = remember(context) { PlaybackPositions(context) }
    val player = remember(file) {
        ExoPlayer.Builder(context).build().apply { playWhenReady = true }
    }
    var failed by remember(player) { mutableStateOf(false) }
    var positionKey by remember(player) { mutableStateOf<String?>(null) }
    var pendingResume by remember(player) { mutableLongStateOf(0L) }
    var resumeHint by remember(player) { mutableLongStateOf(0L) }
    val restart = {
        pendingResume = 0L
        resumeHint = 0L
        player.seekTo(0L)
    }
    LaunchedEffect(player) {
        val temporarySubtitles = mutableListOf<File>()
        try {
            val (key, startPosition, item) = withContext(Dispatchers.IO) {
                val key = PlaybackPositions.key(file)
                val item = MediaItem.Builder().setUri(Uri.fromFile(file))
                if (!audio) item.setSubtitleConfigurations(
                    sidecarSubtitles(file, context.cacheDir, temporarySubtitles),
                )
                Triple(key, positions.resumePosition(key), item.build())
            }
            positionKey = key
            pendingResume = startPosition
            player.setMediaItem(item, startPosition)
            player.prepare()
            awaitCancellation()
        } finally {
            // Okuma iptal edilse bile bu oturum için oluşturulan dosyaları temizle.
            if (temporarySubtitles.isNotEmpty()) {
                withContext(NonCancellable + Dispatchers.IO) {
                    temporarySubtitles.forEach { it.delete() }
                }
            }
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            private var pickedSubtitle = false

            override fun onTracksChanged(tracks: Tracks) {
                if (audio || pickedSubtitle || tracks.groups.isEmpty()) return
                // İlk seçimden sonra kullanıcının seçimine karışma.
                pickedSubtitle = true
                tracks.subtitleTracks().firstOrNull {
                    val language = it.format.language?.substringBefore('-')
                    language == "tr" || language == "tur"
                }?.let { player.selectSubtitle(it) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && pendingResume > 0L) {
                    resumeHint = pendingResume
                    pendingResume = 0L
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            positionKey?.let { key ->
                val position = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition
                positions.save(key, position, player.duration)
            }
            player.release()
        }
    }
    LaunchedEffect(resumeHint) {
        if (resumeHint > 0L) {
            delay(4_000)
            resumeHint = 0L
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (audio) {
                AudioScreen(file, player, restart)
            } else {
                key(player) { VideoScreen(player, restart) }
            }
            if (resumeHint > 0L && !failed) {
                Text(
                    stringResource(R.string.files_resume_hint, clock(resumeHint)),
                    color = Color.White,
                    fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 32.dp)
                        .background(Color(0xBB000000), RoundedCornerShape(14.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            if (failed) {
                Text(
                    stringResource(R.string.files_play_failed),
                    color = Color.White,
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(14.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoScreen(player: ExoPlayer, onRestart: () -> Unit) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                keepScreenOn = true
                setShowNextButton(false)
                setShowPreviousButton(true)
                setShowSubtitleButton(true)
                findViewById<View>(androidx.media3.ui.R.id.exo_prev).apply {
                    val label = ctx.getString(R.string.files_start_over)
                    contentDescription = label
                    tooltipText = label
                    setOnClickListener {
                        onRestart()
                        showController()
                    }
                }
                findViewById<View>(androidx.media3.ui.R.id.exo_subtitle).setOnClickListener {
                    showSubtitleMenu(it, player)
                }
                subtitleView?.apply {
                    setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.WHITE, 0xB0000000.toInt(), android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null,
                        ),
                    )
                    setApplyEmbeddedStyles(false)
                    setFractionalTextSize(0.065f)
                }
                this.player = player
                isFocusable = true
                post { requestFocus() }
            }
        },
        modifier = Modifier.fillMaxSize(),
        onRelease = { it.player = null },
    )
}

private data class SubtitleTrack(val group: Tracks.Group, val index: Int) {
    val format get() = group.getTrackFormat(index)
}

private fun Tracks.subtitleTracks(): List<SubtitleTrack> = buildList {
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (index in 0 until group.length) {
            if (group.isTrackSupported(index)) add(SubtitleTrack(group, index))
        }
    }
}

private fun Player.selectSubtitle(track: SubtitleTrack?) {
    val settings = trackSelectionParameters.buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, track == null)
    if (track != null) {
        settings.setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, listOf(track.index)))
    }
    trackSelectionParameters = settings.build()
}

@OptIn(UnstableApi::class)
private fun PlayerView.showSubtitleMenu(anchor: View, player: Player) {
    val tracks = player.currentTracks.subtitleTracks()
    if (tracks.isEmpty()) return
    // Media3'ün altyazı düğmesini kullan; dosya adları aynı dildeki seçenekleri ayırt eder.
    val trackNames = DefaultTrackNameProvider(resources)
    val timeout = controllerShowTimeoutMs
    controllerShowTimeoutMs = 0
    PopupMenu(anchor.context, anchor, Gravity.END).apply {
        menu.add(0, 0, 0, R.string.files_subtitles_off)
            .isChecked = !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)
        tracks.forEachIndexed { index, track ->
            val name = track.format.label ?: trackNames.getTrackName(track.format)
            menu.add(0, index + 1, index + 1, name).isChecked = track.group.isTrackSelected(track.index)
        }
        menu.setGroupCheckable(0, true, true)
        setOnMenuItemClickListener {
            player.selectSubtitle(tracks.getOrNull(it.itemId - 1))
            true
        }
        setOnDismissListener { controllerShowTimeoutMs = timeout }
        show()
    }
}

@OptIn(UnstableApi::class)
private fun sidecarSubtitles(
    video: File,
    cacheDir: File,
    temporarySubtitles: MutableList<File>,
): List<MediaItem.SubtitleConfiguration> {
    val directory = video.absoluteFile.parentFile ?: return emptyList()
    val base = video.nameWithoutExtension
    val subtitles = listOf("tr.srt", "tur.srt", "srt", "en.srt", "vtt", "ass", "ssa").mapNotNull { suffix ->
        val file = File(directory, "$base.$suffix")
        if (!file.isFile) return@mapNotNull null
        val mimeType = when (file.extension) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt" -> MimeTypes.TEXT_VTT
            else -> MimeTypes.TEXT_SSA
        }
        val language = when (suffix) {
            "tr.srt", "tur.srt" -> "tr"
            "en.srt" -> "en"
            else -> null
        }
        runCatching {
            val text = subtitleTextToTranscode(file.readBytes())
            val source = if (text == null) file else {
                File.createTempFile("subtitle-", ".${file.extension}", cacheDir).also { temp ->
                    temporarySubtitles.add(temp)
                    temp.writeText(text, Charsets.UTF_8)
                }
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(source))
                .setMimeType(mimeType)
                .setLanguage(language)
                .setLabel(file.name)
                .build()
        }.getOrNull()
    }
    return subtitles.mapIndexed { index, subtitle ->
        if (index == 0) subtitle.buildUpon().setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        else subtitle
    }
}

/** UTF-8 dosyası doğrudan kullanılabilir; diğer kodlamalar için dönüştürülecek metni döndürür. */
private fun subtitleTextToTranscode(bytes: ByteArray): String? {
    if (bytes.startsWith(0xEF, 0xBB, 0xBF)) return null
    if (bytes.startsWith(0xFF, 0xFE) || bytes.startsWith(0xFE, 0xFF)) {
        return String(bytes, Charsets.UTF_16)
    }
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
        null
    } catch (_: CharacterCodingException) {
        // ISO-8859-9 ve Windows-1254'te Türkçe harflerin bayt değerleri aynıdır.
        String(bytes, Charset.forName("windows-1254"))
    }
}

private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }

@Composable
private fun AudioScreen(file: File, player: ExoPlayer, onRestart: () -> Unit) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            playing = player.playWhenReady
            delay(500)
        }
    }
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            Modifier
                .width(560.dp)
                .focusRequester(focus)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> {
                            player.playWhenReady = !player.playWhenReady
                            playing = player.playWhenReady
                            true
                        }
                        Key.DirectionLeft, Key.MediaRewind -> { player.seekTo((player.currentPosition - SEEK_MS).coerceAtLeast(0)); true }
                        Key.DirectionRight, Key.MediaFastForward -> { player.seekTo(player.currentPosition + SEEK_MS); true }
                        else -> false
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(120.dp).background(EvimColors.Tuya.copy(alpha = 0.18f), RoundedCornerShape(30.dp)), contentAlignment = Alignment.Center) {
                Icon(if (playing) Icons.Rounded.Audiotrack else Icons.Rounded.Pause, null, tint = EvimColors.Tuya, modifier = Modifier.size(56.dp))
            }
            Text(
                file.nameWithoutExtension,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 20.dp, bottom = 22.dp),
            )
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0x33FFFFFF), RoundedCornerShape(50))) {
                val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(EvimColors.Tuya, RoundedCornerShape(50)))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(clock(position), color = EvimColors.TextDim, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Text(clock(duration), color = EvimColors.TextDim, fontSize = 12.sp)
            }
            Text(stringResource(R.string.files_audio_hint), color = EvimColors.TextFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 26.dp))
        }
        PillButton(
            stringResource(R.string.files_start_over),
            Modifier.padding(top = 16.dp),
            onClick = onRestart,
        )
    }
}

private fun clock(ms: Long): String {
    val seconds = ms / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private const val SEEK_MS = 10_000L

/** Resimler, tam ekran; sol/sağ aynı klasördeki önceki/sonraki resme geçer. */
@Composable
fun ImageViewerDialog(images: List<File>, start: Int, onDismiss: () -> Unit) {
    var index by remember { mutableIntStateOf(start) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(index) {
        failed = false
        val decoded = withContext(Dispatchers.IO) { runCatching { decode(images[index]) }.getOrNull() }
        bitmap = decoded
        failed = decoded == null
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .focusRequester(focus)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> { if (index > 0) index--; true }
                        Key.DirectionRight -> { if (index < images.lastIndex) index++; true }
                        else -> false
                    }
                },
        ) {
            bitmap?.let { Image(it, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            if (failed) {
                Text(
                    stringResource(R.string.files_cannot_open),
                    color = Color.White,
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Text(
                "${images[index].name}   ${index + 1} / ${images.size}",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    .background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

/** Ekrandan büyük resimler okunurken küçültülür; EXIF yönü ImageDecoder tarafından uygulanır. */
private fun decode(file: File): ImageBitmap {
    // Android 9'un ImageDecoder'ı döndürülmüş büyük JPEG'leri küçültürken "invalid scale" hatası veriyor
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return decodeLegacy(file)
    val source = ImageDecoder.createSource(file)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = minOf(1f, MAX_W / info.size.width, MAX_H / info.size.height)
        if (scale < 1f) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
    }.asImageBitmap()
}

/** Android 10 öncesi: ikinin katlarıyla küçültülerek okunur, EXIF yönü elle uygulanır. */
private fun decodeLegacy(file: File): ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= MAX_W || bounds.outHeight / (sample * 2) >= MAX_H) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: error("'${file.name}' okunamadı")
    val orientation = runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return bitmap.asImageBitmap()
    }
    val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (oriented !== bitmap) bitmap.recycle()
    return oriented.asImageBitmap()
}

private const val MAX_W = 1920f
private const val MAX_H = 1080f
