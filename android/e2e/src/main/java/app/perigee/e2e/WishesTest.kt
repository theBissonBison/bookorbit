package app.perigee.e2e

import android.graphics.Color
import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import kotlin.math.abs

/** What the owner asked for on December 26, 2026, one test for each wish that can be checked. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WishesTest : Base() {
    private fun fresh() { Phone.stop(); Phone.open(); home(); tab("Home"); Thread.sleep(2500) }
    private fun hue(c: Int) = FloatArray(3).also { Color.colorToHSV(c, it) }
    private fun light(c: Int) = (Color.red(c) * .3 + Color.green(c) * .59 + Color.blue(c) * .11)

    @Test fun a_theSkyTakesTheColourOfTheCover() {
        fresh(); val s = Phone.size()
        fun sky(): Int { val p = Phone.picture().copy(android.graphics.Bitmap.Config.ARGB_8888, false); val l = (0 until 40).map { p.getPixel(12 + it, (s.y * .42).toInt()) }.sortedBy(::light); return l[l.size / 2] }
        val colours = (1..5).map { val c = sky(); Phone.swipe((s.x * .85).toInt(), (s.y * .28).toInt(), (s.x * .15).toInt(), (s.y * .28).toInt()); Thread.sleep(1600); c }
        val hues = colours.map { hue(it)[0] }; check(hues.any { a -> hues.any { b -> minOf(abs(a - b), 360 - abs(a - b)) > 40 } }) { "The sky keeps one colour: ${colours.map(Integer::toHexString)}" }
        val b = Phone.nodes().first { it.text.startsWith("Continue") && it.box.top > s.y * .4 }.box; val p = Phone.picture().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val button = p.getPixel((s.x * .12).toInt(), b.centerY()); val beside = p.getPixel(6, b.centerY()); check(light(button) < light(beside) - 6) { "The button ${Integer.toHexString(button)} is not darker than the sky ${Integer.toHexString(beside)}" }
    }
    @Test fun b_allCoversAreOfOneHeight() {
        allBooks(); Phone.tap("Audiobooks"); Thread.sleep(2500); Phone.need("The Lighthouse Atlas")
        // Wide and slim covers stand side by side. Were one taller, the title below it would stand lower than its neighbour's.
        val names = listOf("Winter Signals", "The Quiet Harbour", "A Year at Sea", "The Lighthouse Atlas", "Night Trains", "The Sleeper Car", "Cold Causeway"); val (left, right) = Phone.nodes().filter { it.text in names }.groupBy { it.text }.values.map { l -> l.maxBy { it.box.top }.box }.sortedBy { it.top }.partition { it.left < Phone.size().x * .4 }
        val rows = left.zip(right); check(rows.size >= 2 && rows.all { (a, b) -> abs(a.top - b.top) < 4 }) { "Titles stand at ${rows.map { (a, b) -> a.top to b.top }}" }; Phone.tap("Audiobooks"); Thread.sleep(800)
    }
    @Test fun c_theTabsStay() { allBooks(); repeat(3) { Phone.down() }; val s = Phone.size(); for (t in listOf("Home", "Library", "Search", "Requests", "You")) check(Phone.nodes().any { it.text == t && it.box.centerY() > s.y * .85 }) { "$t is gone while scrolling" } }
    @Test fun d_homeIsAlwaysHome() { fresh(); val s = Phone.size(); Phone.tapAt(s.x / 2, (s.y * .28).toInt()); Phone.need("book-title", 15.0); tab("Library"); Thread.sleep(700); tab("Home"); Phone.need("Home screen settings", 5.0); check(!Phone.has("book-title")) { "Home still shows the book" } }
    @Test fun o_theNordVersionOfTheFirstIcon() { try { useIcon("Orbit, glossy", "Orbit Nord"); check(launcher().single().endsWith("IconNord")) { "The launcher shows ${launcher()}" } } finally { useIcon("Orbit, glossy", "Orbit Blue") }; check(launcher().single().endsWith("IconBlue")) }
    @Test fun e_aWordGoesOnTheWallOnlyWithThePlus() {
        fun wall() { Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Word wall"); Phone.tap("Word wall"); Thread.sleep(1200) }
        fun words() = Phone.nodes().filter { it.label.startsWith("Actions for ") }.map { it.label.removePrefix("Actions for ") }
        wall(); while (words().isNotEmpty()) { Phone.tap("Actions for ${words()[0]}"); Thread.sleep(300); Phone.tap("Remove"); Thread.sleep(700) }
        Server.reset("The Drowned Bell"); read("The Drowned Bell"); hide(); val s = Phone.size(); var spot = .5
        while (true) { Phone.swipe(s.x / 2, (s.y * spot).toInt(), s.x / 2, (s.y * spot).toInt(), 850); if (Phone.find("Look up", 3.0) != null) break; spot += .03; check(spot < .75) { "No word to select" } }
        Phone.tap("Look up"); Phone.need("Word wall", 10.0); Thread.sleep(2500); Phone.tap("Done"); Thread.sleep(600); wall(); check(Phone.has("No words yet")) { "Looking a word up was enough to put it on the wall" }
        read("The Drowned Bell"); hide(); Phone.swipe(s.x / 2, (s.y * spot).toInt(), s.x / 2, (s.y * spot).toInt(), 850); Phone.tap("Look up"); Phone.need("Dictionary", 10.0); Thread.sleep(2500); Phone.tap("Word wall"); Phone.need("On your word wall", 5.0); Thread.sleep(800)
        wall(); val word = words().single(); check(Phone.nodes().any { it.text.contains(word) && it.text.length > word.length + 25 }) { "No passage with '$word': ${Phone.names()}" }; Phone.need("The Drowned Bell"); check(!Phone.has("No meaning saved") || word.none(Char::isLetter)) { "No meaning for '$word'" }
        Phone.tap("Actions for $word"); Thread.sleep(300); Phone.tap("Go to the passage"); eventually("The book at the passage", 40) { Phone.nodes().any { Regex("Page \\d+ of \\d+").matches(it.text) } }; noTrouble()
    }
    @Test fun f_aChangeCountsForAllBooksOrThisOne() {
        fun size(j: JSONObject) = j.optInt("fontSize", 16)
        fun all() = size(Server.get("/reader/defaults").optJSONObject("epub") ?: JSONObject())
        val file = Server.book("Harbour Lights").getJSONArray("files").let { l -> (0 until l.length()).map { l.getJSONObject(it) }.first { it.getString("format") == "epub" }.getInt("id") }
        fun own() = Server.get("/reader/preferences/$file").optJSONObject("settings") ?: JSONObject()
        val was = all(); read("Harbour Lights"); show(); Phone.tap("Reading options"); Phone.need("Brightness"); val more = Phone.need("Larger text").box; Phone.tapAt(more.centerX(), more.centerY()); eventually("The change for all books", 15) { all() == was + 1 }
        Phone.tap("Only this book"); eventually("The change for this book only", 15) { all() == was && size(own()) == was + 1 }
        Phone.tap("This book"); Thread.sleep(400); Phone.tap("Text size"); eventually("Back to the default", 15) { !own().has("fontSize") }; Phone.tap("Close options")
    }
    @Test fun g_theSmallPlayerStepsBackAndIsPushedAway() {
        openPage("The Lighthouse Atlas"); sound(); Phone.need("player-time", 20.0); Phone.tap("Chapters"); Phone.tap("Chapter 5"); Phone.gone("Search chapters"); Thread.sleep(2500); Phone.tap("Pause"); Phone.tap("Shrink player"); Thread.sleep(700)
        check(!Phone.has("Close player")) { "A button to close stands beside play" }; Phone.tap("Back 15 seconds"); Phone.need("Chapter 4", 5.0); closePlayer(); noTrouble()
    }
    @Test fun h_theVoiceEndsWithOneTap() { read("Amber Road"); show(); Phone.tap("Listen"); Phone.need("Next sentence", 30.0); Thread.sleep(1500); Phone.tap("Stop listening"); check(Phone.gone("Next sentence", 6.0)) { "The voice goes on" } }
    @Test fun i_sidewaysTheTabsStandAtTheSide() {
        fresh(); try { Phone.turn(true); Thread.sleep(2500); val s = Phone.size(); for (t in listOf("Home", "Library", "Search", "Requests", "You")) check(Phone.nodes().any { it.text == t && it.box.centerX() < s.x * .25 }) { "$t is not at the side: ${Phone.nodes().filter { it.text == t }}" }; tabAtSide("Library"); Phone.need("On this phone", 6.0) } finally { Phone.turn(false); Thread.sleep(1500) }
    }
    private fun tabAtSide(name: String) { val n = Phone.nodes().first { it.text == name && it.box.centerX() < Phone.size().x * .25 }; Phone.tapAt(n.box.centerX(), n.box.centerY()) }
    @Test fun j_whatIsOnThisPhone() {
        openPage("Harbour Lights"); if (!Phone.has("Downloaded")) { Phone.tap("Download"); Phone.need("Downloaded", 40.0) }; tab("You"); tab("You"); Phone.need("Downloads"); check(Phone.nodes().any { Regex("\\d+ books? · .+").matches(it.text) }) { "You does not say what is on this phone: ${Phone.names()}" }
        allBooks(); Thread.sleep(1500); val other = listOf("Coast Survey", "Heron Road", "Opal Road", "Violet Road", "Dune Winter", "Zephyr Road").firstOrNull { Phone.has(it) } ?: error("No book that was never opened: ${Phone.names()}"); Phone.online(false); try { Phone.tap("On this phone"); Phone.need("Harbour Lights", 8.0); check(!Phone.has(other)) { "It shows a book that is not here" }; noTrouble() } finally { Phone.online(true); Phone.tap("On this phone") }
    }
    @Test fun k_noGoalsAnywhere() {
        fresh()
        fun none(where: String) = check(Phone.nodes().none { "goal" in it.text.lowercase() || "projected" in it.text }) { "$where still speaks of a goal" }
        none("Home"); tab("You"); tab("You"); Phone.tap("Activity"); Phone.need("Days read", 20.0); none("Activity"); Phone.need("Words added"); check(Phone.nodes().any { "day by day" in it.label }) { "The wheel is missing" }; check(!Phone.has("Achievements")) { "Achievements are still there" }; repeat(4) { Phone.down(); none("Activity") }
    }
    @Test fun l_theMatteIcons() {
        try { useIcon("Orbit, matte", "Nord aurora"); check(launcher().single().endsWith("IconMatteAurora")) { "The launcher shows ${launcher()}" } } finally { useIcon("Orbit, glossy", "Orbit Blue") }; check(launcher().single().endsWith("IconBlue")) { "The launcher shows ${launcher()}" }
    }
    /** The app is dark while Android is light, and the phone is turned. */
    @Test fun p_theClockIsReadable() {
        fun look(name: String) { Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Settings"); Phone.tap("Settings"); Phone.tap("Appearance"); Phone.need(name, 8.0); Phone.tap(name); Thread.sleep(900) }
        fun readable(where: String) {
            val b = Phone.picture().copy(android.graphics.Bitmap.Config.ARGB_8888, false); val all = ArrayList<Int>()
            for (y in 0 until (b.height * .055).toInt()) for (x in (b.width * .04).toInt() until (b.width * .3).toInt()) { val c = b.getPixel(x, y); all += (android.graphics.Color.red(c) * 3 + android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10 }
            val ground = all.sorted()[all.size / 2]; val most = all.maxOf { kotlin.math.abs(it - ground) }; check(most > 110) { "The clock cannot be read $where: $most of 255 between it and what is behind it" }
        }
        try { for (name in listOf("Dark", "Light")) { look(name); readable("with $name"); Phone.turn(true); readable("with $name, sideways"); Phone.turn(false); readable("with $name, turned back") } } finally { Phone.turn(false); look("System") }
    }
    private fun useIcon(drawing: String, name: String) {
        Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Settings"); Phone.tap("Settings"); Phone.tap("Appearance"); choose(drawing); choose("$drawing, $name"); Thread.sleep(2500)
    }
    private fun choose(name: String) { if (Phone.reach(name, 20).box.centerY() > Phone.size().y * .7) Phone.down(.2); val n = Phone.nodes().last { it.label == name || it.text == name }; Phone.tapAt(n.box.centerX(), n.box.centerY()); Thread.sleep(600) }
    private fun launcherShows(end: String) = eventually("The icon $end", 10) { launcher().single().endsWith(end) }
    /** The drawings chosen on December 30, 2026. Exactly one icon is on the home screen at any time. */
    @Test fun q_theSixNewIcons() {
        try {
            for ((drawing, name, id) in listOf(Triple("Shelf", "Forest", "IconShelfForest"), Triple("Open book", "Wine", "IconOpenBookWine"), Triple("Bookmark", "Nord light", "IconBookmarkSnow"), Triple("Stack", "Classic", "IconStackClassic"), Triple("Read and listen", "Ocean", "IconListenOcean"), Triple("Growing book", "Black", "IconGrowingInk"))) {
                useIcon(drawing, name); launcherShows(id); check(Phone.nodes().count { it.label.startsWith("$drawing, ") } == 6) { "$drawing has other than six colours: ${Phone.names()}" }; Phone.save("icon-$id")
            }
            choose("Orbit, glossy"); Phone.reach("Orbit, glossy, Emerald Orbit"); for (n in listOf("Aurora", "Silver Orbit")) check(!Phone.has("Orbit, glossy, $n")) { "$n is still offered" }
        } finally { useIcon("Orbit, glossy", "Orbit Blue") }
        launcherShows("IconBlue"); noTrouble()
    }
    private fun launcher() = Phone.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER ${Phone.app}").lines().map { it.trim() }.filter { "/" in it }.map { it.substringAfter("/") }
    @Test fun m_oneContentsButtonInTheReader() {
        read("Harbour Lights"); show(); check(Phone.has("Add bookmark") || Phone.has("Remove bookmark")) { "No bookmark button" }; Phone.tap("Reader menu"); Phone.need("Find page by photo"); Thread.sleep(400)
        for (n in listOf("Characters and places", "Auto page turn")) check(Phone.has(n)) { "$n is missing in the menu" }; check(Phone.has("Download") || Phone.has("Remove download")) { "Download is missing in the menu" }
        for (n in listOf("Search in book", "Notes and highlights", "Bookmarks", "Timeline")) check(!Phone.has(n)) { "$n is still in the menu" }; Phone.save("reader-menu"); Phone.back(); Thread.sleep(500)
        contents("Contents"); for (n in listOf("Search", "Notebook", "Bookmarks", "Timeline")) check(Phone.has(n)) { "$n is missing behind the contents button" }; Phone.save("reader-contents"); for (n in listOf("Bookmarks", "Timeline", "Notebook", "Search")) { Phone.tap(n); Thread.sleep(700); noTrouble() }; Phone.tap("Done"); Phone.need("Close book", 5.0); Thread.sleep(500); Phone.tap("Close book"); Phone.need("book-title"); read("Field Notes on Tides"); show(); Phone.tap("Contents"); Phone.need("Pages"); Thread.sleep(500); noTrouble(); Phone.save("reader-pdf-contents")
    }
    /** Whatever floats over a page keeps the taps that miss its buttons. */
    @Test fun n_barsLetNothingThrough() {
        allBooks(); val s = Phone.size(); val at = Phone.nodes().filter { it.id.startsWith("tab-") }.sortedBy { it.box.left }; check(at.size == 5) { "Tabs: ${at.map { it.id }}" }; val low = (at[0].box.bottom + s.y) / 2; check(low in at[0].box.bottom + 1 until s.y) { "No room below the tabs: ${at[0].box}, ${s.y}" }
        val spots = (0..3).map { (at[it].box.right + at[it + 1].box.left) / 2 to at[it].box.centerY() } + (0..4).map { at[it].box.centerX() to low } + (at[0].box.left + 2 to at[0].box.top + 2)
        for ((i, spot) in spots.withIndex()) {
            allBooks(); Phone.tapAt(spot.first, spot.second); Thread.sleep(900); check(!Phone.has("book-title") && !Phone.has("Close book")) { "A tap at $spot opened the book behind the bar" }
            val on = Phone.nodes().filter { it.id.startsWith("tab-") }.indexOfFirst { it.on }; val near = if (i < 4) listOf(i, i + 1) else if (i < 9) listOf(i - 4) else listOf(0); check(on in near) { "A tap at $spot opened tab $on, not one of $near" }
        }
        read("Harbour Lights"); show(); val title = Phone.need("reader-title").box; val page = page(); for (y in listOf(title.top - 4, title.bottom + 4)) { Phone.tapAt(title.centerX(), y); Thread.sleep(900); check(Phone.has("Close book")) { "A tap beside the title went to the page" } }; check(page() == page) { "The page turned" }
        Phone.tapAt(s.x / 2, (s.y * .46).toInt()); check(Phone.gone("Close book", 5.0)) { "The controls do not hide any more" }
    }
}
