package com.droxm.tube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.ChannelView
import com.droxm.tube.TubeViewModel

@Composable
fun ChannelScreen(view: ChannelView, vm: TubeViewModel) {
    BackHandler { vm.closeChannel() }
    val state by view.feed.state.collectAsStateWithLifecycle()
    val follows by vm.library.follows.collectAsStateWithLifecycle()
    val name = state.title ?: view.channel.name
    val avatar = state.avatar ?: view.channel.avatar
    val following = follows.any { it.id == view.channel.id }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            // Evita que los toques pasen a la pantalla de atrás.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(vm::closeChannel) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver")
            }
            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
        FeedList(
            view.feed, vm, cards = false, Modifier.fillMaxSize(),
            empty = "Este canal no tiene videos",
            header = {
                item(key = "cabecera") {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(avatar, name, 72.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(name, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("Videos recientes", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        FollowButton(following) { vm.toggleFollow(view.channel.copy(name = name, avatar = avatar)) }
                    }
                }
            },
        )
    }
}
