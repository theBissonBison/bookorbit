package app.perigee

import app.perigee.core.parseObj
import app.perigee.data.*
import app.perigee.net.errorOf
import app.perigee.ui.screens.facts
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** What is said about versions, offers and orders, and how a list of versions is sorted and narrowed down. */
class OrdersTest {
    private val home = Locale.getDefault(); private val zone = TimeZone.getDefault()
    @Before fun english() { Locale.setDefault(Locale.US); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { Locale.setDefault(home); TimeZone.setDefault(zone) }

    private fun version(title: String = "The Salt Road", more: String = "") = Edition(parseObj("""{"key":"audible:${(title + more).hashCode()}","kind":"audiobook","title":"$title","authors":["Mara Ellison"]${if (more.isEmpty()) "" else ",$more"}}"""))
    private fun order(state: String, more: String = "") = Order(parseObj("""{"requestId":7,"state":"$state","edition":{"kind":"audiobook","title":"The Salt Road"}${if (more.isEmpty()) "" else ",$more"}}"""))

    @Test fun aStalledDownloadSaysSinceWhen() {
        val now = Instant.parse("2026-12-30T12:00:00Z"); fun since(t: String) = """"progressPercent":99,"stalledSince":"$t""""
        val o = order("downloading", since("2026-12-30T08:40:00.000Z"))
        assertTrue(o.stalled); assertEquals("Stalled", o.headline); assertEquals("Stalled at 99%", o.line()); assertTrue(o.explain(now)!!.startsWith("Nothing new has arrived for 3 hours. After a day"))
        assertTrue(order("downloading", since("2026-12-30T10:59:00Z")).explain(now)!!.startsWith("Nothing new has arrived for 1 hour.")); assertTrue(order("downloading", since("2026-12-27T11:00:00Z")).explain(now)!!.startsWith("Nothing new has arrived for 3 days."))
        // The phone's clock may be behind the server's.
        assertTrue(order("downloading", since("2026-12-30T12:30:00Z")).explain(now)!!.startsWith("Nothing new has arrived for 1 hour."))
        // From before servers said so, once it moves again, and when the download is over.
        for (x in listOf(order("downloading", """"progressPercent":42"""), order("downloading", """"progressPercent":42,"stalledSince":null"""), order("downloading", """"progressPercent":42,"stalledSince":"soon""""), order("importing", since("2026-12-30T08:40:00Z")))) assertFalse(x.stalled)
        assertEquals("The download stalled, but the book itself had arrived.", order("downloading", """"note":"The download stalled, but the book itself had arrived."""").explain(now))
    }

    @Test fun aVersionInWords() {
        val x = version(more = """"narrators":["Jonah Reed"],"publisher":"Greywater Audio","publishedYear":2021,"publishedDate":"2021-01-01","durationSeconds":40440,"recording":"unabridged","rating":4.62,"ratingCount":1329,"ratingFor":"edition","language":"en"""")
        assertTrue(x.audio); assertEquals("Read by Jonah Reed", x.readBy); assertEquals("2021 · Greywater Audio", x.made); assertEquals("11 h 14 min", lasts(x.seconds)); assertEquals("4.6 from 1,329 ratings", x.rated); assertEquals("Mara Ellison", x.byAuthor)
        val f = facts(x).toMap(); assertEquals("Unabridged", f["Recording"]); assertEquals("Jonah Reed", f["Read by"]); assertEquals("English", f["Language"]); assertEquals("The first of January stands for a year without a day", "2021", f["Published"])
    }
    @Test fun whatNobodyKnowsIsSaid() {
        val x = Edition(parseObj("""{"kind":"audiobook"}""")); assertEquals("Untitled", x.title); assertEquals("Unknown author", x.byAuthor); assertEquals("Narrator not given", x.readBy); assertEquals("Year and publisher not given", x.made); assertNull(x.rated); assertNull(x.recording); assertNull(lasts(x.seconds)); assertNull(x.score)
        assertEquals("Not said if unabridged", facts(x).toMap()["Recording"]); assertEquals("Not given", facts(x).toMap()["Length"]); assertFalse("Recording" in facts(Edition(parseObj("""{"kind":"ebook"}"""))).toMap())
        assertNull("A catalogue says 0 when nobody has rated it", version(more = """"rating":0,"ratingCount":0""").rated); assertNull(version(more = """"rating":17""").rated)
    }
    @Test fun lengths() { assertEquals("35 h 14 min", lasts(2114 * 60L)); assertEquals("45 min", lasts(2700)); assertEquals("2 h", lasts(7200)); assertEquals("1 min", lasts(12)); assertEquals("1 h", lasts(3599)); for (n in listOf(0L, -5L, Long.MAX_VALUE, null)) assertNull(lasts(n)) }
    @Test fun numbersThatAreNone() { for (t in listOf("-", "1e", "+", "", "NaN", "soon")) { val x = version(more = """"publishedYear":"$t","durationSeconds":"$t","ratingCount":"$t""""); assertNull("'$t'", x.year); assertNull(x.seconds); assertNull(x.ratings) }; assertEquals(2021, version(more = """"publishedYear":"2021"""").year) }
    @Test fun manyPeople() { assertNull(people(emptyList())); assertEquals("A, B, C, D", people(listOf("A", "B", "C", "D"))); assertEquals("A, B, C and 2 more", people(listOf("A", "B", "C", "D", "E"))) }

    @Test fun filtersLetNothingUnsureThrough() {
        val whole = version(more = """"recording":"unabridged","narrators":["Jonah Reed"],"language":"en""""); val short = version(more = """"recording":"abridged","narrators":["Jonah Reed"],"language":"en""""); val unsaid = version(more = """"narrators":["Tobias Finch"]"""); val robot = version(more = """"recording":"unabridged","narrators":["Virtual Voice"],"computerVoice":true,"language":"en-GB""""); val german = version("Die Salzstraße", """"recording":"unabridged","narrators":["Johanna Brandt"],"language":"de"""")
        val all = listOf(whole, short, unsaid, robot, german)
        assertEquals(all, EditionFilter().of(all)); assertEquals(listOf(whole, robot, german), EditionFilter(whole = true).of(all)); assertEquals(listOf(whole, german), EditionFilter(whole = true, person = true).of(all)); assertEquals(listOf(whole, short, robot), EditionFilter(language = "en").of(all)); assertEquals(emptyList<Edition>(), EditionFilter(language = "fr").of(all))
        val ebook = Edition(parseObj("""{"kind":"ebook","title":"The Salt Road"}""")); assertEquals("What only a recording can be does not hide ebooks", listOf(ebook), EditionFilter(whole = true, person = true).of(listOf(ebook))); assertFalse(EditionFilter(whole = true).active(false)); assertTrue(EditionFilter(whole = true).active(true))
        assertEquals(EditionFilter(sort = EditionSort.Newest), EditionFilter(true, true, "de", EditionSort.Newest).cleared()); assertEquals(listOf("en", "de").toSet(), Editions(all, emptyList()).languages.toSet())
    }
    @Test fun sorting() {
        val old = version(more = """"publishedYear":2006,"rating":5,"ratingCount":2"""); val new = version(more = """"publishedDate":"2024-09-26","publishedYear":2024,"rating":4.7,"ratingCount":1329"""); val same = version(more = """"publishedYear":2024,"rating":3.1,"ratingCount":800"""); val bare = version(); val all = listOf(old, bare, same, new)
        assertEquals(all, EditionFilter().of(all)); assertEquals(listOf(new, same, old, bare), EditionFilter(sort = EditionSort.Newest).of(all))
        assertEquals("Two full marks do not beat a thousand good ones", listOf(new, old, same, bare), EditionFilter(sort = EditionSort.Rated).of(all))
    }
    @Test fun otherTitlesStandApart() {
        val a = version("The Salt Road"); val b = version("The Salt Road: A Novel", """"asin":"b""""); val c = version("The Salt Road [Dramatised]", """"asin":"c""""); val atlas = version("The Lighthouse Atlas"); val box = version("Harbour Tales"); val atlas2 = version("The Lighthouse Atlas", """"asin":"2""""); val elsewhere = Edition(parseObj("""{"kind":"audiobook","title":"The Salt Road","authors":["Jane Johnson"]}"""))
        val (own, rest) = apart(listOf(a, atlas, b, box, elsewhere, atlas2, c), a.work); assertEquals(listOf(a, b, c), own); assertEquals("One title after the other, and the same title by somebody else is another book", listOf(atlas, atlas2, box, elsewhere), rest)
        assertEquals(emptyList<Edition>() to emptyList<Edition>(), apart(emptyList(), null))
    }

    @Test fun anOfferInShort() {
        val f = Offer(parseObj("""{"id":"o1","releaseTitle":"Mara Ellison - The Salt Road [M4B]","source":"Fake Tracker","match":92,"format":"m4b","sizeBytes":323000000,"others":3,"compare":[{"field":"title","verdict":"same","wanted":"The Salt Road","found":"The Salt Road"},{"field":"author","verdict":"same","wanted":"Mara Ellison","found":"Mara Ellison"},{"field":"language","verdict":"unknown","wanted":null,"found":null},{"field":"year","verdict":"unknown","wanted":"2021","found":null},{"field":"format","verdict":"unknown","wanted":null,"found":"M4B, 64 kbps"},{"field":"recording","verdict":"unknown","wanted":"Unabridged","found":null},{"field":"duration","verdict":"close","wanted":"11 h 14 min","found":"10 h 58 min"},{"field":"narrator","verdict":"different","wanted":"Jonah Reed","found":"Selma Ward"}]}"""))
        assertEquals("92% match · M4B · 323 MB", f.brief); assertEquals("Same title and author", f.same); assertEquals("Lines without a word on either side are left out", 7, f.compare.size)
        assertEquals(listOf("Narrator: Selma Ward, you want Jonah Reed", "Length: 10 h 58 min, you want 11 h 14 min", "Recording not given, you want Unabridged"), f.doubts.map { it.line })
        val bare = Offer(parseObj("""{"id":"x","match":400,"others":-2}""")); assertEquals("100% match", bare.brief); assertNull(bare.same); assertEquals(0, bare.others)
    }
    @Test fun whoIsAsked() {
        val offer = """"offer":{"id":"o1"}"""; assertTrue(order("offered", offer).asks); assertEquals("Is this the right one?", order("offered", offer).headline); assertEquals("Waits for your answer", order("offered", offer).line())
        assertFalse("An offer without a number can't be answered", order("offered", """"offer":{}""").asks); assertFalse(order("offered").asks); assertFalse(order("downloading", offer).asks); assertFalse("Only who ordered it is asked", order("offered", "$offer,\"joined\":true").asks)
        assertTrue(order("needs_review").open); for (s in listOf("available", "failed", "cancelled")) assertFalse(order(s).open); assertTrue(order("waiting").changeable); assertFalse(order("downloading").changeable)
    }
    @Test fun statesInWords() {
        assertEquals("Downloading, 42%", order("downloading", """"progressPercent":42.4""").line()); assertEquals("Downloading, 60%", order("downloading", """"progressPercent":42.4""").line(60.0)); assertEquals("Downloading", order("downloading").line()); assertEquals("In progress", order("something new").headline)
        assertEquals("No seeders.", order("failed", """"note":"No seeders."""").explain()); assertNotNull(order("failed").explain()); assertNull(order("available").explain()); assertEquals(100.0, order("downloading", """"progressPercent":1e300""").percent!!, 0.0)
    }
    @Test fun theNextSearch() {
        val now = Instant.parse("2026-12-27T10:00:00Z"); fun next(t: String) = order("waiting", """"nextSearchAt":"$t"""").again(now)?.replace('\u202f', ' ')
        assertEquals("The server looks again at 2:30 PM.", next("2026-12-27T14:30:00Z")); assertEquals("The server looks again tomorrow at 9:05 AM.", next("2026-12-28T09:05:00Z")); assertEquals("The server looks again on Wednesday at 9:05 AM.", next("2026-12-30T09:05:00Z"))
        assertEquals("The server looks again in a moment.", next("2026-12-27T09:00:00Z")); assertNull(next("soon")); assertNull(order("waiting").again(now)); assertEquals("UTC", ZoneId.systemDefault().id)
        assertEquals("Nobody shares it now. The server looks again at 2:30 PM.", order("waiting", """"note":"Nobody shares it now.","nextSearchAt":"2026-12-27T14:30:00Z"""").explain(now)?.replace('\u202f', ' '))
    }
    /** Every error of the server carries the number of the call as "requestId", which is not that of a request for a book. */
    @Test fun refusals() {
        val a = errorOf(409, """{"statusCode":409,"message":"x","errorCode":"ALREADY_ORDERED","errorMeta":{"requestId":12},"requestId":"req-7"}"""); assertEquals("ALREADY_ORDERED", a.orderCode()); assertEquals(12, a.orderId())
        val b = errorOf(409, """{"code":"ALREADY_ORDERED","requestId":31}"""); assertEquals("ALREADY_ORDERED", b.orderCode()); assertEquals(31, b.orderId())
        assertNull(errorOf(409, """{"code":"ALREADY_ORDERED","requestId":"req-7"}""").orderId()); assertNull(errorOf(500, """{"requestId":5}""").orderId()); assertNull(java.io.IOException().orderCode()); assertEquals("OFFER_GONE", errorOf(409, """{"errorCode":"OFFER_GONE"}""").orderCode()); assertTrue(errorOf(400, """{"errorCode":"SUBMIT_DESTINATION_REQUIRED"}""").needsLibrary()); assertFalse(a.needsLibrary())
    }
}
