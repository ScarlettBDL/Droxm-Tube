package com.droxm.tube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TOPICS
import com.droxm.tube.TubeViewModel

@Composable
fun HomeScreen(vm: TubeViewModel, onSettings: () -> Unit, onLog: () -> Unit) {
    val feed by vm.home.collectAsStateWithLifecycle()
    val chip by vm.chip.collectAsStateWithLifecycle()
    val follows by vm.library.follows.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        AppTopBar(vm, onSettings, onLog)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(TOPICS) { index, topic ->
                FilterChip(selected = index == chip, onClick = { vm.selectChip(index) }, label = { Text(topic) })
            }
        }
        // Una lista nueva por ficha: empieza desde arriba.
        key(feed) {
            FeedList(
                feed, vm, cards = true, modifier = Modifier.fillMaxSize().padding(top = 10.dp),
                header = {
                    if (follows.isNotEmpty()) {
                        item(key = "tus-canales") {
                            Column {
                                SectionTitle("Tus canales")
                                ChannelStrip(follows, vm)
                            }
                        }
                    }
                },
            )
        }
    }
}
