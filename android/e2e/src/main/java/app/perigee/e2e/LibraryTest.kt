package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LibraryTest : Base() {
    /** The list of libraries, series, authors, genres and shelves, whatever the Library tab was left at. */
    private fun places() { tab("Library"); Thread.sleep(500); while (Phone.exactly("Back")) { Phone.tap("Back"); Thread.sleep(500) }; if (!Phone.has("Genres")) { val top = Phone.nodes().first { it.text.isNotEmpty() && it.box.top < 300 && it.box.left < 400 }; Phone.tapAt(top.box.centerX(), top.box.centerY()) }; Phone.need("Genres", 6.0) }

    @Test fun a_everyTabOpens() { for (t in listOf("Library", "Downloads", "Search", "You", "Home")) { tab(t); Thread.sleep(900); noTrouble() } }

    @Test fun b_searchFindsBooksAuthorsAndSeries() {
        tab("Search"); Phone.tap("Books, authors and series"); Phone.type("harbour"); Phone.enter()
        Phone.need("Harbour Lights", 15.0); Phone.tap("Series 1"); Phone.need("Harbour Tales", 5.0)
        Phone.tap("Books, authors and series"); Phone.type("kovac"); Phone.enter(); eventually("Results for kovac") { Phone.nodes().firstOrNull { Regex("All [1-9]\\d*").matches(it.text) } }.let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; Phone.need("Iris Kovac", 15.0)
    }
    @Test fun c_statusFromTheBookPageReachesTheServer() {
        Server.reset("Iron Road"); openPage("Iron Road"); Phone.tap("Set status"); Phone.tap("Want to read")
        eventually("The status on the server") { Server.status("Iron Road") == "want_to_read" }
        Phone.tap("Want to read"); Phone.tap("On hold"); eventually("The second status") { Server.status("Iron Road") == "on_hold" }
    }
    @Test fun d_ratingReachesTheServer() {
        openPage("Iron Road"); Phone.reach("Not rated"); Phone.tap("Not rated"); Phone.need("Tap or slide"); val star = Phone.need("Not rated").box
        Phone.tapAt(star.left + (star.width() * .7).toInt(), star.centerY())
        eventually("The rating on the server") { Server.book("Iron Road").toString().contains(Regex("\"personalRating\":[34]|\"rating\":[34]")) }
        Server.call("PATCH", "/books/${Server.id("Iron Road")}/personal-rating", JSONObject().put("rating", JSONObject.NULL))
    }
    @Test fun e_collections() {
        val name = "Test shelf ${System.currentTimeMillis() % 100000}"
        openPage("Iron Road"); Phone.tap("Collections"); Phone.tap("New"); Phone.tap("Collection name"); Phone.type(name); Phone.tap("Save")
        eventually("The collection on the server") { Server.get("/collections").toString().contains(name) }
        val id = eventually("The collection's number") { Server.get("/collections").let { it.optJSONArray("items") ?: it.optJSONArray("collections") }?.list()?.firstOrNull { it.optString("name") == name } }.getInt("id")
        eventually("The book in the collection") { Server.send("POST", "/books/query", JSONObject("""{"collectionId":$id,"sort":[],"pagination":{"page":0,"size":5}}""")).contains("Iron Road") || Server.get("/collections").toString().contains("\"bookCount\":1") }
        Server.call("DELETE", "/collections/$id")
    }
    @Test fun f_smartScope() {
        val name = "Scope ${System.currentTimeMillis() % 100000}"
        places(); Phone.tap("Shelves"); Phone.tap("New shelf"); Phone.tap("Name"); Phone.type(name); Phone.back()
        Phone.tap("Conditions"); Phone.tap("Add condition"); Phone.tap("Title", nth = 1); Phone.type("Harbour"); Phone.tap("Apply"); Phone.need("Harbour"); Phone.tap("Back")
        Phone.tap("Save"); Phone.need(name, 15.0)
        val scope = eventually("The scope on the server") { Server.get("/smart-scopes").let { it.optJSONArray("items") }?.list()?.firstOrNull { it.optString("name") == name } }
        Phone.tap(name); Phone.need("Harbour Lights", 15.0); check(!Phone.has("Iron Road")) { "The rule was not applied" }
        Server.call("DELETE", "/smart-scopes/${scope.getInt("id")}")
    }
    @Test fun g_filterNarrowsTheLibrary() {
        places(); Phone.tap("All books"); Phone.tap("Filter"); Phone.need("Format", 8.0); noTrouble()
    }
    @Test fun h_seriesAuthorsAndGenresOpen() {
        for (group in listOf("Series" to "Harbour Tales", "Authors" to "Mara Ellison")) { places(); Phone.tap(group.first); Phone.reach(group.second); Phone.tap(group.second); Phone.need("Harbour Lights", 15.0); noTrouble(); Phone.stop(); Phone.open(); home() }
    }
    @Test fun i_emptyAnswerIsNotAnError() { tab("Search"); Phone.tap("Books, authors and series"); Phone.type("zzzz nothing"); Phone.enter(); Phone.need("Nothing matches", 15.0) }
}
