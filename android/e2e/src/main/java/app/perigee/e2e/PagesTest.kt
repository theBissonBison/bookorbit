package app.perigee.e2e

import org.junit.Test

/** Every page that has no test of its own opens with real content and without an error. */
class PagesTest : Base() {
    private fun more(name: String, expect: String) { tab("You"); Phone.reach(name); Phone.tap(name); Phone.need(expect, 20.0); Thread.sleep(700); noTrouble(); Phone.down(); noTrouble() }
    @Test fun activity() = more("Activity", "Days read")
    @Test fun history() = more("History", "2026")
    @Test fun notebook() = more("Notebook", "All")
    @Test fun requests() { tab("Requests"); Phone.need("Mine", 20.0); Phone.tap("Mine"); Thread.sleep(900); noTrouble(); Phone.tap("Find"); Phone.need(if (Server.versions) "Find a book or audiobook" else "Title"); noTrouble() }
    @Test fun downloadsPage() { downloads(); noTrouble(); check(Phone.nodes().any { "free" in it.text } || Phone.has("No downloads")) { "Nothing about the phone: ${Phone.names()}" } }
    @Test fun uploads() = more("Uploads", "Choose files")
    @Test fun notifications() { tab("You"); Phone.tap("Notifications"); Thread.sleep(1200); noTrouble() }
    @Test fun account() { tab("You"); Phone.tap("@"); Phone.need("API key"); Phone.need("Full access"); noTrouble() }
    @Test fun settings() {
        for (page in listOf("Home screen", "Appearance", "Book covers", "Ebook reader", "PDF reader", "Comic reader", "Text to speech", "Photo scans", "Reading help", "About Books")) {
            Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Settings"); Phone.tap("Settings"); Phone.reach(page); Phone.tap(page); Phone.need("Back"); Thread.sleep(500); check(!Phone.has("Personalisation")) { "$page did not open" }; noTrouble()
        }
    }
    @Test fun nordTheme() {
        tab("You"); Phone.reach("Settings"); Phone.tap("Settings"); Phone.tap("Appearance"); Phone.tap("Dark"); Phone.reach("Nord"); Phone.tap("Nord"); Thread.sleep(900)
        val p = Phone.picture().copy(android.graphics.Bitmap.Config.ARGB_8888, false); val seen = HashMap<Int, Int>(); for (y in 200 until p.height - 200 step 9) for (x in 8 until p.width step 9) seen.merge(p.getPixel(x, y) and 0xFFFFFF, 1, Int::plus)
        val top = seen.entries.sortedByDescending { it.value }.take(4).map { "%06X".format(it.key) }
        check(top.any { it in setOf("191D24", "242933", "2E3440") }) { "The main colours are $top, not Polar Night" }
    }
    @Test fun yearInReview() { tab("You"); Phone.reach("Activity"); Phone.tap("Activity"); Phone.reach("Year"); noTrouble() }
}
