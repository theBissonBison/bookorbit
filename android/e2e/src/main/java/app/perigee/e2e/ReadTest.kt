package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ReadTest : Base() {
    private val book = "The Drowned Bell"
    /** A highlight left by an earlier run would be hit by the tap that hides the controls. */
    @org.junit.Before fun clean() = Server.unmark(book)
    private fun number() = Regex("\\d+").find(page())?.value?.toInt() ?: -1

    @Test fun a_turningPagesIsSavedOnTheServer() {
        Server.reset(book); read(book); hide(); val first = number()
        repeat(4) { val was = number(); forward(); eventually("Page ${was + 1}", 6) { number() == was + 1 }; Unit }
        check(number() == first + 4) { "Four taps went from page $first to ${number()}" }
        show(); Phone.tap("Close book"); eventually("The place on the server") { Server.percent(book) > 1.0 }
        check(Server.progress(book).any { it.optJSONObject("text")?.optString("cfi")?.startsWith("epubcfi(") == true }) { "The exact place is missing" }
    }
    @Test fun b_theBookOpensWhereItWasLeft() { read(book); check(number() >= 4) { "Opened at page ${number()}" } }

    @Test fun c_highlightNoteAndRemoval() {
        Server.reset(book)
        read(book); hide(); val s = Phone.size(); Phone.swipe(s.x / 2, (s.y * .4).toInt(), s.x / 2, (s.y * .4).toInt(), 850)
        Phone.need("Note"); val first = Phone.need("Copy").box; Phone.tapAt((s.x * .155).toInt(), first.top - (first.top - Phone.need("Ab").box.top) - Phone.need("Ab").box.height() - 30)
        val mark = eventually("The highlight on the server") { Server.marks(book).firstOrNull() }
        check(mark.getString("cfi").startsWith("epubcfi(") && mark.getString("text").isNotBlank()) { "The highlight has no exact place: $mark" }
        Phone.find("Close book", .5) ?: middle(); menu("Notes and highlights"); Phone.need(mark.getString("text"), 8.0)
        Server.unmark(book)
    }
    @Test fun d_bookmark() {
        val id = Server.id(book); val had = Server.get("/books/$id/bookmarks").getJSONArray("items").length()
        read(book); show(); Phone.tap("Add bookmark"); Phone.need("Remove bookmark", 5.0); eventually("The bookmark on the server") { Server.get("/books/$id/bookmarks").getJSONArray("items").length() == had + 1 }
        Server.get("/books/$id/bookmarks").getJSONArray("items").list().forEach { Server.call("DELETE", "/bookmarks/${it.getInt("id")}"); Server.call("DELETE", "/books/$id/bookmarks/${it.getInt("id")}") }
    }
    @Test fun e_searchInTheBook() { read(book); show(); menu("Search in book"); Phone.need("Search"); Phone.find("Search in this book", 2.0)?.let { Phone.tap("Search in this book") }; Phone.type("lantern"); Phone.enter(); eventually("Results", 25) { Phone.nodes().any { "lantern" in it.text && it.text.length > 25 } } }

    @Test fun f_contentsJumpAndReturn() {
        read(book); show(); val was = number(); Phone.tap("reader-title"); Phone.need("Contents"); val last = eventually("Chapters") { Phone.nodes().lastOrNull { it.text.startsWith("Chapter ") } }
        Phone.tapAt(last.box.centerX(), last.box.centerY()); eventually("Another page") { number().let { it > 0 && it != was } }; Phone.need("Return to"); Phone.tap("Return to"); eventually("The page from before") { number() == was }
    }
    @Test fun g_looksChangeAtOnce() {
        read(book); show(); Phone.tap("Reading options"); Phone.tap("More"); for (t in listOf("Theme", "Layout")) { Phone.tap(t); Thread.sleep(300); noTrouble() }
        Phone.tap("Scrolled"); Thread.sleep(700); Phone.tap("Paginated"); Phone.tap("Close options"); noTrouble()
    }
    /** Five presses in the same place are five steps, whatever appears beside the button. */
    @Test fun g_textSizeStepByStep() {
        read(book); show(); Phone.tap("Reading options"); Phone.need("Brightness"); Thread.sleep(400); val more = Phone.need("Larger text").box; val size = { Phone.nodes().first { it.text.toIntOrNull() in 6..32 }.text.toInt() }; val from = size()
        repeat(5) { Phone.tapAt(more.centerX(), more.centerY()); Thread.sleep(250) }; check(size() == from + 5) { "From $from to ${size()} in five steps" }
        // It counts for all books until it is kept to this one, and a book of its own can go back.
        Phone.tap("Only this book"); Phone.tap("This book"); Thread.sleep(400); Phone.tap("Text size"); eventually("The usual text size", 5) { size() == from }; Phone.tap("Close options"); noTrouble()
    }
    @Test fun h_turningTheLastPageFinishesTheBook() {
        Server.reset(book); read(book); show(); val s = Phone.need("Place in the book").box; Phone.tapAt(s.right - 4, s.centerY()); Thread.sleep(1200); hide()
        eventually("The end page", 40) { if (Phone.has("Back to the last page")) true else { forward(); Thread.sleep(500); false } }
        eventually("Read on the server") { Server.status(book) == "read" }; Server.reset(book)
    }
    @Test fun i_fastTurningNeverGetsStuck() {
        Server.reset(book); read(book); hide(); repeat(14) { forward() }; val s = Phone.size(); Thread.sleep(1500); val at = number(); check(at > 5) { "Only at page $at" }
        repeat(7) { Phone.tapAt((s.x * .07).toInt(), s.y / 2) }; Thread.sleep(1500); check(number() < at) { "Could not go back from $at" }
        // The turns still waiting are carried out first.
        var now = number(); while (true) { Thread.sleep(1200); val n = number(); if (n == now) break; now = n }; val was = Phone.names(); forward()
        // The numbers are those of the printed book. A screen can hold the beginnings of two of its pages, or none.
        eventually("One page on from $now", 6) { Phone.names() != was && number() in now..now + 2 }
    }
    @Test fun k_aResetElsewhereIsFollowedHere() {
        read(book); hide(); repeat(3) { forward(); Thread.sleep(700) }; show(); Phone.tap("Close book"); eventually("The place on the server") { Server.percent(book) > 1.0 }
        Server.reset(book); Thread.sleep(1500); read(book); check(number() in 1..2) { "Opened at page ${number()} after the reset" }
    }
    @Test fun j_aloneAndSideways() { read(book); Phone.turn(true); Thread.sleep(1500); noTrouble(); Phone.turn(false); show() }
}
