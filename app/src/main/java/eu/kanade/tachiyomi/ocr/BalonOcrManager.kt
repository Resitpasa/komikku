package eu.kanade.tachiyomi.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Bundle
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * KMK --> Balon OCR: ML Kit ile metin bloklarını çıkarır, konuşma balonu gruplarına ayırır.
 * Gizli Kasa / 18+ içerikte sonuç yalnızca bellekte tutulur; geçmişe, loga veya diske yazılmaz.
 */
object BalonOcrManager {
    @Serializable
    data class Balloon(
        val index: Int,
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val boundingBox: Rect
            get() = Rect(left, top, right, bottom)
    }

    @Serializable
    data class OcrResult(
        val balloons: List<Balloon>,
        val errorMessage: String? = null,
    ) {
        val isSuccess: Boolean get() = errorMessage == null && balloons.isNotEmpty()
    }

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val memoryResults = ConcurrentHashMap<String, OcrResult>()

    private fun key(mangaId: Long, chapterId: Long) = "${mangaId}_$chapterId"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("balon_ocr_prefs", Context.MODE_PRIVATE)

    fun lastResult(context: Context, mangaId: Long, chapterId: Long, isSecret: Boolean): OcrResult? {
        val k = key(mangaId, chapterId)
        if (isSecret) return memoryResults[k]
        return prefs(context).getString(k, null)?.let {
            runCatching { Json.decodeFromString<OcrResult>(it) }.getOrNull()
        }
    }

    suspend fun recognize(
        context: Context,
        stream: () -> InputStream,
        mangaId: Long,
        chapterId: Long,
        isSecret: Boolean,
        rtl: Boolean = false,
    ): OcrResult = withContext(Dispatchers.IO) {
        val bitmap = decode(stream) ?: return@withContext OcrResult(
            emptyList(),
            "Sayfa görseli okunamadı.",
        )
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val text = Tasks.await(recognizer.process(image))
            val blocks = collectBlocks(text)
            val balloons = groupIntoBalloons(blocks, bitmap.width, bitmap.height, rtl)
            val result = if (balloons.isEmpty()) {
                OcrResult(emptyList(), "Bu sayfada okunabilir metin bulunamadı.")
            } else {
                OcrResult(balloons)
            }
            if (isSecret) {
                memoryResults[key(mangaId, chapterId)] = result
            } else {
                prefs(context).edit()
                    .putString(key(mangaId, chapterId), Json.encodeToString(result))
                    .apply()
            }
            result
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e)
            OcrResult(
                emptyList(),
                "OCR modeli indirilemedi veya cihaz çevrimdışı. İnternet bağlantısıyla tekrar deneyin.",
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(stream: () -> InputStream): Bitmap? {
        return try {
            val bytes = stream().use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDimension = 1600
            val scale = maxOf(
                1,
                kotlin.math.ceil(
                    maxOf(bounds.outWidth, bounds.outHeight).toDouble() / maxDimension,
                ).toInt(),
            )
            val options = BitmapFactory.Options().apply { inSampleSize = scale }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e)
            null
        }
    }

    private data class TextBlock(
        val text: String,
        val box: Rect,
        val centerX: Int,
        val centerY: Int,
    )

    private fun collectBlocks(text: Text): List<TextBlock> {
        return text.textBlocks
            .mapNotNull { block ->
                val value = block.text.trim()
                if (value.isEmpty()) return@mapNotNull null
                val box = block.boundingBox ?: return@mapNotNull null
                TextBlock(
                    text = value,
                    box = box,
                    centerX = (box.left + box.right) / 2,
                    centerY = (box.top + box.bottom) / 2,
                )
            }
            .filter { it.box.width() > 0 && it.box.height() > 0 }
    }

    private fun groupIntoBalloons(
        blocks: List<TextBlock>,
        width: Int,
        height: Int,
        rtl: Boolean,
    ): List<Balloon> {
        if (blocks.isEmpty()) return emptyList()
        val parent = IntArray(blocks.size) { it }
        fun find(i: Int): Int {
            var r = i
            while (parent[r] != r) r = parent[r]
            return r
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        val gapX = (width * 0.06f).toInt().coerceAtLeast(24)
        val gapY = (height * 0.04f).toInt().coerceAtLeast(20)
        for (i in blocks.indices) {
            for (j in i + 1 until blocks.size) {
                val a = blocks[i].box
                val b = blocks[j].box
                val horizontalOverlap = a.left <= b.right + gapX && b.left <= a.right + gapX
                val verticalOverlap = a.top <= b.bottom + gapY && b.top <= a.bottom + gapY
                if (horizontalOverlap && verticalOverlap) union(i, j)
            }
        }

        val groups = blocks.indices.groupBy { find(it) }
        val balloons = groups.values.map { members ->
            val left = members.minOf { blocks[it].box.left }
            val top = members.minOf { blocks[it].box.top }
            val right = members.maxOf { blocks[it].box.right }
            val bottom = members.maxOf { blocks[it].box.bottom }
            val ordered = members.sortedWith(
                compareBy<Int> { blocks[it].centerY / 60 }
                    .thenBy { if (rtl) -blocks[it].centerX else blocks[it].centerX },
            )
            Balloon(
                index = 0,
                text = ordered.joinToString("\n") { blocks[it].text },
                left = left,
                top = top,
                right = right,
                bottom = bottom,
            )
        }

        return balloons
            .sortedWith(
                compareBy<Balloon> { (it.top + it.bottom) / 2 / 80 }
                    .thenBy { if (rtl) -(it.left + it.right) else (it.left + it.right) },
            )
            .mapIndexed { idx, b ->
                b.copy(index = idx + 1, text = b.text.replace(Regex("[\\r\\n]+"), " "))
            }
    }

    fun toBundle(result: OcrResult): Bundle = Bundle().apply {
        putString("ocr_json", Json.encodeToString(result))
    }

    fun fromBundle(bundle: Bundle?): OcrResult? {
        val json = bundle?.getString("ocr_json") ?: return null
        return runCatching { Json.decodeFromString<OcrResult>(json) }.getOrNull()
    }
}
// KMK <--
