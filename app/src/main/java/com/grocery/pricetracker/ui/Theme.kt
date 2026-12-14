package com.grocery.pricetracker.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.grocery.pricetracker.R
import com.grocery.pricetracker.model.Store

/** A selectable look: colour scheme plus the gradient used by page headers. */
enum class AppPalette(
    @StringRes val labelRes: Int,
    val dark: Boolean,
    val header: List<Color>,
    val scheme: ColorScheme,
) {
    FOREST(
        R.string.theme_forest, false,
        listOf(Color(0xFF0F4A2E), Color(0xFF1F6B45), Color(0xFF3E8E5E)),
        lightColorScheme(
            primary = Color(0xFF1F6B45), onPrimary = Color.White,
            primaryContainer = Color(0xFFCDEBD6), onPrimaryContainer = Color(0xFF0B3520),
            secondary = Color(0xFF8A5A1F), secondaryContainer = Color(0xFFF6E2C4), onSecondaryContainer = Color(0xFF3A2405),
            tertiary = Color(0xFFB4462B),
            background = Color(0xFFF4F1EA), onBackground = Color(0xFF1C1B17),
            surface = Color(0xFFF4F1EA), onSurface = Color(0xFF1C1B17),
            surfaceVariant = Color(0xFFE6E1D6), onSurfaceVariant = Color(0xFF4A473F),
            surfaceContainer = Color(0xFFFBF9F4), surfaceContainerLow = Color(0xFFFBF9F4),
            surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White,
            outline = Color(0xFF7C786D), outlineVariant = Color(0xFFD6D1C4),
            error = Color(0xFFB3261E),
        ),
    ),
    OCEAN(
        R.string.theme_ocean, false,
        listOf(Color(0xFF0B3A5B), Color(0xFF1565A0), Color(0xFF2E8BC9)),
        lightColorScheme(
            primary = Color(0xFF1565A0), onPrimary = Color.White,
            primaryContainer = Color(0xFFD3E6F7), onPrimaryContainer = Color(0xFF062A45),
            secondary = Color(0xFF00897B), secondaryContainer = Color(0xFFCDEFEA), onSecondaryContainer = Color(0xFF00332D),
            tertiary = Color(0xFFC2410C),
            background = Color(0xFFF1F5F9), onBackground = Color(0xFF15191E),
            surface = Color(0xFFF1F5F9), onSurface = Color(0xFF15191E),
            surfaceVariant = Color(0xFFDDE4EC), onSurfaceVariant = Color(0xFF424B55),
            surfaceContainer = Color(0xFFF8FAFC), surfaceContainerLow = Color(0xFFF8FAFC),
            surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White,
            outline = Color(0xFF6F7884), outlineVariant = Color(0xFFCBD3DC),
            error = Color(0xFFB3261E),
        ),
    ),
    SUNSET(
        R.string.theme_sunset, false,
        listOf(Color(0xFF8A2F12), Color(0xFFC2521F), Color(0xFFE8833A)),
        lightColorScheme(
            primary = Color(0xFFB8491A), onPrimary = Color.White,
            primaryContainer = Color(0xFFFBDCC9), onPrimaryContainer = Color(0xFF3D1404),
            secondary = Color(0xFF7A5C00), secondaryContainer = Color(0xFFF7E3A8), onSecondaryContainer = Color(0xFF2B2000),
            tertiary = Color(0xFF6B4FA0),
            background = Color(0xFFFBF4EE), onBackground = Color(0xFF201A17),
            surface = Color(0xFFFBF4EE), onSurface = Color(0xFF201A17),
            surfaceVariant = Color(0xFFF0E0D6), onSurfaceVariant = Color(0xFF52443C),
            surfaceContainer = Color(0xFFFFFAF6), surfaceContainerLow = Color(0xFFFFFAF6),
            surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White,
            outline = Color(0xFF85736A), outlineVariant = Color(0xFFDCC8BD),
            error = Color(0xFFB3261E),
        ),
    ),
    NIGHT(
        R.string.theme_night, true,
        listOf(Color(0xFF14201B), Color(0xFF1C3A2C), Color(0xFF2A5A42)),
        darkColorScheme(
            primary = Color(0xFF7FD3A2), onPrimary = Color(0xFF00391F),
            primaryContainer = Color(0xFF1E4A33), onPrimaryContainer = Color(0xFFB8F0CC),
            secondary = Color(0xFFE6C08A), secondaryContainer = Color(0xFF4A3618), onSecondaryContainer = Color(0xFFFBE2BF),
            tertiary = Color(0xFFFF9C80),
            background = Color(0xFF111412), onBackground = Color(0xFFE3E6E1),
            surface = Color(0xFF111412), onSurface = Color(0xFFE3E6E1),
            surfaceVariant = Color(0xFF2A302C), onSurfaceVariant = Color(0xFFBEC6BF),
            surfaceContainer = Color(0xFF1A1E1B), surfaceContainerLow = Color(0xFF161A17),
            surfaceContainerHigh = Color(0xFF1E2420), surfaceContainerHighest = Color(0xFF262C28),
            outline = Color(0xFF89938B), outlineVariant = Color(0xFF3A423D),
            error = Color(0xFFFFB4AB),
        ),
    ),
    ;

    val swatch: Color get() = header[1]
}

/** The chosen palette, kept in preferences; changing it recolours the app at once. */
object ThemePrefs {
    private const val KEY = "palette"
    var palette by mutableStateOf(AppPalette.FOREST)
        private set

    fun load(context: Context) {
        val name = context.getSharedPreferences("ui", Context.MODE_PRIVATE).getString(KEY, null)
        palette = AppPalette.entries.firstOrNull { it.name == name } ?: AppPalette.FOREST
    }

    fun set(context: Context, value: AppPalette) {
        palette = value
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString(KEY, value.name).apply()
    }
}

val LocalHeaderBrush = staticCompositionLocalOf { Brush.linearGradient(AppPalette.FOREST.header) }

val PriceDown = Color(0xFF2E8B57)
val PriceUp = Color(0xFFC9502F)

fun storeColor(store: Store): Color = when (store) {
    Store.COLES -> Color(0xFFD7262E)
    Store.WOOLWORTHS -> Color(0xFF178841)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val palette = ThemePrefs.palette
    CompositionLocalProvider(LocalHeaderBrush provides Brush.linearGradient(palette.header)) {
        MaterialTheme(colorScheme = palette.scheme, content = content)
    }
}
