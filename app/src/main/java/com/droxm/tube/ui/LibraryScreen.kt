package com.droxm.tube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.Playlist
import com.droxm.tube.data.Video

private const val LATER = 0
private const val PLAYLISTS = 1
private const val LIKES = 2
private const val HISTORY = 3
private const val DOWNLOADS = 4

private val TABS = listOf("Ver más tarde", "Playlists", "Me gusta", "Historial", "Descargas")

@Composable
fun LibraryScreen(vm: TubeViewModel, onSettings: () -> Unit, onLog: () -> Unit) {
    val later by vm.library.later.collectAsStateWithLifecycle()
    val history by vm.library.history.collectAsStateWithLifecycle()
    val likes by vm.library.likes.collectAsStateWithLifecycle()
    val playlists by vm.library.playlists.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(LATER) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val opened = playlists.firstOrNull { it.id == openId }
    BackHandler(enabled = opened != null) { openId = null }

    Column(Modifier.fillMaxSize()) {
        AppTopBar(vm, onSettings, onLog, "Biblioteca")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(TABS) { index, label ->
                FilterChip(
                    selected = tab == index,
                    onClick = {
                        tab = index
                        openId = null
                    },
                    label = { Text(label) },
                )
            }
        }
        when (tab) {
            DOWNLOADS -> DownloadsList(vm)
            PLAYLISTS ->
                if (opened != null) PlaylistDetail(vm, opened) { openId = null }
                else PlaylistsTab(vm, playlists) { openId = it }
            LIKES -> SavedVideos(
                vm, likes, "likes", Icons.Rounded.ThumbUp,
                "Todavía no te gustó nada", "Tocá ⋮ en un video y elegí «Me gusta».", null,
            )
            HISTORY -> SavedVideos(
                vm, history, "historial", Icons.Rounded.History,
                "Todavía no viste nada", "Los videos que reproduzcas quedan acá.", vm.library::clearHistory,
            )
            else -> SavedVideos(
                vm, later, "later", Icons.Rounded.WatchLater,
                "Nada guardado todavía", "Tocá ⋮ en un video y elegí «Guardar en Ver más tarde».", vm.library::clearLater,
            )
        }
    }
}

/** Lista de videos con botones de reproducir todo y vaciar, solo con ícono. */
@Composable
private fun SavedVideos(
    vm: TubeViewModel,
    list: List<Video>,
    key: String,
    emptyIcon: ImageVector,
    emptyTitle: String,
    emptyHint: String,
    onClear: (() -> Unit)?,
) {
    if (list.isEmpty()) {
        EmptyState(emptyIcon, emptyTitle, emptyHint, Modifier.fillMaxSize())
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item(key = "acciones-$key") {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionIcon("Reproducir todo", Icons.Rounded.PlayArrow, { vm.playAll(list) }, active = true)
                DownloadAllButton(
                    vm,
                    when (key) { "likes" -> "Me gusta"; "historial" -> "Historial"; else -> "Ver más tarde" },
                    list, Modifier.padding(start = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Text("${list.size} videos", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (onClear != null) TipIconButton("Vaciar lista", Icons.Rounded.DeleteSweep, onClear)
            }
        }
        items(list, key = { "$key-${it.id}" }) { VideoRow(it, vm) }
    }
}

@Composable
private fun PlaylistsTab(vm: TubeViewModel, playlists: List<Playlist>, onOpen: (String) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon("Nueva playlist", Icons.Rounded.Add, { creating = true }, active = true)
            Spacer(Modifier.weight(1f))
            Text("${playlists.size} playlists", fontSize = 12.sp, color = grey)
        }
        if (playlists.isEmpty()) {
            EmptyState(
                Icons.Rounded.VideoLibrary, "Todavía no hay playlists",
                "Creá una con + o guardá un video desde ⋮ → «Guardar en playlist».", Modifier.fillMaxSize(),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(playlists, key = { it.id }) { playlist ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(playlist.id) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlaylistCover(playlist, Modifier.width(120.dp).aspectRatio(16f / 9f))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(playlist.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text("${playlist.videos.size} videos", fontSize = 12.sp, color = grey)
                        }
                        TipIconButton("Reproducir playlist", Icons.Rounded.PlayArrow, { vm.playAll(playlist.videos) }, enabled = playlist.videos.isNotEmpty())
                        TipIconButton("Eliminar playlist", Icons.Rounded.Delete, { deleting = playlist })
                    }
                }
            }
        }
    }
    if (creating) {
        NewPlaylistDialog(
            onCreate = {
                vm.createPlaylist(it)
                creating = false
            },
            onDismiss = { creating = false },
        )
    }
    deleting?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Eliminar «${playlist.name}»?") },
            text = { Text("Los videos no se borran, solo la lista.") },
            confirmButton = {
                TextButton({
                    vm.deletePlaylist(playlist.id)
                    deleting = null
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun PlaylistCover(playlist: Playlist, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val cover = playlist.videos.firstOrNull()?.thumbnail
        if (cover != null) {
            AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun PlaylistDetail(vm: TubeViewModel, playlist: Playlist, onBack: () -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TipIconButton("Volver", Icons.AutoMirrored.Rounded.ArrowBack, onBack)
            Column(Modifier.weight(1f)) {
                Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text(
                    "${playlist.videos.size} videos" + if (playlist.remote) " · en YouTube" else " · solo en el equipo",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ActionIcon("Reproducir todo", Icons.Rounded.PlayArrow, { vm.playAll(playlist.videos) }, active = playlist.videos.isNotEmpty())
            if (playlist.videos.isNotEmpty()) DownloadAllButton(vm, playlist.name, playlist.videos, Modifier.padding(start = 4.dp))
            TipIconButton("Eliminar playlist", Icons.Rounded.Delete, { deleting = true })
        }
        if (playlist.videos.isEmpty()) {
            EmptyState(
                Icons.Rounded.VideoLibrary, "Playlist vacía",
                "Tocá ⋮ en un video y elegí «Guardar en playlist».", Modifier.fillMaxSize(),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(playlist.videos, key = { "${playlist.id}-${it.id}" }) { video ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VideoRow(video, vm, Modifier.weight(1f))
                        TipIconButton("Quitar de la playlist", Icons.Rounded.Close, { vm.toggleInPlaylist(playlist.id, video) })
                    }
                }
            }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("¿Eliminar «${playlist.name}»?") },
            text = { Text("Los videos no se borran, solo la lista.") },
            confirmButton = {
                TextButton({
                    deleting = false
                    onBack()
                    vm.deletePlaylist(playlist.id)
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton({ deleting = false }) { Text("Cancelar") } },
        )
    }
}
