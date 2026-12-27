package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Fingers and other apps doing what nobody planned for: absurd text, hammering, wrong orders, and messages with nonsense in them. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BreakInputTest : Harm() {
    private fun hostile(what: String, field: () -> Unit, send: () -> Unit = { Phone.enter() }) { for (t in HOSTILE) survives("$what with '${t.take(24)}' (${t.length} letters)") { field(); Phone.type(t); send(); Thread.sleep(500) } }

    @Test fun a_searchEverywhere() { corner(3); hostile("Search", { if (!soft("Books, authors and series", 3.0)) { corner(3); Phone.tap("Books, authors and series") } }) }
    @Test fun b_searchInTheLibrary() { corner(1); Thread.sleep(700); Phone.tap("Search here"); hostile("Library search", { val f = Phone.nodes().first { it.editable }; Phone.tapAt(f.box.centerX(), f.box.centerY()) }) }
    @Test fun c_searchInABook() { Base.read("Amber Road"); Base.contents("Search"); Thread.sleep(700); hostile("Search in a book", { val f = Phone.nodes().first { it.editable }; Phone.tapAt(f.box.centerX(), f.box.centerY()) }) }
    @Test fun d_signInFields() {
        Phone.open(clear = true); ready = false; Phone.need("Server address", 40.0)
        hostile("The address", { val f = Phone.nodes().firstOrNull { it.editable } ?: run { soft("Change", 1.0); Phone.nodes().first { it.editable } }; Phone.tapAt(f.box.centerX(), f.box.centerY()) }, { Phone.enter(); Thread.sleep(700) })
        Phone.stop(); Phone.open(); Phone.fill("books.example.com", address); Phone.enter(); Phone.need("bok_…", 25.0); hostile("The key", { val f = Phone.nodes().first { it.editable }; Phone.tapAt(f.box.centerX(), f.box.centerY()) })
    }
    @Test fun e_notesAndNames() {
        val id = Server.id("Pine Road")
        for (t in listOf("💥👩‍👩‍👧‍👦".repeat(300), "'; DROP TABLE books; --", "\u202e\u202dsdrawkcab", "<b>bold</b>&amp;", "x".repeat(12_000))) survives("A note with '${t.take(20)}'") {
            Server.call("PATCH", "/books/$id/personal-note", JSONObject().put("note", t.take(9_000))); Base.openPage("Pine Road"); Phone.down(); Phone.down(); Phone.tap("Book menu"); Thread.sleep(300); Phone.tap("My review"); Thread.sleep(700); Phone.back(); Thread.sleep(400); Phone.back(); Thread.sleep(400)
        }
        Server.call("PATCH", "/books/$id/personal-note", JSONObject().put("note", JSONObject.NULL))
        val names = listOf("💥".repeat(60), "<i>x</i>", "\u202eabc", "a".repeat(200)); val made = names.map { Server.call("POST", "/collections", JSONObject().put("name", it).put("icon", "NoSuchIcon")).second }.mapNotNull { runCatching { JSONObject(it).getInt("id") }.getOrNull() }
        try { survives("Collections with strange names and unknown icons") { Base.openPage("Pine Road"); Phone.tap("Collections"); Thread.sleep(1200); Phone.down(); Phone.back(); tour(true) } } finally { made.forEach { Server.call("DELETE", "/collections/$it") } }
    }
    @Test fun f_booksWithImpossibleDetails() {
        val id = Server.id("Yarrow Road"); val before = Server.book("Yarrow Road")
        for (m in listOf("""{"title":"${"Long ".repeat(90)}","subtitle":"${"sub ".repeat(100)}"}""", """{"description":"${"<p>x</p>".repeat(3000)}"}""", """{"pageCount":2147483647,"publishedYear":9999}""", """{"genres":[${(1..60).joinToString { "\"genre number $it that is long\"" }}]}""", """{"title":"\u202eYarrow Road","language":"zz-invalid-🏳"}""")) survives("A book with ${m.take(40)}") {
            Server.call("PATCH", "/books/$id/metadata-and-locks", JSONObject("""{"metadata":$m,"lockedFields":[]}""")); corner(1); Thread.sleep(600); Phone.shell("am start -a android.intent.action.VIEW --es open book:$id -n ${Phone.app}/app.perigee.MainActivity"); Thread.sleep(2200); repeat(3) { Phone.down() }; soft("Book menu", .4); if (soft("Edit book", .8)) { Thread.sleep(1500); Phone.down(); Phone.back(); soft("Discard", .6) }; Phone.back()
        }
        Server.call("PATCH", "/books/$id/metadata-and-locks", JSONObject().put("lockedFields", org.json.JSONArray()).put("metadata", JSONObject().put("title", "Yarrow Road").put("subtitle", JSONObject.NULL).put("description", before.opt("description") ?: JSONObject.NULL).put("genres", org.json.JSONArray(listOf("Fantasy"))).put("language", "en").put("pageCount", JSONObject.NULL).put("publishedYear", 1900)))
    }
    @Test fun g_hammering() { val s = Phone.size(); val dice = java.util.Random(9); survives("Hammering on the screen") { repeat(3) { round -> corner(dice.nextInt(5)); repeat(40) { Phone.tapFast(dice.nextInt(s.x), (s.y * .08 + dice.nextInt((s.y * .84).toInt())).toInt()) }; repeat(6) { Phone.back() }; Phone.open(); Thread.sleep(700); if (round == 1) soft("Cancel", .3) } }; recovers() }
    @Test fun h_doubleTapsOnEverything() { survives("Double taps") { for (t in 0..4) { corner(t); corner(t); Thread.sleep(300) }; Base.openPage("Night Trains"); val n = Phone.need("Listen").box; repeat(5) { Phone.tapFast(n.centerX(), n.centerY()) }; Thread.sleep(2500); repeat(6) { Phone.back() } }; Phone.open(); Phone.shell("input keyevent 127"); recovers() }
    @Test fun i_backAllTheWay() { survives("Forty steps back") { tour(true); repeat(10) { Phone.back() } }; Phone.open(); recovers() }
    @Test fun j_manyPagesDeep() { survives("Sixty pages deep") { Base.openPage("Harbour Lights"); repeat(20) { if (soft("Mara Ellison", .8, 1) || soft("Mara Ellison", .3)) Thread.sleep(500); if (soft("Harbour Lights", .8, 1) || soft("The Drowned Bell", .5)) Thread.sleep(600) }; repeat(45) { Phone.back() } }; Phone.open(); recovers() }

    // What other apps can send

    private fun start(args: String) = Phone.shell("am start $args")
    @Test fun k_strangeLinks() {
        val me = "-n ${Phone.app}/app.perigee.MainActivity"
        for (u in listOf("perigee://", "perigee:", "perigee://x?server=%00&key=%FF", "perigee://signin?server=https://evil.example&key=bok_${"x".repeat(49)}", "perigee://signin?server=${"a".repeat(3000)}", "perigee://%zz", "bookorbit://oauth2-callback", "bookorbit://oauth2-callback?code=x&state=y", "bookorbit://oauth2-callback?error=access_denied&error_description=%3Cscript%3E", "file:///etc/passwd", "content://nothing/1", "javascript:alert(1)", "tel:112", "https://example.com/book.epub", "data:text/html,x")) survives("The link ${u.take(60)}") { start("-a android.intent.action.VIEW -d '$u' $me"); Thread.sleep(700) }
        for (o in listOf("book:0", "book:-1", "book:999999999", "book:abc", "book:", "read:1", "player", "requests", "downloads", "nonsense", "", "💥", "book:99999999999999999999")) survives("Opening '$o'") { start("-a android.intent.action.VIEW --es open '$o' $me"); Thread.sleep(700); soft("Close book", .1) }
        for (a in listOf("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE", "android.intent.action.VIEW", "android.intent.action.MAIN", "x.y.z")) survives("$a with nothing in it") { start("-a $a $me"); start("-a $a -t application/epub+zip $me"); start("-a $a -t application/pdf --es android.intent.extra.STREAM text $me"); start("-a $a -t application/pdf --eu android.intent.extra.STREAM content://no.such.provider/9 $me"); start("-a $a -t application/epub+zip --eu android.intent.extra.STREAM file:///data/data/${Phone.app}/databases/perigee.db $me"); start("-a $a --ei open 5 $me"); Thread.sleep(1200) }
        Phone.stop(); Phone.open(); recovers()
    }
    /** A link in a web page must not move a signed-in phone to another server. */
    @Test fun l_aLinkCannotTakeOverTheAccount() { start("-a android.intent.action.VIEW -d 'perigee://signin?server=https://evil.example&key=bok_${"x".repeat(49)}' ${Phone.app}"); Thread.sleep(2500); Phone.stop(); Phone.open(); Phone.need("Downloads", 30.0); corner(4); Phone.tap("@"); Phone.need("10.0.2.2:3902", 10.0); check(!Phone.has("evil")) { "The link changed the server" } }
    @Test fun m_buttonsWithoutABook() { Phone.shell("pm clear ${Phone.app}"); ready = false; for (k in listOf(85, 126, 127, 87, 88, 86, 79)) Phone.shell("input keyevent $k"); Phone.shell("am broadcast -a android.intent.action.MEDIA_BUTTON -p ${Phone.app}"); Phone.shell("am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -p ${Phone.app}"); Phone.shell("am broadcast -a android.intent.action.BOOT_COMPLETED -p ${Phone.app}"); Phone.shell("am start-foreground-service -n ${Phone.app}/app.perigee.audio.PlaybackService"); Thread.sleep(36_000); crash()?.let { throw AssertionError("Buttons without a book crashed the app:\n$it") }; Phone.open(); Phone.need("Server address", 30.0) }
    /** Android waits half a minute for the notification of a service that was started to play, and then ends the app. */
    @Test fun o_playWithNothingToGoOnWith() {
        val other = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("readerKey"); org.junit.Assume.assumeTrue(other != null)
        Phone.open(clear = true); ready = false; Phone.need("Server address", 40.0); Base.typeIn(address, other!!); Phone.need("Downloads", 30.0); Thread.sleep(2500)
        // Android hands the key to the app that made sound last. A voice did, and no audiobook was ever heard.
        Base.read("Amber Road"); Base.show(); Phone.tap("Listen"); Phone.need("Next sentence", 30.0); Thread.sleep(5000); Phone.tap("Close book"); Thread.sleep(1500); Phone.key(3); Thread.sleep(1500); Phone.shell("am kill ${Phone.app}"); Thread.sleep(1500)
        for (start in listOf("input keyevent 126", "am start-foreground-service -n ${Phone.app}/app.perigee.audio.PlaybackService")) { Phone.shell(start); Thread.sleep(1500); check("PlaybackService" in Phone.shell("dumpsys activity services ${Phone.app}")) { "'$start' did not reach the app" }; Thread.sleep(34_500); crash()?.let { throw AssertionError("Ended after '$start':\n$it") } }
        // Again and again, also while the service is just about to stop.
        repeat(40) { Phone.shell("input keyevent 126"); Thread.sleep(330L + it % 7 * 40) }
        Thread.sleep(33_000); crash()?.let { throw AssertionError("Ended after many presses:\n$it") }
        // Android's own media controls may still be connected to it. What counts is that the app doesn't keep it running.
        val left = Phone.shell("dumpsys activity services ${Phone.app}").lines().filter { "PlaybackService" in it || "startRequested" in it || "isForeground" in it }; check(left.none { "startRequested=true" in it || "isForeground=true" in it }) { "The service stayed although nothing plays: ${left.joinToString(" / ") { it.trim() }.take(600)}" }
        Phone.open(); Phone.need("Downloads", 30.0)
    }
    /** The same promise, with a book to go on with that can't be had: the server is silent or broken and nothing of it is on the phone. */
    @Test fun p_playWhenTheBookCannotBeOpened() {
        org.junit.Assume.assumeTrue("Needs a build whose files can be reached", "app.perigee" !in Phone.shell("run-as ${Phone.app} ls cache"))
        fun playing() = Phone.shell("dumpsys media_session").substringAfter(Phone.app, "").contains(Regex("state=PLAYING|state=3"))
        fun until(what: String, there: () -> Boolean) { val end = android.os.SystemClock.uptimeMillis() + 20_000; while (!there()) { check(android.os.SystemClock.uptimeMillis() < end) { "$what never came" }; Thread.sleep(200) } }
        // With its copy on the phone the book plays, whatever the server does.
        Base.openPage("The Lighthouse Atlas"); Base.sound(); Phone.need("player-time", 20.0); until("Sound") { playing() }; until("Its download") { Phone.has("Downloaded") }; Phone.tap("Pause"); until("Silence") { !playing() }; Thread.sleep(1200); Phone.key(3); Thread.sleep(1500)
        chaos("hang"); Phone.shell("run-as ${Phone.app} rm -rf cache/sound"); Phone.shell("am stop-app ${Phone.app}"); Thread.sleep(1500); Phone.shell("input keyevent 126"); until("Sound from the copy on the phone") { playing() && Phone.shell("dumpsys audio").contains(Regex("state:started")) }; Phone.shell("input keyevent 127")
        for (mode in listOf("hang", "status")) {
            chaos("pass"); Phone.stop(); Phone.open(); Phone.need("Downloads", 40.0); Base.openPage("The Lighthouse Atlas"); Base.sound(); Phone.need("player-time", 20.0); until("Sound") { playing() }
            Phone.tap("Pause"); until("Silence") { !playing() }; Thread.sleep(1200); Phone.key(3); Thread.sleep(1500)
            chaos(mode); Phone.shell("run-as ${Phone.app} rm -rf cache/sound files/books"); Phone.shell("am stop-app ${Phone.app}"); Thread.sleep(1500)
            check(Phone.shell("pidof ${Phone.app}").isBlank()) { "The app was still there" }
            Phone.shell("input keyevent 126"); Thread.sleep(1500); check("PlaybackService" in Phone.shell("dumpsys activity services ${Phone.app}")) { "The key did not reach the app" }
            Thread.sleep(40_000); crash()?.let { throw AssertionError("Ended with a book that can't be opened ($mode):\n$it") }; check(!playing()) { "It says it plays, but the server gives nothing ($mode)" }
            // The same key once more, now that the server is back, and it plays.
            chaos("pass"); if (mode == "status") { Thread.sleep(1500); Phone.shell("input keyevent 126"); until("Sound after the trouble") { playing() && Phone.shell("dumpsys audio").contains(Regex("state:started")) }; Phone.shell("input keyevent 127") }
        }
        chaos("pass"); Phone.open(); Phone.need("Downloads", 40.0)
    }
    @Test fun n_theCarAsksForNonsense() = try { Phone.trusted(true); nonsense() } finally { Phone.trusted(false) }
    private fun nonsense() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context; val main = android.os.Handler(android.os.Looper.getMainLooper()); val up = java.util.concurrent.CountDownLatch(1); lateinit var car: android.media.browse.MediaBrowser
        main.post { car = android.media.browse.MediaBrowser(context, android.content.ComponentName(Phone.app, "app.perigee.audio.PlaybackService"), object : android.media.browse.MediaBrowser.ConnectionCallback() { override fun onConnected() = up.countDown() }, null); car.connect() }; check(up.await(15, java.util.concurrent.TimeUnit.SECONDS))
        survives("Nonsense from the car") {
            for (id in listOf("", "root", "nothing", "book:0", "book:x", "💥", "a".repeat(5000))) main.post { car.subscribe(id.ifEmpty { "?" }, object : android.media.browse.MediaBrowser.SubscriptionCallback() {}); car.getItem(id.ifEmpty { "?" }, object : android.media.browse.MediaBrowser.ItemCallback() {}) }; Thread.sleep(1500)
            main.post { val c = android.media.session.MediaController(context, car.sessionToken).transportControls; for (id in listOf("book:999999999", "book:-1", "book:", "x", "book:99999999999999999999")) c.playFromMediaId(id, null); c.playFromSearch("zzzz nothing like it", null); c.playFromSearch("", null); c.playFromUri(android.net.Uri.parse("https://example.com/x.mp3"), null); c.seekTo(-5000); c.seekTo(Long.MAX_VALUE); c.setPlaybackSpeed(-3f); c.setPlaybackSpeed(900f); c.skipToQueueItem(77); c.skipToNext(); c.skipToPrevious(); c.fastForward(); c.rewind(); c.stop(); c.play() }; Thread.sleep(5000)
        }
        Phone.shell("input keyevent 127"); main.post { car.disconnect() }
    }
}

