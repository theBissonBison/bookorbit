package app.perigee

import app.perigee.core.monthShort
import app.perigee.core.parseObj
import app.perigee.data.*
import app.perigee.ui.screens.HOME_SECTIONS
import app.perigee.ui.screens.WALL
import app.perigee.ui.screens.homeOrder
import app.perigee.ui.screens.wordOfTheDay
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

/** Which recordings are one book, what they are called, and the small rules of the pages that came with 1.6.0. */
class VersionsTest {
    private var next = 1
    private fun book(title: String, author: String? = "Jane Austen", more: String = "") = Book.of(parseObj("""{"id":${next++},"title":"$title","authors":[${if (author == null) "" else "\"$author\""}],"files":[{"id":9,"format":"m4b","role":"content"}]${if (more.isEmpty()) "" else ",$more"}}"""))

    @Test fun theNameOfTheWork() {
        for ((raw, work) in listOf(
            "Jane Eyre (Thandie Newton)" to "Jane Eyre", "Pride and Prejudice - [Headphones]" to "Pride and Prejudice", "Neverwhere: A BBC Radio 4 Full-Cast Dramatisation" to "Neverwhere", "Neverwhere (Unabridged)" to "Neverwhere",
            "Emma [Dramatized Adaptation]" to "Emma", "Emma: Unabridged" to "Emma", "Emma, Unabridged" to "Emma", "Dune - Audiobook" to "Dune", "Piranesi: A Novel" to "Piranesi", "Bleak House (2024)" to "Bleak House",
        )) assertEquals(raw, work, workTitle(raw))
        for (whole in listOf("Star Wars: Heir to the Empire", "Dune (Book 2)", "Beautiful Nightmare (Scared Sexy Collection #5)", "The Jane Austen Collection - Six Audible Dramas", "War and Peace, Part One", "Foundation (Part Two)", "Emma: The Audio Collection", "1984", "It (1)", "Harbour Tales: Volume 3"))
            assertEquals("Nothing that tells two books apart may go", whole, workTitle(whole))
        assertEquals("A title made of nothing else stays", "(Unabridged)", workTitle("(Unabridged)"))
    }
    @Test fun oneWorkHasOneKey() {
        assertEquals(workKey("The Hobbit"), workKey("Hobbit (Andy Serkis)")); assertEquals(workKey("Pride & Prejudice"), workKey("Pride and Prejudice")); assertEquals(workKey("Les Misérables"), workKey("Les Miserables: Unabridged"))
        assertNotEquals(workKey("Dune (Book 1)"), workKey("Dune (Book 2)")); assertNotEquals(workKey("Star Wars: Heir to the Empire"), workKey("Star Wars: Dark Force Rising")); assertNotEquals(workKey("Emma"), workKey("Emma Brown"))
    }
    @Test fun whichBooksGoTogether() {
        val a = book("Jane Eyre", "Charlotte Brontë"); val b = book("Jane Eyre (Thandie Newton)", "Charlotte Bronte"); val c = book("Pride and Prejudice - [Headphones]"); val d = book("Pride and Prejudice"); val other = book("Jane Eyre", "Paula Byrne"); val nobody = book("Emma", null); val nobody2 = book("Emma", "Unknown author"); val emma = book("Emma")
        assertEquals(listOf(setOf(a.id, b.id), setOf(c.id, d.id)), together(listOf(a, c, other, b, nobody, d, nobody2, emma)).map { l -> l.map { it.id }.toSet() })
        assertEquals("What somebody took apart stays apart", listOf(setOf(c.id, d.id)), together(listOf(a, b, c, d)) { x, y -> setOf(x, y) == setOf(a.id, b.id) }.map { l -> l.map { it.id }.toSet() })
        val text = Book.of(parseObj("""{"id":90,"title":"Emma","authors":["Jane Austen"],"files":[{"id":1,"format":"epub","role":"content"}]}""")); assertTrue("An ebook is no recording", together(listOf(emma, text)).isEmpty())
        val one = book("Tales", more = """"seriesId":4,"seriesIndex":"1""""); val two = book("Tales", more = """"seriesId":4,"seriesIndex":"2""""); assertTrue("Two numbers of a series are two books", together(listOf(one, two)).isEmpty())
        assertTrue(together(listOf(book("Untitled"), book("Untitled"))).isEmpty()); val many = (1..13).map { book("Persuasion") }; assertEquals("The server links ten at most", listOf(10, 3), together(many).map { it.size })
        assertEquals("The one that was begun leads", 2, together(listOf(book("Sanditon"), book("Sanditon", more = """"readingProgress":40"""))).single().let { l -> assertEquals(40.0, l[0].progress!!, .0); l.size })
    }
    @Test fun whatSetsAVersionApart() {
        assertEquals("BBC Radio 4", versionLabel(" BBC Radio 4 ", listOf("James McAvoy"), "Neverwhere", "BBC", 2013)); assertEquals("Read by Thandie Newton", versionLabel(null, listOf("Thandie Newton"), "Jane Eyre (Thandie Newton)", "Oxford", 1847))
        assertEquals("Read by A, B and 3 more", versionLabel("", listOf("A", "B", "C", "D", "E"), "X", null, null)); assertEquals("Headphones", versionLabel(null, emptyList(), "Pride and Prejudice - [Headphones]", null, 2025))
        assertEquals("A BBC Radio 4 Full-Cast Dramatisation", versionLabel(null, emptyList(), "Neverwhere: A BBC Radio 4 Full-Cast Dramatisation", "BBC", 2013)); assertEquals("Abridged", versionLabel(null, emptyList(), "Emma (Abridged)", null, 2004)); assertEquals("Naxos · 2004", versionLabel(null, emptyList(), "Emma (Unabridged)", "Naxos", 2004)); assertEquals("Reader not known", versionLabel(null, emptyList(), "Emma", " ", null))
    }
    @Test fun aCardKnowsHowManyVersionsItStandsFor() { assertEquals(3, book("A", more = """"linked":{"groupId":1,"memberCount":3,"books":[{"bookId":7},{"bookId":8}]}""").editions); assertEquals(0, book("A").editions) }

    @Test fun theWordWallComesAfterTheHighlights() {
        val all = HOME_SECTIONS.map { it.id }; assertEquals("highlights", all[all.indexOf(WALL) - 1]); assertEquals(all, homeOrder(emptyList()).map { it.id })
        val mine = listOf("reading", "upnext", "highlights", "recent", "continueReading", "continueListening", "want", "series", "discover", "pinned"); val got = homeOrder(mine).map { it.id }
        assertEquals("Also for somebody who moved things around", "highlights", got[got.indexOf(WALL) - 1]); assertEquals(mine, got - WALL); assertEquals(listOf("nonsense" to false), listOf("nonsense" to homeOrder(listOf("nonsense")).any { it.id == "nonsense" }))
    }
    @Test fun rowsThatCouldNotBeGatheredAreNotEmpty() {
        fun answer(text: String) = app.perigee.net.Api.nothingGathered(app.perigee.core.parseJson(text)!!)
        assertTrue(answer("""{"items":[{"id":"a","books":[],"failed":true},{"id":"b","books":[],"failed":true}]}"""))
        assertFalse("One row is there", answer("""{"items":[{"id":"a","books":[],"failed":true},{"id":"b","books":[],"failed":false}]}"""))
        for (t in listOf("""{"items":[{"id":"a","books":[],"failed":false}]}""", """{"items":[{"type":"your-week","data":null,"failed":true}]}""", """{"items":[]}""", """{"items":7}""", "[]", "{}", "null")) assertFalse(t, answer(t))
    }
    @Test fun aWordADay() {
        fun word(w: String, known: Boolean = false) = Word(w, null, null, null, null, known)
        val all = listOf("lamp", "tide", "gale", "reef", "buoy").map { word(it) }
        assertNull(wordOfTheDay(emptyList(), 1, 0)); assertEquals(wordOfTheDay(all, 20_000, 0), wordOfTheDay(all.reversed(), 20_000, 0)); assertEquals("Every tap shows one more until all were there", 5, (0..4).map { wordOfTheDay(all, 20_000, it)!!.word }.toSet().size); assertTrue("Not the same word every day", (20_000L..20_030L).map { wordOfTheDay(all, it, 0)!!.word }.toSet().size > 2)
        assertEquals("Words still to be learned come first", "reef", wordOfTheDay(listOf(word("lamp", true), word("reef")), 5, 7)!!.word); assertEquals("lamp", wordOfTheDay(listOf(word("lamp", true)), 5, 0)!!.word)
    }
    @Test fun monthsInThreeLetters() { val home = Locale.getDefault(); try { Locale.setDefault(Locale.US); assertEquals("Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec", (1..12).joinToString(" ") { monthShort(it) }); for (l in listOf(Locale.UK, Locale.GERMANY, Locale.FRANCE, Locale.JAPAN)) { Locale.setDefault(l); assertTrue("$l", (1..12).all { monthShort(it).codePointCount(0, monthShort(it).length) in 1..3 }) } } finally { Locale.setDefault(home) } }
}
