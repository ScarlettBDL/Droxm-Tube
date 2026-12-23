package com.droxm.tube.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.Channel
import com.droxm.tube.data.Feed
import com.droxm.tube.data.FeedState
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.Video

fun share(context: Context, video: Video) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, "${video.title}\nhttps://youtu.be/${video.id}")
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Botón redondo de solo ícono; al mantenerlo apretado muestra su nombre. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TipIconButton(
    tip: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(tip) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick, modifier, enabled) { Icon(icon, tip, tint = tint) }
    }
}

/**
 * Botón de acción redondo y sin texto. [active] lo pinta de rojo; [progress] dibuja un aro
 * alrededor (0 a 1) para mostrar avance, como en las descargas.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionIcon(
    tip: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    progress: Float? = null,
) {
    val colors = MaterialTheme.colorScheme
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(tip) } },
        state = rememberTooltipState(),
    ) {
        Box(modifier.size(44.dp), contentAlignment = Alignment.Center) {
            FilledIconButton(
                onClick,
                Modifier.size(44.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (active) colors.primary else colors.surfaceContainerHigh,
                    contentColor = if (active) colors.onPrimary else colors.onSurface,
                ),
            ) { Icon(icon, tip, Modifier.size(22.dp)) }
            if (progress != null) {
                CircularProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(44.dp),
                    color = colors.primary,
                    strokeWidth = 3.dp,
                    trackColor = colors.surfaceContainerHighest,
                )
            }
        }
    }
}

@Composable
fun Avatar(url: String?, name: String, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(name.take(1).uppercase(), fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun Thumb(
    video: Video,
    modifier: Modifier,
    radius: Dp = 12.dp,
    progress: Float = 0f,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier.clip(RoundedCornerShape(radius)).background(MaterialTheme.colorScheme.surfaceContainer)) {
        AsyncImage(video.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        overlay()
        if (progress > 0.01f) {
            // Lo que ya se vio: barra roja abajo.
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF)))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp).background(MaterialTheme.colorScheme.primary))
        }
        if (video.duration.isNotEmpty()) {
            Text(
                video.duration,
                Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
            )
        }
    }
}

/** Fracción vista de [video] (0 a 1); solo recompone cuando cambia ese valor. */
@Composable
private fun watched(vm: TubeViewModel, video: Video): Float {
    val all = vm.library.progress.collectAsStateWithLifecycle()
    val fraction by remember(video.id) { derivedStateOf { all.value[video.id]?.fraction ?: 0f } }
    return fraction
}

@Composable
private fun QuickButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(Color(0xB3000000)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(17.dp), tint = Color.White)
    }
}

/** Atajos sobre la miniatura: ver más tarde y a la cola. */
@Composable
private fun BoxScope.QuickActions(vm: TubeViewModel, video: Video) {
    val later by vm.library.later.collectAsStateWithLifecycle()
    val saved = later.any { it.id == video.id }
    Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        QuickButton(
            if (saved) Icons.Rounded.Check else Icons.Rounded.WatchLater,
            if (saved) "Quitar de Ver más tarde" else "Ver más tarde",
        ) { vm.toggleLater(video) }
        QuickButton(Icons.Rounded.QueuePlayNext, "Agregar a la cola") { vm.enqueue(video) }
    }
}

/** Ficha grande: miniatura a lo ancho, canal y datos debajo. */
@Composable
fun VideoCard(video: Video, vm: TubeViewModel, modifier: Modifier = Modifier) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.fillMaxWidth().clickable { vm.play(video) }.padding(bottom = 18.dp)) {
        Thumb(
            video, Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(16f / 9f), 16.dp,
            progress = watched(vm, video),
        ) { QuickActions(vm, video) }
        Row(Modifier.padding(start = 12.dp, top = 10.dp), verticalAlignment = Alignment.Top) {
            Avatar(
                video.channelAvatar, video.channel, 38.dp,
                Modifier.clickable(enabled = video.channelRef != null) { video.channelRef?.let(vm::openChannel) },
            )
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 1.dp)) {
                Text(
                    video.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                )
                Text(
                    listOf(video.channel, video.details).filter { it.isNotBlank() }.joinToString(" · "),
                    Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp, color = grey,
                )
            }
            VideoMenu(vm, video)
        }
    }
}

/** Ficha compacta para listas largas. */
@Composable
fun VideoRow(video: Video, vm: TubeViewModel, modifier: Modifier = Modifier, keepQueue: Boolean = false) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.fillMaxWidth().clickable { vm.play(video, keepQueue) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Thumb(video, Modifier.width(158.dp).aspectRatio(16f / 9f), 10.dp, progress = watched(vm, video))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                video.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
            )
            Text(video.channel, Modifier.padding(top = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = grey)
            Text(video.details, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = grey)
        }
        VideoMenu(vm, video)
    }
}

