package app.perigee.e2e

import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** The server is updated while somebody has the app open. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class UpdateTest : Harm() {
    private val field = "Find a book or audiobook"
    /** The proxy plays a server from before versions could be chosen. */
    @Before fun before() { assumeTrue(Server.versions); chaos("older"); Phone.stop(); Phone.open(); Phone.need("Downloads", 40.0); Thread.sleep(2500); corner(2); Thread.sleep(1500); check(!Phone.has(field)) { "The proxy does not play an older server" } }

    @Test fun a_aSearchWithoutAResultNotices() {
        corner(3); Phone.fill("Books, authors and series", "zzzz nothing"); Phone.enter(); Phone.need("Nothing matches", 15.0); Thread.sleep(1500); check(!Phone.has("Find “zzzz nothing” to download"))
        chaos("pass"); Phone.fill("Books, authors and series", "yyyy nothing"); Phone.enter(); Phone.need("Find “yyyy nothing” to download", 12.0)
        corner(2); Phone.need(field, 8.0)
    }
    @Test fun b_comingBackToTheAppNotices() { chaos("pass"); Phone.key(3); Thread.sleep(1500); Phone.open(); Phone.need(field, 15.0) }
}
