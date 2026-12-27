package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Every book file arrives damaged, empty, endless or malicious. The app says so, or shows what it can, and closes properly. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BreakFilesTest : Harm() {
    /** Forgets kept copies, so that the damaged one is fetched. */
    private fun forget() { Phone.stop(); Phone.shell("run-as ${Phone.app} rm -rf cache/reading cache/image_cache cache/narration"); Phone.open(); Phone.need("Downloads", 40.0) }
    private fun open(title: String, file: String, listen: Boolean = false) {
        Server.reset(title); forget(); Base.openPage(title); chaos("file", "file" to "$damaged/$file")
        survives(file) {
            val n = (if (listen) Phone.find("Listen", 4.0) else Phone.find("Continue reading", .6) ?: Phone.find("Read", 4.0)) ?: error("No button to open $title: ${Phone.names()}"); Phone.tapAt(n.box.centerX(), n.box.centerY()); Thread.sleep(3500)
            val s = Phone.size(); repeat(4) { Phone.tapAt((s.x * .93).toInt(), s.y / 2); Thread.sleep(450) }; Phone.tapAt(s.x / 2, (s.y * .46).toInt()); Thread.sleep(500); soft("Reading options", .3); Thread.sleep(300)
        }
        // Whatever it shows, there is a way out.
        eventually("Leaving $file", 45) { if (Phone.has("Downloads") && !Phone.has("Close book")) true else { soft("Close options", .1); soft("Close book", .2) || soft("Shrink player", .1) || run { Phone.back(); true }; Thread.sleep(900); false } }
        crash()?.let { throw AssertionError("$file crashed the app:\n$it") }; chaos("pass")
        // The book itself is fine, so it opens again without help once the good file can be had.
        if (!listen) { Base.openPage(title); (Phone.find("Continue reading", .6) ?: Phone.need("Read")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; eventually("$title opening after $file was replaced by the real one", 40) { soft("Try again", .2); Phone.nodes().any { Regex("Page \\d+ of \\d+").matches(it.text) } } }
    }
    private fun epubs(vararg f: String) = f.forEach { open("Pine Road", "$it.epub") }

    @Test fun a_brokenArchives() = epubs("zero", "noise", "half", "text", "bitrot")
    @Test fun b_brokenBooks() = epubs("no-container", "missing-opf", "empty-opf", "no-spine", "spine-of-ghosts")
    @Test fun c_brokenChapters() = epubs("bad-xml", "empty-chapter", "blank-chapter", "loop-toc", "deep")
    @Test fun d_endlessChapters() = epubs("huge-chapter", "one-long-word", "many-chapters", "many-pictures")
    @Test fun e_maliciousBooks() = epubs("scripts", "outside", "climber", "title-bomb")
    /** One script in it never ends and another removes the page. The text shows, so neither ran. */
    @Test fun e_scriptsInBooksNeverRun() {
        Server.reset("Pine Road"); forget(); Base.openPage("Pine Road"); chaos("file", "file" to "$damaged/scripts.epub"); (Phone.find("Continue reading", .6) ?: Phone.need("Read")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }
        eventually("The text of a book with scripts in it", 30) { Phone.nodes().any { Regex("Page \\d+ of \\d+").matches(it.text) } }; val s = Phone.size(); val at = Phone.nodes().first { it.text.startsWith("Page ") }.text; Phone.tapAt((s.x * .93).toInt(), s.y / 2); eventually("Turning a page in it", 8) { Phone.nodes().any { it.text.startsWith("Page ") && it.text != at } }
    }
    @Test fun f_wildLooks() = epubs("wild-css", "rtl", "emoji")
    @Test fun g_aZipBomb() = epubs("bomb")
    @Test fun h_brokenPdfs() = listOf("zero", "half", "noise", "no-pages", "loop").forEach { open("Field Notes on Tides", "$it.pdf") }
    @Test fun i_oddPdfs() = listOf("giant-page", "flat-page", "many-pages").forEach { open("Field Notes on Tides", "$it.pdf") }
    @Test fun j_brokenComics() = listOf("zero", "half", "no-pictures", "lies").forEach { open("Moon Patrol 1", "$it.cbz") }
    @Test fun k_oddComics() = listOf("giant-claim", "long-strip", "odd-names").forEach { open("Moon Patrol 1", "$it.cbz") }
    @Test fun l_brokenSound() = listOf("zero.m4b", "noise.m4b", "noise.mp3").forEach { open("Night Trains", it, listen = true) }

    /** Damaged files shared from another app. The review reads their title and cover on the phone. */
    @Test fun m_uploadingRubbish() {
        val files = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.contentResolver; val made = ArrayList<android.net.Uri>()
        fun give(name: String, type: String, data: ByteArray) { val u = files.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply { put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name); put(android.provider.MediaStore.Downloads.MIME_TYPE, type) })!!; files.openOutputStream(u)!!.use { it.write(data) }; made += u }
        val dice = java.util.Random(3); val noise = { n: Int -> ByteArray(n).also(dice::nextBytes) }; val t = System.currentTimeMillis() % 10000
        try {
            give("a$t.epub", "application/epub+zip", ByteArray(0)); give("b$t.epub", "application/epub+zip", noise(5000)); give("c$t.pdf", "application/pdf", "%PDF-1.4 nothing".toByteArray()); give("d$t.cbz", "application/x-cbz", noise(900)); give("e$t.m4b", "audio/mp4", noise(4000)); give("f$t.epub", "application/epub+zip", "PK\u0003\u0004".toByteArray() + noise(3000)); give("${"long".repeat(50)}$t.epub", "application/epub+zip", noise(10))
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context
            survives("Seven broken files shared at once") {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).setClassName(Phone.app, "app.perigee.MainActivity").setType("application/octet-stream").putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, made).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK).apply { clipData = android.content.ClipData.newRawUri(null, made[0]).also { c -> made.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } } })
                Phone.need("Upload", 25.0); Thread.sleep(2500); Phone.down(); Phone.up()
            }
            // The swipe down may have closed the list already.
            soft("Close", 1.0); Phone.need("Downloads", 10.0)
        } finally { made.forEach { files.delete(it, null, null) } }
    }
    /** The saved copy of a book is damaged or gone behind the app's back. */
    @Test fun n_aStoredBookGoesBad() {
        val book = "Harbour Lights"; Server.reset(book); Base.openPage(book); if (!Phone.has("Downloaded")) { Phone.tap("Download"); soft("Download now", 2.5) }; Phone.need("Downloaded", 40.0)
        for (harm in listOf("head -c 900 /dev/urandom > \$f", ": > \$f", "rm \$f")) {
            // The copy before this one was spoiled as well, and is fetched again beside the reading.
            eventually("A whole copy", 40) { Phone.inside("find files -name '*.epub' -size +1k").endsWith(".epub") }
            Phone.spoil("files -name '*.epub'", harm); Phone.stop(); Phone.open(); Phone.need("Downloads", 30.0); Base.openPage(book)
            survives("A stored file after '$harm'") { (Phone.find("Continue reading", .6) ?: Phone.need("Read")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; Thread.sleep(4000) }
            eventually("Reading $book although its stored copy was spoiled by '$harm'", 40) { soft("Try again", .2); Phone.nodes().any { Regex("Page \\d+ of \\d+").matches(it.text) } }
        }
    }
    /** The same for an audiobook. The noise is as long as the book was, so only playing it shows the damage. The battery dying right after a download leaves an empty file. */
    @Test fun o_aStoredAudiobookGoesBad() {
        val book = "Night Trains"; val whole = "find files -name '*.m4b' -size +100k -exec head -c 8 {} +"; val noise = "s=\$(stat -c %s \$f); head -c \$s /dev/urandom > \$f"
        Server.reset(book); Base.openPage(book); if (!Phone.has("Downloaded")) { Phone.tap("Download"); soft("Download now", 2.5) }; Phone.need("Downloaded", 40.0)
        fun again(harm: String) { eventually("A whole copy before '$harm'", 60) { "ftyp" in Phone.inside(whole) }; Phone.spoil("files -name '*.m4b'", harm); Phone.stop(); Server.reset(book) }
        for (harm in listOf(noise, ": > \$f", "head -c 90000 \$f > \$f.x; mv \$f.x \$f", "rm \$f")) {
            again(harm); Phone.open(); Phone.need("Downloads", 30.0); Base.openPage(book); Base.sound(); eventually("Sound of $book although its stored copy was spoiled by '$harm'", 25) { ReadyTest.playing() }; Phone.shell("input keyevent 127"); Phone.tap("Shrink player"); Thread.sleep(1500)
        }
        // Without a connection there is nothing to compare it with. The app says what is wrong and mends it later.
        again(noise); Phone.open(); Phone.need("Downloads", 30.0); Phone.online(false)
        try { Base.openPage(book); Base.sound(); Phone.need("The download of this book is damaged", 20.0) } finally { Phone.online(true) }
        Phone.tap("Shrink player"); Phone.stop(); Phone.open(); Phone.need("Downloads", 30.0); Base.openPage(book); Base.sound(); eventually("Sound once there is a connection", 25) { ReadyTest.playing() }; eventually("A whole copy in the end", 60) { "ftyp" in Phone.inside(whole) }; Phone.shell("input keyevent 127")
    }
}
