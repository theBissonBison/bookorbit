package app.perigee.e2e

import org.json.JSONArray
import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** The app opens at once, and what is opened next is there before it is asked for. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ReadyTest : Harm() {
    private val book = "Harbour Lights"; private val sound = "The Lighthouse Atlas"
    private fun fresh() { ready = false; calm() }
    private fun books() = Phone.nodes().any { "% complete" in it.text }
    private fun ebook(title: String) = Server.book(title).getJSONArray("files").list().first { it.optString("format") == "epub" }.getInt("id")

    @Test fun a_homeIsThereWithoutTheServer() {
        started(book, 30.0); fresh(); eventually("Home with books", 20) { books() }; Thread.sleep(2500)
        chaos("hang", "seconds" to 60, "spare" to "^$"); Phone.stop(); Phone.open(); eventually("Home with books although the server says nothing", 6) { books() }
        corner(1); Thread.sleep(1500); corner(0); check(books()) { "The books went away again" }
    }
    @Test fun b_theBookBeingReadIsOnThePhone() {
        started(book, 30.0); fresh(); val file = ebook(book); eventually("The book being fetched before anybody opens it", 40) { seen().any { "/books/files/$file/serve" in it } }; Thread.sleep(3000)
        chaos("reset", "spare" to "^$"); fromHome(book); tapRead(); eventually("The first page without a connection", 25) { number() != null }; check(number()!! > 1) { "It opened on page ${number()}, not where it was left" }
        chaos("pass"); Phone.back()
    }
    @Test fun c_theAudiobookGoesOnWithoutAConnection() {
        heard(sound); fresh(); val id = Server.id(sound); eventually("The sound being fetched", 40) { seen().any { "/audiobooks/$id/assets/" in it } }; Thread.sleep(5000)
        chaos("reset", "spare" to "^$"); fromHome(sound); (Phone.find("Continue listening", 3.0) ?: Phone.need("Listen")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }
        eventually("Sound without a connection", 20) { playing() }; Thread.sleep(3000); check(playing()) { "It stopped after a moment" }; chaos("pass"); Phone.tap("Pause"); Phone.tap("Shrink player")
    }
    /** The server is slow to say that somebody read on elsewhere. The book does not wait for that, and still ends up in the right place. */
    @Test fun d_readFurtherOnAnotherDevice() {
        started(book, 20.0); fresh(); val file = ebook(book); eventually("The book being fetched", 40) { seen().any { "/books/files/$file/serve" in it } }; Thread.sleep(3000)
        place(book, 80.0); Base.openPage(book); Thread.sleep(800); place(book, 85.0); chaos("slow", "seconds" to 4, "only" to "/reading-progress"); tapRead(); eventually("The first page", 4) { number() != null }
        eventually("The place from the other device", 15) { Phone.nodes().firstNotNullOfOrNull { Regex("(\\d+)%").find(it.text)?.groupValues?.get(1)?.toInt() }?.let { it in 75..95 } == true || number()!!.toDouble() / pages() > .7 }; chaos("pass"); Phone.back()
    }
    @Test fun e_onlyOverWifi() {
        started(book, 30.0); heard(sound); Phone.online(true); Phone.shell("svc wifi disable"); Thread.sleep(4000); ready = false; Phone.stop(); chaos("pass"); signIn(); Thread.sleep(14_000)
        try { val files = seen().filter { it.endsWith("/serve") || "/assets/" in it }; check(files.isEmpty()) { "Fetched over mobile data: $files" }; check(seen().any { "/books/" in it }) { "Nothing was asked for at all" } } finally { Phone.shell("svc wifi enable"); Thread.sleep(3000) }
    }
    @Test fun f_switchedOff() {
        corner(4); Phone.tap("Settings"); Phone.reach("Get books ready"); Phone.tap("Get books ready"); Phone.reach("kept for quick opening"); Phone.tap("Clear"); Thread.sleep(1500); started(book, 40.0)
        chaos("pass"); Phone.stop(); Phone.open(); Phone.need("Downloads", 30.0); Thread.sleep(12_000); val files = seen().filter { it.endsWith("/serve") || "/assets/" in it }; check(files.isEmpty()) { "Still fetched: $files" }
        corner(4); if (!Phone.has("Get books ready")) { soft("Settings"); Phone.reach("Get books ready") }; Phone.tap("Get books ready"); Phone.back()
    }
    @Test fun g_wiktionaryAndWikipedia() {
        Server.reset("The Drowned Bell"); Base.read("The Drowned Bell"); Base.hide(); val s = Phone.size(); Phone.swipe(s.x / 2, s.y / 2, s.x / 2, s.y / 2, 850); Phone.tap("Look up"); Phone.need("Added to your vocabulary", 20.0)
        Phone.tap("Wiktionary"); eventually("An answer from Wiktionary", 25) { Phone.has("From Wiktionary") || Phone.has("Nothing found") || run { Phone.down(); false } }; Base.noTrouble()
        Phone.tap("Wikipedia"); eventually("An answer from Wikipedia", 25) { Phone.has("Read on Wikipedia") || Phone.has("Nothing found") || run { Phone.down(); false } }; Base.noTrouble(); Phone.save("lookup-wikipedia")
    }

    /** Another person signs in on the same phone. Nothing of the first one may be left, not even for a moment. */
    @Test fun h_nothingIsLeftForTheNextAccount() {
        val other = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("readerKey"); org.junit.Assume.assumeTrue(other != null); started(book, 30.0); fresh(); eventually("Home with books", 20) { books() }; Thread.sleep(6000)
        corner(4); Phone.tap("Robin"); Phone.reach("Sign out"); Phone.tap("Sign out"); Phone.need("Sign out?"); Thread.sleep(700); Phone.tap("Sign out"); Phone.need("Server address", 20.0)
        if (Phone.app.endsWith(".debug")) { val left = Phone.shell("run-as ${Phone.app} find cache/reading cache/sound cache/pages cache/covers -type f -size +1k").lines().filter { it.startsWith("cache/") && "journal" !in it }; check(left.isEmpty()) { "Files of the first account are still there: $left" } }
        Phone.fill("books.example.com", address); Phone.enter(); Phone.fill("bok_…", other!!); Phone.enter(); val until = System.currentTimeMillis() + 12_000; var sam = false
        while (System.currentTimeMillis() < until) { val l = Phone.nodes(); check(l.none { "Robin" in it.text } && l.none { "30% complete" in it.text }) { "The first account shows: ${Phone.names()}" }; if (l.any { ", Sam" in it.text }) sam = true; Phone.congratulations() }
        Phone.shell("pm clear ${Phone.app}"); ready = false; check(sam) { "Sam did not get in" }
    }

    companion object {
        fun place(title: String, percent: Double) { val f = Server.book(title).getJSONArray("files").list().first { it.optString("format") in setOf("epub", "pdf", "cbz") }.getInt("id"); Server.send("PUT", "/reading-progress", JSONObject().put("writes", JSONArray().put(JSONObject().put("fileId", f).put("percentage", percent)))) }
        /** Somebody is in the middle of this book, on another device. */
        fun started(title: String, percent: Double) { Server.reset(title); place(title, percent); Server.send("PATCH", "/books/${Server.id(title)}/status", JSONObject().put("status", "reading")) }
        fun heard(title: String) {
            val id = Server.id(title); val m = Server.get("/audiobooks/$id/manifest"); val a = m.getJSONArray("assets").getJSONObject(0); val was = runCatching { Server.get("/audiobooks/$id/playback-state").optInt("revision") }.getOrDefault(0)
            Server.send("PUT", "/audiobooks/$id/playback-state", JSONObject().put("assetId", a.getString("assetId")).put("positionMs", (a.getLong("durationMs") * .3).toLong()).put("capturedAt", java.time.Instant.ofEpochSecond(Server.now()).toString()).put("operationId", java.util.UUID.randomUUID().toString()).put("manifestRevision", m.getString("revision")).put("baseRevision", was))
            Server.send("PATCH", "/books/$id/status", JSONObject().put("status", "reading"))
        }
        fun seen(): List<String> = JSONObject(java.net.URL("$address/__chaos").readText()).getJSONArray("seen").let { a -> List(a.length()) { a.getString(it) } }
        private val shown get() = Phone.nodes().firstNotNullOfOrNull { Regex("Page (\\d+) of (\\d+)").matchEntire(it.text) }
        fun number(): Int? = shown?.groupValues?.get(1)?.toInt()
        fun pages(): Int = shown?.groupValues?.get(2)?.toInt() ?: 1
        fun tapRead() { (Phone.find("Continue reading", 3.0) ?: Phone.need("Read")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) } }
        /** Without the server there is no search, but the cover is on Home. */
        fun fromHome(title: String) { corner(0); Thread.sleep(500); Phone.up(); val n = eventually("$title on Home", 20) { Phone.nodes().firstOrNull { it.label == title && it.box.centerY() in (Phone.size().y / 2)..(Phone.size().y * .84).toInt() } ?: run { Phone.down(.2); null } }; Phone.tapAt(n.box.centerX(), n.box.centerY()); Phone.need("book-title", 20.0) }
        fun open(title: String) { Base.openPage(title); tapRead() }
        fun playing() = Phone.shell("dumpsys media_session").substringAfter(Phone.app, "").contains(Regex("state=PLAYING|state=3"))
        fun signIn() { Phone.open(clear = true); Phone.need("Server address", 40.0); Phone.fill("books.example.com", address); Phone.enter(); Phone.fill("bok_…", Server.key); Phone.enter(); Phone.need("Downloads", 30.0); ready = true }
    }
}
