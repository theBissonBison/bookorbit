package app.perigee.e2e

import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/**
 * How long a person waits. Everything is measured from outside, so different versions of the app can be compared: from the touch to the
 * moment a thing can be seen. The app talks through chaos.py, which makes the line as slow as a real one. Results go to the log as
 * `SPEED <line> <what> <milliseconds>`. Run with -e speed yes.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SpeedTest {
    private val given = InstrumentationRegistry.getArguments()
    private val times = (given.getString("times") ?: "5").toInt()

    private fun line(name: String) { when (name) { "home" -> Harm.chaos("far", "seconds" to .02, "rate" to 6_000_000); "away" -> Harm.chaos("far", "seconds" to .15, "rate" to 1_200_000); "dead" -> Harm.chaos("hang", "seconds" to 60, "spare" to "^$"); else -> Harm.chaos("pass") } }
    private fun note(line: String, what: String, ms: Long) { Log.i("SPEED", "$line $what $ms") }
    private fun until(what: String, seconds: Int = 60, look: () -> Boolean): Long { val from = SystemClock.uptimeMillis(); while (!look()) { check(SystemClock.uptimeMillis() - from < seconds * 1000) { "$what did not happen in $seconds s. On screen: ${Phone.names()}" }; Phone.congratulations(); Thread.sleep(15) }; return SystemClock.uptimeMillis() - from }
    private fun touch(n: Node) = Phone.tapFast(n.box.centerX(), n.box.centerY())
    private fun books() = Phone.nodes().count { n -> TITLES.any { it in n.text || it in n.label } }

    /** Stopped as Android stops it, then opened by its icon. The first number is Android's own: the first picture on screen. */
    private fun cold(line: String, what: String) {
        Phone.shell("am force-stop ${Phone.app}"); Thread.sleep(1200)
        val from = SystemClock.uptimeMillis()
        val said = Phone.shell("am start -W -n ${Phone.app}/app.perigee.MainActivity")
        Regex("TotalTime: (\\d+)").find(said)?.let { note(line, "$what, first picture", it.groupValues[1].toLong()) }
        try { until("Home with books", if (line == "dead") 20 else 60) { Phone.nodes().let { l -> l.any { "% complete" in it.text } && l.any { it.text == "Downloads" } } }; note(line, "$what, books on Home", SystemClock.uptimeMillis() - from) } catch (e: IllegalStateException) { if (line != "dead") throw e; note(line, "$what, books on Home (99999: not at all)", 99999) }
    }
    private fun leave() { repeat(4) { if (Phone.has("Close book") || Phone.has("Shrink player") || Phone.has("Back")) { Phone.back(); Thread.sleep(500) } } }
    private fun heard(title: String, share: Double) {
        val id = Server.id(title); val m = Server.get("/audiobooks/$id/manifest"); val a = m.getJSONArray("assets").getJSONObject(0); val was = runCatching { Server.get("/audiobooks/$id/playback-state").optInt("revision") }.getOrDefault(0)
        Server.send("PUT", "/audiobooks/$id/playback-state", JSONObject().put("assetId", a.getString("assetId")).put("positionMs", (a.getLong("durationMs") * share).toLong()).put("capturedAt", java.time.Instant.ofEpochSecond(Server.now()).toString()).put("operationId", java.util.UUID.randomUUID().toString()).put("manifestRevision", m.getString("revision")).put("baseRevision", was))
        Server.send("PATCH", "/books/$id/status", JSONObject().put("status", "reading"))
    }
    private fun place(title: String, percent: Double) { val f = Server.book(title).getJSONArray("files").list().first { it.optString("format") !in setOf("cover", "jpg") }.getInt("id"); Server.send("PUT", "/reading-progress", JSONObject().put("writes", JSONArray().put(JSONObject().put("fileId", f).put("percentage", percent)))); Server.send("PATCH", "/books/${Server.id(title)}/status", JSONObject().put("status", "reading")) }

    /** Someone who reads on other devices too, signs in on this phone and leaves it at Home for a moment. */
    @Test fun a_signIn() {
        Assume.assumeTrue(given.getString("speed") == "yes")
        for (b in COMICS + PDFS + EBOOKS.reversed()) place(b, 20.0); for (b in AUDIO.reversed()) heard(b, .4)
        line("home"); Phone.stop(); Phone.open(clear = true); Phone.need("Server address", 40.0); Phone.fill("books.example.com", Harm.address); Phone.enter(); Phone.fill("bok_…", Server.key)
        val from = SystemClock.uptimeMillis(); Phone.enter(); until("Home after signing in") { Phone.nodes().any { "% complete" in it.text } }; note("home", "signing in, books on Home", SystemClock.uptimeMillis() - from)
        repeat((given.getString("idle") ?: "25").toInt()) { Phone.congratulations(); Thread.sleep(1000) }
    }
    @Test fun b_opening() {
        Assume.assumeTrue(given.getString("speed") == "yes")
        for (l in listOf("home", "away")) { line(l); repeat(times) { cold(l, "opening the app") }; line(l); cold(l, "opening the app"); Thread.sleep(3000); note(l, "calls to the server in the first seconds", JSONObject(java.net.URL("${Harm.address}/__chaos").readText()).getJSONArray("seen").length().toLong()) }
        line("dead"); repeat(3) { cold("dead", "opening the app") }
    }
    @Test fun c_library() { Assume.assumeTrue(given.getString("speed") == "yes"); for (l in listOf("home", "away")) { line(l); repeat(3) { cold(l, "x"); Thread.sleep(800); val tab = Phone.nodes().last { it.text == "Library" }; val from = SystemClock.uptimeMillis(); touch(tab); until("Books in the library") { Phone.has("library-views") && books() >= 4 }; note(l, "Library, books", SystemClock.uptimeMillis() - from) } } }

    /** Books that were never opened on this phone, then the same ones again after a restart. */
    private fun read(l: String, title: String, what: String) {
        Base.openPage(title); Phone.need("book-title", 30.0); Thread.sleep(900); val n = Phone.find("Continue reading", 5.0) ?: Phone.need("Read")
        val from = SystemClock.uptimeMillis(); touch(n); until("The first page of $title") { Phone.nodes().any { it.id == "reader-page" || Regex("Page \\d+ of \\d+").matches(it.text) } }; note(l, what, SystemClock.uptimeMillis() - from); Thread.sleep(1500); Phone.back(); Thread.sleep(700); leave()
    }
    @Test fun d_booksNeverOpenedHere() { Assume.assumeTrue(given.getString("speed") == "yes"); line("away"); cold("away", "x"); Thread.sleep(2500); for (b in EBOOKS) read("away", b, "ebook, first time here"); for (b in PDFS) read("away", b, "PDF, first time here"); for (b in COMICS) read("away", b, "comic, first time here") }
    @Test fun e_booksOpenedBefore() { Assume.assumeTrue(given.getString("speed") == "yes"); for (l in listOf("home", "away")) { line(l); for (b in EBOOKS.take(2) + PDFS.take(1)) { cold(l, "x"); Thread.sleep(1500); read(l, b, if (b in PDFS) "PDF, again" else "ebook, again") } } }
    @Test fun f_audiobooks() {
        Assume.assumeTrue(given.getString("speed") == "yes"); line("away")
        for (again in listOf(false, true)) for (b in AUDIO) {
            cold("away", "x"); Thread.sleep(2500); Base.openPage(b); Phone.need("book-title", 30.0); Thread.sleep(900); val n = Phone.find("Continue listening", 5.0) ?: Phone.need("Listen"); val from = SystemClock.uptimeMillis(); touch(n)
            until("Sound from $b") { Phone.shell("dumpsys media_session").substringAfter(Phone.app, "").contains(Regex("state=PLAYING|state=3")) }; note("away", if (again) "audiobook, again" else "audiobook, first time here", SystemClock.uptimeMillis() - from)
            Thread.sleep(2500); Phone.find("Pause", 5.0)?.let(::touch); Thread.sleep(600); leave()
        }
    }
    @Test fun g_pagesOfBooks() { Assume.assumeTrue(given.getString("speed") == "yes"); line("away"); cold("away", "x"); Thread.sleep(2500); Phone.find("Close player", 2.0)?.let { touch(it); Thread.sleep(700) }; for (b in FRESH) { val n = Phone.reach(b); val from = SystemClock.uptimeMillis(); touch(n); until("The page of $b") { Phone.nodes().let { l -> l.any { it.id == "book-title" } && l.any { it.text == "PUBLISHED" } } }; note("away", "page of a book, first time here", SystemClock.uptimeMillis() - from); Thread.sleep(600); Phone.back(); Thread.sleep(700) } }

    private companion object {
        val EBOOKS = listOf("The Long Voyage", "Salt and Timber", "Harbour Lights")
        val PDFS = listOf("Coast Survey"); val COMICS = listOf("Deep Station"); val AUDIO = listOf("A Year at Sea", "The Quiet Harbour")
        val FRESH = listOf("Heron Road", "Heron Winter"); val TITLES = listOf("Road", "Winter", " and Ash", "Night", "Moon", "Atlas", "Harbour", "Bell", "Tides")
    }
}
