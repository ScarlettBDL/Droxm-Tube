package com.droxm.tube.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView
import com.droxm.tube.PlayerState
import com.droxm.tube.TubeViewModel

private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private fun label(speed: Float) = "${speed.toString().removeSuffix(".0")}x"

@Composable
fun PlayerScreen(state: PlayerState, viewModel: TubeViewModel) {
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    var fullscreen by remember { mutableStateOf(false) }
    Fullscreen(fullscreen)
    if (fullscreen) BackHandler { fullscreen = false }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Evita que los toques pasen a la pantalla de atrás.
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .then(if (fullscreen) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()),
    ) {
        AndroidView(
            modifier = if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            factory = { context ->
                PlayerView(context).apply {
                    setFullscreenButtonClickListener { fullscreen = it }
                }
            },
            update = {
                it.player = controller
                it.keepScreenOn = state.playing
            },
            onRelease = { it.player = null },
        )
        if (!fullscreen) Details(state, viewModel)
    }
}

/** En pantalla completa gira el equipo y esconde las barras del sistema. */
@Composable
private fun Fullscreen(enabled: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    val view = LocalView.current
    DisposableEffect(enabled) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        if (enabled) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (enabled) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@Composable
private fun Details(state: PlayerState, viewModel: TubeViewModel) {
    val item = state.current ?: return
    Row(Modifier.padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.mediaMetadata.title?.toString().orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                item.mediaMetadata.artist?.toString().orEmpty(),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton({ viewModel.setExpanded(false) }) { Icon(Icons.Rounded.KeyboardArrowDown, "Minimizar") }
    }
    state.error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // La calidad que de verdad se ve: la mayor disponible sin pasar la elegida.
        val shown = state.heights.firstOrNull { it <= state.quality } ?: state.heights.lastOrNull() ?: state.quality
        Picker("${shown}p", state.heights.map { "${it}p" to it }, viewModel::setQuality)
        Picker(label(state.speed), SPEEDS.map { label(it) to it }, viewModel::setSpeed)
    }
    Text("Cola", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    LazyColumn {
        itemsIndexed(state.queue) { index, queued ->
            Row(
                Modifier.fillMaxWidth().clickable { viewModel.jumpTo(index) }.padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    queued.mediaMetadata.title?.toString().orEmpty(),
                    Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                    color = if (index == state.index) MaterialTheme.colorScheme.primary else Color.White,
                )
                IconButton({ viewModel.removeFromQueue(index) }) { Icon(Icons.Rounded.Close, "Quitar") }
            }
        }
    }
}

@Composable
private fun <T> Picker(current: String, options: List<Pair<String, T>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, enabled = options.isNotEmpty()) { Text(current) }
        DropdownMenu(open, { open = false }) {
            options.forEach { (text, value) ->
                DropdownMenuItem({ Text(text) }, {
                    open = false
                    onPick(value)
                })
            }
        }
    }
}

@Composable
fun MiniPlayer(state: PlayerState, viewModel: TubeViewModel) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { viewModel.setExpanded(true) }.padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            state.current?.mediaMetadata?.title?.toString().orEmpty(),
            Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        IconButton(viewModel::togglePlay) {
            Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Reproducir o pausar")
        }
        IconButton(viewModel::stop) { Icon(Icons.Rounded.Close, "Cerrar") }
    }
}
