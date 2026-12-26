package app.perigee

import app.perigee.core.parseObj
import app.perigee.data.*
import app.perigee.reader.Engine
import app.perigee.reader.Help
import app.perigee.reader.Names
import app.perigee.reader.PictureSource
import app.perigee.ui.screens.spreads
import app.perigee.ui.screens.works
import app.perigee.ui.theme.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    /** Fails when the web client's page engine changes so much that the app's corrections no longer fit. */
    @Test fun theEngineCorrectionsStillFit() {
        val source = File("../../client/public/assets/foliate/paginator.js").readText(); val fixed = Engine.fix(source)
        assertNotNull("The page engine changed. Look at reader/Engine.kt.", fixed); assertTrue("finally { this.#locked = false" in fixed!! && "#wish" in fixed); val open = { t: String -> t.count { it == '{' } - t.count { it == '}' } }; assertEquals(open(source), open(fixed))
        assertTrue(Engine.fixes("/assets/foliate/paginator.js")); assertFalse(Engine.fixes("/assets/foliate/view.js")); assertNull(Engine.fix("something else"))
    }
    @Test fun pagesInTheOrderPeopleCount() = assertEquals(listOf("p1.jpg", "p2.jpg", "p10.jpg", "p10b.jpg", "Q1.jpg"), listOf("Q1.jpg", "p10b.jpg", "p10.jpg", "p2.jpg", "p1.jpg").sortedWith(PictureSource.NATURAL))
    @Test fun pagesSideBySide() {
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), spreads(3, "none", true)); assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), spreads(5, "odd", false)); assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4)), spreads(5, "even", false))
        assertEquals(5, spreads(5, "auto", false).size); assertEquals(3, spreads(5, "auto", true).size); assertEquals(emptyList<List<Int>>(), spreads(0, "even", true))
    }
    @Test fun formats() { assertEquals(Kind.Ebook, kindOf("EPUB")); assertEquals(Kind.Audio, kindOf("m4b")); assertEquals(Kind.Comic, kindOf("cb7")); assertEquals(Kind.Pdf, kindOf("djvu")); assertEquals(Kind.None, kindOf(null)) }
    @Test fun statuses() { for (s in Status.entries) assertEquals(s, Status.of(s.key)); assertNull(Status.of("gone")) }
    @Test fun aBookFromTheServer() {
        val b = Book.of(parseObj("""{"id":7,"title":" ","authors":[{"name":"Mara Ellison"}],"readingProgress":42.5,"readStatus":{"status":"reading"},"files":[{"id":1,"format":"M4B","role":"content","sizeBytes":5},{"id":2,"format":"epub","role":"primary","sizeBytes":9}]}"""))
        assertEquals("Untitled", b.title); assertEquals("Mara Ellison", b.author); assertTrue(b.started); assertEquals("epub", b.primary?.format); assertTrue(b.hasAudio)
    }
    @Test fun nothingBreaksOnMissingValues() { val b = Book.of(parseObj("{}")); assertEquals("Untitled", b.title); assertNull(b.primary); assertFalse(b.started); assertEquals("Unknown author", b.author) }
    @Test fun oneWorkFromSeveralBookSites() {
        val l = listOf("""{"title":"Dracula","authors":["Bram Stoker"]}""", """{"title":"Dracula: A Novel","authors":["Abraham Stoker"],"coverUrl":"x"}""", """{"title":"Drácula","authors":["B. Stoker"],"publishedYear":1897}""", """{"title":"Carmilla","authors":["Sheridan Le Fanu"]}""").map(::parseObj)
        val w = works(l); assertEquals(2, w.size); assertEquals(3, w[0].all.size); assertEquals(1897, w[0].year); assertEquals("x", w[0].cover)
    }
    @Test fun namesInAStory() {
        val t = "Then Captain Vale spoke. The lamp fell, and Captain Vale laughed. She saw Ada in Greywater, and Ada left; when Ada came to Greywater again, only Captain Vale was in Greywater. The the the the."
        val found = Names.find(listOf(t)).map { it.first }; assertTrue(found.toString(), "Captain Vale" in found && "Ada" in found && "Greywater" in found); assertFalse("The" in found); assertEquals("ada-quill", Names.key("Ada  Quill")); assertEquals("zoe", Names.key("Zoë"))
    }
    @Test fun onlyWhatFitsIsSentForHelp() {
        val read = List(400) { "Paragraph $it. " + "The sea was calm. ".repeat(20) + if (it == 37) "Ada hid the letter." else "" }
        assertEquals(emptyList<String>(), Help.pick(emptyList(), listOf("Ada"), 24_000)); val p = Help.pick(read, listOf("letter"), 24_000)
        assertTrue(p.size <= 24 && p.all { it.length <= 12_000 } && p.sumOf { it.length } <= 26_000); assertTrue("The passage that was asked about is missing", p.any { "Ada hid the letter" in it }); assertTrue("The last page is missing", p.takeLast(3).any { "Paragraph 399" in it })
    }
    @Test fun nordUsesOnlyNord() {
        val all = with(Nord) { listOf(n0, n1, n2, n3, n4, n5, n6, n7, n8, n9, n10, n11, n12, n13, n14, n15, night, dusk) }.toSet(); val d = Nord.dark
        for (c in listOf(d.accent, d.onAccent, d.top, d.middle, d.bottom, d.card, d.sheet, d.selectedRow, d.segment, d.quiet, d.line, d.field, d.text, d.text2, d.warn, d.good, d.star)) assertTrue("$c", c in all)
        assertEquals(Nord.night, d.middle); assertEquals(Nord.n8, d.accent); assertEquals(Nord.n6, d.text); assertEquals(Nord.n14, d.good); assertEquals(Nord.n13, d.warn)
val light = { c: androidx.compose.ui.graphics.Color -> listOf(c.red to .2126, c.green to .7152, c.blue to .0722).sumOf { (x, w) -> w * if (x <= .04045f) x / 12.92 else Math.pow((x + .055) / 1.055, 2.4) } }
        val clear = { a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color -> (maxOf(light(a), light(b)) + .05) / (minOf(light(a), light(b)) + .05) }
        assertTrue("The page is too bright", clear(d.text, d.middle) > 14); assertTrue(clear(d.text, d.card) > 12); assertTrue(clear(d.text2, d.card) > 10); assertTrue(clear(d.accent, d.card) > 7); assertTrue("Red can not be read", clear(d.danger, d.card) > 4.5); assertTrue(clear(d.text, d.selectedRow) > 7); assertTrue(clear(Nord.light.text, Nord.light.card) > 7); assertTrue(clear(d.onAccent, d.accent) > 4.5)
    }
}
