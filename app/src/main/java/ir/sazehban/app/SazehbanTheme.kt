package ir.sazehban.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val SazehbanShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp)
)

// Calm, high-contrast palette: deep teal/navy with restrained warm accent.
private val SazehbanPalette = lightColorScheme(
    primary = Color(0xFF145B62),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD8EEEC),
    onPrimaryContainer = Color(0xFF083B40),
    secondary = Color(0xFF526879),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE5EDF2),
    onSecondaryContainer = Color(0xFF233744),
    tertiary = Color(0xFF9A7138),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF4E8D2),
    onTertiaryContainer = Color(0xFF4B3516),
    background = Color(0xFFF4F7F7),
    onBackground = Color(0xFF182A2D),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF182A2D),
    surfaceVariant = Color(0xFFEAF0F0),
    onSurfaceVariant = Color(0xFF536568),
    outline = Color(0xFFBAC9C9),
    outlineVariant = Color(0xFFDCE5E4),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF)
)

@Composable
fun SazehbanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SazehbanPalette,
        shapes = SazehbanShapes,
        content = content
    )
}
