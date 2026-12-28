package app.perigee.e2e

import java.net.URLEncoder
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/**
 * From the wish for a book to the book in the library: choosing a version, saying yes or no to what was found, and the same order on
 * two phones. The catalogue and the index are made up, see test-server/fakes.py: The Salt Road exists there in eight versions.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class OrdersTest : Base() {
    private val road = "The Salt Road"; private val field = "Find a book or audiobook"

    @Before fun clean() { assumeTrue(Server.versions); Server.forget(road); Phone.stop(); Phone.open(); home() }
    @After fun tidy() { if (Server.versions) runCatching { Server.forget(road) } }

    // The server, asked directly

    private fun all(): List<JSONObject> = Server.get("/edition-requests").getJSONArray("items").list().filter { it.getJSONObject("edition").getString("title") == road && it.getString("state") != "cancelled" }
    private fun order(id: Int) = Server.get("/edition-requests/$id")
    private fun JSONObject.id() = getInt("requestId")
    private fun JSONObject.offerId() = if (getString("state") == "offered") optJSONObject("offer")?.getString("id") else null
    private fun JSONObject.narrator(): String = getJSONObject("offer").getJSONArray("compare").list().first { it.getString("field") == "narrator" }.getString("verdict")
    private fun JSONObject.readers() = getJSONObject("edition").getJSONArray("narrators").toString()
    private fun offered(id: Int, not: Set<String> = emptySet()): JSONObject = eventually("An offer for request $id", 90) { order(id).takeIf { o -> o.offerId()?.let { it !in not } ?: false } }
    /** What another phone of the same person does. */
    private fun orderElsewhere(narrator: String): Int {
        val l = Server.get("/edition-requests/editions?kind=audiobook&q=${URLEncoder.encode(road, "UTF-8")}").getJSONArray("editions").list()
        val e = l.first { it.getString("title") == road && it.getJSONArray("narrators").toString().contains(narrator) && it.optString("recording") == "unabridged" }
        return JSONObject(Server.send("POST", "/edition-requests", JSONObject().put("edition", e))).id()
    }
    private fun arrives(id: Int, format: String): Int {
        eventually("The $format in the library", 120) { order(id).let { o -> check(o.getString("state") !in setOf("failed", "needs_review")) { "It ended as ${o.getString("state")}: ${o.optString("note")}" }; o.getString("state") == "available" } }
        val b = Server.book(road); check(b.getJSONArray("files").list().any { it.getString("format").equals(format, true) }) { "No $format in ${b.getJSONArray("files")}" }; return b.getInt("id")
    }

    // The app

    private fun find(text: String, kind: String) { tab("Downloads"); Thread.sleep(400); tab("Downloads"); Thread.sleep(600); Phone.fill(field, text); Phone.enter(); Phone.need("Which format?"); Thread.sleep(400); Phone.tap(kind) }
    /** The page of one version. Of Jonah Reed's two only the unabridged one is left in the list. */
    private fun choose(narrator: String) { Phone.need("Best match", 30.0); Phone.tap("Unabridged"); Thread.sleep(700); check(!Phone.exactly("Abridged")) { "The filter lets an abridged version through" }; Phone.reach("Read by $narrator"); repeat(3) { if (Phone.need("Read by $narrator").box.centerY() < Phone.size().y / 4) Phone.up(.15) }; Phone.tap("Read by $narrator"); Phone.need("Get this version") }
    /** Somewhere in the list, wherever it stands now. */
    private fun see(text: String) { repeat(2) { repeat(14) { if (Phone.exactly(text)) return; Phone.down(.35) }; repeat(16) { Phone.up() } }; throw AssertionError("'$text' is not in the list. On screen: ${Phone.names()}") }
    private fun onlyOrder(): Int = eventually("One order on the server", 20) { all().singleOrNull()?.id() }

    @Test fun a_aVersionFromTheSearchToTheLibrary() {
        find(road, "Audiobook"); Phone.need("Best match", 30.0)
        // Everything that tells the versions apart can be seen without opening one, and another title does not stand among them.
        for (t in listOf("Read by Jonah Reed", "2021 · Greywater Audio", "11 h 14 min", "4.6 from 1,329 ratings", "Unabridged", "Abridged", "Dramatized", "Computer voice", "Read by Tobias Finch", "Other titles", "German")) see(t)
        noTrouble(); repeat(16) { Phone.up() }; choose("Selma Ward")
        for (t in listOf("Pelham Studios", "11 h 42 min")) Phone.need(t); Phone.tap("Get this version"); val id = onlyOrder(); check("Selma Ward" in order(id).readers()) { "The server has ${order(id)}" }
        val offer = offered(id); check(offer.narrator() == "same") { "The first offer is ${offer.getJSONObject("offer")}" }; Phone.need("Is this the right one?", 30.0); Phone.reach("Narrator: Same"); Phone.reach("Download it"); check(order(id).getString("state") == "offered") { "It was downloaded without a yes" }
        Phone.tap("Download it"); val book = arrives(id, "m4b"); Phone.need("In your library", 40.0); noTrouble(); Phone.tap("Open the book"); Phone.need("book-title", 20.0); check(Server.id(road) == book)
    }
    @Test fun b_whatNobodyKnowsIsSaid() {
        // Nobody shares this version under its reader's name. What the two others read is as long to within an hour, and still not offered.
        find(road, "Audiobook"); choose("Tobias Finch"); Phone.tap("Get this version"); val id = onlyOrder(); val o = offered(id); check(o.narrator() == "unknown") { "Expected the release that names nobody: ${o.getJSONObject("offer")}" }
        Phone.need("Is this the right one?", 30.0); Phone.reach("Narrator: Not known"); Phone.reach("Download it"); Phone.tap("Download it"); arrives(id, "m4b"); Phone.need("In your library", 40.0); noTrouble()
    }
    @Test fun c_fromTheSearchOfTheLibrary() {
        tab("Search"); Phone.fill("Books, authors and series", "zzzz nothing"); Phone.enter(); Phone.need("Nothing matches", 15.0)
        for (t in listOf("Books 0", "Authors 0", "Series 0", "All 0")) { Phone.tap(t); Phone.need("Find “zzzz nothing” to download", 10.0) }
        Phone.tap("Find “zzzz nothing” to download"); Phone.need("Which format?"); Phone.tap("Audiobook"); Phone.need("Nothing found for", 30.0); Phone.need("Look for ebooks"); noTrouble()
        tab("Search"); Phone.fill("Books, authors and series", "Paper Harbour"); Phone.enter(); Phone.reach("Find “Paper Harbour” to download"); Phone.tap("Find “Paper Harbour” to download"); Phone.need("Which format?")
        check(Phone.nodes().filter { it.id.startsWith("tab-") }.sortedBy { it.box.left }.indexOfFirst { it.on } == 2) { "It is not in the Downloads tab" }
        Phone.tap("Audiobook"); Phone.need("Iris Kovac", 30.0); Phone.need("Read by Selma Ward"); Phone.need("7 h 11 min"); Phone.back(); Phone.need("On this phone"); check(!Phone.has("Which format?")) { "The search before it still lies below" }
    }
    @Test fun d_anotherVersionOfWhatWasAskedFor() {
        val id = orderElsewhere("Jonah Reed"); find(road, "Audiobook"); Phone.need("You already asked for this book, read by Jonah Reed.", 30.0); Phone.reach("The version you asked for"); check(Phone.all("The version you asked for").size == 1) { "More than one version is marked" }; repeat(6) { Phone.up() }; choose("Selma Ward"); Phone.tap("Get this version"); Phone.need("Change to this version", 20.0)
        check("Jonah Reed" in order(id).readers()) { "It was changed without asking" }; Phone.tap("Keep the other"); Phone.need("Request actions", 15.0); Phone.need("Read by Jonah Reed"); check("Jonah Reed" in order(id).readers()); Phone.back()
        find(road, "Audiobook"); choose("Selma Ward"); Phone.tap("Get this version"); Phone.tap("Change to this version", 20.0); eventually("The other version on the server", 20) { all().singleOrNull()?.takeIf { "Selma Ward" in it.readers() } }; Phone.need("Read by Selma Ward", 15.0); noTrouble()
        // From the page of the request as well.
        offered(all().single().id()); Phone.need("Is this the right one?", 30.0); Phone.tap("Request actions"); Phone.tap("Choose another version"); choose("Jonah Reed"); Phone.tap("Get this version"); eventually("The first version again", 20) { all().singleOrNull()?.takeIf { "Jonah Reed" in it.readers() } }; Phone.need("Request actions"); Phone.need("Read by Jonah Reed", 15.0)
    }
    @Test fun e_answeredOnAnotherPhoneWhileThePageIsOpen() {
        val id = orderElsewhere("Jonah Reed"); val offer = offered(id); tab("Downloads"); Phone.need("Waits for your answer", 40.0); Phone.need("% match"); Phone.reach(road); Phone.tap(road); Phone.need("Is this the right one?", 15.0); Phone.reach("Download it")
        Server.send("POST", "/edition-requests/$id/accept", JSONObject().put("offerId", offer.offerId())); check(Phone.gone("Download it", 25.0)) { "The page still asks" }; Phone.up(); arrives(id, "m4b"); Phone.need("In your library", 40.0); noTrouble()
        Phone.back(); Phone.need("New in your library", 20.0); check(!Phone.has("Waits for your answer")) { "The card is still there" }
    }
    @Test fun f_noOnTheCard() {
        val id = orderElsewhere("Jonah Reed"); val first = offered(id).offerId()!!; tab("Downloads"); Phone.need("Waits for your answer", 40.0); Phone.reach("Not this one"); Phone.tap("Not this one"); eventually("The no on the server", 20) { order(id).offerId() != first }; Phone.gone("One moment", 10.0); noTrouble()
        tab("You"); Phone.reach("Book requests"); Phone.tap("Book requests"); Phone.need("Mine"); Thread.sleep(1500); Phone.reach(road); Phone.tap(road); Phone.need("Request actions", 15.0); Phone.need("Read by Jonah Reed"); Phone.tap("Request actions"); Phone.tap("Cancel request"); Phone.need("Cancel this request?"); Phone.tap("Cancel request"); eventually("The request being cancelled", 20) { order(id).getString("state") == "cancelled" }; Phone.need("Cancelled", 15.0); noTrouble()
    }
    /** The catalogues of ebooks are on the internet, so what they answer is not looked at here. The order comes from another phone. */
    @Test fun g_anEbook() {
        find(road, "Ebook"); check(Phone.gone("Asking the catalogues", 40.0)) { "It never ends" }; Phone.back(); val e = JSONObject("""{"key":"openlibrary:TEST0001","provider":"openlibrary","providerLabel":"Open Library","providerId":"TEST0001","kind":"ebook","title":"$road","subtitle":null,"authors":["Mara Ellison"],"narrators":[],"publisher":"Greywater Press","publishedYear":2019,"publishedDate":"2019-03-01","language":"en","recording":null,"computerVoice":false,"durationSeconds":null,"pageCount":212,"isbn13":"9781861972712","asin":null,"seriesName":null,"seriesIndex":null,"coverUrl":null,"description":null,"rating":null,"ratingCount":null,"ratingFor":null,"inLibraryBookId":null,"requestId":null}""")
        val id = JSONObject(Server.send("POST", "/edition-requests", JSONObject().put("edition", e))).id(); offered(id); Phone.need("Waits for your answer", 40.0); Phone.reach("Download it"); Phone.tap("Download it"); arrives(id, "epub"); noTrouble()
    }
    /** The format is known when a book page asks for the half that is missing. */
    @Test fun h_theMissingHalfOfABook() { openPage("Harbour Lights"); Phone.reach("Not in this book yet"); Phone.tap("Request"); Phone.need("Choose a version", 15.0); check(!Phone.has("Which format?")) { "It asks for a format that is known" }; Phone.need("Read by Selma Ward", 30.0); Phone.need("9 h 48 min"); noTrouble() }
    @Test fun i_largeLettersAndSideways() {
        try {
            Phone.shell("settings put system font_scale 1.8"); Phone.stop(); Phone.open(); home(); val s = Phone.size(); find(road, "Audiobook"); Phone.reach("Read by Jonah Reed"); repeat(3) { if (Phone.need("Read by Jonah Reed").box.centerY() < s.y / 4) Phone.up(.15) }; Phone.tap("Read by Jonah Reed"); Phone.need("Get this version"); Thread.sleep(1200); val b = Phone.need("Get this version").box; check(b.bottom < s.y && b.right <= s.x) { "The button is cut off: $b" }; noTrouble(); Phone.save("order-large-letters"); Phone.tap("Close"); Thread.sleep(1200); tab("Downloads"); Thread.sleep(600); tab("Downloads")
            val id = orderElsewhere("Jonah Reed"); offered(id); Phone.need("Waits for your answer", 40.0); Phone.reach("Download it"); Phone.turn(true); Thread.sleep(1500); Phone.reach("Not this one"); Phone.save("order-sideways"); noTrouble()
        } finally { Phone.turn(false); Phone.shell("settings put system font_scale 1.0"); Thread.sleep(1500) }
    }
    /** The question comes as a notification, but not over the page that asks the same. */
    @Test fun j_theNotificationWaitsUntilThePageIsLeft() {
        fun shown() = Phone.shell("dumpsys notification --noredact").split("NotificationRecord(").any { "pkg=${Phone.app} " in it && "Is this the right one?" in it }
        tab("Downloads"); val id = orderElsewhere("Jonah Reed"); offered(id); Phone.need("Waits for your answer", 40.0); Phone.reach(road); Phone.tap(road); Phone.need("Is this the right one?", 15.0); Thread.sleep(3000); check(!shown()) { "A notification lies over the page that asks the same" }
        Phone.key(3); eventually("The notification after leaving", 15) { shown() }; Phone.save("order-notification")
        val o = order(id); Server.send("POST", "/edition-requests/$id/accept", JSONObject().put("offerId", o.offerId())); eventually("The question going away once it is answered elsewhere", 30) { !shown() }; arrives(id, "m4b")
    }
    /** How long a version takes stands in each result, in full, at any size of letters and also on a narrow screen. */
    @Test fun k_theLengthIsAlwaysInSight() {
        try {
            for ((letters, screen) in listOf("1.0" to null, "2.0" to null, "1.3" to "560x1100")) {
                Phone.shell("settings put system font_scale $letters"); if (screen != null) Phone.shell("wm size $screen"); Thread.sleep(1500); Phone.stop(); Phone.open(); home(); find(road, "Audiobook"); Phone.need("Best match", 30.0); Thread.sleep(800)
                val length = Regex("(\\d+ h( \\d+ min)?|\\d+ min|Length not given)"); val seen = HashSet<String>(); var still = 0; var last = ""
                while (still < 2) {
                    val all = Phone.nodes(); val top = all.filter { it.text == "Choose a version" }.maxOfOrNull { it.box.bottom } ?: 0; val bottom = all.filter { it.id.startsWith("tab-") }.minOf { it.box.top }
                    for (row in all.filter { it.id == "edition" && it.box.top > top && it.box.bottom <= bottom }) {
                        val inside = all.filter { it !== row && row.box.contains(it.box) }; val n = inside.firstOrNull { length.matches(it.text) }
                        checkNotNull(n) { "No length at letters $letters, screen $screen, in: ${inside.map { it.text }}" }; check(n.box.width() > 20 && n.box.height() > 12) { "The length is squeezed at letters $letters: $n" }
                        check(inside.none { it !== n && it.text.isNotEmpty() && android.graphics.Rect.intersects(it.box, n.box) }) { "Something lies over the length at letters $letters: $n" }; seen += inside.joinToString("|") { it.text }
                    }
                    val now = all.joinToString { it.text }; still = if (now == last) still + 1 else 0; last = now; Phone.down(.22); Thread.sleep(250)
                }
                check(seen.size >= 7) { "Only ${seen.size} versions were in full view at letters $letters, screen $screen" }
                if (screen != null) Phone.shell("wm size reset")
            }
        } finally { Phone.shell("wm size reset"); Phone.shell("settings put system font_scale 1.0"); Thread.sleep(1500); Phone.stop() }
    }
    /** From Wi-Fi to mobile data with the app open. Without open orders the page never asks by itself, so only the live connection can bring the news. */
    @Test fun l_liveUpdatesSurviveAnotherNetwork() {
        tab("Downloads"); Phone.need(field, 15.0); Thread.sleep(3000)
        try { Phone.shell("svc wifi disable"); Thread.sleep(9000); val id = orderElsewhere("Jonah Reed"); eventually("The order on the page, on mobile data", 14) { Phone.has("On its way") || Phone.has("Waits for your answer") }; offered(id) }
        finally { Phone.shell("svc wifi enable"); Thread.sleep(6000) }
        Phone.need("Waits for your answer", 20.0); noTrouble()
    }
}
