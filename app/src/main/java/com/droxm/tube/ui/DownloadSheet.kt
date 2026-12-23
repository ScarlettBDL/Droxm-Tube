package com.droxm.tube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.StreamResolver
import com.droxm.tube.data.Video
import com.droxm.tube.download.DownloadState
import com.droxm.tube.download.Downloads

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloadSheet(vm: TubeViewModel, video: Video) {
    val saved by Downloads.saved.collectAsStateWithLifecycle()
    val active by Downloads.active.collectAsStateWithLifecycle()
    val heights = StreamResolver.heightsFor(video.id).filter { it <= 1080 }
        .ifEmpty { listOf(1080, 720, 480, 360) }
        .distinct().sortedDescending()
    val have = saved.filter { it.video.id == video.id }
    val busy = active.any { it.job.video.id == video.id }
    ModalBottomSheet(onDismissRequest = vm::dismissDownload) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Descargar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                video.title, maxLines = 2, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Text("Video (MP4)", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                heights.forEach { h ->
                    FilterChip(
                        have.any { !it.audioOnly && it.height == h }, { vm.download(video, h, false) },
                        { Text("${h}p") },
                        leadingIcon = { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Solo audio", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            FilterChip(
                have.any { it.audioOnly }, { vm.download(video, 0, true) },
                { Text("Audio (M4A)") },
                leadingIcon = { Icon(Icons.Rounded.MusicNote, null, Modifier.size(18.dp)) },
            )
            Spacer(Modifier.height(16.dp))
            Text(
                if (busy) "Ya hay una descarga de este video en curso."
                else "Los archivos quedan en Movies/Droxm y Music/Droxm. Si el video no trae H.264 se baja en 360p.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Elegir la calidad para bajar una lista entera; los que ya están descargados se saltean. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloadAllSheet(vm: TubeViewModel, target: TubeViewModel.BatchTarget) {
    val saved by Downloads.saved.collectAsStateWithLifecycle()
    val ids = target.videos.map { it.id }.toSet()
    val done = saved.map { it.video.id }.filter { it in ids }.toSet().size
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    ModalBottomSheet(onDismissRequest = vm::dismissDownloadAll) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Descargar todo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "${target.title} · ${target.videos.size} videos" + if (done > 0) " ($done ya descargados)" else "",
                maxLines = 2, style = MaterialTheme.typography.bodyMedium, color = grey,
            )
            Spacer(Modifier.height(16.dp))
            Text("Video (MP4)", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1080, 720, 480, 360).forEach { h ->
                    FilterChip(
                        false, { vm.downloadAll(target.videos, h, false) }, { Text("${h}p") },
                        leadingIcon = { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Solo audio", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            FilterChip(
                false, { vm.downloadAll(target.videos, 0, true) }, { Text("Audio (M4A)") },
                leadingIcon = { Icon(Icons.Rounded.MusicNote, null, Modifier.size(18.dp)) },
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Se bajan de a uno, en segundo plano. Si un video no tiene la calidad elegida se usa la más cercana. " +
                    "Después se reproducen del archivo, sin conexión.",
                style = MaterialTheme.typography.bodySmall, color = grey,
            )
        }
    }
}

/**
 * Botón de «descargar todo» para una lista: muestra el avance como anillo y, cuando
 * ya está todo en el equipo, pasa a «descargado».
 */
@Composable
fun DownloadAllButton(vm: TubeViewModel, title: String, videos: List<Video>, modifier: Modifier = Modifier) {
    val saved by Downloads.saved.collectAsStateWithLifecycle()
    val active by Downloads.active.collectAsStateWithLifecycle()
    val ids = videos.map { it.id }.toSet()
    val have = saved.map { it.video.id }.filter { it in ids }.toSet().size
    val pending = active.count { it.job.video.id in ids && it.state !is DownloadState.Failed }
    val complete = ids.isNotEmpty() && have >= ids.size
    ActionIcon(
        when {
            complete -> "Todo descargado"
            pending > 0 -> "Descargando ($have de ${ids.size})"
            else -> "Descargar todo"
        },
        if (complete) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
        { if (!complete) vm.askDownloadAll(title, videos) },
        modifier,
        active = complete,
        progress = if (pending > 0) have.toFloat() / ids.size else null,
    )
}
