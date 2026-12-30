package app.perigee.e2e

import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** One method at a time, from outside: a_ with 1.6.1 installed, b_ after the update and with a server that has no app-data yet, c_ after that server was updated too. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class UpgradeTest : Base() {
    private fun appearance() { Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Settings"); Phone.tap("Settings"); Phone.tap("Appearance"); Thread.sleep(700) }
    private fun launcher() = Phone.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER ${Phone.app}").lines().map { it.trim() }.filter { "/" in it }.map { it.substringAfter("/") }
    private fun theme(): String? { val (code, text) = Server.call("GET", "/app-data?since=0-0"); return if (code != 200) null else JSONObject(text).getJSONArray("entries").list().firstOrNull { it.getString("key") == "pref:theme" }?.optJSONObject("value")?.optString("s") }

    @Test fun a_beforeTheUpdate() {
        appearance(); Phone.tap("Dark"); Thread.sleep(800); val name = "Aurora"
        var tries = 0
        while (!Phone.exactly(name) || Phone.need(name).box.centerY() > Phone.size().y * .75) { Phone.down(.2); check(++tries < 30) { "No Aurora" } }; Phone.tap(name); Thread.sleep(3000); check(launcher().single().endsWith("IconAurora")) { "The launcher shows ${launcher()}" }
    }
    @Test fun b_afterTheUpdate() {
        check(launcher().size == 1) { "The updated app has ${launcher()} in the launcher" }
        Phone.stop(); Phone.open(); home(); eventually("The first icon in place of the one that is gone", 15) { launcher().single().endsWith("IconBlue") }
        tab("You"); Phone.tap("@"); Phone.reach("Settings and words"); Phone.need("Only on this phone", 10.0); Phone.save("upgrade-old-server"); noTrouble(); appearance(); Phone.tap("Back"); check(Phone.nodes().any { it.text.startsWith("Dark · ") }) { "The theme was lost: ${Phone.names()}" }
    }
    @Test fun c_afterTheServerIsUpdated() {
        Phone.stop(); Phone.open(); home(); eventually("The theme on the server", 60) { theme() == "dark" }; tab("You"); Phone.tap("@"); Phone.reach("Settings and words"); Phone.need("Saved on your server", 20.0); noTrouble()
    }
}
