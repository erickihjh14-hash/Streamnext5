package com.streamnext.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val AndromedaDarkColorScheme = darkColorScheme(
    primary = NeonPurple,
    onPrimary = Color.White,
    primaryContainer = NeonPurpleDark,
    onPrimaryContainer = Color(0xFFF5EBFF),
    secondary = NeonVioletSecondary,
    onSecondary = Color.White,
    secondaryContainer = ObsidianSurfaceHighest,
    onSecondaryContainer = BoneWhite,
    tertiary = NeonMagentaTertiary,
    onTertiary = ObsidianBackground,
    background = ObsidianBackground,
    onBackground = BoneWhite,
    surface = ObsidianSurface,
    onSurface = BoneWhite,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = MutedZinc,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceElevated,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = Color(0xFF231B38),
    error = ErrorCoral,
    onError = Color.White
)

private val CineHubShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun CineHubTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = AndromedaDarkColorScheme,
        typography = CineHubTypography,
        shapes = CineHubShapes,
        content = content
    )
}
