package com.droxm.tube.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Colors = darkColorScheme(
    primary = Color(0xFFFF4D5E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A1117),
    onPrimaryContainer = Color(0xFFFFD9DD),
    background = Color(0xFF0B0B0C),
    onBackground = Color(0xFFF2F2F3),
    surface = Color(0xFF0B0B0C),
    onSurface = Color(0xFFF2F2F3),
    surfaceVariant = Color(0xFF1C1C1F),
    onSurfaceVariant = Color(0xFF9B9BA3),
    surfaceContainerLowest = Color(0xFF0B0B0C),
    surfaceContainerLow = Color(0xFF131315),
    surfaceContainer = Color(0xFF18181B),
    surfaceContainerHigh = Color(0xFF222226),
    surfaceContainerHighest = Color(0xFF2B2B30),
    secondaryContainer = Color(0xFF2B2B30),
    onSecondaryContainer = Color.White,
    outlineVariant = Color(0xFF2E2E33),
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
