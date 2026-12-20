package com.droxm.tube.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.droxm.tube.PlayerState
import com.droxm.tube.Settings
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.FeedState
import com.droxm.tube.data.Video
import com.droxm.tube.data.clock
import com.droxm.tube.download.DownloadState
import com.droxm.tube.download.Downloads
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private val IDLE = MutableStateFlow(FeedState(loading = false))

fun speedLabel(speed: Float): String {
    val r = (speed * 100).roundToInt() / 100f
    return (if (r % 1f == 0f) r.toInt().toString() else r.toString()) + "x"
}

fun enterPip(context: Context) {
    (context as? Activity)?.let {
        runCatching {
            it.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }
}

private data class Progress(val position: Long = 0L, val duration: Long = 0L)

/** Posición y duración del reproductor, al día mientras se muestre en pantalla. */
@Composable
private fun rememberProgress(player: Player?): State<Progress> =
    produceState(Progress(), player) {
        while (true) {
            val p = player
            value = if (p == null) Progress() else Progress(
                p.currentPosition.coerceAtLeast(0L),
                p.duration.takeIf { it > 0 } ?: 0L,
            )
            delay(250)
        }
    }

@Composable
fun PlayerScreen(vm: TubeViewModel, pip: Boolean) {
    val state by vm.player.collectAsStateWithLifecycle()
    val controller by vm.controller.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var fullscreen by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    val video = state.current ?: return

    FullscreenEffect(fullscreen && !pip)
    if (fullscreen) BackHandler { fullscreen = false } else BackHandler { vm.setExpanded(false) }

    val insets = if (fullscreen || pip) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Evita que los toques pasen a la pantalla de atrás.
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .then(insets),
    ) {
        VideoSurface(
            vm = vm,
            state = state,
            video = video,
            controller = controller,
            settings = settings,
            pip = pip,
            fullscreen = fullscreen,
            modifier = if (fullscreen || pip) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            onFullscreen = { fullscreen = !fullscreen },
            onOptions = { options = true },
        )
        if (!fullscreen && !pip) Info(vm, state, video, settings) { options = true }
    }
    if (options) OptionsSheet(vm) { options = false }
}

