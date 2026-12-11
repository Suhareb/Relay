package suhareb.relay.core.designsystem

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.ThemeMode

val AccentPresets = listOf(
    Color(0xFF2D4BD0), Color(0xFF00796B), Color(0xFF8E24AA), Color(0xFFD84315), Color(0xFFC2185B)
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF2D4BD0), onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF), onPrimaryContainer = Color(0xFF00105C),
    secondary = Color(0xFF5A5D72), secondaryContainer = Color(0xFFDEE1F9), onSecondaryContainer = Color(0xFF171B2C),
    tertiary = Color(0xFF1B8A4B), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFB7F2CB), onTertiaryContainer = Color(0xFF00210F),
    background = Color(0xFFFBF8FF), surface = Color(0xFFFBF8FF)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFB8C3FF), onPrimary = Color(0xFF0B1F8F),
    primaryContainer = Color(0xFF2536A8), onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFFC2C5DD), secondaryContainer = Color(0xFF424659), onSecondaryContainer = Color(0xFFDEE1F9),
    tertiary = Color(0xFF7CDB9F), onTertiary = Color(0xFF00391C),
    tertiaryContainer = Color(0xFF00522B), onTertiaryContainer = Color(0xFFB7F2CB),
    background = Color(0xFF121318), surface = Color(0xFF121318)
)

private fun ColorScheme.withAccent(accent: Color, dark: Boolean): ColorScheme {
    val onAccent = if (dark) Color.Black else Color.White
    return copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = lerp(accent, surface, if (dark) 0.65f else 0.82f),
        onPrimaryContainer = if (dark) Color.White else accent
    )
}

@Composable
fun RelayTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val dynamic = settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var scheme = when {
        dynamic -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkScheme
        else -> LightScheme
    }
    val accent = AccentPresets.getOrNull(settings.accentIndex)
    if (!dynamic && accent != null) scheme = scheme.withAccent(accent, dark)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(),
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(28.dp)
        ),
        content = content
    )
}
