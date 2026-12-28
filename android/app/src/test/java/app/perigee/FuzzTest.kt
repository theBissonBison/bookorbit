package app.perigee

import app.perigee.core.*
import app.perigee.data.*
import app.perigee.net.KeyShape
import app.perigee.net.Server
import app.perigee.net.errorOf
import app.perigee.reader.Engine
import app.perigee.reader.Help
import app.perigee.reader.Names
import app.perigee.reader.PictureSource
import app.perigee.ui.screens.parseHeaders
import app.perigee.ui.screens.spreads
import app.perigee.ui.screens.works
import java.io.File
import java.util.Locale
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Thousands of random and hostile inputs for the rules everything else stands on. Nothing may throw, and nothing may take long. */
class FuzzTest {
    private val home = Locale.getDefault()
    @After fun back() = Locale.setDefault(home)
    private val odd = listOf("", " ", "\u0000", "\u202e", "💥", "\ud83d", "ı", "İ", "ß", "é̷̛͂", "\n", "'", "\"", "\\", "/", ".", ":", "%", "%s", "%n", "$", "{", "[", "<", "&", "-", "+", "0", "1e999", "NaN", "null", "true", "2026-02-31", "2026-12-25T10:00:00Z", "9".repeat(40), "A".repeat(3000), "كان", "漢字", "👩‍👩‍👧‍👦")
    private fun word(r: Random) = buildString { repeat(r.nextInt(6)) { append(if (r.nextInt(4) == 0) odd.random(r) else (32 + r.nextInt(500)).toChar()) } }
    private fun json(r: Random, depth: Int = 0): String = when (r.nextInt(if (depth > 4) 6 else 9)) { 0 -> "null"; 1 -> "true"; 2 -> r.nextLong().toString(); 3 -> listOf("-0.0", "1e308", "-1", "0.1", "9007199254740993").random(r); 4, 5 -> word(r).toJson().toString(); 6 -> "[" + (0 until r.nextInt(5)).joinToString { json(r, depth + 1) } + "]"; else -> "{" + (0 until r.nextInt(7)).joinToString { "\"${KEYS.random(r)}\":" + json(r, depth + 1) } + "}" }
    private fun quick(what: String, ms: Long = 4000, run: () -> Unit) { val t = System.nanoTime(); run(); val took = (System.nanoTime() - t) / 1_000_000; assertTrue("$what took $took ms", took < ms) }

