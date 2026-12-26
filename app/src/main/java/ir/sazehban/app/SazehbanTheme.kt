package ir.sazehban.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

data class SazehbanThemeOption(
    val id: String, val title: String, val subtitle: String,
    val primary: Color, val primaryContainer: Color, val secondary: Color,
    val tertiary: Color, val background: Color, val surface: Color,
    val surfaceVariant: Color, val ink: Color
)

val SazehbanThemeOptions = listOf(
    SazehbanThemeOption("royal_purple", "بنفش سلطنتی", "بنفش عمیق، یاسی و طلایی", Color(0xFF5420A8), Color(0xFFE9D9FF), Color(0xFF7950B8), Color(0xFFB88A35), Color(0xFFF7F2FF), Color.White, Color(0xFFEDE3FA), Color(0xFF24123F)),
    SazehbanThemeOption("ocean_blue", "آبی اقیانوسی", "سرمه‌ای، فیروزه‌ای و آبی روشن", Color(0xFF075985), Color(0xFFD8F0FA), Color(0xFF167C9D), Color(0xFFB58A3A), Color(0xFFF1F8FC), Color.White, Color(0xFFE1EFF5), Color(0xFF102B3A)),
    SazehbanThemeOption("emerald", "سبز زمردی", "سبز عمیق و سبز نعنایی", Color(0xFF176B50), Color(0xFFD7F1E5), Color(0xFF39866A), Color(0xFFB58A3A), Color(0xFFF1F8F3), Color.White, Color(0xFFE1EEE6), Color(0xFF18372B)),
    SazehbanThemeOption("graphite", "گرافیتی مدرن", "ذغالی، نقره‌ای و خاکستری", Color(0xFF374151), Color(0xFFE5E7EB), Color(0xFF64748B), Color(0xFF9CA3AF), Color(0xFFF3F4F6), Color.White, Color(0xFFE5E7EB), Color(0xFF111827)),
    SazehbanThemeOption("ruby", "یاقوتی", "زرشکی، ارغوانی و رزگلد", Color(0xFF8F2454), Color(0xFFF7DCE9), Color(0xFFAD5278), Color(0xFFC28B62), Color(0xFFFFF4F7), Color.White, Color(0xFFF4E2EA), Color(0xFF42182C))
)

private val SazehbanShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp)
)

private fun paletteFor(option: SazehbanThemeOption) = lightColorScheme(
    primary = option.primary, onPrimary = Color.White,
    primaryContainer = option.primaryContainer, onPrimaryContainer = option.ink,
    secondary = option.secondary, onSecondary = Color.White,
    secondaryContainer = option.surfaceVariant, onSecondaryContainer = option.ink,
    tertiary = option.tertiary, onTertiary = Color.White,
    tertiaryContainer = option.primaryContainer, onTertiaryContainer = option.ink,
    background = option.background, onBackground = option.ink,
    surface = option.surface, onSurface = option.ink,
    surfaceVariant = option.surfaceVariant, onSurfaceVariant = option.ink.copy(alpha = 0.72f),
    outline = option.secondary.copy(alpha = 0.45f),
    outlineVariant = option.secondary.copy(alpha = 0.20f),
    error = Color(0xFFBA1A1A), onError = Color.White
)

@Composable
fun SazehbanTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.getSharedPreferences("sazehban_appearance", android.content.Context.MODE_PRIVATE)
    }
    var selectedId by remember { mutableStateOf(preferences.getString("theme_id", "royal_purple") ?: "royal_purple") }
    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "theme_id") selectedId = preferences.getString("theme_id", "royal_purple") ?: "royal_purple"
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val selected = SazehbanThemeOptions.firstOrNull { it.id == selectedId } ?: SazehbanThemeOptions.first()
    MaterialTheme(colorScheme = paletteFor(selected), shapes = SazehbanShapes, content = content)
}
