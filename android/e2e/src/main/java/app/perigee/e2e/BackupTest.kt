package app.perigee.e2e

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** Everything the app remembers is on the server for its user, and a new phone gets it back. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BackupTest : Base() {
    private val other: String get() = InstrumentationRegistry.getArguments().getString("readerKey") ?: error("Give the tests the key of a second user: -e readerKey bok_…")
    private fun kept(key: String = Server.key): Map<String, JSONObject> {
        val all = HashMap<String, JSONObject>(); var since = "0-0"
        while (true) { val (code, text) = Server.call("GET", "/app-data?since=$since", with = key); check(code == 200) { text }; val p = JSONObject(text); p.getJSONArray("entries").list().forEach { all[it.getString("key")] = it }; since = p.getString("cursor"); if (!p.getBoolean("hasMore")) return all }
    }
    private fun value(name: String) = kept()[name]?.takeIf { !it.isNull("value") }?.get("value")
    private fun setting(name: String): Any? = (value("pref:$name") as? JSONObject)?.let { it.get(it.keys().next()) }
    /** As another phone of the same user would do it. */
    private fun elsewhere(name: String, value: Any?) = Server.send("PATCH", "/app-data", JSONObject().put("entries", JSONArray().put(JSONObject().put("key", name).put("value", value ?: JSONObject.NULL).put("at", System.currentTimeMillis()))))
    private fun page(name: String) { Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Settings"); Phone.tap("Settings"); Phone.tap(name); Thread.sleep(700) }
    /** The list of settings names the one in use. */
    private fun chosen(name: String): Boolean { if (Phone.exactly("Back") && !Phone.nodes().any { "·" in it.text }) { Phone.tap("Back"); Thread.sleep(500) }; return eventually("The list of settings", 8) { Phone.nodes().firstOrNull { Regex("(System|Light|Dark) · .+").matches(it.text) } }.text.startsWith("$name ·") }
    private fun account() { Phone.stop(); Phone.open(); home(); tab("You"); Phone.tap("@"); Phone.reach("Settings and words") }
    private fun words() { Phone.stop(); Phone.open(); home(); tab("You"); Phone.reach("Word wall"); Phone.tap("Word wall"); Thread.sleep(1500) }
    private fun newPhone(key: String = Server.key) { Phone.stop(); Phone.open(clear = true); Phone.need("Server address", 40.0); signIn(key); Thread.sleep(1500) }
    private fun word(meaning: String) = JSONObject().put("meaning", meaning).put("passage", "The old lamplighter carried a brimful lantern over the bridge.").put("bookTitle", "Harbour Lights").put("known", false).put("at", System.currentTimeMillis())

    @Test fun a_aChoiceReachesTheServer() {
        page("Appearance"); Phone.tap("Dark"); eventually("The theme on the server", 20) { setting("theme") == "dark" }
        account(); Phone.need("Saved on your server", 15.0); Phone.save("backup-account"); noTrouble()
    }
    @Test fun b_aNewPhoneStartsWhereTheOldOneWas() {
        elsewhere("word:brimful", word("filled to the very top")); elsewhere("pref:skipBack", JSONObject().put("i", 45)); val before = kept().filterValues { !it.isNull("value") }
        newPhone(); page("Appearance"); check(chosen("Dark")) { "The theme did not come back" }
        words(); Phone.need("brimful"); check(Phone.has("filled to the very top")) { "The meaning did not come back: ${Phone.names()}" }; Phone.save("backup-words")
        val after = kept(); for ((k, e) in before) if (k.startsWith("pref:") && k.removePrefix("pref:") !in listOf("lastPlayed", "lastHeard", "ways") || k.startsWith("word:")) check(after[k]?.opt("value").toString() == e.get("value").toString()) { "Signing in changed $k from ${e.get("value")} to ${after[k]}" }
        elsewhere("pref:skipBack", null)
    }
    @Test fun c_phonesFollowEachOther() {
        elsewhere("pref:theme", JSONObject().put("s", "light")); elsewhere("word:brimful", null); page("Appearance"); eventually("The other phone's theme", 20) { chosen("Light") }
        words(); check(Phone.gone("brimful", 8.0)) { "A word removed elsewhere is still there" }
        elsewhere("pref:nonsense", JSONObject().put("s", "x")); elsewhere("pref:libColumns", JSONObject().put("s", "three")); elsewhere("pref:theme", "broken"); elsewhere("word:odd", 7); elsewhere("strange", JSONArray()); elsewhere("moments:x", 3); Phone.stop(); Phone.open(); home(); noTrouble()
        Thread.sleep(3000); check(Phone.inFront()) { "Nonsense from the server ended the app" }; listOf("pref:nonsense", "pref:libColumns", "pref:theme", "word:odd", "strange", "moments:x").forEach { elsewhere(it, null) }
    }
    @Test fun d_withoutAConnectionItWaits() {
        page("Appearance"); Phone.online(false)
        try { Phone.tap("Dark"); Thread.sleep(6000) } finally { Phone.online(true) }
        eventually("The change after the connection is back", 40) { setting("theme") == "dark" }
    }
    @Test fun e_playingIsRemembered() {
        val id = Server.id("The Lighthouse Atlas"); openPage("The Lighthouse Atlas"); sound(); Phone.need("player-time", 20.0); Thread.sleep(3000); Phone.tap("Pause"); Thread.sleep(500); Phone.key(3); 
        eventually("The pause on the server", 30) { (value("moments:$id") as? JSONArray)?.list()?.any { it.getString("kind") == "Paused" } }
        newPhone(); openPage("The Lighthouse Atlas"); sound(); Phone.need("player-time", 20.0); Phone.tap("Pause"); val l = (value("moments:$id") as JSONArray).length(); check(l > 0)
    }
    /** BookOrbit 3.13.0 has no list of what to hear next, so it goes with the settings there. */
    @Test fun g_upNextComesAlong() {
        if (Server.get("/app-info").getJSONArray("features").toString().contains("audiobook-up-next")) return
        val id = Server.id("Night Trains"); elsewhere("kv:queue", JSONObject().put("items", JSONArray().put(JSONObject().put("bookId", id).put("title", "Night Trains").put("author", "M. Finch"))).toString())
        newPhone(); openPage("The Lighthouse Atlas"); sound(); Phone.need("player-time", 20.0); Phone.tap("Pause"); Phone.tap("Player menu"); Phone.tap("Up Next"); Phone.need("Clear", 5.0); Phone.need("Night Trains", 5.0)
        Phone.tap("Clear"); eventually("The empty list on the server", 20) { (value("kv:queue") as? String)?.contains("Night Trains") == false }
        Phone.stop(); Phone.open(); home(); if (Phone.find("mini-player", 4.0) != null) closePlayer()
    }
    @Test fun f_everyUserHasTheirOwn() {
        elsewhere("word:brimful", word("filled to the very top")); page("Appearance"); Phone.tap("Dark"); eventually("The theme on the server", 20) { setting("theme") == "dark" }; val mine = kept().size
        fun leave() { Phone.stop(); Phone.open(); home(); tab("You"); Phone.tap("@"); Phone.reach("Sign out"); Phone.tap("Sign out"); Phone.need("Your settings and words come back"); Phone.save("backup-sign-out"); Phone.tap("Sign out"); Phone.need("Server address", 20.0) }
        leave(); signIn(other); Thread.sleep(2000)
        try {
            page("Appearance"); check(!chosen("Dark")) { "The second user got the first one's theme" }; words(); check(!Phone.has("brimful")) { "The second user sees the first one's words" }
            val theirs = kept(other); check(theirs.values.none { it.getString("key").startsWith("word:") } && theirs["pref:theme"]?.optJSONObject("value")?.optString("s") != "dark") { "The first user's things went to the second: ${theirs.keys}" }
        } finally { leave(); signIn() }
        page("Appearance"); check(chosen("Dark")) { "The theme did not come back" }; words(); Phone.need("brimful"); check(kept().size >= mine) { "Something got lost" }
        page("Appearance"); Phone.tap("System"); elsewhere("word:brimful", null); eventually("The theme as it was", 20) { setting("theme") == "system" }
    }
}
