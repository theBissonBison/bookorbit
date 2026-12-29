package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** The car's lists while the server is slow, silent or out of reach. Whoever drives can't look for the reason, so a list is never just empty, and it fills up by itself. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class CarTest : Harm() {
    private val stored = "The Lighthouse Atlas"; private val other = "Night Trains"
    private val silent = "Can’t reach your server"
    private fun audiobooks(l: List<String>) = l.filter { it !in setOf("Authors", "Series", silent) }

    /** Signed in for the first time. Every list of books fails, so the phone has never seen the audiobooks. */
    private fun neverAnswered() { ready = false; chaos("status", "code" to 500, "only" to "/books/query$|/libraries"); ReadyTest.signIn(); Thread.sleep(2500) }

    /** The only way to know a book here is to have it on the phone. */
    @Test fun a_theLibraryKnowsWhatIsStored() {
        ReadyTest.heard(stored); neverAnswered(); ReadyTest.fromHome(stored); if (!Phone.has("Downloaded")) { Phone.tap("Download"); soft("Everything", 2.0); eventually("The download", 60) { Phone.has("Downloaded") } }
        chaos("reset", "spare" to "^$"); Phone.stop()
        drive { car ->
            val l = car.list("all").map { it.title }; check(stored in l) { "The library in the car: $l" }; check(l.first() == silent) { "Nothing says that this is not all: $l" }
            check(car.list("authors").isNotEmpty()) { "No authors" }; check(car.list("phone").map { it.title } == listOf(stored)) { "Downloads: ${car.list("phone").map { it.title }}" }
            check(audiobooks(car.list("again").map { it.title }) == listOf(stored)) { "After trying again: ${car.list("again").map { it.title }}" }
            car.control.transportControls.playFromSearch("$stored by nobody", null); Thread.sleep(500); car.control.transportControls.playFromSearch("lighthouse", null); eventually("The stored book asked for by voice", 25) { ReadyTest.playing() && car.book == stored }; Unit
        }
    }
    @Test fun b_aSlowAnswerStillArrives() {
        neverAnswered(); Phone.stop(); chaos("slow", "seconds" to 9, "only" to "/books/query$")
        drive { car -> val l = car.watch("all"); eventually("Something in the library", 9) { l.now.isNotEmpty() }; check(l.titles == listOf(silent)) { "At first: ${l.titles}" }; eventually("The library, without asking again", 30) { audiobooks(l.titles).size > 3 && silent !in l.titles }; val n = l.times; Thread.sleep(12_000); check(l.times <= n + 1) { "The list was sent ${l.times - n} times more, although nothing changed" } }
    }
    @Test fun c_theServerComesBack() {
        neverAnswered(); Phone.stop(); chaos("reset", "spare" to "^$")
        drive { car -> val l = car.watch("all"); eventually("Something in the library", 9) { l.titles == listOf(silent) }; chaos("pass"); eventually("The library, once the server is back", 45) { audiobooks(l.titles).size > 3 && silent !in l.titles }; Unit }
    }
    @Test fun d_theConnectionComesBack() {
        neverAnswered(); chaos("pass"); Phone.stop(); Phone.online(false)
        try { drive { car -> val l = car.watch("all"); eventually("Something in the library", 9) { l.titles == listOf(silent) }; Phone.online(true); eventually("The library, once there is a connection", 45) { audiobooks(l.titles).size > 3 && silent !in l.titles }; Unit } } finally { Phone.online(true) }
    }
    /** The app was opened at home, but never the car's library. On the road there is no connection. */
    @Test fun e_readyBeforeAnybodyDrives() {
        // Three of them are recordings of one book, which the car shows once.
        Server.send("POST", "/books/links", JSONObject().put("bookIds", org.json.JSONArray(listOf("Cold Causeway", "Cold Causeway (Selma Ward)", "Cold Causeway - A Full-Cast Dramatisation").map(Server::id))))
        ready = false; chaos("pass"); ReadyTest.signIn(); Thread.sleep(12_000); val all = Server.send("POST", "/books/query", """{"collapseLinked":true,"filter":{"type":"group","join":"AND","rules":[{"type":"rule","field":"format","operator":"includesAny","value":["m4b","mp3","m4a","opus","ogg","flac"]}]},"pagination":{"page":0,"size":100}}""").let { org.json.JSONObject(it).getInt("total") }
        chaos("hang", "seconds" to 60, "spare" to "^$"); Phone.stop()
        drive { car -> val from = System.currentTimeMillis(); val l = car.list("all").map { it.title }; val took = System.currentTimeMillis() - from; check(audiobooks(l).size == all && silent !in l) { "Of $all audiobooks the car shows $l" }; check(took < 4000) { "It took $took ms" } }
    }
    @Test fun f_aFinishedDownloadShowsUp() {
        Base.openPage(other); if (Phone.has("Downloaded")) { Phone.tap("Downloaded"); Phone.tap("Remove download"); Phone.find("Remove", 2.0)?.let { Phone.tap("Remove") }; Thread.sleep(1500) }
        drive { car -> val l = car.watch("phone"); Thread.sleep(2500); check(other !in l.titles) { "It is there already" }; Phone.tap("Download"); soft("Everything", 2.0); eventually("The new download in the car", 60) { other in l.titles }; Unit }
    }
}
