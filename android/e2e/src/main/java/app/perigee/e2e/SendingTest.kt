package app.perigee.e2e

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Books going to the server: uploads from another app, and requests. */
class SendingTest : Base() {
    private val context get() = InstrumentationRegistry.getInstrumentation().context

    /** A small but complete EPUB with a name no other book has. */
    private fun epub(title: String): ByteArray = java.io.ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z ->
            val type = "application/epub+zip".toByteArray(); z.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = type.size.toLong(); compressedSize = size; crc = CRC32().apply { update(type) }.value }); z.write(type); z.closeEntry()
            fun put(n: String, t: String) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="b.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("b.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">test-$title</dc:identifier><dc:title>$title</dc:title><dc:creator>Test Writer</dc:creator><dc:language>en</dc:language></metadata><manifest><item id="n" href="n.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c"/></spine></package>""")
            put("n.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>n</title></head><body><nav epub:type="toc"><ol><li><a href="c.xhtml">One</a></li></ol></nav></body></html>""")
            put("c.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>c</title></head><body><h1>One</h1><p>${"It was a quiet evening. ".repeat(120)}</p></body></html>""")
        }
    }.toByteArray()

    @Test fun uploadSharedFromAnotherApp() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 29)
        val title = "Shared ${System.currentTimeMillis() % 1000000}"
        val uri: Uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, "$title.epub"); put(MediaStore.Downloads.MIME_TYPE, "application/epub+zip") })!!
        context.contentResolver.openOutputStream(uri)!!.use { it.write(epub(title)) }
        context.startActivity(Intent(Intent.ACTION_SEND).setClassName(Phone.app, "app.perigee.MainActivity").setType("application/epub+zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK).apply { clipData = android.content.ClipData.newRawUri(null, uri) })
        Phone.need("Test Writer", 20.0); Phone.tap("Upload 1 book"); Phone.find("Upload actions", 6.0)?.let { if (Phone.has("Waiting for Wi-Fi")) { Phone.tap("Upload actions"); Phone.tap("Send now") } }
        eventually("The book on the server", 45) { Server.find(title) }; Phone.need("Added to", 20.0)
        Server.call("DELETE", "/books", JSONObject("""{"bookIds":[${Server.id(title)}]}""")); context.contentResolver.delete(uri, null, null)
    }
    @Test fun requestFromSearchToLibrary() {
        assumeTrue(!Server.plain)
        val name = "The Salt Road"; Server.get("/book-requests").getJSONArray("items").list().filter { it.optString("title") == name }.forEach { Server.call("POST", "/book-requests/${it.getInt("id")}/cancel", JSONObject("""{"deleteFiles":true}""")); Server.call("DELETE", "/admin/book-requests/${it.getInt("id")}?deleteFiles=true") }
        tab("More"); Phone.reach("Book requests"); Phone.tap("Book requests"); Phone.tap("Title"); Phone.type(name); Phone.tap("Author (optional)"); Phone.type("Mara Ellison"); Phone.back(); Thread.sleep(500); Phone.tap("Audiobook")
        Phone.tap("Search"); Phone.reach("Ask for"); Phone.tap("Ask for"); Phone.tap("Default"); Phone.tap("Books"); Phone.reach("Fulfil this request myself"); Phone.tap("Fulfil this request myself"); Phone.tap("Send"); 
        Phone.need("Releases", 30.0); Phone.need("BEST MATCH", 30.0); Phone.tap("Mara Ellison - The Salt Road"); Phone.tap("Download"); Phone.need("Request", 20.0)
        eventually("The download on the server", 60) { Server.get("/book-requests").getJSONArray("items").list().firstOrNull { it.optString("title") == name }?.optString("status")?.takeIf { it in setOf("importing", "needs_review", "available") } }
    }
}
