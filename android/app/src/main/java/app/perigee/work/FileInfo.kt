package app.perigee.work

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import app.perigee.data.Kind
import app.perigee.data.kindOf
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** What a file says about itself. Titles and covers in the upload review come from here, before anything is sent. */
data class FileInfo(val uri: Uri, val name: String, val size: Long, val format: String, val title: String?, val author: String?, val cover: File?)

object FileReader {
    fun format(name: String): String = name.lowercase().let { if (it.endsWith(".kepub.epub")) "kepub" else it.substringAfterLast('.', "") }

    /** What the phone calls this file. */
    fun name(context: Context, uri: Uri): String = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment ?: "file"

    fun read(context: Context, uri: Uri): FileInfo {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
        }
        if (size <= 0) size = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: 0
        val format = format(name)
        val found = runCatching {
            when (kindOf(format)) {
                Kind.Audio -> audio(context, uri)
                Kind.Pdf -> if (format == "pdf") pdf(context, uri) else null
                Kind.Ebook -> if (format == "epub" || format == "kepub") open(context, uri) { epub(it) } else if (format == "fb2") open(context, uri) { fb2(it) } else null
                Kind.Comic -> if (format == "cbz") open(context, uri) { comic(it) } else null
                Kind.None -> null
            }
        }.getOrNull()
        val cover = found?.third?.let { b ->
            File(context.cacheDir, "upload-covers").apply { mkdirs() }.resolve("${uri.toString().hashCode()}.jpg").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
        }
        return FileInfo(uri, name, size, format, found?.first?.trim()?.ifEmpty { null }, found?.second?.trim()?.ifEmpty { null }, cover)
    }

    private fun <T> open(context: Context, uri: Uri, use: (InputStream) -> T): T = context.contentResolver.openInputStream(uri)!!.buffered().use(use)

    private fun audio(context: Context, uri: Uri): Triple<String?, String?, Bitmap?> = MediaMetadataRetriever().run {
        try {
            setDataSource(context, uri)
            Triple(extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE), extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST), embeddedPicture?.let(::small))
        } finally { release() }
    }

    private fun pdf(context: Context, uri: Uri): Triple<String?, String?, Bitmap?> = app.perigee.reader.PdfDoc.open(context, context.contentResolver.openFileDescriptor(uri, "r")!!).use { d -> Triple(d.title, d.author, d.render(0, 300)) }

    private fun comic(input: InputStream): Triple<String?, String?, Bitmap?> {
        var info: Triple<String?, String?, Bitmap?> = Triple(null, null, null)
        var first: Pair<String, ByteArray>? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val n = e.name.lowercase()
                if (n.endsWith("comicinfo.xml")) tags(zip.readBytes()).let { t -> info = Triple(t["Title"] ?: listOfNotNull(t["Series"], t["Number"]).joinToString(" ").ifEmpty { null }, t["Writer"], null) }
                else if ((n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")) && (first == null || e.name < first!!.first)) first = e.name to zip.readBytes()
            }
        }
        return info.copy(third = first?.second?.let(::small))
    }

    private fun epub(input: InputStream): Triple<String?, String?, Bitmap?> {
        val texts = HashMap<String, ByteArray>()
        val images = HashMap<String, ByteArray>()
        var held = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val n = e.name
                if (n.endsWith(".opf", true) || n == "META-INF/container.xml") texts[n] = zip.readBytes()
                else if (held < 24_000_000 && Regex("\\.(jpe?g|png|webp|gif)$", RegexOption.IGNORE_CASE).containsMatchIn(n)) zip.readBytes().let { images[n] = it; held += it.size }
            }
        }
        val opf = texts.entries.firstOrNull { it.key.endsWith(".opf", true) } ?: return Triple(null, null, null)
        val base = opf.key.substringBeforeLast('/', "")
        var title: String? = null; var author: String? = null; var coverId: String? = null; var coverHref: String? = null
        val items = HashMap<String, String>()
        val x = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true); setInput(opf.value.inputStream(), null) }
        while (x.next() != XmlPullParser.END_DOCUMENT) if (x.eventType == XmlPullParser.START_TAG) when (x.name) {
            "title" -> if (title == null) title = x.nextText()
            "creator" -> if (author == null) author = x.nextText()
            "meta" -> if (x.getAttributeValue(null, "name") == "cover") coverId = x.getAttributeValue(null, "content")
            "item" -> { val href = x.getAttributeValue(null, "href").orEmpty(); items[x.getAttributeValue(null, "id").orEmpty()] = href; if (x.getAttributeValue(null, "properties")?.contains("cover-image") == true) coverHref = href }
        }
        val href = (coverHref ?: items[coverId])?.let { Uri.decode(it) }
        val path = href?.let { if (base.isEmpty()) it else "$base/$it" }
        return Triple(title, author, (images[path] ?: images.entries.firstOrNull { href != null && it.key.endsWith(href.substringAfterLast('/')) }?.value)?.let(::small))
    }

    private fun fb2(input: InputStream): Triple<String?, String?, Bitmap?> {
        val x = Xml.newPullParser().apply { setInput(input, null) }
        var title: String? = null; val names = ArrayList<String>()
        while (x.next() != XmlPullParser.END_DOCUMENT) {
            if (x.eventType == XmlPullParser.END_TAG && x.name == "title-info") break
            if (x.eventType == XmlPullParser.START_TAG) when (x.name) { "book-title" -> title = x.nextText(); "first-name", "last-name" -> names += x.nextText() }
        }
        return Triple(title, names.take(2).joinToString(" ").ifBlank { null }, null)
    }

    private fun tags(xml: ByteArray): Map<String, String> = buildMap {
        val x = Xml.newPullParser().apply { setInput(xml.inputStream(), null) }
        while (x.next() != XmlPullParser.END_DOCUMENT) if (x.eventType == XmlPullParser.START_TAG && x.name != "ComicInfo" && x.name != "Pages" && x.name != "Page") runCatching { put(x.name, x.nextText()) }
    }

    fun small(data: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        return BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = (maxOf(o.outWidth, o.outHeight) / 480).coerceAtLeast(1) })
    }
}
