package pro.veor.phantomcontrol

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

private val daylight = lightColorScheme(
    primary = Color(0xFF006859), onPrimary = Color.White,
    primaryContainer = Color(0xFFC7EADF), onPrimaryContainer = Color(0xFF073B33),
    secondary = Color(0xFF355B67), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E7E9), onSecondaryContainer = Color(0xFF17373E),
    tertiary = Color(0xFF356442), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD8ECD9), onTertiaryContainer = Color(0xFF183B24),
    background = Color(0xFFF2F4F5), onBackground = Color(0xFF182321),
    surface = Color(0xFFF2F4F5), onSurface = Color(0xFF182321),
    surfaceVariant = Color(0xFFDAE3E2), onSurfaceVariant = Color(0xFF405452),
    surfaceContainerLowest = Color(0xFFF9FAFA), surfaceContainerLow = Color(0xFFEAEDEE),
    surfaceContainer = Color(0xFFE3E8E9), surfaceContainerHigh = Color(0xFFDEE5E6),
    surfaceContainerHighest = Color(0xFFD7E0E0), surfaceDim = Color(0xFFDAE0E1),
    surfaceBright = Color(0xFFF8FAFA),
    outline = Color(0xFF637977), outlineVariant = Color(0xFFBBCBC9),
    inverseSurface = Color(0xFF233432), inverseOnSurface = Color(0xFFECF6F5),
    inversePrimary = Color(0xFF92DFCD), surfaceTint = Color(0xFF006859),
)

private val graphite = darkColorScheme(
    primary = Color(0xFF93DECD), onPrimary = Color(0xFF063A31),
    primaryContainer = Color(0xFF204841), onPrimaryContainer = Color(0xFFBFEFE4),
    secondary = Color(0xFFA4C7D1), onSecondary = Color(0xFF153740),
    secondaryContainer = Color(0xFF263C43), onSecondaryContainer = Color(0xFFD5EEF3),
    tertiary = Color(0xFFACDDB7), onTertiary = Color(0xFF173C25),
    tertiaryContainer = Color(0xFF264632), onTertiaryContainer = Color(0xFFCCEDD3),
    background = Color(0xFF101517), onBackground = Color(0xFFE5EFED),
    surface = Color(0xFF101517), onSurface = Color(0xFFE5EFED),
    surfaceVariant = Color(0xFF283436), onSurfaceVariant = Color(0xFFB7C8C6),
    surfaceContainerLowest = Color(0xFF0D1113), surfaceContainerLow = Color(0xFF192022),
    surfaceContainer = Color(0xFF1E282A), surfaceContainerHigh = Color(0xFF243033),
    surfaceContainerHighest = Color(0xFF2B393B), surfaceDim = Color(0xFF101517),
    surfaceBright = Color(0xFF344043),
    outline = Color(0xFF839694), outlineVariant = Color(0xFF3B4C4B),
    inverseSurface = Color(0xFFDDE8E5), inverseOnSurface = Color(0xFF253634),
    inversePrimary = Color(0xFF006859), surfaceTint = Color(0xFF93DECD),
)

private val navy = graphite.copy(
    primary = Color(0xFF98D9F9), onPrimary = Color(0xFF0D3B54),
    primaryContainer = Color(0xFF1D435A), onPrimaryContainer = Color(0xFFCBEAFF),
    secondary = Color(0xFFAFC9E0), onSecondary = Color(0xFF263B50),
    secondaryContainer = Color(0xFF253B54), onSecondaryContainer = Color(0xFFDAEAFE),
    background = Color(0xFF0D1624), onBackground = Color(0xFFE4EDF8),
    surface = Color(0xFF0D1624), onSurface = Color(0xFFE4EDF8),
    surfaceVariant = Color(0xFF293B52), onSurfaceVariant = Color(0xFFC1D0E1),
    surfaceContainerLowest = Color(0xFF0A1220), surfaceContainerLow = Color(0xFF162233),
    surfaceContainer = Color(0xFF1C2A3C), surfaceContainerHigh = Color(0xFF223247),
    surfaceContainerHighest = Color(0xFF2A3D53), surfaceDim = Color(0xFF0D1624),
    surfaceBright = Color(0xFF324863),
    outline = Color(0xFF879DAF), outlineVariant = Color(0xFF364B62),
    inverseSurface = Color(0xFFE0EAF4), inverseOnSurface = Color(0xFF263D53),
    inversePrimary = Color(0xFF0E628E), surfaceTint = Color(0xFF98D9F9),
)

internal fun controlColors(theme: String, systemDark: Boolean): ColorScheme = when (theme) {
    "light" -> daylight
    "graphite" -> graphite
    "navy" -> navy
    else -> if (systemDark) graphite else daylight
}
