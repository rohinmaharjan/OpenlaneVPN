package com.quietroute.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.quietroute.vpn.model.ThemeMode

/** Meaning colours Material's scheme has no slot for: protected, warning. Danger is the scheme's error. */
@Immutable
data class StatusColors(val protected: Color, val onProtected: Color, val warning: Color)

private val LightStatus = StatusColors(protected = Color(0xFF0E8A6B), onProtected = Color.White, warning = Color(0xFFB86E00))
private val DarkStatus = StatusColors(protected = Color(0xFF4FD8AE), onProtected = Color(0xFF00382A), warning = Color(0xFFFFB95C))

val LocalStatusColors = staticCompositionLocalOf { LightStatus }

/** Quietroute's own colours, for Android versions without Material You. */
private val BrandLight = lightColorScheme(
    primary = Color(0xFF4F4FD9), onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E0FF), onPrimaryContainer = Color(0xFF15115E),
    secondary = Color(0xFF5D5C72), tertiary = Color(0xFF0E8A6B),
)
private val BrandDark = darkColorScheme(
    primary = Color(0xFFC2C1FF), onPrimary = Color(0xFF26238F),
    primaryContainer = Color(0xFF3B3AC0), onPrimaryContainer = Color(0xFFE2E0FF),
    secondary = Color(0xFFC6C4DD), tertiary = Color(0xFF4FD8AE),
)

/** Material You on Android 12 and later (colours from the wallpaper), Quietroute's palette before that. */
@Composable
fun QuietrouteTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val scheme: ColorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) BrandDark else BrandLight
    }
    // Status and navigation bar icons follow the app's theme, not the phone's: in Light with the phone
    // in dark mode they would otherwise stay white on a light background.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalStatusColors provides if (dark) DarkStatus else LightStatus) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
