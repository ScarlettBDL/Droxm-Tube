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
