package com.example.burracoonline.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val BurracoColorScheme = darkColorScheme(
    primary = GoldAccent,
    onPrimary = FeltDark,
    secondary = FeltLight,
    onSecondary = TextOnFelt,
    tertiary = GoldLight,
    background = FeltDark,
    onBackground = TextOnFelt,
    surface = FeltPrimary,
    onSurface = TextOnFelt,
    surfaceVariant = FeltSurface,
    onSurfaceVariant = TextMutedOnFelt,
    outline = FeltBorder,
    error = DangerRed,
    onError = TextOnFelt
)

@Composable
fun BurracoOnLineTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = BurracoColorScheme,
        typography = Typography,
        content = content
    )
}