/** En pantalla completa gira el equipo y esconde las barras del sistema. */
@Composable
private fun FullscreenEffect(enabled: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    val view = LocalView.current
    DisposableEffect(enabled) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        if (enabled) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (enabled) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@Composable
private fun VideoSurface(
    vm: TubeViewModel,
    state: PlayerState,
    video: Video,
    controller: Player?,
    settings: Settings,
    pip: Boolean,
    fullscreen: Boolean,
    modifier: Modifier,
    onFullscreen: () -> Unit,
    onOptions: () -> Unit,
) {
    val context = LocalContext.current
    var controls by remember { mutableStateOf(true) }
    var hint by remember { mutableStateOf<String?>(null) }
    var hintForward by remember { mutableStateOf(true) }
    var boosted by remember { mutableStateOf(false) }
    val progress by rememberProgress(controller)
    var dragging by remember { mutableStateOf<Float?>(null) }

    // Los controles se esconden solos a los pocos segundos mientras reproduce.
    LaunchedEffect(controls, state.playing, dragging) {
        if (controls && state.playing && dragging == null) {
            delay(3500)
            controls = false
        }
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(700)
            hint = null
        }
    }

    Box(
        modifier
            .background(Color.Black)
            .pointerInput(settings.skipSeconds) {
                detectTapGestures(
                    onPress = {
                        // Mantener apretado: 2x hasta soltar.
                        coroutineScope {
                            val hold = launch {
                                delay(500)
                                boosted = true
                                vm.boost(true)
                            }
                            tryAwaitRelease()
                            hold.cancel()
                        }
                        if (boosted) {
                            boosted = false
                            vm.boost(false)
                        }
                    },
                    onDoubleTap = { offset ->
                        val forward = offset.x > size.width / 2
                        vm.seekBy(settings.skipSeconds * 1000L * if (forward) 1 else -1)
                        hintForward = forward
                        hint = (if (forward) "+" else "−") + settings.skipSeconds + " s"
                    },
                    onTap = { controls = !controls },
                )
            },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = {
                it.player = controller
                it.keepScreenOn = state.playing
            },
            onRelease = { it.player = null },
        )
        if (!pip) {
            if (state.buffering) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(44.dp), color = Color.White, strokeWidth = 3.dp)
            }
            hint?.let {
                Text(
                    it,
                    Modifier.align(if (hintForward) Alignment.CenterEnd else Alignment.CenterStart)
                        .padding(horizontal = 56.dp)
                        .background(Color(0x99000000), CircleShape)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    color = Color.White, fontWeight = FontWeight.SemiBold,
                )
            }
            if (boosted) {
                Text(
                    "2x ▶▶",
                    Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                        .background(Color(0x99000000), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    color = Color.White, fontSize = 13.sp,
                )
            }
            val visible = controls || !state.playing
            AnimatedVisibility(visible, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().background(Color(0x73000000))) {
                    // Arriba
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(if (fullscreen) onFullscreen else ({ vm.setExpanded(false) })) {
                            Icon(Icons.Rounded.KeyboardArrowDown, "Minimizar", tint = Color.White)
                        }
                        Text(
                            if (fullscreen) video.title else "", Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 14.sp,
                        )
                        IconButton({ enterPip(context) }) { Icon(Icons.Rounded.PictureInPictureAlt, "Ventana flotante", tint = Color.White) }
                        IconButton(onOptions) { Icon(Icons.Rounded.Settings, "Opciones", tint = Color.White) }
                    }
                    // Centro
                    Row(
                        Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(vm::previous, enabled = state.hasPrevious) {
                            Icon(Icons.Rounded.SkipPrevious, "Anterior", Modifier.size(34.dp), tint = if (state.hasPrevious) Color.White else Color(0x55FFFFFF))
                        }
                        IconButton(vm::togglePlay, Modifier.size(64.dp)) {
                            Icon(
                                if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                "Reproducir o pausar", Modifier.size(48.dp), tint = Color.White,
                            )
                        }
                        IconButton(vm::next, enabled = state.hasNext) {
                            Icon(Icons.Rounded.SkipNext, "Siguiente", Modifier.size(34.dp), tint = if (state.hasNext) Color.White else Color(0x55FFFFFF))
                        }
                    }
                    // Abajo
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${clock(((dragging ?: 0f) * progress.duration).toLong().takeIf { dragging != null } ?: progress.position)} / ${clock(progress.duration)}",
                                color = Color.White, fontSize = 12.sp,
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onOptions) { Text(speedLabel(state.speed), color = Color.White) }
                            IconButton(onFullscreen) {
                                Icon(
                                    if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                    "Pantalla completa", tint = Color.White,
                                )
                            }
                        }
                        Slider(
                            value = dragging ?: if (progress.duration > 0) progress.position.toFloat() / progress.duration else 0f,
                            onValueChange = { dragging = it },
                            onValueChangeFinished = {
                                dragging?.let { controller?.seekTo((it * progress.duration).toLong()) }
                                dragging = null
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color(0x55FFFFFF),
                            ),
                        )
                    }
                }
            }
            if (!visible && progress.duration > 0) {
                LinearProgressIndicator(
                    progress = { progress.position.toFloat() / progress.duration },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color(0x33FFFFFF),
                )
            }
        }
    }
}

@Composable
private fun ActionChip(label: String, icon: ImageVector, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
    )
}

