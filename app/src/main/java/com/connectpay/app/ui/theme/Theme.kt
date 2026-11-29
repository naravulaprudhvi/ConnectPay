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
    primary = Blue600,
    onPrimary = Color.White,
    primaryContainer = Blue100,
    onPrimaryContainer = Blue900,
    secondary = Purple600,
    onSecondary = Color.White,
    secondaryContainer = Purple100,
    onSecondaryContainer = Purple900,
    background = Neutral50,
    onBackground = Neutral900,
    surface = Color.White,
    onSurface = Neutral900,
    surfaceVariant = Neutral100,
    onSurfaceVariant = Color(0xFF454959),
    outline = Neutral200,
)

private val DarkColors = darkColorScheme(
    primary = Blue200,
    onPrimary = Blue900,
    primaryContainer = Blue800,
    onPrimaryContainer = Blue100,
    secondary = Purple200,
    onSecondary = Purple900,
    secondaryContainer = Purple800,
    onSecondaryContainer = Purple100,
    background = DarkBackground,
    onBackground = Color(0xFFE3E5EC),
    surface = DarkSurface,
    onSurface = Color(0xFFE3E5EC),
    surfaceVariant = Neutral800,
    onSurfaceVariant = Color(0xFFC3C7D3),
    outline = Color(0xFF393F4F),
)

@Immutable
data class ConnectPaySemanticColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val walletGradientStart: Color,
    val walletGradientEnd: Color,
    val sentBubble: Color,
    val onSentBubble: Color,
    val receivedBubble: Color,
    val onReceivedBubble: Color,
)

private val LightSemanticColors = ConnectPaySemanticColors(
    success = Emerald600,
    successContainer = Emerald100,
    warning = Amber600,
    warningContainer = Amber100,
    danger = Rose600,
    dangerContainer = Rose100,
    walletGradientStart = Blue600,
    walletGradientEnd = Purple600,
    sentBubble = Blue600,
    onSentBubble = Color.White,
    receivedBubble = Color.White,
    onReceivedBubble = Neutral900,
)

private val DarkSemanticColors = ConnectPaySemanticColors(
    success = Emerald200,
    successContainer = Color(0xFF123622),
    warning = Amber200,
    warningContainer = Color(0xFF3B2A0C),
    danger = Rose200,
    dangerContainer = Color(0xFF3E161B),
    walletGradientStart = Blue800,
    walletGradientEnd = Purple800,
    sentBubble = Blue600,
    onSentBubble = Color.White,
    receivedBubble = DarkSurfaceElevated,
    onReceivedBubble = Color(0xFFE3E5EC),
)

val LocalConnectPayColors = staticCompositionLocalOf { LightSemanticColors }

private val ConnectPayShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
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
