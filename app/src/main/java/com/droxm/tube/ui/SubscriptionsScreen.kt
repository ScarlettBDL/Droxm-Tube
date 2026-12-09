package com.droxm.tube.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel

@Composable
fun SubscriptionsScreen(vm: TubeViewModel, onSettings: () -> Unit, onLog: () -> Unit) {
    val follows by vm.library.follows.collectAsStateWithLifecycle()
    val subs by vm.subs.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        AppTopBar(vm, onSettings, onLog, "Suscripciones") {
            if (account.session != null) {
                IconButton(vm::importSubscriptions) { Icon(Icons.Rounded.Download, "Importar de mi cuenta") }
            }
            IconButton(vm::refreshSubs) { Icon(Icons.Rounded.Refresh, "Actualizar") }
        }
        if (follows.isEmpty()) {
            EmptyState(
                Icons.Rounded.Subscriptions,
                "Todavía no seguís canales",
                "Tocá ⋮ en un video y elegí «Seguir canal». Sus novedades aparecen acá.",
                Modifier.fillMaxSize(),
                action = if (account.session != null) "Importar de mi cuenta" else null,
                onAction = vm::importSubscriptions,
            )
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
                item(key = "canales") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(follows, key = { it.id }) { channel ->
                            Column(
                                Modifier.width(68.dp).clickable { vm.openChannel(channel) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Avatar(channel.avatar, channel.name, 60.dp)
                                Text(
                                    channel.name, Modifier.padding(top = 4.dp), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
                item(key = "titulo") { SectionTitle("Novedades") }
                when {
                    subs.loading && subs.videos.isEmpty() -> items(3) { CardSkeleton() }
                    subs.error != null -> item(key = "error") {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(subs.error!!, color = MaterialTheme.colorScheme.error)
                            TextButton(vm::refreshSubs) { Text("Reintentar") }
                        }
                    }
                    subs.videos.isEmpty() -> item(key = "vacio") {
                        Text(
                            "Sin videos recientes", Modifier.fillMaxWidth().padding(24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> items(subs.videos, key = { "n-${it.id}" }) { VideoCard(it, vm) }
                }
            }
        }
    }
}
