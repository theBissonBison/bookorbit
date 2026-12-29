package app.perigee.e2e

import org.junit.After
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** The phone pulls the floor away: sudden kills, no memory, no space, no network, wrong clocks and spoiled storage. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BreakStateTest : Harm() {
    @After fun tidy() { Phone.shell("settings put global always_finish_activities 0"); Phone.shell("settings put system font_scale 1.0"); Phone.shell("wm size reset"); Phone.shell("wm density ${density}"); Phone.shell("rm -f /data/local/tmp/fill"); Phone.shell("cmd locale set-app-locales ${Phone.app} --locales ''"); Phone.shell("cmd uimode night auto") }
    private val density = "280"
    private fun app(command: String) = Phone.shell("run-as ${Phone.app} $command")

    @Test fun a_killedAgainAndAgain() { val dice = java.util.Random(1); repeat(14) { Phone.open(); Thread.sleep(200L + dice.nextInt(1800)); if (dice.nextBoolean()) corner(dice.nextInt(5)); Thread.sleep(dice.nextInt(500).toLong()); Phone.stop() }; Phone.open(); recovers() }
    @Test fun b_killedWhileReading() {
        fun number() = Regex("\\d+").find(Base.page())!!.value.toInt()
        val book = "The Drowned Bell"; Server.reset(book); Base.read(book); Base.hide(); repeat(5) { Base.forward(); Thread.sleep(500) }; var at = number(); while (true) { Thread.sleep(1500); val n = number(); if (n == at) break; at = n }; Phone.stop(); Phone.open(); Phone.need("Requests", 30.0)
        Base.read(book); val now = Regex("\\d+").find(Base.page())!!.value.toInt(); check(now == at) { "Killed on page $at, opened on page $now" }
    }
    @Test fun c_killedWhileDownloading() { Base.openPage("The Lighthouse Atlas"); if (!Phone.has("Downloaded")) { Phone.tap("Download"); soft("Everything", 2.0); Thread.sleep(300); Phone.stop(); Phone.open(); Phone.need("Requests", 30.0); Base.downloads(); eventually("The download going on after the kill", 90) { Thread.sleep(700); soft("Download now", .2); Phone.nodes().any { Regex("\\d+ books?, .*").matches(it.text) } && !Phone.has("Downloading") } } }
    /** All of the file had arrived, and the app was stopped before it could note that. */
    @Test fun ca_killedJustBeforeTheEnd() {
        val book = "The Lighthouse Atlas"; Base.openPage(book); if (!Phone.has("Downloaded")) { Phone.tap("Download"); soft("Everything", 2.0); eventually("The download", 90) { Phone.has("Downloaded") } }
        for (size in listOf("size", "size + 1")) { Phone.stop(); val said = Phone.inside("sqlite3 databases/perigee.db \"update download_files set done = 0, size = $size; update downloads set state = 'queued'; select changes();\""); org.junit.Assume.assumeTrue("No sqlite3 here: $said", said.toIntOrNull() != null); check(said.toInt() > 0) { "Nothing to spoil" }; Phone.open(); Phone.need("Requests", 30.0); Base.downloads(); eventually("The download being whole again ($size)", 60) { Thread.sleep(700); check(!Phone.has("The file changed")) { "It says the file changed" }; Phone.nodes().any { Regex("\\d+ books?, .*").matches(it.text) } && !Phone.has("Downloading") } }
    }
    @Test fun d_everyScreenIsThrownAway() { Phone.shell("settings put global always_finish_activities 1"); survives("Screens that are thrown away when left") { for (t in 0..4) { corner(t); Thread.sleep(500); Phone.key(3); Thread.sleep(600); Phone.open(); Thread.sleep(1200) } }; recovers() }
    @Test fun e_noMemoryLeft() { for (level in listOf("RUNNING_LOW", "RUNNING_CRITICAL", "COMPLETE", "HIDDEN")) { if (level == "COMPLETE" || level == "HIDDEN") Phone.key(3); Phone.shell("am send-trim-memory ${Phone.app} $level"); Thread.sleep(500); Phone.open(); Thread.sleep(700) }; Phone.key(3); Phone.shell("am kill ${Phone.app}"); Thread.sleep(700); Phone.open(); recovers() }
    @Test fun f_theDiskIsFull() {
        Base.openPage("Night Trains"); if (Phone.has("Downloaded")) { Phone.tap("Downloaded"); Phone.tap("Remove download"); Phone.find("Remove", 2.0)?.let { Phone.tap("Remove") }; Thread.sleep(800) }
        val free = Regex("\\d+").findAll(Phone.shell("df -k /data/local/tmp").lines()[1]).map { it.value.toLong() }.toList().let { it[it.size - 2] }; Phone.shell("fallocate -l ${(free - 3000).coerceAtLeast(1) * 1024} /data/local/tmp/fill")
        try { survives("A full disk") { Phone.tap("Download"); soft("Download now", 2.0); Thread.sleep(3500); tour(true) } } finally { Phone.shell("rm -f /data/local/tmp/fill") }; recovers()
    }
    @Test fun g_theNetworkFlutters() { val dice = java.util.Random(5); survives("A network that comes and goes") { repeat(9) { Phone.shell("svc wifi ${if (dice.nextBoolean()) "enable" else "disable"}"); Phone.shell("svc data ${if (dice.nextBoolean()) "enable" else "disable"}"); corner(dice.nextInt(5)); Thread.sleep(300L + dice.nextInt(900)) } }; Phone.online(true); recovers() }
    @Test fun h_theClockIsWrong() { if (!Phone.shell("su 0 id").contains("uid=0")) return; Phone.shell("settings put global auto_time 0"); try { for (d in listOf("010203042001.00", "123123592037.00")) { Phone.shell("su 0 date $d"); survives("The date $d") { tour(true) } } } finally { Phone.shell("su 0 date @${Server.now()}"); Phone.shell("settings put global auto_time 1") }; recovers() }
    @Test fun i_spoiledDatabase() {
        for (harm in listOf("head -c 9000 /dev/urandom > databases/perigee.db", ": > databases/perigee.db", "dd if=/dev/urandom of=databases/perigee.db bs=1 seek=4000 count=3000 conv=notrunc", "rm -rf databases", "rm -rf databases; mkdir databases; mkdir databases/perigee.db")) {
            Phone.stop(); app("rm -f databases/perigee.db-wal databases/perigee.db-shm"); val said = Phone.inside("$harm; echo; ls -ld databases/perigee.db; echo done"); check(said.endsWith("done")) { "Not spoiled: $said" }; Phone.open(); eventually("The app starting after: $harm", 40) { crash()?.let { throw IllegalStateException("crash:\n$it") }; Phone.has("Server address") || Phone.has("Requests") || Phone.has("Enter a new key") }
        }
        ready = false; Phone.shell("pm clear ${Phone.app}")
    }
    @Test fun j_spoiledSettings() { Phone.stop(); Phone.spoil("shared_prefs", "head -c 400 /dev/urandom > \$f"); Phone.open(); eventually("The app starting with spoiled settings", 40) { Phone.has("Server address") || Phone.has("Requests") || Phone.has("Enter a new key") }; ready = false; Phone.shell("pm clear ${Phone.app}") }
    @Test fun k_storageWipedWhileRunning() { survives("Files deleted under the app") { app("rm -rf cache files/dictionaries"); tour(true); app("rm -rf cache"); tour(true) }; recovers() }
    @Test fun l_hugeText() { Phone.shell("settings put system font_scale 2.0"); Thread.sleep(1500); survives("Text twice as large") { tour() }; if (!Phone.inFront()) Phone.open(); for (t in listOf("Home", "Library", "Search", "Requests", "You")) Phone.need(t, 5.0) }
    @Test fun m_oddScreens() { for ((size, dpi) in listOf("320x480" to 160, "2560x1600" to 320, "1600x480" to 240, "600x2400" to 420, "1080x1080" to 200)) { Phone.shell("wm size $size"); Phone.shell("wm density $dpi"); Thread.sleep(2500); survives("A screen of $size") { tour(true) } }; Phone.shell("wm size reset"); Phone.shell("wm density $density"); Thread.sleep(2000); recovers() }
    @Test fun n_otherLanguages() { for (l in listOf("ar", "tr", "de", "hi", "ja", "fa")) { Phone.shell("cmd locale set-app-locales ${Phone.app} --locales $l"); Thread.sleep(1800); if (pid().isEmpty()) Phone.open(); Thread.sleep(1200); survives("The language $l") { tour(true) } } }
    @Test fun o_turningWhileBusy() { Base.read("The Drowned Bell"); survives("Turning the phone all the time") { repeat(7) { Phone.turn(it % 2 == 0); Base.forward() } }; Phone.turn(false); Thread.sleep(1500); Base.show(); Phone.need("Close book") }
    @Test fun p_permissionsTakenAway() { Phone.shell("pm revoke ${Phone.app} android.permission.CAMERA"); Phone.shell("pm revoke ${Phone.app} android.permission.POST_NOTIFICATIONS"); Phone.stop(); Phone.open(); Phone.need("Requests", 30.0); survives("No permissions") { corner(2); Phone.tap("Scan a book"); Thread.sleep(1500); soft("Don’t allow", 2.0) || soft("Don't allow", .5); Thread.sleep(800); Phone.back(); Base.openPage("Night Trains"); Base.sound(); Thread.sleep(3000); soft("Pause") }; Phone.shell("pm grant ${Phone.app} android.permission.CAMERA"); Phone.shell("pm grant ${Phone.app} android.permission.POST_NOTIFICATIONS") }
    @Test fun q_everythingAtOnce() {
        survives("Listening, reading, downloading and turning at once") {
            Base.openPage("Night Trains"); Base.sound(); Phone.need("player-time", 20.0); Phone.tap("Shrink player"); Base.openPage("Winter Signals"); if (!Phone.has("Downloaded")) { Phone.tap("Download"); soft("Download now", 1.5) }
            Base.read("Amber Road"); Base.show(); Phone.tap("Listen"); Thread.sleep(4000); repeat(3) { Base.forward(); Thread.sleep(200) }; Phone.shell("input keyevent 127"); Phone.shell("input keyevent 126"); Phone.shell("input keyevent 87"); Phone.shell("input keyevent 88"); Thread.sleep(1500); Phone.shell("cmd uimode night yes"); Thread.sleep(900); Phone.shell("cmd uimode night no"); Thread.sleep(900)
        }
        Phone.shell("input keyevent 127")
    }
}
