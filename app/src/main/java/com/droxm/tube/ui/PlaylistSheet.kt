package com.droxm.tube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.Video

/** Elegir en qué playlists va [video]; tocar una lo agrega o lo quita. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistSheet(vm: TubeViewModel, video: Video) {
    val playlists by vm.library.playlists.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    ModalBottomSheet(
        onDismissRequest = vm::dismissPlaylist,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Guardar en playlist", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
                TipIconButton("Nueva playlist", Icons.Rounded.Add, { creating = true })
            }
            Text(video.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = grey)
            Spacer(Modifier.height(12.dp))
            if (playlists.isEmpty()) {
                Text("Todavía no tenés playlists. Creá la primera con el botón +.", color = grey, style = MaterialTheme.typography.bodyMedium)
            }
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                playlists.forEach { playlist ->
                    val inside = playlist.videos.any { it.id == video.id }
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.toggleInPlaylist(playlist.id, video) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.VideoLibrary, null, tint = grey)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text("${playlist.videos.size} videos", style = MaterialTheme.typography.bodySmall, color = grey)
                        }
                        if (inside) Icon(Icons.Rounded.Check, "Está en la playlist", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    if (creating) {
        NewPlaylistDialog(
            onCreate = {
                vm.createPlaylist(it, video)
                creating = false
            },
            onDismiss = { creating = false },
        )
    }
}

@Composable
fun NewPlaylistDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nueva playlist") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Nombre") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton({ onCreate(name) }, enabled = name.isNotBlank()) { Text("Crear") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}
