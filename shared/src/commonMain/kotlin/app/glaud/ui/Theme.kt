package app.glaud.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.glaud.data.Picture

// Chalkboard green, with red kept for recording alone.
private val Light = lightColorScheme(
    primary = Color(0xFF2C5F50), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E8DF), onPrimaryContainer = Color(0xFF0E2A21),
    secondary = Color(0xFF2C5F50), secondaryContainer = Color(0xFFE1E9E5), onSecondaryContainer = Color(0xFF1C2A25),
    background = Color(0xFFF5F7F6), onBackground = Color(0xFF18201D),
    surface = Color(0xFFF5F7F6), onSurface = Color(0xFF18201D),
    surfaceVariant = Color(0xFFE6EBE8), onSurfaceVariant = Color(0xFF52605A),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFEDF1EF), surfaceContainerHigh = Color(0xFFE6EBE8),
    outline = Color(0xFF8A9791), outlineVariant = Color(0xFFD3DBD7),
    error = Color(0xFFB3261E), errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF93CDB8), onPrimary = Color(0xFF07281E),
    primaryContainer = Color(0xFF24493D), onPrimaryContainer = Color(0xFFCDEBDF),
    secondary = Color(0xFF93CDB8), secondaryContainer = Color(0xFF2A3632), onSecondaryContainer = Color(0xFFD5E2DC),
    background = Color(0xFF101513), onBackground = Color(0xFFE2E9E5),
    surface = Color(0xFF101513), onSurface = Color(0xFFE2E9E5),
    surfaceVariant = Color(0xFF28312D), onSurfaceVariant = Color(0xFFA7B5AE),
    surfaceContainerLow = Color(0xFF181E1B), surfaceContainer = Color(0xFF1C2320), surfaceContainerHigh = Color(0xFF252D2A),
    outline = Color(0xFF74827B), outlineVariant = Color(0xFF323C38),
    error = Color(0xFFF2B8B5), errorContainer = Color(0xFF601410), onErrorContainer = Color(0xFFF9DEDC),
)

val RecordRed = Color(0xFFCB3A31)
val MarkAmber = Color(0xFFC98A1B)

@Composable
fun GlaudTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

object Icons {
    val Mic = icon("mic", "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11H5c0,3.41 2.72,6.23 6,6.72V21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z")
    val Stop = icon("stop", "M6,6h12v12H6z")
    val Pause = icon("pause", "M6,19h4V5H6v14zM14,5v14h4V5h-4z")
    val Play = icon("play", "M8,5v14l11,-7z")
    val Star = icon("star", "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z")
    val Back = icon("back", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    val List = icon("list", "M4,6h16v2H4zM4,11h16v2H4zM4,16h16v2H4z")
    val Chat = icon("chat", "M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z")
    val Folder = icon("folder", "M10,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8l-2,-2z")
    val Add = icon("add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
    val Check = icon("check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
    val Edit = icon("edit", "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z")
    val Camera = icon("camera", "M9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,8.8a3.2,3.2 0,1 0,0 6.4a3.2,3.2 0,1 0,0 -6.4z")
    val Picture = icon("picture", "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z")
    val Tune = icon("tune", "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z")
}
