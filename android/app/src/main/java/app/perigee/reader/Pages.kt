package app.perigee.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import app.perigee.App
import app.perigee.core.int
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.work.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/** Where the pages of a document or comic come from. */
interface PageSource : Closeable {
    val count: Int
    /** Width divided by height, when it is known without drawing the page. */
    fun ratio(page: Int): Float?
    suspend fun draw(page: Int, width: Int): Bitmap
    /** A part of a page at a larger size, or null when the page is a picture that has no more detail. */
    suspend fun part(page: Int, fullW: Int, fullH: Int, x: Int, y: Int, w: Int, h: Int): Bitmap? = null
}

@OptIn(ExperimentalCoroutinesApi::class)
class PdfSource(val doc: PdfDoc) : PageSource {
    // PDFium does one thing at a time.
    private val one = Dispatchers.Default.limitedParallelism(1)
    override val count get() = doc.pages
    override fun ratio(page: Int) = doc.ratio(page)
    override suspend fun draw(page: Int, width: Int) = withContext(one) { doc.render(page, width) }
    override suspend fun part(page: Int, fullW: Int, fullH: Int, x: Int, y: Int, w: Int, h: Int) = withContext(one) { doc.render(page, fullW, fullH, x, y, w, h) }
    suspend fun <T> work(block: PdfDoc.() -> T): T = withContext(one) { doc.block() }
    override fun close() { doc.close() }
}

/** Pages that are pictures: in an archive on the phone, stored one by one, or fetched from the server as needed. */
class PictureSource private constructor(override val count: Int, private val zip: ZipFile?, private val names: List<String>, private val files: List<File>?, private val remote: ((Int) -> String)?, private val cache: File) : PageSource {
    private val ratios = ConcurrentHashMap<Int, Float>()
    private val locks = ConcurrentHashMap<Int, Mutex>()
    override fun ratio(page: Int): Float? = ratios[page]

    private suspend fun data(page: Int): ByteArray = when {
        zip != null -> synchronized(zip) { zip.getInputStream(zip.getEntry(names[page])).use { it.readBytes() } }
        files != null -> files[page].readBytes()
        else -> locks.getOrPut(page) { Mutex() }.withLock { val f = File(cache, "$page"); if (!f.exists()) Api.file(remote!!(page), f); f.readBytes() }
    }
    override suspend fun draw(page: Int, width: Int): Bitmap = withContext(Dispatchers.IO) {
        val d = data(page)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(d, 0, d.size, o)
        // A picture that came damaged is not kept, so the next look fetches it again.
        fun bad(): Nothing { if (remote != null) File(cache, "$page").delete(); throw IOException("This page can't be shown.") }
        if (o.outWidth <= 0 || o.outHeight <= 0) bad()
        ratios[page] = o.outWidth.toFloat() / o.outHeight
        var s = 1; while (o.outWidth / (s * 2) >= width || o.outWidth.toLong() * o.outHeight / (s * s) > 24_000_000) s *= 2
        BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: bad()
    }
    suspend fun fetch(page: Int) { if (remote != null && page in 0 until count) withContext(Dispatchers.IO) { runCatching { data(page) } } }
    override fun close() { zip?.close() }

    companion object {
        private val PICTURE = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic")
        /** The same order the server uses: numbers count as numbers, so page 10 comes after page 9. */
        internal val NATURAL = Comparator<String> { a, b ->
            var i = 0; var j = 0
            while (i < a.length && j < b.length) {
                if (a[i].isDigit() && b[j].isDigit()) { var e = i; while (e < a.length && a[e].isDigit()) e++; var f = j; while (f < b.length && b[f].isDigit()) f++; val x = a.substring(i, e).toBigInteger(); val y = b.substring(j, f).toBigInteger(); if (x != y) return@Comparator x.compareTo(y); i = e; j = f }
                else { val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar()); if (c != 0) return@Comparator c; i++; j++ }
            }
            (a.length - i).compareTo(b.length - j)
        }

