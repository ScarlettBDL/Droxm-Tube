package com.droxm.tube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel

@Composable
fun LibraryScreen(vm: TubeViewModel, onSettings: () -> Unit, onLog: () -> Unit) {
    val later by vm.library.later.collectAsStateWithLifecycle()
    val history by vm.library.history.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val list = if (tab == 0) later else history
    Column(Modifier.fillMaxSize()) {
        AppTopBar(vm, onSettings, onLog, "Biblioteca")
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == 0, { tab = 0 }, { Text("Ver más tarde (${later.size})") })
            FilterChip(tab == 1, { tab = 1 }, { Text("Historial") })
            FilterChip(tab == 2, { tab = 2 }, { Text("Descargas") })
        }
        if (tab == 2) {
            DownloadsList(vm)
        } else if (list.isEmpty()) {
            EmptyState(
                if (tab == 0) Icons.Rounded.WatchLater else Icons.Rounded.History,
                if (tab == 0) "Nada guardado todavía" else "Todavía no viste nada",
                if (tab == 0) "Tocá ⋮ en un video y elegí «Guardar en Ver más tarde»." else "Los videos que reproduzcas quedan acá.",
                Modifier.fillMaxSize(),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                item(key = "acciones") {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button({ vm.playAll(list) }) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Reproducir todo")
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton({ if (tab == 0) vm.library.clearLater() else vm.library.clearHistory() }) {
                            Text("Vaciar")
                        }
                    }
                }
                items(list, key = { "b$tab-${it.id}" }) { VideoRow(it, vm) }
            }
        }
    }
}
