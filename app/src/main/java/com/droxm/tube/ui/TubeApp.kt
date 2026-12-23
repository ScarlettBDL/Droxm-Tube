package com.droxm.tube.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel

private class Destination(val label: String, val icon: ImageVector)

private val DESTINATIONS = listOf(
    Destination("Inicio", Icons.Rounded.Home),
    Destination("Buscar", Icons.Rounded.Search),
    Destination("Suscripciones", Icons.Rounded.Subscriptions),
    Destination("Biblioteca", Icons.Rounded.VideoLibrary),
)

@Composable
fun TubeApp(vm: TubeViewModel) {
    val player by vm.player.collectAsStateWithLifecycle()
    val expanded by vm.expanded.collectAsStateWithLifecycle()
    val pip by vm.pip.collectAsStateWithLifecycle()
    val channel by vm.channel.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val downloadTarget by vm.downloadTarget.collectAsStateWithLifecycle()
    val batchTarget by vm.batchTarget.collectAsStateWithLifecycle()
    val playlistTarget by vm.playlistTarget.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showLog by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val text = message
        if (text != null) {
            snackbar.showSnackbar(text)
            vm.clearMessage()
        }
    }

    // Para la notificación de reproducción en Android 13+.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    if (pip && player.current != null) {
        PlayerScreen(vm, pip = true)
        return
    }

    BackHandler(enabled = channel != null) { vm.closeChannel() }
    BackHandler(enabled = channel == null && tab != 0 && !expanded) { tab = 0 }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.weight(1f)) {
                val openSettings = { showOptions = true }
                val openLog = { showLog = true }
                when (tab) {
                    0 -> HomeScreen(vm, openSettings, openLog)
                    1 -> SearchScreen(vm)
                    2 -> SubscriptionsScreen(vm, openSettings, openLog)
                    else -> LibraryScreen(vm, openSettings, openLog)
                }
                channel?.let { ChannelScreen(it, vm) }
            }
            if (player.current != null) MiniPlayer(vm)
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                DESTINATIONS.forEachIndexed { index, destination ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = {
                            vm.closeChannel()
                            tab = index
                        },
                        icon = { Icon(destination.icon, destination.label) },
                        label = { Text(destination.label, maxLines = 1) },
                    )
                }
            }
        }
        if (expanded && player.current != null) PlayerScreen(vm, pip = false)
        if (account.loginOpen) {
            LoginScreen(account.verifying, account.error, vm::login, vm::closeLogin)
        }
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 140.dp),
        )
    }
    if (showOptions) OptionsSheet(vm) { showOptions = false }
    downloadTarget?.let { DownloadSheet(vm, it) }
    batchTarget?.let { DownloadAllSheet(vm, it) }
    playlistTarget?.let { PlaylistSheet(vm, it) }
    if (showLog) LogDialog { showLog = false }
}
