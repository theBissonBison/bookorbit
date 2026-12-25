package app.perigee.e2e

import org.junit.Test

/** One book of every kind opens, shows its pages and can be closed again. */
class FormatsTest : Base() {
    private fun opens(title: String, pages: Boolean = true) {
        Server.reset(title); read(title); if (pages) eventually("Page numbers of $title", 20) { Phone.nodes().any { Regex("Page \\d+ of \\d+").matches(it.text) } }
        val before = Phone.picture(); hide(); forward(); Thread.sleep(1300); noTrouble(); val after = Phone.picture()
        check(!before.sameAs(after)) { "Nothing changed after turning a page of $title" }
        show(); Phone.tap("Close book"); check(Phone.gone("Close book", 8.0)) { "$title did not close" }
    }
    private fun ofKind(format: String): String {
        for (page in 0..1) Server.send("POST", "/books/query", """{"sort":[],"pagination":{"page":$page,"size":100}}""").let { org.json.JSONObject(it) }.getJSONArray("items").list().firstOrNull { b -> b.getJSONArray("files").list().firstOrNull()?.optString("format") == format }?.let { return it.getString("title") }
        error("The test server has no $format")
    }
    @Test fun epub() = opens("Amber Road")
    @Test fun azw3() = opens(ofKind("azw3"))
    @Test fun fb2() = opens(ofKind("fb2"))
    @Test fun pdf() = opens("Field Notes on Tides")
    @Test fun djvu() = opens(ofKind("djvu"))
    @Test fun cbz() = opens("Moon Patrol 1")
    @Test fun cb7() = opens(ofKind("cb7"))
}
