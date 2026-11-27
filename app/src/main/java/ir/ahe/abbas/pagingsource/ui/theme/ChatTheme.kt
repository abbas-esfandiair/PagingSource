package ir.ahe.abbas.pagingsource.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1565C0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E6FF),
    onPrimaryContainer = Color(0xFF001C3B),
    secondary = Color(0xFF00796B),
    secondaryContainer = Color(0xFFC8EFE8),
    surface = Color(0xFFF8FAFD),
    surfaceVariant = Color(0xFFE7ECF4),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF002E69),
    primaryContainer = Color(0xFF004494),
    onPrimaryContainer = Color(0xFFD7E6FF),
    secondary = Color(0xFF80CBC4),
    secondaryContainer = Color(0xFF004D40),
    surface = Color(0xFF101418),
    surfaceVariant = Color(0xFF1F262E),
)

@Composable
fun ChatDemoTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
