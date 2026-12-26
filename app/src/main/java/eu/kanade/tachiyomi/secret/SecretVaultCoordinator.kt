package eu.kanade.tachiyomi.secret

import android.app.Activity
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * KMK --> Gizli Kasa yardımcıları: işaretleme, listeleme filtreleri ve FLAG_SECURE.
 */
object SecretVaultCoordinator {

    fun isHidden(manga: Manga): Boolean {
        return (manga.isSecret || manga.isAdultHidden) && !SecretVaultManager.isUnlocked
    }

    fun isHidden(chapter: Chapter): Boolean {
        return (chapter.isSecret || chapter.isAdultHidden) && !SecretVaultManager.isUnlocked
    }

    fun isSecret(chapter: Chapter): Boolean = chapter.isSecret || chapter.isAdultHidden

    fun <T : Manga> filterMangas(items: List<T>): List<T> = items.filterNot { isHidden(it) }

    fun <T : Chapter> filterChapters(items: List<T>): List<T> = items.filterNot { isHidden(it) }

    suspend fun setMangaSecret(mangaId: Long, secret: Boolean? = null, adultHidden: Boolean? = null) {
        withContext(Dispatchers.IO) {
            Injekt.get<MangaRepository>().update(
                MangaUpdate(id = mangaId, isSecret = secret, isAdultHidden = adultHidden),
            )
        }
    }

    suspend fun setChapterSecret(chapterId: Long, secret: Boolean? = null, adultHidden: Boolean? = null) {
        withContext(Dispatchers.IO) {
            Injekt.get<ChapterRepository>().update(
                ChapterUpdate(id = chapterId, isSecret = secret, isAdultHidden = adultHidden),
            )
        }
    }

    fun applySecureFlag(activity: Activity, enabled: Boolean) {
        if (enabled) {
            activity.window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
// KMK <--
