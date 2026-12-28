package app.perigee

import app.perigee.core.jo
import app.perigee.core.parseObj
import app.perigee.data.Compared
import app.perigee.data.Order
import app.perigee.notify.*
import org.junit.Assert.*
import org.junit.Test

class NotifyTest {
    private val push = """{"v":1,"type":"offer","requestId":12,"offerId":"a7","title":"Is this the right one?","text":"Bleak House, found at an indexer","kind":"audiobook","match":71,"compare":[
        {"field":"title","verdict":"same","wanted":"Bleak House","found":"Bleak House"},
        {"field":"narrator","verdict":"same","wanted":"Sean Barrett","found":"Sean Barrett"},
        {"field":"recording","verdict":"unknown","wanted":"Unabridged","found":null},
        {"field":"format","verdict":"unknown","wanted":null,"found":"M4B, 64 kbps"},
        {"field":"year","verdict":"close","wanted":"2024","found":"2023"},
        {"field":"duration","verdict":"different","wanted":"35 h 14 min","found":"32 h 58 min"},
        {"field":"language","verdict":"unknown","wanted":null,"found":null}]}"""

    private fun question(vararg c: Compared) = Question(1, "x", "Bleak House", c.toList())
    private fun order(state: String, more: String = "") = Order(parseObj("""{"requestId":12,"state":"$state","edition":{"title":"Bleak House","kind":"audiobook"}$more}"""))

    @Test fun anOfferIsComparedDifferencesFirst() {
        val q = Message.of(push)!!.question()!!
        assertEquals(12, q.request); assertEquals("a7", q.offer); assertEquals("Bleak House", q.book)
        assertEquals(listOf("Length: 32 h 58 min instead of 35 h 14 min", "Recording: not stated, wanted Unabridged", "Year: 2023, close to 2024", "Read by: Sean Barrett (as wanted)", "Format: M4B, 64 kbps"), q.lines().map { "${it.label}: ${it.text}" })
        assertEquals("Bleak House. Different: length", q.short())
    }
    @Test fun anotherTitleIsNotHidden() {
        val q = question(Compared("title", "different", "Bleak House", "Hard Times"), Compared("author", "same", "Charles Dickens", null))
        assertEquals("Title: Hard Times instead of Bleak House", q.lines().first().let { "${it.label}: ${it.text}" }); assertEquals("Author: Charles Dickens (as wanted)", q.lines().last().let { "${it.label}: ${it.text}" })
        assertEquals("Bleak House. Different: title", q.short())
    }
    @Test fun theShortLineSaysWhatIsNotCertain() {
        assertEquals("Bleak House. Everything fits", question(Compared("narrator", "same", "A", "A")).short())
        assertEquals("Bleak House. Not certain: narrator", question(Compared("narrator", "unknown", "A", null)).short())
        assertEquals("Bleak House", question().short())
    }
    @Test fun longAndBrokenTextsStayOnOneLine() {
        val f = facts(listOf(Compared("narrator", "different", "x".repeat(500), "One\nTwo\t Three"))).single()
        assertFalse('\n' in f.text); assertTrue(f.text.startsWith("One Two Three instead of xxx")); assertTrue(f.text.length < 100)
        assertEquals("Bit rate", facts(listOf(Compared("bit_rate", "different", "a", "b"))).single().label)
    }
    @Test fun whatIsNoMessageIsNotTakenForOne() {
        for (t in listOf("", "null", "[]", "hello", "{}", """{"type":"surprise","requestId":1}""", """{"type":"offer","requestId":12}""", """{"type":"offer","offerId":"a"}""", """{"type":"offer","offerId":" ","requestId":1}""", """{"type":"available","requestId":null}""")) assertNull(t, Message.of(t))
        assertEquals(About.Test, Message.of("""{"type":"test","requestId":null,"compare":null}""")!!.about)
        val m = Message.of("""{"type":"available","requestId":5,"kind":"ebook","title":7,"compare":"none"}""")!!; assertEquals(false, m.audio); assertEquals("7", m.title); assertNull(m.question())
    }
    @Test fun withoutAComparisonTheServersWordsNameTheBook() = assertEquals("Bleak House", Message.of("""{"type":"offer","requestId":1,"offerId":"a","text":"Bleak House"}""")!!.question()!!.book)

    @Test fun anOrderAsksOnlyWhileItsOfferIsOpen() {
        val offer = ""","offer":{"id":"a7","compare":[]}"""
        assertEquals("a7", order("offered", offer).question()!!.offer)
        assertNull(order("downloading", offer).question()); assertNull(order("offered").question())
        assertNull("The offer goes to the one who ordered", order("offered", "$offer,\"joined\":true").question())
    }

