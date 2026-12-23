package com.droxm.tube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droxm.tube.TubeViewModel
import kotlin.math.roundToInt

private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OptionsSheet(vm: TubeViewModel, onDismiss: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val sleepEnd by vm.sleepEnd.collectAsStateWithLifecycle()
    val syncHistory by vm.syncHistory.collectAsStateWithLifecycle()
    val heights = state.heights.ifEmpty { listOf(1080, 720, 480, 360) }
    val activeHeight = heights.filter { it <= settings.quality }.maxOrNull() ?: heights.minOrNull()
    val sleepMinutes = sleepEnd?.let { (((it - System.currentTimeMillis()) / 60_000) + 1).coerceAtLeast(1) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Title("Velocidad · ${speedLabel(state.speed)}")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SPEEDS.forEach { speed ->
                    FilterChip(state.speed == speed, { vm.setSpeed(speed) }, { Text(speedLabel(speed)) })
                }
            }
            Slider(
                value = state.speed.coerceIn(0.25f, 3f),
                onValueChange = { vm.setSpeed((it * 20).roundToInt() / 20f) },
                valueRange = 0.25f..3f,
                steps = 54,
            )

            Title("Calidad")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                heights.forEach { h ->
                    FilterChip(h == activeHeight, { vm.setQuality(h) }, { Text("${h}p") })
                }
            }
            if (state.heights.isEmpty()) {
                Text(
                    "Las calidades reales aparecen al reproducir un video.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Title("Temporizador de apagado")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(sleepEnd == null, { vm.setSleep(0) }, { Text("Apagado") })
                listOf(15, 30, 45, 60).forEach { minutes ->
                    FilterChip(false, { vm.setSleep(minutes) }, { Text("$minutes min") })
                }
            }
            if (sleepMinutes != null) {
                Text("Se pausa en unos $sleepMinutes min", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }

            Title("Doble toque para saltar")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30).forEach { seconds ->
                    FilterChip(settings.skipSeconds == seconds, { vm.update { it.copy(skipSeconds = seconds) } }, { Text("$seconds s") })
                }
            }

            Title("Reproducción")
            Option("Reproducción automática", "Al terminar, sigue con un video relacionado", settings.autoplay) {
                vm.update { s -> s.copy(autoplay = it) }
            }
            Option("Recordar la velocidad", "Usa la última velocidad en los videos nuevos", settings.keepSpeed) {
                vm.update { s -> s.copy(keepSpeed = it, speed = if (it) state.speed else 1f) }
            }
            Option("Repetir el video actual", null, state.repeat, vm::setRepeat)
            Title("Cuenta de YouTube")
            Option(
                "Guardar en el historial de YouTube", "Lo que veas acá queda en el historial de tu cuenta",
                syncHistory, vm::setSyncHistory,
            )
            Text(
                "Tip: mantené apretado el video para verlo a 2x mientras tanto.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Option(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}
