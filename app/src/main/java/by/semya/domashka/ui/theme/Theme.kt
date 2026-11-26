package by.semya.domashka.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

private val LightColors = lightColorScheme(
    primary = Color(0xFF3A6EA5),
    secondary = Color(0xFFE8833A),
    background = Color(0xFFFFFBF5),
    surface = Color(0xFFFFFFFF),
)

/**
 * «Орбита» (сборка 35): тёмное небо, бирюза, стекло. Карточки с текстом — непрозрачные (сборка 37: пользователю
 * полупрозрачные записи читались плохо); стекло осталось у плиток главной.
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFF2EE6D6),
    onPrimary = Color(0xFF00201D),
    primaryContainer = Color(0xFF145A57),
    onPrimaryContainer = Color(0xFFD8FFFB),
    secondary = Color(0xFF5EE7FF),
    onSecondary = Color(0xFF002530),
    secondaryContainer = Color(0xFF124A50),
    onSecondaryContainer = Color(0xFFE8F6FF),
    tertiary = Color(0xFFFFD36E),
    background = Color(0xFF060914),
    onBackground = Color(0xFFE8F6FF),
    surface = Color(0xFF0B1426),
    onSurface = Color(0xFFE8F6FF),
    surfaceVariant = Color(0xFF1C2E4F),
    onSurfaceVariant = Color(0xFFC3D3E8),
    surfaceContainerLowest = Color(0xFF070D1A),
    surfaceContainerLow = Color(0xFF0B1426),
    surfaceContainer = Color(0xFF0E1A31),
    surfaceContainerHigh = Color(0xFF12203A),
    surfaceContainerHighest = Color(0xFF16284A),
    outline = Color(0x66BEF5FF),
    outlineVariant = Color(0x33BEF5FF),
)

/** Цвета отметок чтения: у каждой есть и второй признак (зачёркивание, подчёркивание), не только цвет. */
object MarkColors {
    val skipped: Color
        @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF9A9A94) else Color(0xFF757570)
    val notReached: Color
        @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF8A8A84) else Color(0xFF9A9A94)
    val misread: Color
        @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFFFB06B) else Color(0xFFB45A00)
}

/** Цвета итога проверки: у каждого есть и слово («да», «нет»), не только цвет. */
object StatusColors {
    val ok: Color
        @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF7FD48A) else Color(0xFF2E7D32)
    val fail: Color
        @Composable get() = MaterialTheme.colorScheme.error
    val unchecked: Color
        @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun DomashkaTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
