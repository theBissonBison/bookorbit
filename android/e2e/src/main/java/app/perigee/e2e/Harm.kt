package app.perigee.e2e

import androidx.test.platform.app.InstrumentationRegistry
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * The base of the destructive tests. The app is signed in through chaos.py, a troublemaker between it and the server. Whatever
 * happens, three things must hold: the app keeps running, it keeps answering, and it recovers by itself once the trouble is over.
 */
abstract class Harm {
    @get:Rule val camera = object : TestWatcher() { override fun failed(e: Throwable, d: Description) { val name = "${d.testClass.simpleName}-${d.methodName}"; runCatching { Phone.save(name) }
        // What the phone and the server had to say, for faults that don't show twice.
        runCatching { Phone.write("$name.txt", "${java.util.Date()}\n$e\n\n${URL("$address/__chaos").readText()}\n\n${Phone.shell("logcat -d -t 500 --pid=${pid()}")}") } } }

    @Before fun calm() {
        // A run that was cut off may have left the phone with an odd screen.
        if (!ready) { Phone.shell("wm size reset"); Phone.shell("wm density 280"); Phone.shell("settings put system font_scale 1.0"); Phone.shell("settings put global always_finish_activities 0") }
        Phone.turn(false); Phone.online(true); chaos("pass"); Phone.shell("logcat -b crash -c"); Phone.shell("logcat -b events -c")
        if (!ready) { Phone.open(clear = true); Phone.need("Server address", 40.0); Base.typeIn(address, Server.key); Phone.need("Requests", 30.0); Thread.sleep(2500); ready = true }
        else { Phone.stop(); Phone.open(); Phone.need("Requests", 40.0) }
    }
    @After fun peace() {
        // Wild taps may have chosen a library without books for Home.
        runCatching { chaos("pass"); Server.call("PATCH", "/users/me/settings", JSONObject("""{"settings":{"dashboardConfig":{"readingGoal":12}}}""")) }; crash()?.let { throw AssertionError("The app crashed:\n$it") }
    }

    companion object {
        var ready = false
        val address: String get() = InstrumentationRegistry.getArguments().getString("chaos") ?: "http://10.0.2.2:3902"
        val damaged: String get() = InstrumentationRegistry.getArguments().getString("damaged") ?: "/damaged"

        fun chaos(mode: String, vararg more: Pair<String, Any?>): String {
            val c = URL("$address/__chaos").openConnection() as HttpURLConnection; c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10_000; c.readTimeout = 20_000
            c.outputStream.use { it.write(JSONObject(mapOf("mode" to mode, *more)).toString().toByteArray()) }; return c.inputStream.bufferedReader().readText()
        }

        fun pid(): String = Phone.shell("pidof ${Phone.app}").trim()
        /** The last crash or freeze of the app, if there was one. A book can bring down the web engine's own process. The app then says so and lives on. */
        fun crash(): String? {
            val c = Phone.shell("logcat -b crash -d").lines(); val i = c.indexOfLast { l -> listOf("Process: ", "Cmdline: ").any { "$it${Phone.app}" in l } && "sandboxed_process" !in l }
            if (i >= 0) return c.drop((i - 1).coerceAtLeast(0)).take(90).joinToString("\n") { it.substringAfter(": ").take(220) }
            return Phone.shell("logcat -b events -d -s am_anr").lines().firstOrNull { Phone.app in it }?.let { "The app froze: ${it.take(400)}" }
        }
        /** The app must live through this without being restarted. */
        fun survives(what: String, harm: () -> Unit) {
            val before = pid(); harm(); crash()?.let { throw AssertionError("$what crashed the app:\n$it") }
            check(pid() == before && before.isNotEmpty()) { "$what ended the app (process $before is now '${pid()}')" }
        }

        fun soft(what: String, seconds: Double = 1.5, nth: Int = 0): Boolean { val n = runCatching { Phone.find(what, seconds, nth) }.getOrNull() ?: return false; Phone.tapAt(n.box.centerX(), n.box.centerY()); return true }
        /** By place, because in trouble a tab may be covered or have no name. */
        fun corner(tab: Int) { val s = Phone.size(); Phone.tapAt((s.x * (tab + .5) / 5).toInt(), (s.y * .945).toInt()) }

        /** Looks everywhere a person would, whatever shows. */
        fun tour(short: Boolean = false) {
            for (t in 0..4) { corner(t); Thread.sleep(700); Phone.down(); Phone.up() }
            for (p in listOf("Activity", "History", "Notebook", "Downloads", "Uploads", "Settings").take(if (short) 3 else 6)) { corner(4); if (soft(p)) { Thread.sleep(900); Phone.down(); Phone.back(); Thread.sleep(250) } }
            corner(2); if (soft("Books, authors and series")) { runCatching { Phone.type("harbour") }; Phone.enter(); Thread.sleep(1500); if (soft("Harbour Lights", 1.0, 1) || soft("Harbour Lights", .5)) { Thread.sleep(1500); Phone.down(); Phone.down(); Phone.up(); Phone.back() } }
            if (!short) { corner(3); if (soft("Find a book or audiobook")) { runCatching { Phone.type("salt road") }; Phone.enter(); if (soft("Audiobook")) { Thread.sleep(2000); Phone.down(); if (soft("Pelham Studios", .8)) { Thread.sleep(700); Phone.back() }; Thread.sleep(300) }; Phone.back(); Thread.sleep(300) } }
            corner(1); Thread.sleep(600); val s = Phone.size(); Phone.tapAt(s.x / 5, s.y / 2); Thread.sleep(1400); if (soft("Read", .6) || soft("Continue reading", .3)) { Thread.sleep(2500); Phone.tapAt((s.x * .93).toInt(), s.y / 2); Thread.sleep(500); Phone.back(); Thread.sleep(400) }; Phone.back(); Thread.sleep(300)
            soft("Try again", .2); soft("Close book", .2)
        }
        /** What the server really holds, asked for directly. */
        val titles: Set<String> by lazy { JSONObject(Server.send("POST", "/books/query", """{"pagination":{"page":0,"size":100}}""")).getJSONArray("items").let { l -> (0 until l.length()).mapTo(HashSet()) { l.getJSONObject(it).getString("title") } } }
        /** Without a restart the app shows real books again. */
        fun recovers() {
            chaos("pass"); eventually("The app recovering by itself", 60) {
                // Too many steps back leave the app, as they should. That is not what this is about.
                if (!Phone.inFront()) { Phone.open(); Thread.sleep(2500) }
                soft("Close book", .1); if (!Phone.has("Requests")) { Phone.back(); Thread.sleep(400) }; corner(1); Thread.sleep(700); while (Phone.exactly("Back")) { Phone.back(); Thread.sleep(300) }
                val s = Phone.size(); Phone.swipe(s.x / 2, (s.y * .35).toInt(), s.x / 2, (s.y * .8).toInt(), 380); Thread.sleep(2200); Phone.nodes().count { it.text in titles } >= 3
            }
        }
        val HOSTILE = listOf("", " ", "a".repeat(20_000), "💥👩‍👩‍👧‍👦".repeat(300), "\u202e\u202dsdrawkcab\u200f", "'; DROP TABLE books; --", "%s%n%d%x", "\\E[.*+?^\${}()|", "<script>alert(1)</script>", "../../../etc/passwd", "\u0000\u0001\u0007", "ı̇İßẞ", "null", "NaN", "-1", "999999999999999999999999", "=1+1", "\n\n\n", "http://", "🏳️‍🌈", "é̷̛͂̈́", "SELECT * FROM", "{\"a\":[", "\ud83d")
    }
}
