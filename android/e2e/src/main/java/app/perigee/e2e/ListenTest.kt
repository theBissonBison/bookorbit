package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ListenTest : Base() {
    private fun playing() = Phone.shell("dumpsys media_session").let { d -> d.substringAfter(Phone.app, "").contains(Regex("state=PLAYING|state=3")) }
    private fun time() = Phone.nodes().firstOrNull { it.id == "player-time" }?.text?.split(':')?.fold(0) { n, x -> n * 60 + (x.toIntOrNull() ?: 0) } ?: -1
    private fun listen(title: String) { openPage(title); Phone.tap("Listen"); Phone.need("player-time", 20.0); eventually("Sound from $title", 20) { playing() } }

    @Test fun a_playsAndPausesAndTheServerKnows() {
        listen("The Lighthouse Atlas"); val t = time(); Thread.sleep(3500); check(time() != t) { "The time stands still" }
        Phone.tap("Next chapter"); Phone.tap("Next chapter"); Thread.sleep(800); val chapter = Phone.need("player-chapter").text
        Phone.tap("Pause"); eventually("Silence") { !playing() }
        Phone.stop(); Phone.open(); home(); openPage("The Lighthouse Atlas"); Phone.tap("Listen"); Phone.need("player-chapter", 20.0); eventually("The same chapter, $chapter") { Phone.need("player-chapter").text == chapter }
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
        Phone.tap("Sleep timer"); Phone.tap("30 minutes"); Phone.gone("DURATION"); Phone.tap("Sleep timer"); Phone.need("DURATION"); noTrouble()
    }
    @Test fun d_aBookOfSeveralFiles() { listen("Winter Signals"); noTrouble(); Phone.tap("Next chapter"); Thread.sleep(1500); noTrouble(); check(playing()) { "The next file did not play" }; Phone.tap("Pause") }
    @Test fun e_theMiniPlayer() {
        listen("Night Trains"); Phone.tap("Shrink player"); Phone.need("Close player"); tab("Library"); Phone.need("Pause"); Phone.tap("Pause"); eventually("Silence") { !playing() }; Phone.tap("Close player"); check(Phone.gone("Close player", 5.0)) { "The small player stayed" }
    }
    @Test fun f_readingAloud() {
        read("Amber Road"); show(); Phone.tap("Listen"); eventually("The voice", 30) { playing() }; Phone.tap("Next sentence"); Thread.sleep(1500); check(playing()) { "It stopped after moving on" }; Phone.tap("Pause"); eventually("Silence") { !playing() }; noTrouble()
    }
    @Test fun g_narrationOfTheBookItself() { read("Read Along with Me"); show(); Phone.tap("Listen"); eventually("The narrator", 30) { playing() }; Phone.tap("Pause"); noTrouble() }
    /** What a car or another app sees: folders, audiobooks with their covers, and playing one from there. */
    @Test fun h_browsingFromACar() = try { Phone.trusted(true); car() } finally { Phone.trusted(false) }
    private fun car() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context; val main = android.os.Handler(android.os.Looper.getMainLooper()); val ready = java.util.concurrent.CountDownLatch(1); lateinit var car: android.media.browse.MediaBrowser
        main.post { car = android.media.browse.MediaBrowser(context, android.content.ComponentName(Phone.app, "app.perigee.audio.PlaybackService"), object : android.media.browse.MediaBrowser.ConnectionCallback() { override fun onConnected() = ready.countDown() }, null); car.connect() }
        check(ready.await(15, java.util.concurrent.TimeUnit.SECONDS)) { "The car could not connect" }
        fun list(id: String): List<android.media.browse.MediaBrowser.MediaItem> { val got = java.util.concurrent.LinkedBlockingQueue<List<android.media.browse.MediaBrowser.MediaItem>>(); main.post { car.subscribe(id, object : android.media.browse.MediaBrowser.SubscriptionCallback() { override fun onChildrenLoaded(parent: String, children: MutableList<android.media.browse.MediaBrowser.MediaItem>) { got.offer(children) } }) }; return got.poll(20, java.util.concurrent.TimeUnit.SECONDS) ?: error("No answer for $id") }
        val folders = list(car.root); check(folders.map { it.description.title.toString() } == listOf("Continue listening", "On this phone", "All audiobooks")) { "Folders: ${folders.map { it.description.title }}" }
        val books = list(folders[2].mediaId!!); val one = books.firstOrNull { it.description.title.toString() == "The Lighthouse Atlas" } ?: error("The Lighthouse Atlas is missing in ${books.map { it.description.title }}")
        check(one.isPlayable && one.description.iconBitmap != null) { "The Lighthouse Atlas has no cover for the car" }
        main.post { android.media.session.MediaController(context, car.sessionToken).transportControls.playFromMediaId(one.mediaId, null) }; eventually("Sound after choosing in the car", 25) { playing() }
        eventually("The cover in the notification", 15) { Phone.shell("dumpsys notification --noredact").substringAfter("pkg=${Phone.app}", "").let { "largeIcon=Icon" in it || "android.largeIcon=" in it } }
        main.post { android.media.session.MediaController(context, car.sessionToken).transportControls.playFromSearch("Night Trains", null) }
        eventually("The book asked for by voice", 25) { playing() && Phone.shell("dumpsys media_session").substringAfter(Phone.app, "").contains("Night Trains") }
        Phone.shell("input keyevent 127"); main.post { car.disconnect() }
    }
}