    @Test fun booksFromAnyJson() { val r = Random(1); repeat(20_000) { val t = json(r).let { if (it.startsWith("{")) it else "{\"files\":$it,\"authors\":$it,\"readStatus\":$it,\"collapsedSeries\":$it,\"title\":$it,\"id\":$it,\"seriesIndex\":$it}" }
        val j = parseObj(t); try { val b = Book.of(j); b.primary; b.hasAudio; b.readable; b.author; b.size; b.started; b.hashCode(); Page.of(j); BookFile.of(j) } catch (e: Throwable) { fail("$e for ${t.take(400)}") } } }
    @Test fun versionsAndOrdersFromAnyJson() { val r = Random(12); repeat(20_000) { val t = "{" + ORDER_KEYS.filter { r.nextInt(3) > 0 }.joinToString { "\"$it\":" + json(r, 2) } + "}"; val j = parseObj(t)
        try { val l = listOf(Edition(j), Edition(EMPTY)); for (x in l) { x.work; x.score; x.byAuthor; x.readBy; x.made; x.rated; lasts(x.seconds); app.perigee.ui.screens.facts(x) }; for (s in EditionSort.entries) apart(EditionFilter(r.nextBoolean(), r.nextBoolean(), null, s).of(l), l[0].work); Editions(l, emptyList()).languages
            for (o in listOf(Order(j), Order(j.with("edition" to j, "offer" to j, "state" to listOf("offered", "waiting", "downloading", "", "odd").random(r))))) { o.headline; o.line(); if (o.nextAt == null) o.explain(); o.offer?.let { it.brief; it.same; it.doubts.map(Compared::line); it.match } } } catch (e: Throwable) { fail("$e for ${t.take(400)}") } } }
    @Test fun accessorsOnAnyJson() { val r = Random(2); repeat(20_000) { val t = json(r); try { val j = parseObj(t); for (k in KEYS) { j.s(k); j.str(k); j.i(k); j.int(k); j.l(k); j.long(k); j.d(k); j.dbl(k); j.b(k); j.o(k); j.obj(k); j.a(k); j.sl(k); j.dl(k); j.has(k) }; parseJson(t).objOrEmpty(); parseJson(t)?.objects() } catch (e: Throwable) { fail("$e for ${t.take(400)}") } } }
    @Test fun brokenJson() { val r = Random(3); repeat(20_000) { val t = json(r); val cut = t.take(r.nextInt(t.length + 1)) + word(r); try { parseObj(cut); parseJson(cut); errorOf(r.nextInt(600), cut).message } catch (e: Throwable) { fail("$e for ${cut.take(300)}") } }; parseObj("[".repeat(20_000)); parseObj("{\"a\":".repeat(20_000)); parseObj(null) }
    @Test fun texts() { val r = Random(4); for (l in listOf(Locale.US, Locale.GERMANY, Locale.forLanguageTag("tr"), Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("hi"), Locale.forLanguageTag("fa"))) { Locale.setDefault(l); repeat(2_000) {
        val n = listOf(r.nextLong(), r.nextInt().toLong(), 0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE).random(r); val d = listOf(r.nextDouble(), n.toDouble(), Double.NaN, Double.POSITIVE_INFINITY, -0.0).random(r); val w = word(r)
        try { span(n); clock(n); bytes(n); short(n); grouped(n); count(n.toInt(), "x"); trim(d); speed(d.toFloat()); percent(d); instant(w); localDay(w); ago(r.nextLong(0, 2_000_000_000), 0); initials(w); middle(w + w); languageName(w); w.greetless() } catch (e: Throwable) { fail("$e in $l for $n, $d, '${w.take(80)}'") } } } }
    private fun String.greetless() = length
    /** Numbers that go to the server must not be written the local way. */
    @Test fun numbersStayNumbersEverywhere() { for (l in listOf("ar-EG", "de", "fa", "hi", "tr")) { Locale.setDefault(Locale.forLanguageTag(l)); assertTrue(jo("a" to 12.5, "b" to 7).toString() == "{\"a\":12.5,\"b\":7}"); assertTrue("${trim(4.5)} in $l", trim(4.5) == "4.5"); assertTrue(kindOf("EPUB").name == "Ebook" && kindOf("DJVU").name == "Pdf" && kindOf("MP3").name == "Audio") } }
    @Test fun addresses() { val r = Random(5); val bits = listOf("http://", "https://", "://", "HTTP://", "192.168.1.1", "[::1]", "[fe80::1%25eth0]", ":99999", ":-1", ":", "@", "user:pass@", "/api/v1", "/api", "..", "a.b", "%00", "?q", "#x", " ", "\t", "💥", "xn--", "localhost", "\\") + odd
        repeat(30_000) { val t = (0..r.nextInt(5)).joinToString("") { bits.random(r) }; try { for (a in Server.candidates(t)) { app.perigee.net.Address(a).http; Server.isPrivate(app.perigee.net.Address(a).http.host) }; Server.isPrivate(t); KeyShape.problem(KeyShape.clean(t)); parseHeaders(t) } catch (e: Throwable) { fail("$e for '$t'") } } }
    @Test fun naturalOrderIsAnOrder() { val r = Random(6); repeat(400) { val l = List(60) { (0..r.nextInt(5)).joinToString("") { listOf("p", "P", "1", "01", "10", "9", "a", "ü", "/", " ", "9".repeat(30), "").random(r) } }; try { l.sortedWith(PictureSource.NATURAL) } catch (e: Throwable) { fail("$e for $l") }
        for (a in l.take(12)) for (b in l.take(12)) { val x = PictureSource.NATURAL.compare(a, b); assertTrue("$a, $b", Integer.signum(x) == -Integer.signum(PictureSource.NATURAL.compare(b, a))); for (c in l.take(12)) if (x <= 0 && PictureSource.NATURAL.compare(b, c) <= 0) assertTrue("$a, $b, $c", PictureSource.NATURAL.compare(a, c) <= 0) } } }
    @Test fun namesInHostileTexts() { for (t in listOf("A".repeat(200_000), "Mr ".repeat(60_000), "Ab ".repeat(80_000), "Anna of the ".repeat(30_000), "Aa-".repeat(80_000), "'’".repeat(80_000), "É".repeat(100_000), "X\n".repeat(100_000), " ".repeat(400_000), "Mc Donald’s-of the Van der ".repeat(20_000))) quick("Names in '${t.take(20)}'", 9000) { Names.find(listOf(t)) }
        val r = Random(7); repeat(1500) { val t = List(6) { word(r) }; try { Names.find(t); t.forEach(Names::key) } catch (e: Throwable) { fail("$e for ${t.toString().take(300)}") } } }
    @Test fun helpNeverSendsTooMuch() { val r = Random(8); repeat(2_000) { val read = List(r.nextInt(30)) { word(r).repeat(r.nextInt(400)) }; val room = listOf(0, 1, 11, 600, 24_000, 400_000).random(r); val p = Help.pick(read, List(r.nextInt(4)) { word(r) }, room); assertTrue(p.size <= 24 && p.all { it.isNotBlank() && it.length <= 12_000 }) } }
    @Test fun pagesAndWorks() { val r = Random(9); repeat(3_000) { val n = r.nextInt(-2, 40).coerceAtLeast(0); for (k in listOf("none", "odd", "even", "auto", "", "x")) assertTrue(spreads(n, k, r.nextBoolean()).flatten() == (0 until n).toList()); works(List(r.nextInt(8)) { parseObj(json(r)) }) } }
    @Test fun theEngineIsNeverHalfPatched() { val s = File("../../client/public/assets/foliate/paginator.js").readText(); val r = Random(10); repeat(300) { val a = r.nextInt(s.length); val broken = s.removeRange(a, (a + r.nextInt(400)).coerceAtMost(s.length)); val f = Engine.fix(broken); assertTrue(f == null || "#wish" in f && "finally { this.#locked = false" in f) } }

