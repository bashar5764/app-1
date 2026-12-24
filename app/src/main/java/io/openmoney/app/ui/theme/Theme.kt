package io.openmoney.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import io.openmoney.app.core.prefs.ThemeMode

data class FinanceColors(
    val income: Color,
    val expense: Color,
    val transfer: Color,
    val warning: Color,
    val debtPositive: Color,
    val debtNegative: Color,
    val onAccent: Color
)

private val LightFinanceColors = FinanceColors(
    income = Color(0xFF12734A),       // 5.86:1 on white, 5.57:1 on #F6FAF8 (AA)
    expense = Color(0xFFC92A3E),      // 5.42:1 on white (AA)
    transfer = Color(0xFF1565C0),     // 5.75:1 on white (AA)
    warning = Color(0xFFA65400),      // 4.62:1 on white (AA)
    debtPositive = Color(0xFF007366), // 5.64:1 on white (AA)
    debtNegative = Color(0xFFC62828), // 5.62:1 on white (AA)
    onAccent = Color.White
)

private val DarkFinanceColors = FinanceColors(
    income = Color(0xFF4ADE80),
    expense = Color(0xFFFF6B7A),
    transfer = Color(0xFF64B5F6),
    warning = Color(0xFFFFB74D),
    debtPositive = Color(0xFF4DB6AC),
    debtNegative = Color(0xFFEF9A9A),
    onAccent = Color(0xFF101413)
)

val LocalFinanceColors = staticCompositionLocalOf { LightFinanceColors }

private val LightColors = lightColorScheme(
    primary = Color(0xFF0E6B58),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA7F3D0),
    onPrimaryContainer = Color(0xFF002119),
    secondary = Color(0xFF4A635D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8E0),
    onSecondaryContainer = Color(0xFF06201B),
    tertiary = Color(0xFF3E6374),
    onTertiary = Color.White,
    background = Color(0xFFF6FAF8),
    onBackground = Color(0xFF171D1B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFDBE5E0),
    onSurfaceVariant = Color(0xFF3F4946),
    error = Color(0xFFBA1A1A)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5EEAD4),
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF005141),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFFB1CCC4),
    onSecondary = Color(0xFF1C352F),
    secondaryContainer = Color(0xFF334B45),
    onSecondaryContainer = Color(0xFFCCE8E0),
    tertiary = Color(0xFFA6CCE0),
    onTertiary = Color(0xFF083544),
    background = Color(0xFF101413),
    onBackground = Color(0xFFE0E3E1),
    surface = Color(0xFF161C1A),
    onSurface = Color(0xFFE0E3E1),
    surfaceVariant = Color(0xFF3F4946),
    onSurfaceVariant = Color(0xFFBFC9C4),
    error = Color(0xFFFFB4AB)
)

private val AmoledColors = DarkColors.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A0D0C),
    surfaceContainer = Color(0xFF101413),
    surfaceContainerHigh = Color(0xFF161B1A),
    surfaceContainerHighest = Color(0xFF1E2422)
)

@Composable
fun OpenMoneyTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val context = LocalContext.current

    val colorScheme = when {
        themeMode == ThemeMode.AMOLED -> {
            if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicDarkColorScheme(context).copy(
                    background = Color.Black,
                    surface = Color.Black,
                    surfaceContainerLowest = Color.Black,
                    surfaceContainerLow = Color(0xFF0A0D0C),
                    surfaceContainer = Color(0xFF111514),
                    surfaceContainerHigh = Color(0xFF171C1B)
                )
            } else {
                AmoledColors
            }
        }
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> DarkColors
        else -> LightColors
    }

    val financeColors = if (useDark) DarkFinanceColors else LightFinanceColors

    CompositionLocalProvider(LocalFinanceColors provides financeColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
