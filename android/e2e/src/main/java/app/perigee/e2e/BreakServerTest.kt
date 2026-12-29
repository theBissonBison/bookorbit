package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** The server, or whatever stands before it, behaves as badly as it can. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BreakServerTest : Harm() {
    private fun under(mode: String, vararg more: Pair<String, Any?>, short: Boolean = false) { survives("A server in the mood '$mode' ${more.toList()}") { chaos(mode, *more); tour(short) }; recovers() }

    @Test fun a_errors500() = under("status", "code" to 500)
    @Test fun b_errors502AsWebPages() = under("status", "code" to 502, "html" to true, short = true)
    @Test fun c_tooManyRequests() = under("status", "code" to 429, short = true)
    @Test fun d_everythingForbidden() = under("status", "code" to 403, short = true)
    @Test fun e_nothingFound() = under("status", "code" to 404, short = true)
    @Test fun f_aLoginPageInsteadOfAnswers() = under("html")
    @Test fun g_randomBytes() = under("garbage")
    @Test fun h_emptyAnswers() = under("empty")
    @Test fun i_nullAnswers() = under("null")
    @Test fun j_listsForObjects() = under("list")
    @Test fun k_halfAnswers() = under("truncate", short = true)
    @Test fun l_theLineGoesDead() = under("reset", short = true)
    @Test fun m_verySlow() = under("slow", "seconds" to 3, short = true)
    @Test fun n_noAnswerAtAll() = under("hang", "seconds" to 25, short = true)
    @Test fun o_mutatedAnswers1() = under("mutate", "seed" to 1, "rate" to .15)
    @Test fun p_mutatedAnswers2() = under("mutate", "seed" to 2, "rate" to .35)
    @Test fun q_mutatedAnswers3() = under("mutate", "seed" to 3, "rate" to .7)
    @Test fun r_mutatedAnswers4() = under("mutate", "seed" to 4, "rate" to .25)
    @Test fun s_thousandsOfEverything() = under("big", "size" to 6000)
    /** One book with thousands of files, authors and everything else a book can have. */
    @Test fun sa_aBookOfThousandsOfParts() { for (book in listOf("Harbour Lights", "The Lighthouse Atlas")) { chaos("pass"); Phone.stop(); Phone.open(); Phone.need("Requests", 30.0); chaos("big", "size" to 6000, "only" to "/(books|audiobooks|epub)/\\d+"); survives("$book with thousands of everything") { Base.openPage(book); Thread.sleep(3500); repeat(10) { Phone.down() }; repeat(3) { Phone.up() }; Phone.back() } } }
    @Test fun sb_aHistoryOfThousands() { chaos("big", "size" to 6000, "only" to "/reading-history"); survives("A history of thousands") { corner(4); Phone.tap("History"); Thread.sleep(4000); Phone.down(); soft("All time"); Thread.sleep(3000); soft("Covers"); Thread.sleep(3500); repeat(8) { Phone.down() }; Phone.back() } }
    @Test fun t_differentEveryTime() = under("flaky", "seed" to 5)
    /** One wrong 401 must not lock a person out who holds a good key. */
    @Test fun u_aPassing401IsForgiven() {
        survives("A passing 401") { chaos("status", "code" to 401); corner(1); Thread.sleep(500); corner(0); Thread.sleep(3000); chaos("pass") }
        eventually("Going on without typing the key again", 40) { soft("Try again", .3); corner(1); Thread.sleep(500); !Phone.has("Your key no longer works") && Phone.has("Requests") }; recovers()
    }
    /** What a person changes while the server fails must neither vanish nor be done twice. */
    @Test fun v_changesSurviveAFailingServer() {
        val book = "Quartz Road"; Server.reset(book); Base.openPage(book); chaos("status", "code" to 503); Phone.tap("Set status"); Thread.sleep(350); Phone.tap("Want to read"); Thread.sleep(3500); Phone.stop(); chaos("reset"); Phone.open(); Thread.sleep(4000)
        chaos("pass"); Phone.stop(); Phone.open(); eventually("The change after the server is back", 60) { Server.status(book) == "want_to_read" }; Server.reset(book)
    }
    @Test fun w_aSlowServerDoesNotMakeDoubles() {
        val name = "Once ${System.currentTimeMillis() % 100000}"; Base.openPage("Iron Road"); Phone.tap("Collections"); Phone.tap("New"); Phone.tap("Collection name"); Phone.type(name); chaos("slow", "seconds" to 4, "only" to "/collections$")
        val n = Phone.need("Save").box; repeat(6) { Phone.tapAt(n.centerX(), n.centerY()) }; Thread.sleep(9000); chaos("pass")
        val all = Server.get("/collections").let { it.optJSONArray("items") ?: it.optJSONArray("collections") }!!.list().filter { it.optString("name") == name }; all.forEach { Server.call("DELETE", "/collections/${it.getInt("id")}") }; check(all.size == 1) { "${all.size} collections were made by one Save" }
    }
    @Test fun x_uploadsAndDownloadsThroughABadLine() {
        Base.openPage("Winter Signals"); if (Phone.has("Downloaded")) { Phone.tap("Downloaded"); Phone.tap("Remove download"); Phone.find("Remove", 2.0)?.let { Phone.tap("Remove") }; Thread.sleep(1000) }
        chaos("truncate", "only" to "/download$"); survives("A line that breaks in every file") { Phone.tap("Download"); soft("Download now", 2.0); Thread.sleep(9000) }; chaos("pass")
        eventually("The download in the end", 90) { if (Phone.has("Downloaded")) true else { soft("Try again", .2); soft("Download now", .2); if (Phone.has("Download") && !Phone.has("Saving")) soft("Download", .2); Thread.sleep(1500); false } }
    }
    /** The server at this address is suddenly a different one: the key must not be sent to it. */
    @Test fun y_anotherServerAtTheSameAddress() {
        chaos("garbage", "spare" to "^\$"); survives("A stranger at the address") { Phone.online(false); Phone.online(true); Thread.sleep(1500); tour(true) }
        val seen = org.json.JSONObject(chaos("pass")).optJSONArray("seen"); check(seen == null || seen.length() == 0) { "unexpected" }; recovers()
    }
    /** The server says that it could not gather the rows of Home. That is not a library without books. */
    @Test fun z_rowsThatCouldNotBeGathered() {
        fun books() = Phone.nodes().count { it.text in titles || it.label in titles }
        fun pull() { val s = Phone.size(); Phone.swipe(s.x / 2, (s.y * .3).toInt(), s.x / 2, (s.y * .8).toInt(), 380); Thread.sleep(3000) }
        fun kept(what: String) = check(!Phone.has("No books yet") && books() > 0) { "$what: ${Phone.names()}" }
        corner(0); eventually("Books on Home", 20) { books() > 0 }; chaos("failed"); pull(); kept("After asking again"); Phone.stop(); Phone.open(); Phone.need("Requests", 30.0); Thread.sleep(3000); kept("After a new start")
        Phone.open(clear = true); ready = false; Phone.need("Server address", 40.0); Base.typeIn(address, Server.key); Phone.need("The server had a problem", 40.0); check(!Phone.has("No books yet")); chaos("pass"); val again = Phone.nodes().first { it.text == "Try again" || it.label == "Try again" }.box
        Phone.tapAt(again.centerX(), again.centerY()); eventually("Books on Home after trying again", 20) { books() > 0 }; ready = true
    }
}
