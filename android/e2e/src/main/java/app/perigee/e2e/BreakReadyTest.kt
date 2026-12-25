package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Things kept only for speed go bad, go missing or arrive halfway. None of that may ever cost more than the speed. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BreakReadyTest : Harm() {
    private val book = "Harbour Lights"; private val sound = "The Lighthouse Atlas"; private val comic = "Moon Patrol 2"
    private fun app(command: String) = Phone.shell("run-as ${Phone.app} $command")
    private fun begun() { ReadyTest.started(comic, 20.0); ReadyTest.started(book, 30.0); ReadyTest.heard(sound) }
    private fun reads(title: String) { ReadyTest.open(title); eventually("$title opening", 45) { soft("Try again", .2); ReadyTest.number() != null || Phone.nodes().any { Regex("\\d+ / \\d+|\\d+ of \\d+").containsMatchIn(it.text) } }; Phone.back(); Thread.sleep(500); Phone.back(); Thread.sleep(400) }
    private fun plays() { Base.openPage(sound); (Phone.find("Continue listening", 3.0) ?: Phone.need("Listen")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; eventually("Sound", 30) { ReadyTest.playing() }; Thread.sleep(1500); check(ReadyTest.playing()) { "The sound stopped: ${Phone.names()}" }; Phone.tap("Pause"); Phone.tap("Shrink player"); Phone.find("Close player", 3.0)?.let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; Thread.sleep(400); Phone.back(); Thread.sleep(400) }
    private fun all() { reads(book); reads(comic); plays() }

    @Test fun a_killedWhileGettingReady() {
        begun(); ready = false; ReadyTest.signIn(); chaos("far", "seconds" to .05, "rate" to 400_000)
        for (ms in listOf(900L, 1500, 2200, 3000, 4200, 6000)) { Phone.stop(); Phone.open(); Thread.sleep(ms) }; Phone.stop(); chaos("pass"); Phone.open(); Phone.need("Downloads", 30.0); all()
    }
    @Test fun b_whatWasKeptWentBad() {
        begun(); Thread.sleep(9000)
        for ((name, harm) in listOf("noise of the same length" to "n=\$(stat -c %s \$f); head -c \$n /dev/urandom > \$f", "half of it" to "n=\$(stat -c %s \$f); truncate -s \$((n/2)) \$f", "nothing in it" to ": > \$f", "no file" to "rm \$f")) {
            Phone.stop(); app("sh -c 'for f in \$(find cache/reading cache/pages cache/sound -type f ! -name \"*.uid\"); do $harm; done'"); Phone.open(); Phone.need("Downloads", 30.0); survives("What was kept, now $name") { all() }
        }
    }
    @Test fun c_emptiedWhileInUse() {
        begun(); Thread.sleep(6000); Base.openPage(sound); (Phone.find("Continue listening", 3.0) ?: Phone.need("Listen")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; eventually("Sound", 25) { ReadyTest.playing() }
        survives("Everything kept deleted while it plays") { repeat(3) { app("rm -rf cache/sound cache/reading cache/pages cache/covers"); Thread.sleep(1200); Phone.tap("Next chapter"); Thread.sleep(1200) } }
        Phone.stop(); Phone.open(); Phone.need("Downloads", 30.0); all()
    }
    @Test fun d_clearedWhileInUse() {
        begun(); Thread.sleep(4000); survives("Clear, again and again") { corner(4); Phone.tap("Settings"); Phone.reach("kept for quick opening"); repeat(6) { Phone.tap("Clear"); Thread.sleep(250) } }; Phone.back(); all()
    }
    @Test fun e_noRoomToGetReady() {
        begun(); val free = Regex("\\d+").findAll(Phone.shell("df -k /data/local/tmp").lines()[1]).map { it.value.toLong() }.toList().let { it[it.size - 2] }; Phone.shell("fallocate -l ${(free - 2500).coerceAtLeast(1) * 1024} /data/local/tmp/fill")
        try { Phone.stop(); Phone.open(); Phone.need("Downloads", 40.0); survives("Getting ready on a full phone") { Thread.sleep(7000); tour(true) } } finally { Phone.shell("rm -f /data/local/tmp/fill") }; Phone.stop(); Phone.open(); Phone.need("Downloads", 30.0); all()
    }
    /** The book is on its way already when somebody opens it. It is not fetched a second time. */
    @Test fun f_openedWhileItArrives() {
        val big = "The Long Voyage"; ReadyTest.started(big, 20.0); ready = false; chaos("far", "seconds" to .03, "rate" to 900_000); ReadyTest.signIn(); val file = Server.book(big).getJSONArray("files").list().first { it.optString("format") == "epub" }.getInt("id")
        eventually("The book being on its way", 30) { ReadyTest.seen().any { "/books/files/$file/serve" in it } }; ReadyTest.open(big); eventually("$big opening", 60) { ReadyTest.number() != null }
        val n = ReadyTest.seen().count { "/books/files/$file/serve" in it }; check(n == 1) { "The book was fetched $n times" }; Phone.back()
    }
    /** Whatever the server does while things are being got ready, nobody notices. */
    @Test fun g_badMoodsWhileGettingReady() {
        begun(); for (mood in listOf("mutate", "garbage", "truncate", "status", "empty")) { ready = false; chaos("pass"); ReadyTest.signIn(); chaos(mood, "code" to 500, "seed" to 5, "rate" to .3); survives("Getting ready from a server in the mood '$mood'") { Thread.sleep(6000); corner(1); Thread.sleep(600); corner(0) }; Phone.stop(); chaos("pass"); Phone.open(); Phone.need("Downloads", 30.0); Thread.sleep(2500) }; all()
    }
    /** Android's web engine runs beside the app, and Android may end it at any time. The book is one touch away, at the same page. */
    @Test fun h_theWebEngineDies() {
        org.junit.Assume.assumeTrue(Phone.shell("su 0 id").contains("uid=0")); ReadyTest.started(book, 30.0); Thread.sleep(6000); ReadyTest.open(book); eventually("$book opening", 30) { ReadyTest.number() != null }; Thread.sleep(1500); val at = ReadyTest.number()!!
        survives("The end of the web engine") { Phone.shell("su 0 pkill -f [s]andboxed_process"); Phone.need("Try again", 15.0) }
        Phone.tap("Try again"); eventually("$book coming back", 30) { ReadyTest.number() != null }; val now = ReadyTest.number()!!; check(now in at - 1..at + 1) { "It was at page $at and came back at $now" }; Phone.back()
    }
}
