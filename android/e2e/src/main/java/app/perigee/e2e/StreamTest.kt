package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Audiobooks as large as real ones over lines as thin as real ones. They start at once, and come to the phone behind the sound. Needs the books of big_books.py. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class StreamTest : Harm() {
    private val long = "The Quiet Harbour"; private val other = "A Year at Sea"
    /** One megabit a second, and three tenths of a second there and back. */
    private fun thin(rate: Int = 125_000) = chaos("far", "seconds" to .15, "rate" to rate, "spare" to "/server-identity$|/thumbnail|/cover")
    /** Signed in anew, so nothing of the book is on the phone, and nobody has begun it. */
    private fun fresh() { for (b in listOf(long, other)) Server.reset(b); ready = false; chaos("pass"); ReadyTest.signIn(); Thread.sleep(3000) }
    private fun state(car: Car) = car.control.playbackState?.state ?: 0
    private fun ms(limit: Long, what: String, there: () -> Boolean): Long { val from = android.os.SystemClock.uptimeMillis(); while (!there()) { check(android.os.SystemClock.uptimeMillis() - from < limit) { "$what did not happen within $limit ms" }; Thread.sleep(50) }; return android.os.SystemClock.uptimeMillis() - from }

    @Test fun a_startsAtOnceOnAThinLine() {
        fresh(); Base.openPage(long); Thread.sleep(1500); thin(); Base.sound(); val took = ms(15_000, "Sound") { ReadyTest.playing() }; android.util.Log.i("PerigeeTest", "thin start took $took ms"); Thread.sleep(6000); check(ReadyTest.playing()) { "The sound stopped again" }
        // To a place far away, of which nothing is here.
        Phone.tap("Next chapter"); Phone.tap("Next chapter"); Phone.tap("Next chapter"); val again = ms(15_000, "Sound after a jump") { ReadyTest.playing() }; Thread.sleep(4000); check(ReadyTest.playing()) { "The sound stopped after the jump, which took $again ms" }
    }
    /** A car says "failed to get your selection" when nothing happens for a few seconds. */
    @Test fun b_aChoiceInTheCarAnswersAtOnce() {
        fresh(); Phone.stop()
        drive { car ->
            val one = car.list("all").first { it.title == long }; thin(); car.control.transportControls.playFromMediaId(one.mediaId, null)
            val seen = ms(2500, "The car showing the choice as loading") { state(car) in setOf(6, 3) }; val took = ms(25_000, "Sound after choosing in the car") { state(car) == 3 && car.book == long }; android.util.Log.i("PerigeeTest", "car: shown after $seen ms, sound after $took ms")
            // The next one is chosen while the first still plays, and changed at once.
            val two = car.list("all").first { it.title == other }; car.control.transportControls.playFromMediaId(two.mediaId, null); Thread.sleep(250); car.control.transportControls.playFromMediaId(one.mediaId, null); Thread.sleep(250); car.control.transportControls.playFromMediaId(two.mediaId, null)
            ms(30_000, "Sound of the last choice") { state(car) == 3 && car.book == other }; Thread.sleep(3000); check(car.book == other) { "The car went back to ${car.book}" }
        }
    }
    @Test fun c_aChoiceThatCannotBeHadSaysSo() {
        fresh(); Phone.stop()
        drive { car -> val one = car.list("all").first { it.title == long }; chaos("reset", "spare" to "^$"); car.control.transportControls.playFromMediaId(one.mediaId, null); ms(20_000, "A word about the failure") { car.control.playbackState?.errorMessage?.isNotBlank() == true }; chaos("pass"); car.control.transportControls.playFromMediaId(one.mediaId, null); ms(20_000, "Sound once the server is back") { state(car) == 3 && car.book == long } }
    }
    /** The line carries four times what the sound needs. The download takes what is left of it, and never more. */
    @Test fun d_theSoundComesFirst() {
        fresh(); Base.openPage(long); Thread.sleep(1500); thin(62_500); Base.sound(); ms(25_000, "Sound") { ReadyTest.playing() }; Thread.sleep(1000)
        var gaps = 0; val until = android.os.SystemClock.uptimeMillis() + 75_000; while (android.os.SystemClock.uptimeMillis() < until) { if (!ReadyTest.playing()) gaps++; Thread.sleep(250) }; check(gaps == 0) { "The sound stopped $gaps times" }
        check(ReadyTest.seen().any { it.endsWith("/download") }) { "The download never began" }
    }
    @Test fun e_theDownloadTakesOver() {
        fresh(); Base.openPage(other); Base.sound(); ms(15_000, "Sound") { ReadyTest.playing() }; Phone.tap("Shrink player"); Thread.sleep(500); var gaps = 0
        eventually("The whole book on the phone, without asking for it", 150) { if (!ReadyTest.playing()) gaps++; Phone.has("Downloaded") }; check(gaps == 0) { "The sound stopped $gaps times while the book came" }
        drive { car ->
            // A new chapter is where the copy takes over. After that the server may be gone.
            car.press("Next"); Thread.sleep(2500); check(state(car) == 3) { "It stopped when the copy took over" }; chaos("reset", "spare" to "^$"); val title = car.title
            car.control.transportControls.skipToQueueItem(((car.control.queue?.size ?: 2) - 1).toLong()); ms(8000, "The last chapter without the server") { state(car) == 3 && car.title != title }; Thread.sleep(4000); check(state(car) == 3) { "It stopped without the server" }
        }
        chaos("pass")
    }
    @Test fun f_removedByHandStaysAway() {
        Base.openPage(other); if (Phone.has("Downloaded")) { Phone.tap("Downloaded"); Phone.tap("Remove download"); Phone.find("Remove", 2.0)?.let { Phone.tap("Remove") }; Thread.sleep(1500) } else error("Nothing to remove. This test follows the one before it")
        Base.sound(); ms(15_000, "Sound") { ReadyTest.playing() }; Phone.tap("Shrink player"); Thread.sleep(9000); check(!Phone.has("Downloaded") && !Phone.has("Saving") && Phone.has("Download")) { "It came back: ${Phone.names()}" }; Phone.shell("input keyevent 127")
    }
    /** The book is fetched once, for reading, and that copy stays. The download asks for nothing of its own. */
    @Test fun g_aBookThatIsOpenedStays() {
        val book = "Salt and Timber"; fresh(); Server.reset(book); Base.openPage(book); Thread.sleep(1500); thin(250_000); ReadyTest.tapRead(); val took = ms(60_000, "The first page") { ReadyTest.number() != null }; android.util.Log.i("PerigeeTest", "ebook on a thin line: $took ms")
        Thread.sleep(6000); val asked = ReadyTest.seen(); check(asked.count { it.endsWith("/serve") } == 1 && asked.none { it.endsWith("/download") }) { "Fetched more than once: ${asked.filter { "/files/" in it }}" }
        chaos("reset", "spare" to "^$"); Phone.back(); Phone.need("Downloaded", 10.0); Phone.stop(); Phone.open(); Phone.need("Requests", 30.0); Base.downloads(); Phone.reach(book); check(Phone.nodes().any { "· Opened " in it.text }) { "Not marked as opened" }; Phone.tap(book); if (!Phone.has("Close book")) Phone.find("Close book", 3.0) ?: ReadyTest.tapRead(); eventually("The book without the server", 15) { ReadyTest.number() != null }; chaos("pass"); Phone.back()
    }
    /** The pages of a comic come one by one, and its file behind them. */
    @Test fun h_aComicComesBehindItsPages() {
        val book = "Moon Patrol 1"; fresh(); Server.reset(book); Base.openPage(book); Thread.sleep(1500); thin(); ReadyTest.tapRead(); val took = ms(30_000, "The first page") { ReadyTest.number() != null }; android.util.Log.i("PerigeeTest", "comic on a thin line: $took ms"); Phone.back()
        eventually("The comic on the phone, without asking for it", 60) { Phone.has("Downloaded") }; check(ReadyTest.seen().any { it.endsWith("/download") }) { "Where did it come from?" }
    }
}
