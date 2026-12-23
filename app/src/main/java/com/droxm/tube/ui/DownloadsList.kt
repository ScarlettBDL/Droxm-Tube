package com.droxm.tube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel
import com.droxm.tube.download.ActiveDownload
import com.droxm.tube.download.DownloadState
import com.droxm.tube.download.Downloads
import com.droxm.tube.download.SavedDownload

@Composable
fun DownloadsList(vm: TubeViewModel) {
    val active by Downloads.active.collectAsStateWithLifecycle()
    val saved by Downloads.saved.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.pruneDownloads() }
    if (active.isEmpty() && saved.isEmpty()) {
        EmptyState(
            Icons.Rounded.Download, "Sin descargas",
            "Bajá un video con el ícono de descarga del reproductor, o una lista entera desde Playlists.", Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        if (saved.isNotEmpty()) item(key = "acciones") {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionIcon("Reproducir todo sin conexión", Icons.Rounded.PlayArrow, vm::playAllDownloads, active = true)
                Spacer(Modifier.weight(1f))
                Text(
                    "${saved.map { it.video.id }.distinct().size} videos sin conexión",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(active, key = { "a${it.job.key}" }) { ActiveRow(vm, it) }
        items(saved, key = { "s${it.key}" }) { SavedRow(vm, it) }
    }
}

@Composable
private fun ActiveRow(vm: TubeViewModel, item: ActiveDownload) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val state = item.state
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(item.job.video, Modifier.width(120.dp).aspectRatio(16f / 9f), 10.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.job.video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            when (state) {
                DownloadState.Queued -> {
                    Text("En cola", style = MaterialTheme.typography.bodySmall, color = grey)
                }
                is DownloadState.Running -> {
                    Text(state.phase, style = MaterialTheme.typography.bodySmall, color = grey)
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { state.fraction.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                }
                is DownloadState.Failed -> {
                    Text(
                        state.reason, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (state is DownloadState.Failed) {
            IconButton({ vm.retryDownload(item.job) }) { Icon(Icons.Rounded.Refresh, "Reintentar") }
            IconButton({ vm.dismissFailed(item.job.key) }) { Icon(Icons.Rounded.Close, "Descartar") }
        } else {
            IconButton({ vm.cancelDownload(item.job.key) }) { Icon(Icons.Rounded.Close, "Cancelar") }
        }
    }
}

@Composable
private fun SavedRow(vm: TubeViewModel, item: SavedDownload) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clickable { vm.playDownload(item) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item.video, Modifier.width(120.dp).aspectRatio(16f / 9f), 10.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                if (item.audioOnly) "Audio M4A" else "${item.height}p · MP4",
                style = MaterialTheme.typography.bodySmall, color = grey,
            )
        }
        IconButton({ vm.deleteDownload(item) }) { Icon(Icons.Rounded.Delete, "Eliminar") }
    }
}