/** Thousands of random touches, keys and turns. The same seeds give the same touches, so a crash can be repeated. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MonkeyTest : Harm() {
    private fun monkey(seed: Int, n: Int = 2500) {
        val out = Phone.shell("monkey -p ${Phone.app} -s $seed --throttle 25 --pct-touch 55 --pct-motion 22 --pct-nav 4 --pct-majornav 4 --pct-syskeys 0 --pct-appswitch 3 --pct-rotation ${if (android.os.Build.VERSION.SDK_INT >= 37) 0 else 2} --pct-trackball 0 --pct-flip 0 --pct-anyevent 0 --pct-pinchzoom 6 -v $n 2>&1")
        crash()?.let { throw AssertionError("Monkey $seed crashed the app:\n$it") }; check("CRASH" !in out && "NOT RESPONDING" !in out) { out.lines().filter { "//" in it }.take(20).joinToString("\n") }
        // It may have signed out, which is allowed.
        Phone.shell("input keyevent 127"); Phone.stop(); Phone.open(); eventually("The app after monkey $seed", 40) { Phone.has("Downloads") || Phone.has("Server address") }; if (Phone.has("Server address")) ready = false
    }
    @Test fun a_one() = monkey(1)
    @Test fun b_two() = monkey(22)
    @Test fun c_three() = monkey(333)
    @Test fun d_four() = monkey(4444)
    @Test fun e_inTheReader() { Base.read("The Drowned Bell"); monkey(55) }
    @Test fun f_onABadServer() { chaos("flaky", "seed" to 8); monkey(66); chaos("pass") }
    @Test fun g_onMutatedAnswers() { chaos("mutate", "seed" to 9, "rate" to .2); monkey(77); chaos("pass") }
}
