package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** What the owner asked for on December 28, 2026: one book for all recordings of it, a choice that is remembered, and pages in new places. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VersionsTest : Base() {
    private val title = "Cold Causeway"; private val jonah = title; private val selma = "$title (Selma Ward)"; private val cast = "$title - A Full-Cast Dramatisation"
    private val all = listOf(jonah, selma, cast)
    private fun ids() = all.map { Server.id(it) }
    /** The books the server links with this one. */
    private fun linked(name: String): Set<Int> = Server.book(name).optJSONArray("linkedBooks")?.list().orEmpty().map { it.getInt("bookId") }.toSet()
    private fun heard(name: String): Double = runCatching { Server.get("/audiobooks/${Server.id(name)}/playback-state").optDouble("percentage", 0.0) }.getOrDefault(0.0)
    /** As if nobody had ever linked, chosen or heard any of them, on a phone that never saw them. */
    private fun anew(link: Boolean) {
        // A new phone would remember which version was chosen.
        Phone.stop(); if (!Server.plain) Server.send("PATCH", "/app-data", JSONObject().put("entries", org.json.JSONArray(listOf("pref:versions", "pref:versionsApart").map { JSONObject().put("key", it).put("value", JSONObject.NULL).put("at", System.currentTimeMillis()) })))
        Phone.stop(); for (i in ids()) Server.call("DELETE", "/books/$i/link"); all.forEach(Server::reset); check(linked(jonah).isEmpty()) { "The server still links them" }
        if (link) Server.send("POST", "/books/links", JSONObject().put("bookIds", org.json.JSONArray(ids()))); Phone.open(clear = true); home()
    }
    private fun together() = eventually("The three recordings becoming one book on the server", 90) { linked(jonah).size == 2 }
    private fun known() = eventually("The phone knowing the versions", 90) { openPage(title); Phone.find("3 versions", 6.0) != null }
    private fun version(label: String) { Phone.tap("version"); Phone.need("Versions", 8.0); Phone.need(label, 15.0); Thread.sleep(500); Phone.tap(label); check(Phone.gone("Versions", 6.0)) { "The list stays open" } }
    private fun row(label: String) = eventually("The page of the version '$label'", 15) { Phone.all("version").firstOrNull { it.id == "version" }?.let { r -> Phone.nodes().any { it.text == label && r.box.contains(it.box) } } }
    private fun quiet() { Phone.find("Pause", 3.0)?.let { Phone.tap("Pause") }; Phone.tap("Shrink player"); Thread.sleep(600) }

    @Test fun a_threeRecordingsBecomeOneBook() {
        anew(link = false); together(); check(linked(selma).size == 2 && linked(cast).size == 2)
        eventually("One entry in the library", 40) { allBooks(); Phone.tap("Audiobooks"); Thread.sleep(2000); Phone.nodes().filter { it.text.startsWith(title) }.let { l -> l.isNotEmpty() && l.all { it.text == title } && l.size <= 2 } }; Phone.save("versions-library")
    }
    @Test fun b_itAsksOnceAndRemembers() {
        anew(link = true); known(); Base.sound(); Phone.need("Which version?", 15.0); for (l in listOf("Read by Jonah Reed", "Read by Selma Ward", "A Full-Cast Dramatisation")) Phone.need(l, 10.0); Phone.save("versions-which"); noTrouble()
        Phone.tap("Read by Selma Ward"); Phone.need("player-time", 25.0); Phone.need("Narrated by Selma Ward", 10.0); eventually("Sound") { ReadyTest.playing() }; Thread.sleep(6000); quiet(); eventually("The place on the server", 20) { heard(selma) > 0 }; check(heard(jonah) == 0.0 && heard(cast) == 0.0) { "Another version was heard" }
        row("Read by Selma Ward"); Base.sound(); Phone.need("player-time", 20.0); check(!Phone.has("Which version?")) { "It asks again" }; quiet()
        Phone.stop(); Phone.open(); home(); openPage(title); row("Read by Selma Ward"); check(Phone.has("Resume") || Phone.has("Continue listening")) { "The place is lost: ${Phone.names()}" }; noTrouble()
    }
    @Test fun c_anotherVersionUntilTheNextChange() {
        anew(link = true); known(); version("Read by Selma Ward"); row("Read by Selma Ward"); Base.sound(); Phone.need("Narrated by Selma Ward", 25.0); Thread.sleep(6000); quiet(); eventually("The place on the server", 20) { heard(selma) > 0 }
        version("Read by Jonah Reed"); row("Read by Jonah Reed"); check(!Phone.has("Resume") && !Phone.has("Continue listening")) { "Each version has a place of its own" }; check(Phone.all("mini-player").isEmpty()) { "The version before still waits in the small player" }
        tab("Home"); Thread.sleep(600); openPage(title); row("Read by Jonah Reed"); Base.sound(); Phone.need("Narrated by Jonah Reed", 25.0); Thread.sleep(3000); Phone.tap("Player menu"); Phone.tap("Change version"); Phone.need("heard", 15.0); Thread.sleep(500); Phone.tap("Read by Selma Ward"); Phone.need("Narrated by Selma Ward", 25.0); quiet()
        // The lists and the car know one book, the chosen one.
        eventually("One entry in the car", 40) { var n = 0; drive { car -> n = car.list("all").count { it.title.startsWith(title) } }; n == 1 }; noTrouble()
    }
    @Test fun d_oneIsTakenOutAndPutBack() {
        anew(link = true); known(); Phone.tap("version"); Phone.need("Read by Jonah Reed", 15.0); Thread.sleep(500); Phone.tap("Actions for A Full-Cast Dramatisation"); Phone.tap("Not the same book"); Phone.need("Another book?"); Phone.tap("Take it out"); eventually("The server letting it go", 20) { linked(cast).isEmpty() && linked(jonah).size == 1 }
        Phone.stop(); Phone.open(); home(); Thread.sleep(20_000); check(linked(cast).isEmpty()) { "The app put it back by itself" }
        openPage(title); Phone.need("2 versions", 15.0); Phone.tap("version"); Phone.need("Add a version", 15.0); Phone.tap("Add a version"); Phone.fill("Search your audiobooks", "dramatisation"); Phone.need(cast, 15.0); Thread.sleep(500); Phone.tap(cast); eventually("The three together again", 20) { linked(jonah).size == 2 }; Phone.need("A Full-Cast Dramatisation", 15.0); Phone.tap("Done"); Phone.need("3 versions", 20.0); noTrouble()
    }
    @Test fun e_withoutAConnection() {
        anew(link = true); known(); version("Read by Selma Ward"); row("Read by Selma Ward"); allBooks(); Thread.sleep(1500); Phone.online(false)
        try { Phone.stop(); Phone.open(); Phone.need("Offline", 20.0); openPage(title); row("Read by Selma Ward"); Phone.tap("version"); Phone.need("Read by Jonah Reed", 10.0); noTrouble() } finally { Phone.online(true) }
    }
    @Test fun f_heardOnAnotherDevice() {
        anew(link = true); val i = Server.id(cast); val m = Server.get("/audiobooks/$i/manifest"); val part = m.getJSONArray("assets").getJSONObject(0)
        Server.send("PUT", "/audiobooks/$i/playback-state", JSONObject().put("assetId", part.getString("assetId")).put("positionMs", 5000).put("capturedAt", java.time.Instant.ofEpochMilli(Server.now() * 1000).toString()).put("baseRevision", 0).put("manifestRevision", m.getString("revision")).put("operationId", java.util.UUID.randomUUID().toString()))
        known(); Base.sound(); Phone.need("player-time", 25.0); check(!Phone.has("Which version?")) { "It asks although one was begun elsewhere" }; quiet(); row("A Full-Cast Dramatisation")
    }
    @Test fun g_theTabsAndTheirNewPages() {
        val s = Phone.size(); val order = Phone.nodes().filter { it.id.startsWith("tab-") }.sortedBy { it.box.left }.map { it.id.removePrefix("tab-") }; check(order == listOf("Home", "Library", "Search", "Requests", "You")) { "The tabs are $order" }
        tab("Requests"); Phone.need("Mine", 15.0); if (Server.versions) Phone.need("Find a book or audiobook"); noTrouble(); downloads(); check(Phone.nodes().any { it.text == "Downloads" && it.box.centerY() < s.y / 5 }) { "Downloads is no page: ${Phone.names()}" }; noTrouble()
        Phone.back(); check(!Phone.has("Book requests")) { "Requests are still under You" }; Phone.need("Activity")
    }
    @Test fun h_aWordOnHome() {
        Server.reset("The Drowned Bell"); read("The Drowned Bell"); hide(); val s = Phone.size(); var spot = .5
        while (true) { Phone.swipe(s.x / 2, (s.y * spot).toInt(), s.x / 2, (s.y * spot).toInt(), 850); if (Phone.find("Look up", 3.0) != null) break; spot += .03; check(spot < .75) { "No word to select" } }
        Phone.tap("Look up"); Phone.need("Dictionary", 10.0); Thread.sleep(2500); if (!Phone.has("On your word wall")) Phone.tap("Word wall"); Phone.need("On your word wall", 5.0); Thread.sleep(700); Phone.stop(); Phone.open(); home(); tab("Home"); Thread.sleep(1500)
        Phone.reach("word-card"); Phone.down(.2); Phone.save("home-word"); check(Phone.has("Word wall")) { "No heading" }; Phone.tap("word-card"); Phone.need("Search words", 10.0); noTrouble()
    }
}