        suspend fun open(book: Book, file: BookFile): PictureSource = withContext(Dispatchers.IO) {
            val cache = folder(file); cache.setLastModified(System.currentTimeMillis()); tidy()
            val parts = Downloads.parts(book.id, file.id)
            if (parts != null && file.format == "cbz" && parts.size == 1) {
                val z = runCatching { ZipFile(parts[0]) }.getOrNull()
                if (z == null) { if (Api.offline.value) throw IOException("The stored file of this comic is damaged. It is fetched again once there is a connection."); Downloads.spoiled(book.id, file.id) }
                else { val names = z.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('.').lowercase() in PICTURE && !it.name.substringAfterLast('/').startsWith(".") && "__MACOSX" !in it.name }.map { it.name }.sortedWith(NATURAL).toList()
                if (names.isNotEmpty()) return@withContext PictureSource(names.size, z, names, null, null, cache) else z.close() }
            } else if (parts != null) return@withContext PictureSource(parts.size, null, emptyList(), parts, null, cache)
            else Downloads.spoiled(book.id, file.id)
            // The number of pages of a file does not change, so the last answer will do.
            val n = (try { withContext(FromCache()) { Api.obj(base(file)) } } catch (_: IOException) { null })?.int("pageCount")?.takeIf { it > 0 } ?: Api.obj(base(file)).int("pageCount"); if (n == 0) throw IOException("This file has no pages.")
            PictureSource(n, null, emptyList(), null, { address(file, it) }, cache)
        }
        private fun folder(file: BookFile) = File(App.it.cacheDir, "pages/${file.id}").apply { mkdirs() }
        private fun tidy() { File(App.it.cacheDir, "pages").listFiles()?.sortedByDescending { it.lastModified() }?.drop(6)?.forEach { it.deleteRecursively() } }
        private fun base(file: BookFile) = if (file.format == "djvu") "/djvu/files/${file.id}/pages" else "/cbz/files/${file.id}/pages"
        private fun address(file: BookFile, page: Int) = "${base(file)}/$page" + if (file.format == "djvu") "?size=1920" else ""

        /** Fetches the pages around the place where a comic was left. */
        suspend fun ahead(file: BookFile, percent: Double) = withContext(Dispatchers.IO) {
            val n = Api.obj(base(file)).int("pageCount"); if (n == 0) return@withContext
            val at = (percent / 100 * n).roundToInt() - 1; val to = folder(file); tidy()
            for (p in (at - 1..at + 6).filter { it in 0 until n }) File(to, "$p").let { if (!it.exists()) Api.file(address(file, p), it) }
        }
    }
}

suspend fun openPages(book: Book, file: BookFile, progress: (Float) -> Unit): PageSource =
    if (file.format == "pdf") BookFiles.open(book, file, progress).let { f -> withContext(Dispatchers.IO) { try { PdfSource(PdfDoc.open(App.it, ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))) } catch (e: Exception) { BookFiles.forget(file); throw IOException("This PDF is damaged and can't be opened.", e) } } } else PictureSource.open(book, file)

