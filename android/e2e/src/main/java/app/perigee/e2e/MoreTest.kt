package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** The functions between the pages: menus on covers, choosing several books, queues, timers and personal notes. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MoreTest : Base() {
    private fun playing() = Phone.shell("dumpsys media_session").substringAfter(Phone.app, "").contains(Regex("state=PLAYING|state=3"))
    private fun unread(vararg t: String) = Server.send("POST", "/books/bulk-set-status", JSONObject("""{"bookIds":[${t.joinToString { Server.id(it).toString() }}],"status":"unread"}"""))

    @Test fun a_longPressMenu() {
        unread("Marble Road"); allBooks(); Phone.tap("Search here"); Phone.type("Marble"); Phone.enter(); Thread.sleep(1200); Phone.hold("Marble Road"); for (x in listOf("Save offline", "Manage collections", "Set status", "Select")) Phone.need(x)
        Thread.sleep(300); Phone.tap("Set status"); Thread.sleep(300); Phone.tap("Skimmed"); eventually("The status on the server") { Server.status("Marble Road") == "skimmed" }; unread("Marble Road")
    }
    @Test fun b_severalBooksAtOnce() {
        val two = listOf("Nettle Road", "Opal Road"); unread(*two.toTypedArray()); allBooks(); Phone.tap("Search here"); Phone.type("Road"); Phone.enter(); Thread.sleep(1500); Phone.tap("More"); Thread.sleep(300); Phone.tap("Select books")
        for (t in two) { repeat(5) { Phone.up() }; Phone.reach(t); Phone.tap(t) }; Phone.need("2 selected"); Phone.tap("Status"); Thread.sleep(400); Phone.tap("Want to read"); eventually("Both on the server") { two.all { Server.status(it) == "want_to_read" } }; unread(*two.toTypedArray())
    }
    @Test fun c_sortAndList() {
        allBooks(); Phone.tap("library-view"); Thread.sleep(600); Phone.tap("List"); Thread.sleep(400); Phone.tap("Ascending"); Phone.tap("Title"); Phone.tap("Done"); Thread.sleep(1200); noTrouble()
        fun first(dir: String) = Server.send("POST", "/books/query", """{"sort":[{"field":"title","dir":"$dir"}],"pagination":{"page":0,"size":1}}""").let { JSONObject(it).getJSONArray("items").getJSONObject(0).getString("title") }
        Phone.need(first("asc"), 8.0)
        // Another order starts at the top, from wherever the list stands.
        repeat(3) { Phone.down() }; Phone.tap("library-view"); Thread.sleep(600); Phone.tap("Descending"); Phone.tap("Done"); Phone.need(first("desc"), 8.0); noTrouble()
        // A book opened from the middle of the list leaves the list where it was.
        repeat(2) { Phone.down() }; Thread.sleep(1200); val was = Phone.names(); val s = Phone.size(); Phone.tapAt(s.x / 2, s.y / 2); Phone.need("Book menu"); Thread.sleep(1500); Phone.back(); eventually("The same place in the list", 8) { Phone.names() == was }
        Phone.tap("library-view"); Thread.sleep(600); Phone.tap("Covers"); Thread.sleep(500); Phone.tap("Descending"); Phone.reach("Date added"); Phone.tap("Date added"); Phone.tap("Done"); Thread.sleep(900); noTrouble()
    }
    @Test fun d_upNextPlaysAfterwards() {
        openPage("Night Trains"); Base.sound(); Phone.need("player-time", 20.0); Phone.tap("Shrink player"); openPage("The Lighthouse Atlas"); Phone.tap("Book menu"); Thread.sleep(300); Phone.tap("Add to Up Next"); Thread.sleep(700)
        val mini = Phone.all("mini-player").first().box; Phone.tapAt(Phone.size().x / 3, mini.centerY()); Phone.need("player-time"); Phone.tap("Player menu"); Thread.sleep(300); Phone.tap("Up Next"); Phone.need("The Lighthouse Atlas"); Phone.tap("Done"); Thread.sleep(500)
        Phone.tap("Chapters"); Phone.tap("Chapter 4"); Phone.gone("Search chapters"); val s = Phone.need("Place in the chapter").box; Phone.tapAt(s.right - 6, s.centerY()); eventually("The next book from the queue", 40) { Phone.has("The Lighthouse Atlas") && playing() }; Phone.tap("Pause")
    }
    @Test fun e_theSleepTimerStopsAtTheEndOfTheChapter() {
        openPage("The Lighthouse Atlas"); Base.sound(); Phone.need("player-time", 20.0); Phone.tap("Chapters"); Phone.tap("Chapter 6"); Phone.gone("Search chapters"); eventually("Sound") { playing() }; Phone.tap("Sleep timer"); Phone.tap("End of chapter"); Phone.gone("Duration")
        eventually("Silence at the end of the chapter", 60) { !playing() }; check(Phone.need("player-chapter").text in listOf("Chapter 6", "Chapter 7")) { "Stopped at ${Phone.need("player-chapter").text}" }
    }
    @Test fun f_privateReview() {
        val text = "Read by the fire ${System.currentTimeMillis() % 1000}"; openPage("Pine Road"); Phone.tap("Book menu"); Thread.sleep(300); Phone.tap("My review"); Thread.sleep(500); Phone.tap("What did you think?"); Phone.type(text); Phone.tap("Save")
        eventually("The note on the server") { Server.book("Pine Road").optString("personalNote") == text }; Server.call("PATCH", "/books/${Server.id("Pine Road")}/personal-note", JSONObject().put("note", JSONObject.NULL))
    }
    @Test fun g_aSessionAddedByHand() {
        Server.reset("Quartz Road"); openPage("Quartz Road"); if (Phone.find("Timeline", 1.0) == null) { Phone.tap("Read"); Phone.need("Close book", 30.0); Thread.sleep(1500); contents("Timeline") } else Phone.tap("Timeline"); noTrouble()
    }
    @Test fun h_wordsLookedUpAreKept() {
        Server.reset("The Drowned Bell"); read("The Drowned Bell"); hide(); val s = Phone.size(); Phone.swipe(s.x / 2, (s.y * .5).toInt(), s.x / 2, (s.y * .5).toInt(), 850); Phone.tap("Look up"); Phone.need("Dictionary", 10.0); Phone.need("Mine"); Phone.need("Wikipedia"); Phone.need("Wiktionary"); Thread.sleep(500); if (Phone.exactly("On your word wall")) { Phone.tap("On your word wall"); Phone.gone("On your word wall") }; Phone.tap("Word wall"); Phone.need("On your word wall", 20.0); noTrouble()
        Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Word wall"); Phone.tap("Word wall"); Thread.sleep(1200); noTrouble(); check(!Phone.has("No words yet")) { "The word was not kept" }
    }
    @Test fun i_booksOpenedAreSaved() {
        val book = "River Road"; val other = "Amber Road"
        fun stored(title: String): Boolean { home(); openPage(title); Thread.sleep(700); return Phone.has("Downloaded") }
        fun look(title: String) { read(title); Thread.sleep(6000); show(); Phone.tap("Close book") }
        fun switch() { home(); tab("You"); Phone.find("Settings", 2.0); if (!Phone.has("Personalisation")) { Phone.reach("Settings"); Phone.tap("Settings") }; Phone.reach("Download books when opened"); Phone.tap("Download books when opened"); Phone.up() }
        if (stored(book)) removeDownload(); Phone.tap("Download"); Phone.need("Downloaded", 30.0); removeDownload()
        look(book); check(!stored(book)) { "A download that was removed by hand came back" }; Phone.tap("Download"); Phone.need("Downloaded", 30.0)
        if (stored(other)) removeDownload()
        switch(); look(other); check(!stored(other)) { "It was saved although that is switched off" }; switch()
    }
    @Test fun j_theHomeScreenIcons() { val s = Phone.shell("dumpsys shortcut").substringAfter("Package: ${Phone.app} ", "").substringBefore("Package: "); check(s.contains("ShortcutInfo")) { "No launcher shortcuts were made" } }
    @Test fun k_theWidgetIsOffered() = check(Phone.shell("dumpsys appwidget").contains(Phone.app)) { "The widget is not known to the phone" }
    @Test fun l_shakingAndSideways() { for (t in listOf("Library", "Search", "Downloads", "You", "Home")) { Phone.turn(true); tab(t); Thread.sleep(700); noTrouble() }; Phone.turn(false) }
    @Test fun m_aDictionaryOfOnesOwn() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 29)
        Server.reset("The Drowned Bell"); read("The Drowned Bell"); hide(); val s = Phone.size(); var spot = .5
        // A finger may land on a full stop. Then it tries a line further down.
        while (true) { Phone.swipe(s.x / 2, (s.y * spot).toInt(), s.x / 2, (s.y * spot).toInt(), 850); Phone.tap("Look up"); Phone.need("Your dictionaries", 10.0); Thread.sleep(900); if (Phone.nodes().none { Regex("^\\P{L}+$").matches(it.text) && it.box.centerX() in (s.x * .4).toInt()..(s.x * .6).toInt() }) break; Phone.tap("Done"); Thread.sleep(700); spot += .035; check(spot < .7) { "No word to look up" } }
        // The pronunciation may stand below the word.
        val word = eventually("The word at the top of the sheet") { Phone.nodes().filter { it.box.top < s.y * .25 && it.box.centerX() in (s.x * .3).toInt()..(s.x * .7).toInt() }.firstNotNullOfOrNull { Regex("^\\p{L}[\\p{L}'’-]*(?=$|[\\s,])").find(it.text)?.value?.takeIf { w -> w != "Chapter" } } }
        // A StarDict dictionary with three words, packed the way they are offered for download.
        val words = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER).apply { put("aardvark", "An animal."); put(word, "Meaning of $word in a dictionary of my own."); put("zebra", "A striped animal.") }
        val data = java.io.ByteArrayOutputStream(); val index = java.io.ByteArrayOutputStream(); val number = java.io.DataOutputStream(index)
        for ((w, m) in words) { index.write(w.toByteArray()); index.write(0); number.writeInt(data.size()); number.writeInt(m.toByteArray().size); data.write(m.toByteArray()) }
        val zip = java.io.ByteArrayOutputStream(); java.util.zip.ZipOutputStream(zip).use { z -> for ((n, b) in listOf("own.ifo" to "StarDict's dict ifo file\nversion=2.4.2\nwordcount=3\nidxfilesize=${index.size()}\nbookname=My own words\nsametypesequence=m\n".toByteArray(), "own.idx" to index.toByteArray(), "own.dict" to data.toByteArray())) { z.putNextEntry(java.util.zip.ZipEntry("own/$n")); z.write(b); z.closeEntry() } }
        val files = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.contentResolver; val name = "own-${System.currentTimeMillis() % 100000}.zip"
        val uri = files.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply { put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name); put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/zip") })!!; files.openOutputStream(uri)!!.use { it.write(zip.toByteArray()) }
        try {
            Phone.tap("Your dictionaries"); Phone.tap("Add a dictionary"); Thread.sleep(2500); if (!Phone.has(name)) { Phone.tap("Show roots"); Thread.sleep(700); val d = Phone.need("Downloads").box; Phone.shell("input tap ${d.centerX()} ${d.centerY()}"); Thread.sleep(1500) }
            val f = Phone.need(name, 8.0).box; Phone.shell("input tap ${f.centerX()} ${f.centerY() - 20}"); Phone.need("My own words", 20.0); Phone.back(); Phone.tap("Mine"); Phone.need("Meaning of $word", 10.0)
        } finally { files.delete(uri, null, null) }
    }
}
