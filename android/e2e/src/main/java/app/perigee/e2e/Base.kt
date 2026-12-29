package app.perigee.e2e

import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Every test starts signed in, at Home, with a freshly started app. */
abstract class Base {
    @get:Rule val camera = object : TestWatcher() {
        override fun failed(e: Throwable, d: Description) { runCatching { Phone.save("${d.testClass.simpleName}-${d.methodName}") } }
    }

    @Before fun begin() { Phone.turn(false); Phone.online(true); Phone.stop(); Server.congratulated(); Phone.open(); home() }

    companion object {
        fun home() {
            val at = eventually("The app opening", 40) { if (Phone.has("Server address")) "out" else if (Phone.all("Library").isNotEmpty() && Phone.all("Requests").isNotEmpty()) "in" else null }
            if (at == "out") signIn()
        }

        /** On a phone that has just started, the keyboard may swallow Enter. The buttons do the same. */
        fun typeIn(address: String, key: String) {
            Phone.fill("books.example.com", address); Phone.enter(); if (Phone.find("bok_…", 5.0) == null && Phone.has("Continue")) Phone.tap("Continue")
            Phone.fill("bok_…", key); Phone.enter(); if (Phone.find("Requests", 6.0) == null && Phone.has("Scan a code")) Phone.tap("Sign in")
        }
        fun signIn(key: String = Server.key) {
            typeIn(Server.address, key)
            Phone.find("Sign in to this server?", 1.5)?.let { Phone.tap("Sign in", nth = 0) }
            Phone.need("Requests", 30.0)
        }

        fun tab(name: String) { Phone.find(name, 6.0); val n = Phone.nodes().lastOrNull { it.text == name && it.box.centerY() > Phone.size().y * .8 } ?: Phone.need(name); Phone.tapAt(n.box.centerX(), n.box.centerY()) }

        /** Plays the book whose page is open. The button says what it will do: start, or go on. */
        fun sound() = (Phone.find("Resume", 1.5) ?: Phone.find("Continue listening", 1.0) ?: Phone.need("Listen")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }

        /** What is on this phone: a page under You. */
        fun downloads() { tab("You"); Thread.sleep(400); tab("You"); Phone.reach("Downloads"); Phone.tap("Downloads"); Phone.need("Back", 6.0); Thread.sleep(500) }

        /** Finds a book by its name and opens its page. */
        fun openPage(title: String) {
            // A book that was opened there before still lies on top.
            tab("Search"); if (Phone.find("Books, authors and series", 1.5) == null) tab("Search"); Phone.fill("Books, authors and series", title, 12.0); Phone.enter()
            eventually("The search result for $title", 20) { val player = Phone.all("mini-player").firstOrNull { it.id == "mini-player" }?.box; Phone.all(title).firstOrNull { !it.editable && it.box.top > Phone.size().y * .2 && player?.contains(it.box) != true } }.let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }
            Phone.need("book-title", 20.0)
        }
        fun read(title: String) { openPage(title); val n = Phone.find("Continue reading", 1.0) ?: Phone.need("Read"); Phone.tapAt(n.box.centerX(), n.box.centerY()); Phone.need("Close book", 30.0); eventually("The first page of $title", 40) { Phone.nodes().any { Regex("Page \\d+ of \\d+").matches(it.text) } }; Thread.sleep(500) }
        /** On the page of a book that is on this phone. */
        fun removeDownload() { Phone.tap("Downloaded"); Phone.tap("Remove download"); Phone.find("Remove", 2.0)?.let { Phone.tap("Remove") }; Thread.sleep(1500) }
        fun page(): String = Phone.nodes().firstOrNull { it.id == "reader-page" || Regex("Page \\d+ of \\d+").matches(it.text) }?.text.orEmpty()
        fun menu(item: String) { show(); Phone.tap("Reader menu"); Phone.need(item); Thread.sleep(350); Phone.tap(item) }
        /** Everything about the inside of the open book is behind one button, on five pages. */
        fun contents(tab: String) { show(); Phone.tap("Contents"); Phone.need("Notebook"); Thread.sleep(450); if (tab != "Contents") Phone.tap(tab) }
        fun middle() { val s = Phone.size(); Phone.tapAt(s.x / 2, (s.y * .46).toInt()) }
        fun forward() { val s = Phone.size(); Phone.tapAt((s.x * .93).toInt(), s.y / 2) }
        /** Hides the controls when they show. */
        fun hide() { if (Phone.has("Close book")) { middle(); check(Phone.gone("Close book", 5.0)) { "The controls stayed" }; Thread.sleep(300) } }
        fun show() { if (!Phone.has("Close book")) { middle(); Phone.need("Close book", 5.0) } }
        /** Says yes when the phone asks whether the app may use the camera. */
        /** The small player goes away when it is pushed down. */
        fun closePlayer() { val b = Phone.all("mini-player").first().box; Phone.swipe(b.centerX(), b.top + 12, b.centerX(), b.top + 12 + 260, 320); check(until(6) { Phone.all("mini-player").isEmpty() }) { "The small player stayed" } }
        private fun until(seconds: Int, there: () -> Boolean): Boolean { val end = android.os.SystemClock.uptimeMillis() + seconds * 1000L; while (!there()) { if (android.os.SystemClock.uptimeMillis() > end) return false; Thread.sleep(120) }; return true }
        fun allowCamera() { Phone.find("While using the app", 2.5)?.let { Phone.tap("While using the app"); Thread.sleep(800) } }
        /** The library with every book in it, whatever the tab was left at. */
        fun allBooks() { tab("Library"); Thread.sleep(600); while (Phone.exactly("Back")) { Phone.tap("Back"); Thread.sleep(500) }; if (!Phone.has("Filter")) { val top = Phone.nodes().first { it.text.isNotEmpty() && it.box.top < 300 && it.box.left < 400 }; Phone.tapAt(top.box.centerX(), top.box.centerY()); Phone.tap("All books") }; Phone.need("Filter", 8.0); Thread.sleep(800) }
        fun noTrouble() { val bad = Phone.nodes().firstOrNull { n -> TROUBLE.any { it in n.text } }; check(bad == null) { "Trouble on screen: ${bad?.text}" } }
        private val TROUBLE = listOf("went wrong", "Can't reach", "can't be opened", "could not", "Try again", "Not saved", "stopped working", "Exception", "null")
    }
}