    @Test fun anOfferIsShownOnceAlsoAfterARestart() {
        val once = Told().offer("a7")!!
        assertNull(once.offer("a7")); assertNotNull(once.offer("b1"))
        val again = Told.of(parseObj(once.with(12, "offered").json().toString())); assertNull(again.offer("a7")); assertEquals("offered", again.states[12])
    }
    @Test fun aStateIsNewsOnce() {
        val t = Told().with(12, "searching")
        assertTrue(t.news(12, "waiting")); assertFalse(t.with(12, "waiting").news(12, "waiting")); assertFalse("The push came first", t.with(12, "available").news(12, "available"))
        assertTrue("It searched again in between", t.with(12, "waiting").with(12, "searching").news(12, "waiting"))
        for (s in listOf("searching", "downloading", "offered", "cancelled", "pending", "test")) assertFalse(s, t.with(12, "x").news(12, s))
    }
    @Test fun aNewPhoneDoesNotAnnounceThePast() { assertFalse(Told().news(3, "available")); assertTrue(Told().news(3, "available", sent = true)) }
    @Test fun theMemoryDoesNotGrowForEver() {
        var t = Told(); for (i in 1..1000) t = t.offer("o$i")!!.with(i, "available")
        assertEquals(Told.MOST, t.offers.size); assertEquals(Told.MOST, t.states.size); assertNull(t.offer("o1000")); assertEquals("available", t.states[1000]); assertNull(t.states[1])
        assertTrue(Told.of(parseObj("""{"offers":"x","states":{"a":1,"4":"waiting"}}""")).states == mapOf(4 to "waiting"))
    }

    @Test fun howOftenThePhoneLooks() {
        assertEquals(15L, minutesUntilNextLook(listOf("waiting", "searching"), true)); assertEquals(15L, minutesUntilNextLook(listOf("offered"), false))
        assertEquals(180L, minutesUntilNextLook(listOf("waiting", "pending"), true)); assertEquals("Nothing else tells this phone", 15L, minutesUntilNextLook(listOf("waiting"), false))
        assertNull(minutesUntilNextLook(emptyList(), true)); assertEquals(360L, minutesUntilNextLook(emptyList(), false))
    }

    private fun notice(id: Int, at: String = "2026-12-27T12:00:00Z", type: String = "book_request_available", read: Boolean = false) = jo("id" to id, "type" to type, "read" to read, "createdAt" to at, "meta" to jo("bookTitle" to "Book $id", "requestId" to id * 10, "bookId" to id * 100))
    private val signedIn = java.time.Instant.parse("2026-12-27T10:00:00Z").toEpochMilli()
    /** Up to 1.4.2 the first one after signing in was never announced: the phone only noted its number. */
    @Test fun theVeryFirstArrivalIsAnnounced() {
        assertEquals(listOf(Arrival(70, 700, "Book 7")), arrivals(listOf(notice(7), notice(3, "2026-12-01T00:00:00Z")), null, signedIn).first)
        val (none, seen) = arrivals(emptyList(), null, signedIn); assertTrue(none.isEmpty()); assertEquals(0L, seen)
        assertEquals(1, arrivals(listOf(notice(1)), seen, signedIn).first.size)
    }
    @Test fun arrivalsAreAnnouncedOnce() {
        val (found, seen) = arrivals(listOf(notice(9), notice(8, type = "scan_completed"), notice(7, read = true), notice(6)), 6, signedIn)
        assertEquals(listOf("Book 9"), found.map { it.title }); assertEquals(9L, seen); assertTrue(arrivals(listOf(notice(9)), seen, signedIn).first.isEmpty())
        assertEquals("An emptied list must not make old ones new", 9L, arrivals(emptyList(), 9, signedIn).second)
    }

    @Test fun whichPushService() {
        val own = "app.perigee.reader"; val ntfy = "io.heckel.ntfy"; val other = "org.example.push"
        fun pick(installed: List<String>, wish: String = "", usual: String? = null, refused: Set<String> = emptySet()) = pickService(installed, own, wish, usual, refused)
        assertEquals(own, pick(listOf(own))); assertEquals(ntfy, pick(listOf(own, ntfy))); assertEquals(ntfy, pick(listOf(ntfy))); assertNull(pick(emptyList()))
        assertEquals(other, pick(listOf(own, ntfy, other), usual = other)); assertEquals("Two and no favourite", own, pick(listOf(own, ntfy, other)))
        assertEquals(own, pick(listOf(own, ntfy), wish = own)); assertEquals("It was uninstalled", own, pick(listOf(own), wish = ntfy)); assertNull(pick(listOf(own, ntfy), wish = Push.NONE))
        assertEquals("It did not work", own, pick(listOf(own, ntfy), refused = setOf(ntfy))); assertEquals("But it was chosen", ntfy, pick(listOf(own, ntfy), wish = ntfy, refused = setOf(ntfy)))
        assertNull(pick(listOf(own), refused = setOf(own)))
    }
}