@Composable
fun ChannelRow(channel: Channel, vm: TubeViewModel) {
    val follows by vm.library.follows.collectAsStateWithLifecycle()
    val following = follows.any { it.id == channel.id }
    Row(
        Modifier.fillMaxWidth().clickable { vm.openChannel(channel) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(channel.avatar, channel.name, 56.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (channel.info.isNotBlank()) {
                Text(
                    channel.info, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FollowButton(following) { vm.toggleFollow(channel) }
    }
}

@Composable
fun FollowButton(following: Boolean, onClick: () -> Unit) {
    ActionIcon(
        tip = if (following) "Siguiendo (tocá para dejar de seguir)" else "Seguir canal",
        icon = if (following) Icons.Rounded.HowToReg else Icons.Rounded.PersonAdd,
        onClick = onClick,
        active = following,
    )
}

/** Fila de canales seguidos, con aro rojo como las historias. */
@Composable
fun ChannelStrip(channels: List<Channel>, vm: TubeViewModel, modifier: Modifier = Modifier) {
    LazyRow(
        modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(channels, key = { it.id }) { channel ->
            Column(
                Modifier.width(68.dp).clickable { vm.openChannel(channel) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(channel.avatar, channel.name, 56.dp, Modifier.border(2.dp, TubeGradient, CircleShape).padding(3.dp))
                Text(
                    channel.name, Modifier.padding(top = 4.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
fun VideoMenu(vm: TubeViewModel, video: Video) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "Más opciones") }
        DropdownMenu(open, { open = false }) {
            val later by vm.library.later.collectAsStateWithLifecycle()
            val follows by vm.library.follows.collectAsStateWithLifecycle()
            val likes by vm.library.likes.collectAsStateWithLifecycle()
            val saved = later.any { it.id == video.id }
            val liked = likes.any { it.id == video.id }
            val channel = video.channelRef
            val following = channel != null && follows.any { it.id == channel.id }
            val close = { open = false }
            MenuEntry("Reproducir a continuación", Icons.Rounded.PlaylistPlay, close) { vm.playNext(video) }
            MenuEntry("Agregar a la cola", Icons.Rounded.QueuePlayNext, close) { vm.enqueue(video) }
            MenuEntry("Guardar en playlist", Icons.Rounded.LibraryAdd, close) { vm.askPlaylist(video) }
            MenuEntry(if (liked) "Quitar me gusta" else "Me gusta", Icons.Rounded.ThumbUp, close) { vm.toggleLike(video) }
            MenuEntry("Descargar", Icons.Rounded.Download, close) { vm.askDownload(video) }
            MenuEntry(
                if (saved) "Quitar de Ver más tarde" else "Guardar en Ver más tarde",
                Icons.Rounded.WatchLater, close,
            ) { vm.toggleLater(video) }
            if (channel != null) {
                MenuEntry("Ir al canal", Icons.Rounded.AccountCircle, close) { vm.openChannel(channel) }
                MenuEntry(
                    if (following) "Dejar de seguir" else "Seguir canal",
                    Icons.Rounded.PersonAdd, close,
                ) { vm.toggleFollow(channel) }
            }
        }
    }
}

@Composable
private fun MenuEntry(text: String, icon: ImageVector, close: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, null) },
        onClick = {
            close()
            action()
        },
    )
}

@Composable
private fun shimmer(): Brush {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "x",
    )
    val base = MaterialTheme.colorScheme.surfaceContainer
    val light = MaterialTheme.colorScheme.surfaceContainerHigh
    return Brush.horizontalGradient(listOf(base, light, base), startX = x * 1400f - 500f, endX = x * 1400f + 500f)
}

@Composable
fun CardSkeleton() {
    val brush = shimmer()
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(brush))
        Row(Modifier.padding(start = 12.dp, top = 12.dp)) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(brush))
            Column(Modifier.padding(start = 12.dp)) {
                Box(Modifier.fillMaxWidth(0.8f).height(14.dp).clip(RoundedCornerShape(6.dp)).background(brush))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(0.5f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(brush))
            }
        }
    }
}

