package com.onsite.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Brand = Color(0xFF1B6B4E)

private val LightColors = lightColorScheme(
    primary = Brand, onPrimary = Color.White,
    primaryContainer = Color(0xFFA6F2CC), onPrimaryContainer = Color(0xFF002115),
    secondary = Color(0xFF4D6357), tertiary = Color(0xFF3D6373),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF8BD5B1), onPrimary = Color(0xFF003826),
    primaryContainer = Color(0xFF00513A), onPrimaryContainer = Color(0xFFA6F2CC),
    secondary = Color(0xFFB4CCBE), tertiary = Color(0xFFA5CCDF),
)

/** Status-dot colours: fixed (not dynamic) so they always mean the same thing. */
object StatusColors {
    val Green = Color(0xFF2E9D5B)
    val Amber = Color(0xFFF0A202)
    val Red = Color(0xFFD93A3A)
    val Grey = Color(0xFF8A8F8C)
}

@Composable
fun OnSiteTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, content = content)
}
