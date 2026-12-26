package org.lockdown.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat

// Both schemes are drawn from the Horizon artwork: pine greens, warm paper and a sunrise accent.
private val Day = lightColorScheme(
    primary = Color(0xFF276B60), onPrimary = Color.White,
    primaryContainer = Color(0xFFCBE8DF), onPrimaryContainer = Color(0xFF0B3A33),
    secondary = Color(0xFF52635E), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE9E4), onSecondaryContainer = Color(0xFF1B332D),
    tertiary = Color(0xFF8A5016), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE0BF), onTertiaryContainer = Color(0xFF3F2200),
    background = Color(0xFFFBF8F1), onBackground = Color(0xFF1B2422),
    surface = Color(0xFFFBF8F1), onSurface = Color(0xFF1B2422),
    surfaceVariant = Color(0xFFE6E9E2), onSurfaceVariant = Color(0xFF52605C),
    outline = Color(0xFF7B8884), outlineVariant = Color(0xFFD3D9D2),
    surfaceTint = Color(0xFF276B60), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F2EA), surfaceContainer = Color(0xFFEFEEE5),
    surfaceContainerHigh = Color(0xFFE9E9E0), surfaceContainerHighest = Color(0xFFE3E4DB)
)
private val Night = darkColorScheme(
    primary = Color(0xFF93D3C5), onPrimary = Color(0xFF06382F),
    primaryContainer = Color(0xFF1F5048), onPrimaryContainer = Color(0xFFC9EEE5),
    secondary = Color(0xFFB3CCC5), onSecondary = Color(0xFF1E3530),
    secondaryContainer = Color(0xFF2B423D), onSecondaryContainer = Color(0xFFD5E7E1),
    tertiary = Color(0xFFF3BE85), onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF5E3A10), onTertiaryContainer = Color(0xFFFFDDB8),
    background = Color(0xFF0F181B), onBackground = Color(0xFFE2E9E6),
    surface = Color(0xFF0F181B), onSurface = Color(0xFFE2E9E6),
    surfaceVariant = Color(0xFF334041), onSurfaceVariant = Color(0xFFB0BEBB),
    outline = Color(0xFF7D8C89), outlineVariant = Color(0xFF37464A),
    surfaceTint = Color(0xFF93D3C5), surfaceContainerLowest = Color(0xFF0A1214),
    surfaceContainerLow = Color(0xFF162125), surfaceContainer = Color(0xFF1A262A),
    surfaceContainerHigh = Color(0xFF233135), surfaceContainerHighest = Color(0xFF2C3B3F)
)

@Composable
fun Ui.Theme(alwaysNight: Boolean = false, body: @Composable () -> Unit) {
    LaunchedEffect(store) { store.appearance.collect { look = it } }
    // The window background already covers the few milliseconds this takes.
    val appearance = look ?: return
    val dark = alwaysNight || when (appearance.first) {
        "Dark" -> true
        "Light" -> false
        else -> isSystemInDarkTheme()
    }
    // enableEdgeToEdge follows the system theme, which can differ from the one chosen here.
    SideEffect {
        WindowCompat.getInsetsController(host.window, host.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) Night else Day) {
        Surface(Modifier.fillMaxSize()) { body() }
    }
}