@Composable
private fun Info(vm: TubeViewModel, state: PlayerState, video: Video, settings: Settings, onOptions: () -> Unit) {
    val context = LocalContext.current
    val list = rememberLazyListState()
    val relatedFeed by vm.related.collectAsStateWithLifecycle()
    val relatedState by (relatedFeed?.state ?: IDLE).collectAsStateWithLifecycle()
    val later by vm.library.later.collectAsStateWithLifecycle()
    val follows by vm.library.follows.collectAsStateWithLifecycle()
    val likes by vm.library.likes.collectAsStateWithLifecycle()
    val playlists by vm.library.playlists.collectAsStateWithLifecycle()
    val activeDownloads by Downloads.active.collectAsStateWithLifecycle()
    val savedDownloads by Downloads.saved.collectAsStateWithLifecycle()
    val liked = likes.any { it.id == video.id }
    val inPlaylist = playlists.any { list -> list.videos.any { it.id == video.id } }
    val downloaded = savedDownloads.any { it.video.id == video.id }
    val running = activeDownloads.firstOrNull { it.job.video.id == video.id && it.state !is DownloadState.Failed }
    val downloadRing: Float? = when (val d = running?.state) {
        null -> null
        is DownloadState.Running -> d.fraction.coerceIn(0f, 1f)
        else -> 0f
    }
    val channel = video.channelRef
    val following = channel != null && follows.any { it.id == channel.id }
    val saved = later.any { it.id == video.id }
    val upcoming = state.queue.drop(state.index + 1)
    val quality = state.heights.firstOrNull { it <= settings.quality }
        ?: state.heights.lastOrNull() ?: settings.quality
    relatedFeed?.let { LoadMoreEffect(list, it) }

    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "titulo") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(video.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (video.details.isNotBlank()) {
                    Text(video.details, Modifier.padding(top = 2.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.error?.let { Text(it, Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        }
        if (channel != null) {
            item(key = "canal") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable { vm.openChannel(channel) }, verticalAlignment = Alignment.CenterVertically) {
                        Avatar(video.channelAvatar, video.channel, 40.dp)
                        Text(
                            video.channel, Modifier.padding(horizontal = 12.dp), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium,
                        )
                    }
                    FollowButton(following) { vm.toggleFollow(channel) }
                }
            }
        }
        item(key = "acciones") {
            LazyRow(
                Modifier.padding(vertical = 8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item { ActionIcon(if (liked) "Quitar me gusta" else "Me gusta", Icons.Rounded.ThumbUp, { vm.toggleLike(video) }, active = liked) }
                item {
                    ActionIcon(
                        if (saved) "Quitar de Ver más tarde" else "Ver más tarde",
                        Icons.Rounded.WatchLater, { vm.toggleLater(video) }, active = saved,
                    )
                }
                item {
                    ActionIcon(
                        "Guardar en playlist",
                        if (inPlaylist) Icons.Rounded.PlaylistAddCheck else Icons.Rounded.PlaylistAdd,
                        { vm.askPlaylist(video) }, active = inPlaylist,
                    )
                }
                item { ActionIcon("Agregar a la cola", Icons.Rounded.QueuePlayNext, { vm.enqueue(video) }) }
                item {
                    ActionIcon(
                        when {
                            downloaded -> "Descargado"
                            running != null -> "Descargando…"
                            else -> "Descargar"
                        },
                        if (downloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                        { vm.askDownload(video) }, active = downloaded, progress = downloadRing,
                    )
                }
                item { ActionIcon("Compartir", Icons.Rounded.Share, { share(context, video) }) }
                item { ActionIcon(if (state.repeat) "Repetir: activado" else "Repetir", Icons.Rounded.Repeat, { vm.setRepeat(!state.repeat) }, active = state.repeat) }
                item { ActionIcon("Ventana flotante", Icons.Rounded.PictureInPictureAlt, { enterPip(context) }) }
                // Velocidad y calidad son valores, no acciones: se dejan como fichas.
                item { ActionChip(speedLabel(state.speed), Icons.Rounded.Speed, onOptions) }
                item { ActionChip("${quality}p", Icons.Rounded.HighQuality, onOptions) }
            }
        }
        if (upcoming.isNotEmpty()) {
            item(key = "cola-titulo") {
                SectionTitle("A continuación (${upcoming.size})") {
                    TipIconButton("Vaciar la cola", Icons.Rounded.DeleteSweep, vm::clearUpcoming)
                }
            }
            itemsIndexed(upcoming, key = { i, v -> "q$i-${v.id}" }) { i, queued ->
                val index = state.index + 1 + i
                Row(Modifier.fillMaxWidth().clickable { vm.jumpTo(index) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(queued, Modifier.width(118.dp).aspectRatio(16f / 9f), 8.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(queued.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp)
                        Text(queued.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ vm.removeFromQueue(index) }) { Icon(Icons.Rounded.Close, "Quitar de la cola") }
                }
            }
        }
        item(key = "relacionados") { SectionTitle("Relacionados") }
        feedItems(relatedState, vm, cards = false, empty = "Sin videos relacionados", prefix = "r", keepQueue = true) {
            relatedFeed?.reload()
        }
    }
}

@Composable
fun MiniPlayer(vm: TubeViewModel) {
    val state by vm.player.collectAsStateWithLifecycle()
    val controller by vm.controller.collectAsStateWithLifecycle()
    val progress by rememberProgress(controller)
    val video = state.current ?: return
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        LinearProgressIndicator(
            progress = { if (progress.duration > 0) progress.position.toFloat() / progress.duration else 0f },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = Color.Transparent,
        )
        Row(
            Modifier.fillMaxWidth().clickable { vm.setExpanded(true) }.padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumb(video, Modifier.width(84.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), 8.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(video.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(video.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(vm::togglePlay) {
                Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Reproducir o pausar")
            }
            IconButton(vm::stop) { Icon(Icons.Rounded.Close, "Cerrar") }
        }
    }
}
