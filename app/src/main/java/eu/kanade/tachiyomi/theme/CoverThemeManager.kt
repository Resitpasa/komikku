package eu.kanade.tachiyomi.theme

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import eu.kanade.tachiyomi.util.system.getBitmapOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga

/**
 * KMK --> Kapaktan otomatik tema: kapak renklerini çıkarır, manga bazında saklar ve geri yükler.
 */
object CoverThemeManager {
    private const val PREFS_NAME = "cover_auto_theme_prefs"
    private const val KEY_ACTIVE_MANGA_ID = "active_manga_id"
    private const val KEY_GLOBAL_ENABLED = "global_enabled"

    data class CoverColors(
        val mangaId: Long,
        val seed: Int,
        val secondary: Int,
        val dark: Boolean,
    )

    fun isEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_GLOBAL_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_GLOBAL_ENABLED, enabled).apply()
    }

    fun activeColors(context: Context): CoverColors? {
        if (!isEnabled(context)) return null
        val mangaId = prefs(context).getLong(KEY_ACTIVE_MANGA_ID, -1L)
        if (mangaId < 0) return null
        return savedColors(context, mangaId)
    }

    fun savedColors(context: Context, mangaId: Long): CoverColors? {
        val p = prefs(context)
        val seed = p.getInt("${KEY_SEED}_$mangaId", Int.MIN_VALUE)
        val secondary = p.getInt("${KEY_SECONDARY}_$mangaId", Int.MIN_VALUE)
        if (seed == Int.MIN_VALUE) return null
        val dark = p.getBoolean("${KEY_DARK}_$mangaId", false)
        return CoverColors(
            mangaId = mangaId,
            seed = seed,
            secondary = if (secondary == Int.MIN_VALUE) seed else secondary,
            dark = dark,
        )
    }

    fun setActive(context: Context, mangaId: Long) {
        prefs(context).edit()
            .putLong(KEY_ACTIVE_MANGA_ID, mangaId)
            .putBoolean(KEY_GLOBAL_ENABLED, true)
            .apply()
    }

    fun clearTheme(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_GLOBAL_ENABLED, false)
            .putLong(KEY_ACTIVE_MANGA_ID, -1L)
            .apply()
    }

    suspend fun createFromManga(context: Context, manga: Manga): CoverColors? {
        val coverUrl = manga.thumbnailUrl?.takeIf { it.isNotBlank() } ?: return null
        return createFromCoverUrl(context, manga.id, coverUrl)
    }

    suspend fun createFromCoverUrl(context: Context, mangaId: Long, coverUrl: String): CoverColors? =
        withContext(Dispatchers.IO) {
            val bitmap = loadBitmap(context, coverUrl) ?: return@withContext null
            val colors = extractColors(bitmap, mangaId) ?: return@withContext null
            prefs(context).edit()
                .putInt("${KEY_SEED}_$mangaId", colors.seed)
                .putInt("${KEY_SECONDARY}_$mangaId", colors.secondary)
                .putBoolean("${KEY_DARK}_$mangaId", colors.dark)
                .putLong(KEY_ACTIVE_MANGA_ID, mangaId)
                .putBoolean(KEY_GLOBAL_ENABLED, true)
                .apply()
            colors
        }

    private suspend fun loadBitmap(context: Context, url: String): Bitmap? {
        return try {
            val request = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .build()
            context.imageLoader.execute(request).image
                ?.asDrawable(context.resources)?.getBitmapOrNull()
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            null
        }
    }

    private fun extractColors(bitmap: Bitmap, mangaId: Long): CoverColors? {
        val palette = try {
            Palette.Builder(bitmap)
                .maximumColorCount(16)
                .generate()
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            return null
        }
        val primarySwatch = palette.vibrantSwatch
            ?: palette.dominantSwatch
            ?: palette.mutedSwatch
            ?: palette.lightVibrantSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.swatches.maxByOrNull { it.population }
            ?: return null
        val secondarySwatch = palette.mutedSwatch
            ?: palette.darkMutedSwatch
            ?: palette.lightMutedSwatch
            ?: palette.swatches.firstOrNull { it != primarySwatch }
            ?: primarySwatch
        val seed = ensureVisible(primarySwatch.rgb)
        val secondary = ensureVisible(secondarySwatch.rgb)
        val dark = ColorUtils.calculateLuminance(seed) < 0.35f
        return CoverColors(mangaId, seed, secondary, dark)
    }

    private fun ensureVisible(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = hsl[1].coerceIn(0.25f, 0.85f)
        hsl[2] = hsl[2].coerceIn(0.25f, 0.75f)
        return ColorUtils.HSLToColor(hsl)
    }

    private const val KEY_SEED = "manga_seed"
    private const val KEY_SECONDARY = "manga_secondary"
    private const val KEY_DARK = "manga_dark"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
// KMK <--
