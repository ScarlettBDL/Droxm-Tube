package com.droxm.tube.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.droxm.tube.TubeViewModel
import com.droxm.tube.data.PlayLog
import com.droxm.tube.data.Video

@Composable
fun TubeApp(viewModel: TubeViewModel) {
    val search by viewModel.search.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val expanded by viewModel.expanded.collectAsStateWithLifecycle()
    var showLog by remember { mutableStateOf(false) }

    // Para la notificación de reproducción en Android 13+.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            TopBar(
                accountName = account.session?.name,
                onSearch = viewModel::search,
                onLogin = viewModel::openLogin,
                onLogout = {
                    viewModel.logout()
                    clearBrowserSession()
                },
                onLog = { showLog = true },
            )
            Results(search, viewModel, Modifier.weight(1f))
            if (player.current != null) MiniPlayer(player, viewModel)
        }
        if (expanded && player.current != null) {
            BackHandler { viewModel.setExpanded(false) }
            PlayerScreen(player, viewModel)
        }
        if (account.loginOpen) {
            LoginScreen(account.verifying, account.error, viewModel::login, viewModel::closeLogin)
        }
    }
    if (showLog) LogDialog { showLog = false }
}

@Composable
private fun TopBar(
    accountName: String?,
    onSearch: (String) -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onLog: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.weight(1f),
            placeholder = { Text("Buscar en YouTube") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focus.clearFocus()
                onSearch(query)
            }),
        )
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.AccountCircle, "Cuenta") }
            DropdownMenu(menu, { menu = false }) {
                fun item(action: () -> Unit) = {
                    menu = false
                    action()
                }
                if (accountName == null) {
                    DropdownMenuItem({ Text("Iniciar sesión") }, item(onLogin))
                } else {
                    DropdownMenuItem({ Text("Cerrar sesión ($accountName)") }, item(onLogout))
                }
                DropdownMenuItem({ Text("Ver registro") }, item(onLog))
            }
        }
    }
}

@Composable
private fun Results(state: com.droxm.tube.SearchState, viewModel: TubeViewModel, modifier: Modifier) {
    if (!state.searched) {
        Box(modifier.fillMaxWidth(), Alignment.Center) {
            Text("Buscá un video para empezar", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(modifier) {
        items(state.videos, key = { it.id }) { video ->
            VideoRow(video, { viewModel.play(video) }, { viewModel.enqueue(video) })
        }
        item {
            Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
                when {
                    state.loading -> CircularProgressIndicator()
                    state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
                    state.videos.isEmpty() -> Text("Sin resultados")
                    state.continuation != null -> TextButton(viewModel::loadMore) { Text("Cargar más") }
                }
            }
        }
    }
}

@Composable
private fun VideoRow(video: Video, onPlay: () -> Unit, onEnqueue: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
        Box(Modifier.width(150.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
            AsyncImage(video.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (video.duration.isNotEmpty()) {
                Text(
                    video.duration,
                    Modifier.align(Alignment.BottomEnd).padding(4.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                    fontSize = 11.sp,
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            val grey = MaterialTheme.colorScheme.onSurfaceVariant
            Text(video.channel, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = grey)
            Text(video.details, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = grey)
        }
        IconButton(onEnqueue) { Icon(Icons.Rounded.PlaylistAdd, "Agregar a la cola") }
    }
}

@Composable
private fun LogDialog(onClose: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val log = remember { PlayLog.tail().ifBlank { "(registro vacío)" } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Registro") },
        text = {
            Box(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Text(log, fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton({ clipboard.setText(AnnotatedString(log)) }) { Text("Copiar") } },
        dismissButton = { TextButton(onClose) { Text("Cerrar") } },
    )
}
