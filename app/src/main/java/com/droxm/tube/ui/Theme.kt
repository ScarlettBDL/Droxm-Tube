package com.droxm.tube.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val TubeRed = Color(0xFFFF1F3D)
val TubeCrimson = Color(0xFFB80C26)

/** Degradado de la marca: logo, aros de canales y acentos. */
val TubeGradient = Brush.linearGradient(listOf(TubeRed, TubeCrimson))

private val Colors = darkColorScheme(
    primary = TubeRed,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4A0D16),
    onPrimaryContainer = Color(0xFFFFD9DD),
    background = Color(0xFF0D0809),
    onBackground = Color(0xFFF6F1F1),
    surface = Color(0xFF0D0809),
    onSurface = Color(0xFFF6F1F1),
    surfaceVariant = Color(0xFF221518),
    onSurfaceVariant = Color(0xFFA8999B),
    surfaceContainerLowest = Color(0xFF0D0809),
    surfaceContainerLow = Color(0xFF130C0E),
    surfaceContainer = Color(0xFF160E10),
    surfaceContainerHigh = Color(0xFF221518),
    surfaceContainerHighest = Color(0xFF2C1B1E),
    // Fichas elegidas y el indicador de la barra de abajo, en rojo oscuro.
    secondaryContainer = Color(0xFF5A0F1B),
    onSecondaryContainer = Color.White,
    outlineVariant = Color(0xFF36211F),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TubeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, shapes = AppShapes) {
        Surface(
            Modifier.fillMaxSize(),
            color = Colors.background,
            contentColor = Colors.onBackground,
            content = content,
        )
    }
}
