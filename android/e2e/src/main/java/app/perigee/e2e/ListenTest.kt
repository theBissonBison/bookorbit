package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ListenTest : Base() {
    private fun playing() = Phone.shell("dumpsys media_session").let { d -> d.substringAfter(Phone.app, "").contains(Regex("state=PLAYING|state=3")) }
    private fun time() = Phone.nodes().firstOrNull { it.id == "player-time" }?.text?.split(':')?.fold(0) { n, x -> n * 60 + (x.toIntOrNull() ?: 0) } ?: -1
    private fun listen(title: String) { openPage(title); sound(); Phone.need("player-time", 20.0); eventually("Sound from $title", 20) { playing() } }

    @Test fun a_playsAndPausesAndTheServerKnows() {
        listen("The Lighthouse Atlas"); val t = time(); Thread.sleep(3500); check(time() != t) { "The time stands still" }
        Phone.tap("Next chapter"); Phone.tap("Next chapter"); Thread.sleep(800); val chapter = Phone.need("player-chapter").text
        Phone.tap("Pause"); eventually("Silence") { !playing() }
        Phone.stop(); Phone.open(); home(); openPage("The Lighthouse Atlas"); sound(); Phone.need("player-chapter", 20.0); eventually("The same chapter, $chapter") { Phone.need("player-chapter").text == chapter }
        eventually("The place on the server", 20) { Server.percent("The Lighthouse Atlas") > 5 }
    }
    @Test fun b_goesOnBehindOtherApps() {
        listen("The Lighthouse Atlas"); Phone.key(3); Thread.sleep(3000); check(playing()) { "It stopped when the app was left" }
        Phone.shell("input keyevent 127"); eventually("Pause from the headset") { !playing() }; Phone.shell("input keyevent 126"); eventually("Play from the headset") { playing() }; Phone.shell("input keyevent 127")
    }
    @Test fun c_speedChaptersTimerAndBookmarks() {
        listen("The Lighthouse Atlas"); Phone.tap("Pause")
        Phone.tap("Chapters"); Phone.need("Search chapters"); Phone.tap("Chapter 5"); eventually("Chapter 5") { Phone.all("player-chapter").firstOrNull()?.text == "Chapter 5" }
        Phone.find("Pause", 2.0)?.let { Phone.tap("Pause") }
        Phone.tap("Sleep timer"); Phone.tap("30 minutes"); Phone.gone("Duration"); Phone.tap("Sleep timer"); Phone.need("Duration"); noTrouble()
    }
    @Test fun d_aBookOfSeveralFiles() { listen("Winter Signals"); noTrouble(); Phone.tap("Next chapter"); Thread.sleep(1500); noTrouble(); check(playing()) { "The next file did not play" }; Phone.tap("Pause") }
    @Test fun e_theMiniPlayer() {
        listen("Night Trains"); Phone.tap("Shrink player"); Phone.need("Back 15 seconds"); tab("Library"); Phone.need("Pause"); Phone.tap("Pause"); eventually("Silence") { !playing() }; closePlayer()
    }
    @Test fun f_readingAloud() {
        read("Amber Road"); show(); Phone.tap("Listen"); eventually("The voice", 30) { playing() }; Phone.tap("Next sentence"); Thread.sleep(1500); check(playing()) { "It stopped after moving on" }; Phone.tap("Pause"); eventually("Silence") { !playing() }; noTrouble()
    }
    @Test fun g_narrationOfTheBookItself() { read("Read Along with Me"); show(); Phone.tap("Listen"); eventually("The narrator", 30) { playing() }; Phone.tap("Pause"); noTrouble() }
    @Test fun h_browsingFromACar() = drive { car ->
        val tabs = car.list(); check(tabs.map { it.title } == listOf("Listen", "Chapters", "Library", "Downloads")) { "Tabs: ${tabs.map { it.title }}" }; check(tabs.all { it.isBrowsable && car.icon(it) }) { "A tab has no icon that a car can draw: ${tabs.map { it.description.iconUri }}" }
        val books = car.list(tabs[2].mediaId!!); val one = books.firstOrNull { it.title == "The Lighthouse Atlas" } ?: error("The Lighthouse Atlas is missing in ${books.map { it.title }}")
        check(one.isPlayable && (car.picture(one)?.width ?: 0) > 100) { "The Lighthouse Atlas has no cover for the car" }
        check(car.list("authors").isNotEmpty() && car.list("series").isNotEmpty()) { "No authors or series" }
        car.control.transportControls.playFromMediaId(one.mediaId, null); eventually("Sound after choosing in the car", 25) { playing() && car.book == "The Lighthouse Atlas" }
        eventually("The cover in the notification", 15) { Phone.shell("dumpsys notification --noredact").substringAfter("pkg=${Phone.app}", "").let { "largeIcon=Icon" in it || "android.largeIcon=" in it } }
        val listen = car.list("continue"); check(listen.first().title == "The Lighthouse Atlas" && listen.first().group() == "Continue listening") { "First is ${listen.firstOrNull()?.title}" }; check(listen.any { it.group() == "Start something new" }) { "Nothing new to start" }
        car.control.transportControls.playFromSearch("Night Trains", null); eventually("The book asked for by voice", 25) { playing() && car.book.contains("Night Trains") }; Unit
    }
    @Test fun i_theCarsButtons() = drive { car ->
        val one = car.list("all").first { it.title == "The Lighthouse Atlas" }; car.control.transportControls.playFromMediaId(one.mediaId, null); eventually("Sound", 25) { playing() && car.book == one.title }
        eventually("The four buttons around play") { car.buttons().map { it.name.toString().substringBefore(' ') }.toSet() == setOf("Back", "Forward", "Previous", "Next") }; eventually("The cover of what plays") { car.cover()?.let { it.width == it.height && it.width > 300 } }
        val rows = car.list("chapters"); check(rows.size == 8 && rows.first().group() == "Now") { "Chapters: ${rows.map { it.title }}" }; check((car.control.queue?.size ?: 0) == 8) { "The list beside the player has ${car.control.queue?.size} entries" }
        car.control.transportControls.playFromMediaId(rows.first { it.title == "Chapter 5" }.mediaId, null); eventually("Chapter 5", 15) { car.title == "Chapter 5" && playing() }; check(car.at < 9000) { "It did not start at the beginning: ${car.at}" }
        car.press("Forward"); eventually("30 seconds on") { car.at > 29_000 }; car.press("Back"); eventually("15 seconds back") { car.at in 14_000..26_000 }
        car.press("Next"); eventually("The next chapter") { car.title == "Chapter 6" }; car.press("Previous"); eventually("The chapter before") { car.title == "Chapter 5" }
        car.control.transportControls.skipToQueueItem(2); eventually("Chapter 3 from the list") { car.title == "Chapter 3" }
        Unit
    }
    /** The book was closed, the app was stopped and there is no signal. "Play" must still go on where it was. */
    @Test fun j_theCarGoesOnAfterALongStop() {
        listen("The Lighthouse Atlas"); Phone.tap("Chapters"); Phone.need("Search chapters"); Phone.tap("Chapter 5"); eventually("Chapter 5") { Phone.all("player-chapter").firstOrNull()?.text == "Chapter 5" }; Thread.sleep(6000); Phone.tap("Pause"); eventually("Silence") { !playing() }
        // Its page used to make the phone forget the place in the audiobook.
        Phone.tap("Shrink player"); openPage("The Lighthouse Atlas"); Thread.sleep(1500); check(Phone.has("Resume")) { "The page forgot how far it is" }
        closePlayer(); Thread.sleep(1500); Phone.stop()
        drive { car -> car.control.transportControls.play(); eventually("Sound after a long stop", 25) { playing() }; check(car.book == "The Lighthouse Atlas" && car.title == "Chapter 5") { "It went on with ${car.book}, ${car.title}" } }
        Phone.stop(); Phone.online(false)
        try { drive { car -> check(car.list("continue").first().title == "The Lighthouse Atlas") { "The list is empty without a connection" }; car.control.transportControls.play(); eventually("The same place without a connection", 25) { car.book == "The Lighthouse Atlas" && car.title == "Chapter 5" }; Unit } }
        finally { Phone.online(true) }
    }
    /** Getting into the car a dozen times. The app is not running, and "play" is pressed the moment the car is connected. */
    @Test fun k_playIsTheFirstThingEveryTime() {
        listen("The Lighthouse Atlas"); Phone.tap("Pause"); eventually("Silence") { !playing() }; Thread.sleep(1200)
        val took = (1..16).map { n -> Phone.stop()
            // Every other time the book was closed before, so the phone no longer shows it.
            if (n % 2 == 0) Phone.shell("run-as ${Phone.app} sed -i /name=.lastPlayed/d shared_prefs/settings.xml")
            val from = android.os.SystemClock.uptimeMillis(); drive { car -> if (n % 3 == 0) car.list("continue"); car.control.transportControls.play(); val until = from + 12_000; while (car.control.playbackState?.state != 3) { check(android.os.SystemClock.uptimeMillis() < until) { "Start $n stayed silent: ${car.control.playbackState}, ${car.title}" }; Thread.sleep(40) } }; android.os.SystemClock.uptimeMillis() - from }
        android.util.Log.i("PerigeeTest", "cold play took $took ms")
    }
}
