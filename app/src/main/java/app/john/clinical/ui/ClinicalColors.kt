package app.john.clinical.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal val Pine = Color(0xFF12352F)
internal val Mint = Color(0xFFBDEAD5)
internal val Light = lightColorScheme(
    primary = Color(0xFF1D674F), onPrimary = Color.White,
    secondary = Color(0xFF6C52A0), tertiary = Color(0xFF926118),
    primaryContainer = Color(0xFFD4F1E4), onPrimaryContainer = Color(0xFF103C30),
    background = Color(0xFFF1F5F3), surface = Color(0xFFFAFDFB),
    surfaceVariant = Color(0xFFE5EDE9), onSurface = Color(0xFF182821),
    onSurfaceVariant = Color(0xFF4D6056), outline = Color(0xFF6C8075),
    outlineVariant = Color(0xFFBFCFC5), error = Color(0xFFA2242F),
    errorContainer = Color(0xFFFBE6E7), onErrorContainer = Color(0xFF801722),
)
internal val Dark = darkColorScheme(
    primary = Mint, onPrimary = Color(0xFF143C30),
    secondary = Color(0xFFC9B5F7), tertiary = Color(0xFFF0C16D),
    primaryContainer = Color(0xFF23483D), onPrimaryContainer = Color(0xFFD4F1E4),
    background = Color(0xFF101B18), surface = Color(0xFF16231F),
    surfaceVariant = Color(0xFF23342D), onSurface = Color(0xFFE0ECE5),
    onSurfaceVariant = Color(0xFFB0C3B8), outline = Color(0xFF8DA698),
    outlineVariant = Color(0xFF415C50), error = Color(0xFFFFB3BA),
    errorContainer = Color(0xFF51252C), onErrorContainer = Color(0xFFFFDADD),
)

