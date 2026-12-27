package app.perigee.e2e

import org.json.JSONObject
import org.junit.After
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class OfflineTest : Base() {
    private val book = "Harbour Lights"
    @After fun connect() = Phone.online(true)

    @Test fun a_downloading() {
        openPage(book); if (!Phone.has("Downloaded")) { Phone.tap("Download"); Phone.find("Download now", 2.5)?.let { Phone.tap("Download now") } }
        Phone.need("Downloaded", 40.0)
    }
    @Test fun b_readingWithoutAConnectionAndSyncingLater() {
        Server.reset(book); Phone.stop(); Phone.open(); home(); tab("Downloads"); Phone.reach(book); Phone.online(false); Phone.stop(); Phone.open(); Phone.need("Downloads", 20.0)
        tab("Downloads"); Phone.need("Offline", 15.0); Phone.reach(book); Phone.tap(book); Phone.find("Close book", 3.0) ?: run { Phone.find("Continue reading", 1.0)?.let { Phone.tap("Continue reading") } ?: Phone.tap("Read") }; Phone.need("Close book", 20.0); Thread.sleep(2500); hide(); repeat(2) { forward(); Thread.sleep(700) }; show(); Phone.tap("Close book")
        Phone.online(true); eventually("The place on the server", 40) { Server.percent(book) > 1.0 }
    }
    @Test fun c_changesMadeOfflineArrive() {
        Server.call("PATCH", "/books/${Server.id("Linen Road")}/status", JSONObject().put("status", "unread"))
        openPage("Linen Road"); Phone.online(false); Phone.need("Offline", 15.0); Thread.sleep(700); Phone.tap("Set status"); Thread.sleep(350); Phone.tap("Want to read"); check(Phone.gone("Set status", 5.0)) { "The change does not show offline" }; Phone.need("Want to read"); Thread.sleep(800); Phone.stop(); Phone.online(true); Phone.open(); home()
        eventually("The status after reconnecting", 40) { Server.status("Linen Road") == "want_to_read" }
        Server.call("PATCH", "/books/${Server.id("Linen Road")}/status", JSONObject().put("status", "unread"))
    }
    @Test fun d_pagesSeenBeforeStayReadable() { tab("Library"); Thread.sleep(1500); Phone.online(false); Phone.stop(); Phone.open(); Phone.need("Library", 20.0); Phone.need("Offline", 20.0); tab("Library"); Thread.sleep(1500); check(Phone.nodes().count { it.text.isNotEmpty() } > 12) { "The library is empty offline" } }
    /** Other books may be here too, because those that are opened are kept. */
    @Test fun e_removing() {
        openPage(book); removeDownload(); tab("Downloads"); Thread.sleep(1200); noTrouble()
        openPage(book); Thread.sleep(700); check(Phone.exactly("Download") && !Phone.exactly("Downloaded")) { "It is still on the phone" }
        read(book); Thread.sleep(5000); show(); Phone.tap("Close book"); Phone.need("book-title"); Thread.sleep(700); check(!Phone.exactly("Downloaded")) { "It came back by itself" }
    }
}
