package com.openlane.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colours Material doesn't have a slot for. */
@Immutable
data class Extra(
    val protected: Color,
    val protectedSoft: Color,
    val warning: Color,
    val danger: Color,
    val muted: Color,
    val line: Color,
    val ringIdle: Color,
)

val LocalExtra = staticCompositionLocalOf {
    Extra(Color.Green, Color.Green, Color.Yellow, Color.Red, Color.Gray, Color.LightGray, Color.LightGray)
}

val Brand = Color(0xFF5B5CF6)
val BrandDeep = Color(0xFF3F3CD6)
val Mint = Color(0xFF14C79B)

private val Light = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7E7FE),
    onPrimaryContainer = Color(0xFF1E1B6B),
    secondary = Mint,
    background = Color(0xFFF5F6FA),
    onBackground = Color(0xFF12131A),
    surface = Color.White,
    onSurface = Color(0xFF12131A),
    surfaceVariant = Color(0xFFEFF0F5),
    onSurfaceVariant = Color(0xFF5E6272),
    surfaceContainer = Color.White,
    outline = Color(0xFFDADCE5),
    error = Color(0xFFE5484D),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8B8CFF),
    onPrimary = Color(0xFF0E0D3D),
    primaryContainer = Color(0xFF2A2A6E),
    onPrimaryContainer = Color(0xFFE3E3FF),
    secondary = Mint,
    background = Color(0xFF0B0C12),
    onBackground = Color(0xFFF1F2F6),
    surface = Color(0xFF15161F),
    onSurface = Color(0xFFF1F2F6),
    surfaceVariant = Color(0xFF1E2030),
    onSurfaceVariant = Color(0xFF9DA1B4),
    surfaceContainer = Color(0xFF15161F),
    outline = Color(0xFF2A2C3B),
    error = Color(0xFFFF6369),
)

private val LightExtra = Extra(
    protected = Color(0xFF0FB58C), protectedSoft = Color(0xFFDDF7EF),
    warning = Color(0xFFE9A23B), danger = Color(0xFFE5484D),
    muted = Color(0xFF8A8EA0), line = Color(0xFFECEDF2), ringIdle = Color(0xFFE6E7EF),
)
private val DarkExtra = Extra(
    protected = Color(0xFF2EE0B0), protectedSoft = Color(0xFF0F2E27),
    warning = Color(0xFFF2B55A), danger = Color(0xFFFF6369),
    muted = Color(0xFF7D8196), line = Color(0xFF22243A), ringIdle = Color(0xFF23253A),
)

private val Type = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val Mono = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 0.5.sp)

@Composable
fun OpenlaneTheme(dark: Boolean, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalExtra provides if (dark) DarkExtra else LightExtra) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            typography = Type,
            shapes = Shapes(
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(16.dp),
                large = RoundedCornerShape(24.dp),
            ),
        ) {
            // Text without an explicit colour follows the theme instead of defaulting to black.
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                content = content,
            )
        }
    }
}
