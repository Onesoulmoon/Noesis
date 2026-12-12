package com.necrosed.noesis.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Composable
fun NoesisTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    NoesisPalette.init(context)
    NoesisPalette.systemDark = isSystemInDarkTheme()
    val dark = NoesisPalette.dark

    // Reading the palette getters here makes the scheme rebuild whenever mode/accent change
    val scheme = if (dark) darkColorScheme(
        primary = NoesisViolet, onPrimary = Color(0xFF0B0E14), primaryContainer = NoesisVioletVeil, onPrimaryContainer = NoesisViolet,
        secondary = NoesisIvory, onSecondary = Color(0xFF0B0E14), secondaryContainer = NoesisPanelMid, onSecondaryContainer = NoesisBone,
        tertiary = NoesisResolved, onTertiary = Color(0xFF0B0E14), tertiaryContainer = NoesisArchivedDim, onTertiaryContainer = NoesisResolved,
        error = NoesisWarning, onError = Color(0xFF0B0E14), errorContainer = NoesisWarningVeil, onErrorContainer = NoesisWarning,
        background = NoesisVoid, onBackground = NoesisBone, surface = NoesisPanel, onSurface = NoesisBone,
        surfaceVariant = NoesisPanelMid, onSurfaceVariant = NoesisIvory, outline = BorderLight, outlineVariant = BorderFaint, scrim = Color.Black
    ) else lightColorScheme(
        primary = NoesisViolet, onPrimary = Color.White, primaryContainer = NoesisVioletVeil, onPrimaryContainer = NoesisViolet,
        secondary = NoesisIvory, onSecondary = Color.White, secondaryContainer = NoesisPanelMid, onSecondaryContainer = NoesisBone,
        tertiary = NoesisResolved, onTertiary = Color.White, tertiaryContainer = NoesisArchivedDim, onTertiaryContainer = NoesisResolved,
        error = NoesisWarning, onError = Color.White, errorContainer = NoesisWarningVeil, onErrorContainer = NoesisWarning,
        background = NoesisVoid, onBackground = NoesisBone, surface = NoesisPanel, onSurface = NoesisBone,
        surfaceVariant = NoesisPanelMid, onSurfaceVariant = NoesisIvory, outline = BorderLight, outlineVariant = BorderFaint, scrim = Color.Black
    )

    // Status/navigation bar icons must contrast with the background
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialTheme(colorScheme = scheme) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides NoesisBone,
            content = content
        )
    }
}
