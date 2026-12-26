package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import eu.kanade.tachiyomi.theme.CoverThemeManager

/**
 * KMK --> Kapak renklerinden üretilen Material 3 renk şeması (birincil + ikincil renk, otomatik kontrast).
 */
internal class CoverAutoColorScheme(
    colors: CoverThemeManager.CoverColors,
) : BaseColorScheme() {
    private val seed = Color(colors.seed)
    private val secondary = Color(colors.secondary)

    private fun scheme(dark: Boolean): ColorScheme {
        val primaryScheme = dynamicColorScheme(
            seedColor = seed,
            isDark = dark,
            isAmoled = false,
            style = PaletteStyle.TonalSpot,
            specVersion = ColorSpec.SpecVersion.SPEC_2025,
        )
        val secondaryScheme = dynamicColorScheme(
            seedColor = secondary,
            isDark = dark,
            isAmoled = false,
            style = PaletteStyle.Vibrant,
            specVersion = ColorSpec.SpecVersion.SPEC_2025,
        )
        return primaryScheme.copy(
            tertiary = secondaryScheme.primary,
            onTertiary = secondaryScheme.onPrimary,
            tertiaryContainer = secondaryScheme.primaryContainer,
            onTertiaryContainer = secondaryScheme.onPrimaryContainer,
        )
    }

    override val lightScheme = scheme(dark = false)
    override val darkScheme = scheme(dark = true)
}
