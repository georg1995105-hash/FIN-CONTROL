package pro.veor.phantomcontrol

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

private val daylight = lightColorScheme(
    primary = Color(0xFF294C88), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FA), onPrimaryContainer = Color(0xFF182E53),
    secondary = Color(0xFF465B7B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9EBEF), onSecondaryContainer = Color(0xFF1B2029),
    tertiary = Color(0xFF356442), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD8ECD9), onTertiaryContainer = Color(0xFF183B24),
    background = Color(0xFFF7F8FA), onBackground = Color(0xFF1B2029),
    surface = Color(0xFFF7F8FA), onSurface = Color(0xFF1B2029),
    surfaceVariant = Color(0xFFDCE1E8), onSurfaceVariant = Color(0xFF505866),
    surfaceContainerLowest = Color(0xFFF9FAFA), surfaceContainerLow = Color(0xFFE9EBEF),
    surfaceContainer = Color(0xFFE9EBEF), surfaceContainerHigh = Color(0xFFDCE1E8),
    surfaceContainerHighest = Color(0xFFD5DBE4), surfaceDim = Color(0xFFDCE1E8),
    surfaceBright = Color(0xFFF8FAFA),
    outline = Color(0xFF737C8A), outlineVariant = Color(0xFFC3C9D3),
    inverseSurface = Color(0xFF292C31), inverseOnSurface = Color(0xFFF2F3F5),
    inversePrimary = Color(0xFFB9CDFA), surfaceTint = Color(0xFF294C88),
)

private val graphite = darkColorScheme(
    primary = Color(0xFFB9CDFA), onPrimary = Color(0xFF182638),
    primaryContainer = Color(0xFF2B3D5A), onPrimaryContainer = Color(0xFFDCE6FA),
    secondary = Color(0xFFB9C5DC), onSecondary = Color(0xFF202C40),
    secondaryContainer = Color(0xFF292C31), onSecondaryContainer = Color(0xFFF2F3F5),
    tertiary = Color(0xFF8CD7B3), onTertiary = Color(0xFF103B28),
    tertiaryContainer = Color(0xFF224C38), onTertiaryContainer = Color(0xFFC6EFDA),
    background = Color(0xFF141518), onBackground = Color(0xFFF2F3F5),
    surface = Color(0xFF141518), onSurface = Color(0xFFF2F3F5),
    surfaceVariant = Color(0xFF292C31), onSurfaceVariant = Color(0xFFA6ACB6),
    surfaceContainerLowest = Color(0xFF101114), surfaceContainerLow = Color(0xFF202226),
    surfaceContainer = Color(0xFF202226), surfaceContainerHigh = Color(0xFF292C31),
    surfaceContainerHighest = Color(0xFF34373E), surfaceDim = Color(0xFF141518),
    surfaceBright = Color(0xFF34373E),
    outline = Color(0xFF858C98), outlineVariant = Color(0xFF34373E),
    inverseSurface = Color(0xFFE9EBEF), inverseOnSurface = Color(0xFF1B2029),
    inversePrimary = Color(0xFF294C88), surfaceTint = Color(0xFFB9CDFA),
)

private val navy = graphite.copy(
    primary = Color(0xFFA6CAFF), onPrimary = Color(0xFF142C4B),
    primaryContainer = Color(0xFF294569), onPrimaryContainer = Color(0xFFDCE9FF),
    secondary = Color(0xFFAFC9E0), onSecondary = Color(0xFF263B50),
    secondaryContainer = Color(0xFF253B54), onSecondaryContainer = Color(0xFFDAEAFE),
    background = Color(0xFF0E1726), onBackground = Color(0xFFE4EDF8),
    surface = Color(0xFF0E1726), onSurface = Color(0xFFE4EDF8),
    surfaceVariant = Color(0xFF22334B), onSurfaceVariant = Color(0xFFB0BDCF),
    surfaceContainerLowest = Color(0xFF0A1220), surfaceContainerLow = Color(0xFF182638),
    surfaceContainer = Color(0xFF182638), surfaceContainerHigh = Color(0xFF22334B),
    surfaceContainerHighest = Color(0xFF2A3F5C), surfaceDim = Color(0xFF0E1726),
    surfaceBright = Color(0xFF2A3F5C),
    outline = Color(0xFF879AB3), outlineVariant = Color(0xFF344760),
    inverseSurface = Color(0xFFE0EAF4), inverseOnSurface = Color(0xFF263D53),
    inversePrimary = Color(0xFF0E628E), surfaceTint = Color(0xFFA6CAFF),
)

internal fun controlColors(theme: String, systemDark: Boolean): ColorScheme = when (theme) {
    "light" -> daylight
    "graphite" -> graphite
    "navy" -> navy
    else -> if (systemDark) graphite else daylight
}
