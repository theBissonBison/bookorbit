package app.perigee.e2e

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Photos of a shelf, a cover and a printed page, given through the phone's photo picker. */
class ScannerTest : Base() {
    private val context get() = InstrumentationRegistry.getInstrumentation().context
    private fun photo(w: Int, h: Int, draw: (Canvas, Paint) -> Unit): android.net.Uri {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(Color.rgb(90, 60, 40)); draw(c, Paint(Paint.ANTI_ALIAS_FLAG))
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "test-${System.currentTimeMillis()}.jpg"); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg") })!!
        context.contentResolver.openOutputStream(uri)!!.use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }; return uri
    }
    /** The newest photo comes first in the picker. */
    private fun choose() { Phone.tap("Choose a photo"); Phone.need("Photos", 15.0); Thread.sleep(2500); val n = Phone.nodes().firstOrNull { it.label.startsWith("Photo taken") } ?: error("No photo in the picker: ${Phone.names()}"); Phone.shell("input tap ${n.box.centerX()} ${n.box.centerY()}"); (Phone.find("Done", 2.5) ?: Phone.find("Add", .5))?.let { Phone.shell("input tap ${it.box.centerX()} ${it.box.centerY()}") } }
    private fun scanner(mode: String) { tab("Search"); Phone.tap("Scan a book"); allowCamera(); Phone.need("Barcode", 10.0); Phone.tap(mode); Thread.sleep(800) }

    @Test fun shelf() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 33 && !Server.plain)
        val uri = photo(1500, 1100) { c, p -> listOf(Triple("HARBOUR LIGHTS", "Mara Ellison", Color.rgb(40, 70, 120)), Triple("DRACULA", "Bram Stoker", Color.rgb(120, 30, 30)), Triple("A BOOK NOBODY OWNS", "Someone Else", Color.rgb(150, 120, 40))).forEachIndexed { i, (t, a, col) -> c.save(); c.translate(90f + i * 320, 1000f); c.rotate(-90f); p.color = col; c.drawRect(0f, 0f, 900f, 190f, p); p.color = Color.WHITE; p.textSize = 66f; c.drawText(t, 40f, 85f, p); p.textSize = 42f; c.drawText(a, 40f, 150f, p); c.restore() } }
        try { scanner("Shelf"); choose(); Phone.need("in your library", 30.0); Phone.tap("All books"); Phone.need("Harbour Lights"); Phone.need("Dracula"); Phone.need("Request"); noTrouble() } finally { context.contentResolver.delete(uri, null, null) }
    }
    @Test fun cover() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 33 && !Server.plain)
        val uri = photo(1000, 1500) { c, p -> p.color = Color.rgb(240, 230, 210); c.drawRect(100f, 100f, 900f, 1400f, p); p.color = Color.BLACK; p.textSize = 110f; c.drawText("Night Trains", 170f, 420f, p); p.textSize = 60f; c.drawText("Iris Kovac", 170f, 1200f, p) }
        try { scanner("Cover"); choose(); Phone.need("Night Trains", 30.0); Phone.need("Open book"); noTrouble() } finally { context.contentResolver.delete(uri, null, null) }
    }
    @Test fun theCameraItself() { assumeTrue(!Server.plain); scanner("Cover"); eventually("The camera", 30) { Phone.all("shutter").firstOrNull()?.enabled == true }; Phone.tap("shutter"); eventually("An answer to the photo", 30) { Phone.has("Scan again") }; Phone.tap("Close"); Phone.need("Search") }
    @Test fun aPrintedPage() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 33)
        // The words of a page further on are read from the book itself, then shown to the camera as a photo.
        read("The Drowned Bell"); show(); Phone.tap("Next chapter"); Thread.sleep(1500); Phone.tap("Next chapter"); Thread.sleep(2000); val far = Regex("\\d+").find(page())!!.value.toInt(); hide(); Thread.sleep(500)
        val seen = Phone.picture().copy(Bitmap.Config.ARGB_8888, false); show(); Phone.tap("Previous chapter"); Thread.sleep(1200); Phone.tap("Previous chapter"); Thread.sleep(1500)
        val uri = photo(seen.width, seen.height) { c, _ -> c.drawBitmap(seen, 0f, 0f, null) }
        try { menu("Find page by photo"); allowCamera(); choose(); eventually("The page from the photo", 40) { Regex("\\d+").find(page())?.value?.toInt()?.let { kotlin.math.abs(it - far) <= 2 } == true || Phone.has("Return to p.") && Phone.has("Chapter") } } finally { context.contentResolver.delete(uri, null, null) }
    }
}