@Composable
fun RowSkeleton() {
    val brush = shimmer()
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
        Box(Modifier.width(158.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(brush))
        Column(Modifier.padding(start = 10.dp)) {
            Box(Modifier.width(150.dp).height(14.dp).clip(RoundedCornerShape(6.dp)).background(brush))
            Spacer(Modifier.height(8.dp))
            Box(Modifier.width(90.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(brush))
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        if (action != null) {
            Spacer(Modifier.height(4.dp))
            Button(onAction) { Text(action) }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        trailing()
    }
}

/** Pide la página siguiente cuando el final de la lista queda cerca. */
@Composable
fun LoadMoreEffect(list: LazyListState, feed: Feed) {
    val state by feed.state.collectAsStateWithLifecycle()
    val near by remember {
        derivedStateOf {
            val info = list.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(near, state.continuation, state.loading) {
        if (near) feed.more()
    }
}

fun LazyListScope.feedItems(
    state: FeedState,
    vm: TubeViewModel,
    cards: Boolean,
    empty: String,
    prefix: String = "",
    keepQueue: Boolean = false,
    retry: () -> Unit,
) {
    val noContent = state.videos.isEmpty() && state.channels.isEmpty()
    if (state.loading && noContent) {
        items(if (cards) 3 else 7) { if (cards) CardSkeleton() else RowSkeleton() }
    }
    items(state.channels, key = { "${prefix}c-${it.id}" }) { ChannelRow(it, vm) }
    items(state.videos, key = { "$prefix-${it.id}" }) { video ->
        if (cards) VideoCard(video, vm) else VideoRow(video, vm, keepQueue = keepQueue)
    }
    item(key = "$prefix-footer") {
        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
            when {
                state.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(state.error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    TextButton(retry) { Text("Reintentar") }
                }
                state.loading && !noContent -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                !state.loading && noContent -> Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Lista paginada de videos (y canales) de un [Feed]. */
@Composable
fun FeedList(
    feed: Feed,
    vm: TubeViewModel,
    cards: Boolean,
    modifier: Modifier = Modifier,
    empty: String = "Sin resultados",
    header: LazyListScope.() -> Unit = {},
) {
    LaunchedEffect(feed) { feed.start() }
    val state by feed.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LoadMoreEffect(list, feed)
    LazyColumn(modifier, list, contentPadding = PaddingValues(bottom = 12.dp)) {
        header()
        feedItems(state, vm, cards, empty, retry = feed::reload)
    }
}

@Composable
fun AppTopBar(
    vm: TubeViewModel,
    onSettings: () -> Unit,
    onLog: () -> Unit,
    title: String = "Droxm Tube",
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(TubeGradient),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(21.dp), tint = Color.White)
        }
        Text(title, Modifier.weight(1f).padding(start = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        actions()
        AccountButton(vm, onSettings, onLog)
    }
}

@Composable
private fun AccountButton(vm: TubeViewModel, onSettings: () -> Unit, onLog: () -> Unit) {
    val account by vm.account.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val name = account.session?.name
    Box {
        IconButton({ open = true }) {
            if (name != null) {
                Avatar(null, name, 30.dp, Modifier.background(MaterialTheme.colorScheme.primary, CircleShape))
            } else {
                Icon(Icons.Rounded.AccountCircle, "Cuenta", Modifier.size(28.dp))
            }
        }
        DropdownMenu(open, { open = false }) {
            val close = { open = false }
            if (name == null) {
                MenuEntry("Iniciar sesión", Icons.Rounded.AccountCircle, close) { vm.openLogin() }
            } else {
                MenuEntry("Cerrar sesión ($name)", Icons.Rounded.AccountCircle, close) {
                    vm.logout()
                    clearBrowserSession()
                }
            }
            if (name != null) {
                val sync by vm.sync.collectAsStateWithLifecycle()
                val playlists by vm.library.playlists.collectAsStateWithLifecycle()
                MenuEntry(
                    if (sync.running) "Sincronizando…" else "Sincronizar con YouTube" + lastSyncLabel(sync.last),
                    Icons.Rounded.Sync, close,
                ) { vm.syncNow() }
                if (playlists.any { !it.remote }) {
                    MenuEntry("Subir playlists del equipo a YouTube", Icons.Rounded.CloudUpload, close) {
                        vm.uploadLocalPlaylists()
                    }
                }
            }
            MenuEntry("Ajustes de reproducción", Icons.Rounded.Settings, close, onSettings)
            MenuEntry("Ver registro", Icons.Rounded.History, close, onLog)
        }
    }
}

/** " · hace 5 min" para el menú; vacío si nunca se sincronizó. */
private fun lastSyncLabel(last: Long): String {
    if (last <= 0L) return ""
    val minutes = (System.currentTimeMillis() - last) / 60_000
    return when {
        minutes < 1 -> " · ahora"
        minutes < 60 -> " · hace $minutes min"
        minutes < 60 * 24 -> " · hace ${minutes / 60} h"
        else -> " · hace ${minutes / (60 * 24)} d"
    }
}

@Composable
fun LogDialog(onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var log by remember { mutableStateOf(PlayLog.tail().ifBlank { "(registro vacío)" }) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Registro") },
        text = {
            Box(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(log, fontSize = 11.sp)
            }
        },
        confirmButton = {
            Row {
                // Borra lo viejo: el registro nuevo trae solo lo que pase desde ahora.
                TextButton({
                    PlayLog.clear()
                    log = PlayLog.tail().ifBlank { "(registro vacío)" }
                }) { Text("Reiniciar") }
                TextButton({ clipboard.setText(AnnotatedString(log)) }) { Text("Copiar") }
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cerrar") } },
    )
}
