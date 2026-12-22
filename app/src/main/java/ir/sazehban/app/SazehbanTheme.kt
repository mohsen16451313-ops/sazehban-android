package ir.sazehban.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val SazehbanShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp)
)

private val SazehbanPalette = lightColorScheme(
    primary = Color(0xFF6653A6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEAE3FA),
    onPrimaryContainer = Color(0xFF24164C),
    secondary = Color(0xFF8274B8),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF0EBFA),
    onSecondaryContainer = Color(0xFF30264F),
    tertiary = Color(0xFF398A83),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD8F1ED),
    onTertiaryContainer = Color(0xFF103D39),
    background = Color(0xFFF7F5FB),
    onBackground = Color(0xFF242235),
    surface = Color(0xFFFFFEFF),
    onSurface = Color(0xFF242235),
    surfaceVariant = Color(0xFFF0EDF6),
    onSurfaceVariant = Color(0xFF625D70),
    outline = Color(0xFFD5CFE2),
    outlineVariant = Color(0xFFE8E3EF),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

/** Shared, calm lavender theme for all Sazehban Compose screens. */
@Composable
fun SazehbanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SazehbanPalette,
        shapes = SazehbanShapes,
        content = content
    )
}