    @Test fun everyRowHasAKeyOfItsOwn() { val r = Random(11); repeat(5_000) { val l = List(r.nextInt(30)) { listOf("a", "a#1", "a#2", "a#1#2", "0", "", "a#1#2#3").random(r) }; val k = app.perigee.ui.kit.uniqueKeys(l) { it }; assertTrue("$l", k.size == l.size && k.toSet().size == l.size) }; val twice = listOf("x", "y", "x"); assertTrue(app.perigee.ui.kit.uniqueKeys(twice) { it }.take(2) == twice.take(2)) }

    private companion object { val ORDER_KEYS = listOf("requestId", "state", "joined", "note", "progressPercent", "bookId", "title", "authors", "narrators", "kind", "recording", "computerVoice", "durationSeconds", "publishedYear", "publisher", "language", "rating", "ratingCount", "ratingFor", "id", "match", "others", "sizeBytes", "format", "seriesName", "pageCount", "compare", "createdAt")
        val KEYS = listOf("id", "title", "authors", "files", "format", "role", "sizeBytes", "readStatus", "status", "readingProgress", "collapsedSeries", "bookCount", "seriesIndex", "seriesId", "items", "total", "name", "coverVersion", "hasCover", "rating", "ratingExact", "narrators", "audioMetadata", "mediaOverlay", "available", "durationSeconds", "linked", "count", "publishedYear", "publishedDate", "coverUrl") }
}
