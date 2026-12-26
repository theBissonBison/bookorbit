package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Faults that came up while using the app from day to day. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FoundByUseTest : Base() {
    private val both = "The Lighthouse Atlas"
    private fun again() { Phone.stop(); Phone.open(); home(); tab("Home") }
    /** What the large button at the top of Home says. Titles of the rows below may say the same. */
    private fun button() = eventually("The button on Home", 20) { Phone.nodes().filter { it.text == "Continue reading" || it.text == "Continue listening" || it.text == "Listen" || it.text == "Read" }.minByOrNull { it.box.top } }

    /** The button said "Continue reading" for it, and opened the ebook on its first page. */
    @Test fun a_aBookThatIsHeardGoesOnByListening() {
        Server.reset(both); ReadyTest.heard(both); again(); Phone.need(both, 20.0)
        val b = button(); check(b.text == "Continue listening") { "The button says ${b.text}" }
        Phone.tapAt(b.box.centerX(), b.box.centerY()); Phone.need("player-time", 20.0); Phone.find("Pause", 8.0)?.let { Phone.tap("Pause") }; Phone.tap("Shrink player"); Thread.sleep(600); closePlayer()
    }

    /** And once it is read, it goes on by reading. */
    @Test fun b_theSameBookReadAfterwardsGoesOnByReading() {
        read(both); hide(); forward(); Thread.sleep(800); show(); Phone.tap("Close book"); again(); Phone.need(both, 20.0)
        val b = button(); check(b.text == "Continue reading") { "The button says ${b.text}" }; Server.reset(both)
    }

    /** Back closed the whole book. */
    @Test fun c_backClosesTheOptionsOfTheVoiceFirst() {
        read("Amber Road"); show(); Phone.tap("Listen"); Phone.need("Next sentence", 30.0); Phone.tap("Listening options"); Phone.need("All voices", 5.0); Phone.back()
        check(Phone.gone("All voices", 4.0)) { "The options stayed open" }; check(Phone.has("Close book")) { "The book was closed" }; Phone.find("Pause", 1.0)?.let { Phone.tap("Pause") }
    }

    /** "en" and "English" were two languages. */
    @Test fun d_aLanguageIsListedOnce() {
        val id = Server.id("Marble Road"); val was = Server.book("Marble Road").optString("language", "en")
        try {
            Server.send("PATCH", "/books/$id/metadata", JSONObject().put("language", "English"))
            val books = JSONObject(Server.send("POST", "/books/query", JSONObject("""{"sort":[],"pagination":{"page":0,"size":100}}"""))).getJSONArray("items").list().count { it.optString("language") in setOf("en", "English") }
            allBooks(); Phone.tap("Filter"); Phone.need("Show results", 5.0); Thread.sleep(700); Phone.reach("Language"); Phone.reach("Minimum rating"); val n = Phone.nodes().count { it.text == "English" }; check(n == 1) { "English is listed $n times" }
            Phone.tap("English"); Phone.tap("Show results"); Phone.need("$books books", 15.0); Phone.stop(); Phone.open(); home()
        } finally { Server.send("PATCH", "/books/$id/metadata", JSONObject().put("language", was)) }
    }

    /** Every cover had a menu when held, but for the largest. */
    @Test fun e_theLargeCoverHasAMenuToo() {
        ReadyTest.started("Harbour Lights", 42.0); again(); Phone.need("Continue reading", 20.0); Thread.sleep(1200)
        val s = Phone.size(); Phone.swipe(s.x / 2, (s.y * .28).toInt(), s.x / 2, (s.y * .28).toInt(), 750); Phone.need("Manage collections", 5.0); Phone.need("Set status"); Phone.back()
    }
}