/** Draws pages once and keeps the last few, turned and cropped as asked. */
class PageStore(val source: PageSource) {
    private val kept = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 5).coerceAtMost(220_000_000).toInt()) { override fun sizeOf(key: String, b: Bitmap) = b.byteCount }
    /** Known shapes, so lists do not jump when a page arrives. */
    val ratios = mutableStateMapOf<Int, Float>()
    private val crops = ConcurrentHashMap<Int, RectF>()
    private var sides: Pair<RectF, RectF>? = null
    private val lock = Mutex()

    fun ratio(page: Int, turned: Int, crop: RectF?): Float { val r = (source.ratio(page) ?: ratios[page] ?: ratios.values.firstOrNull() ?: .66f) * (crop?.let { it.width() / it.height() } ?: 1f); return if (turned % 180 == 0) r else 1 / r }

    private suspend fun draw(page: Int, width: Int): Bitmap = try { source.draw(page, width) } catch (_: OutOfMemoryError) {
        // Once more with what the kept pages took, and half the size.
        kept.evictAll(); try { source.draw(page, width / 2) } catch (_: OutOfMemoryError) { throw IOException("This page is too large for the phone.") }
    }

    /** @param width how wide the finished picture is to be */
    suspend fun page(page: Int, width: Int, turned: Int = 0, crop: RectF? = null): Bitmap {
        val w = (width / 160f).roundToInt().coerceAtLeast(1) * 160
        val key = "$page:$w:$turned:${crop?.toShortString()}"
        kept.get(key)?.let { return it }
        var b = draw(page, if (turned % 180 == 0) (w / (crop?.width() ?: 1f)).roundToInt().coerceAtMost(3200) else (w * ratio(page, 0, crop) / (crop?.width() ?: 1f)).roundToInt().coerceIn(1, 3200))
        if (source.ratio(page) != ratios[page]) withContext(Dispatchers.Main) { source.ratio(page)?.let { ratios[page] = it } }
        if (crop != null || turned != 0) b = withContext(Dispatchers.Default) { val x = ((crop?.left ?: 0f) * b.width).roundToInt(); val y = ((crop?.top ?: 0f) * b.height).roundToInt(); val cw = ((crop?.width() ?: 1f) * b.width).roundToInt().coerceIn(1, b.width - x); val ch = ((crop?.height() ?: 1f) * b.height).roundToInt().coerceIn(1, b.height - y); Bitmap.createBitmap(b, x, y, cw, ch, if (turned == 0) null else Matrix().apply { postRotate(turned.toFloat()) }, true) }
        kept.put(key, b)
        return b
    }
    fun clear() = kept.evictAll()

    /** The part of a comic page inside its plain border. */
    suspend fun border(page: Int): RectF? = crops.getOrPut(page) { Trim.box(source.draw(page, 480)) }.takeIf(::worth)

    /** The part of a PDF page inside its margins, the same for all left pages and all right ones. */
    suspend fun margins(page: Int): RectF? {
        val s = lock.withLock { sides ?: run {
            fun side(odd: Int) = (0 until source.count).filter { it % 2 == odd }.let { l -> if (l.size <= 14) l else List(14) { l[it * (l.size - 1) / 13] } }
            suspend fun all(l: List<Int>) = l.map { p -> crops[p] ?: Trim.box(source.draw(p, 260)).also { crops[p] = it } }.filter { it.width() < .985f || it.height() < .985f }.fold(null as RectF?) { a, b -> if (a == null) RectF(b) else a.apply { union(b) } } ?: RectF(0f, 0f, 1f, 1f)
            (all(side(0)) to all(side(1))).also { sides = it }
        } }
        val own = crops[page] ?: Trim.box(source.draw(page, 260)).also { crops[page] = it }
        val shared = if (page % 2 == 0) s.first else s.second
        // A page with something outside the shared part stays whole.
        return shared.takeIf { worth(it) && it.left <= own.left + .004f && it.top <= own.top + .004f && it.right >= own.right - .004f && it.bottom >= own.bottom - .004f }
    }
    private fun worth(r: RectF) = r.width() < .97f || r.height() < .97f
}

internal object Trim {
    /** What is not the plain colour of the corners, as parts of the page, with a little air around it. */
    fun box(b: Bitmap): RectF {
        val w = b.width; val h = b.height; val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val back = listOf(px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1])
        fun near(a: Int, c: Int) = kotlin.math.abs((a shr 16 and 255) - (c shr 16 and 255)) + kotlin.math.abs((a shr 8 and 255) - (c shr 8 and 255)) + kotlin.math.abs((a and 255) - (c and 255)) < 48
        if (back.any { !near(it, back[0]) }) return RectF(0f, 0f, 1f, 1f)
        fun row(y: Int): Boolean { var n = 0; for (x in 0 until w) if (!near(px[y * w + x], back[0]) && ++n > w / 250 + 1) return true; return false }
        fun col(x: Int): Boolean { var n = 0; for (y in 0 until h) if (!near(px[y * w + x], back[0]) && ++n > h / 250 + 1) return true; return false }
        var t = 0; while (t < h && !row(t)) t++; if (t == h) return RectF(0f, 0f, 1f, 1f)
        var d = h - 1; while (d > t && !row(d)) d--; var l = 0; while (l < w && !col(l)) l++; var r = w - 1; while (r > l && !col(r)) r--
        val air = .012f
        return RectF((l / w.toFloat() - air).coerceAtLeast(0f), (t / h.toFloat() - air).coerceAtLeast(0f), ((r + 1) / w.toFloat() + air).coerceAtMost(1f), ((d + 1) / h.toFloat() + air).coerceAtMost(1f))
    }
}
