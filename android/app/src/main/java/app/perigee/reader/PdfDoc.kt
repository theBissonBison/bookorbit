package app.perigee.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Bookmark
import java.io.Closeable
import kotlin.math.roundToInt

data class Outline(val title: String, val page: Int, val depth: Int)
/** A match on a page, with its boxes as fractions of the page. */
data class PdfMatch(val page: Int, val before: String, val hit: String, val after: String, val boxes: List<RectF>)

/** One open PDF. */
class PdfDoc private constructor(private val doc: PdfDocument, private val file: ParcelFileDescriptor) : Closeable {
    val pages: Int = doc.getPageCount()
    /** Page sizes in points. */
    val sizes: List<Pair<Int, Int>> = doc.getPageSizes(72).map { it.width.coerceAtLeast(1) to it.height.coerceAtLeast(1) }
    private val meta = runCatching { doc.getDocumentMeta() }.getOrNull()
    val title: String? get() = meta?.title?.ifBlank { null }
    val author: String? get() = meta?.author?.ifBlank { null }

    val outline: List<Outline> by lazy {
        buildList {
            fun walk(list: List<Bookmark>, depth: Int) { for (b in list) { add(Outline(b.title?.trim().orEmpty().ifEmpty { "Page ${b.pageIdx + 1}" }, b.pageIdx.toInt(), depth)); walk(b.children, depth + 1) } }
            runCatching { walk(doc.getTableOfContents(), 0) }
        }
    }

    /** Width by height. A page without a size, or an absurd one, is drawn like a sheet of paper or a long strip. */
    fun ratio(page: Int): Float = (sizes.getOrNull(page) ?: (0 to 0)).let { (w, h) -> if (w <= 0 || h <= 0) .707f else (w.toFloat() / h).coerceIn(.02f, 50f) }

    /** The whole page. One with an extreme shape is drawn smaller, because a picture may not take all of the memory. */
    fun render(page: Int, width: Int): Bitmap {
        val r = ratio(page); val w = minOf(width.toFloat(), kotlin.math.sqrt(20_000_000f * r)).roundToInt().coerceAtLeast(1); val h = (w / r).roundToInt().coerceAtLeast(1)
        return render(page, w, h, 0, 0, w, h)
    }

    /** A window of a page drawn at [fullW] x [fullH]. Used for sharp text while zoomed in. */
    fun render(page: Int, fullW: Int, fullH: Int, x: Int, y: Int, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        doc.openPage(page)?.use { it.renderPageBitmap(bitmap, -x, -y, fullW, fullH, renderAnnot = true, canvasColor = 0) }
        return bitmap
    }

    fun find(page: Int, words: String, case: Boolean, whole: Boolean): List<PdfMatch> {
        if (words.isBlank()) return emptyList()
        return doc.openPage(page)?.use { p ->
            val (w, h) = sizes[page].let { it.first.toFloat() to it.second.toFloat() }
            p.openTextPage().use { t ->
                val n = t.textPageCountChars()
                val text = if (n > 0) t.textPageGetText(0, n).orEmpty() else ""
                val clean = text.replace('\r', ' ').replace('\n', ' ')
                buildList {
                    var at = 0
                    while (true) {
                        val i = clean.indexOf(words, at, ignoreCase = !case)
                        if (i < 0) break
                        val end = i + words.length
                        at = i + 1
                        if (whole && (clean.getOrNull(i - 1)?.isLetterOrDigit() == true || clean.getOrNull(end)?.isLetterOrDigit() == true)) continue
                        val boxes = t.textPageGetRectsForRanges(intArrayOf(i, words.length)).orEmpty().map { r -> val b = r.rect; RectF(minOf(b.left, b.right) / w, 1 - maxOf(b.top, b.bottom) / h, maxOf(b.left, b.right) / w, 1 - minOf(b.top, b.bottom) / h) }
                        add(PdfMatch(page, clean.substring((i - 40).coerceAtLeast(0), i).trimStart(), clean.substring(i, end), clean.substring(end, (end + 50).coerceAtMost(clean.length)).trimEnd(), boxes))
                    }
                }
            }
        }.orEmpty()
    }

    override fun close() {
        runCatching { doc.close() }
        runCatching { file.close() }
    }

    companion object {
        private var core: PdfiumCore? = null
        fun open(context: Context, file: ParcelFileDescriptor): PdfDoc {
            val c = core ?: PdfiumCore(context.applicationContext).also { core = it }
            return PdfDoc(c.newDocument(file), file)
        }
    }
}
