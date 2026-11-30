package com.connectpay.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.connectpay.app.core.preferences.ThemeMode

private val LightColors = lightColorScheme(
    primary = Navy900,
    onPrimary = Color.White,
    primaryContainer = Navy100,
    onPrimaryContainer = Navy950,
    secondary = Teal700,
    onSecondary = Color.White,
    secondaryContainer = Teal100,
    onSecondaryContainer = Teal900,
    background = Slate50,
    onBackground = Slate900,
    surface = Color.White,
    onSurface = Slate900,
    surfaceVariant = Slate100,
    onSurfaceVariant = Slate600,
    outline = Slate200,
    error = Crimson700,
    errorContainer = Crimson100,
    onErrorContainer = Color(0xFF7F1D1D),
)

private val DarkColors = darkColorScheme(
    primary = Navy300,
    onPrimary = Navy950,
    primaryContainer = Navy800,
    onPrimaryContainer = Navy100,
    secondary = Teal200,
    onSecondary = Teal900,
    secondaryContainer = Color(0xFF103E42),
    onSecondaryContainer = Teal100,
    background = DarkBg,
    onBackground = Color(0xFFE6ECF5),
    surface = DarkSurfaceCard,
    onSurface = Color(0xFFE6ECF5),
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = Color(0xFFAAB7CC),
    outline = DarkBorder,
    error = Crimson200,
    errorContainer = Color(0xFF451218),
    onErrorContainer = Crimson100,
)

@Immutable
data class ConnectPaySemanticColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val walletSurface: Color,
    val walletBorder: Color,
    val avatarBg: Color,
    val sentBubble: Color,
    val onSentBubble: Color,
    val receivedBubble: Color,
    val onReceivedBubble: Color,
)

private val LightSemanticColors = ConnectPaySemanticColors(
    success = Emerald700,
    successContainer = Emerald100,
    warning = Amber700,
    warningContainer = Amber100,
    danger = Crimson700,
    dangerContainer = Crimson100,
    walletSurface = Navy900,
    walletBorder = Navy700,
    avatarBg = Navy800,
    sentBubble = Navy900,
    onSentBubble = Color.White,
    receivedBubble = Color.White,
    onReceivedBubble = Slate900,
)

private val DarkSemanticColors = ConnectPaySemanticColors(
    success = Emerald200,
    successContainer = Color(0xFF103520),
    warning = Amber200,
    warningContainer = Color(0xFF3A280A),
    danger = Crimson200,
    dangerContainer = Color(0xFF3E151B),
    walletSurface = Color(0xFF132D52),
    walletBorder = Color(0xFF284D80),
    avatarBg = Navy700,
    sentBubble = Navy700,
    onSentBubble = Color.White,
    receivedBubble = DarkSurfaceElevated,
    onReceivedBubble = Color(0xFFE6ECF5),
)

val LocalConnectPayColors = staticCompositionLocalOf { LightSemanticColors }

private val ConnectPayShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
)

@Composable
fun ConnectPayTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors
    CompositionLocalProvider(LocalConnectPayColors provides semanticColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = ConnectPayTypography,
            shapes = ConnectPayShapes,
            content = content,
        )
    }
}
