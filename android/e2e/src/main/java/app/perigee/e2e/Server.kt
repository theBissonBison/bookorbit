package app.perigee.e2e

import androidx.test.platform.app.InstrumentationRegistry
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** The test server, asked directly, to see whether what the app shows and does is really true. */
object Server {
    private val given get() = InstrumentationRegistry.getArguments()
    val address: String get() = given.getString("server") ?: "http://10.0.2.2:3900"
    val key: String get() = given.getString("key") ?: error("Give the tests a key: -e key bok_…")
    val readKey: String get() = given.getString("readKey") ?: error("Give the tests a read-only key: -e readKey bok_…")
    /** The unchanged BookOrbit server, for the compatibility tests. */
    val plain: Boolean get() = given.getString("plain") == "yes"

    fun call(method: String, path: String, body: Any? = null, with: String = key): Pair<Int, String> {
        val c = URL("$address/api/v1$path").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        // HttpURLConnection knows no PATCH.
        if (method == "PATCH") runCatching { HttpURLConnection::class.java.getDeclaredField("method").apply { isAccessible = true }.set(c, "PATCH") }.onFailure { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", "PATCH") } else c.requestMethod = method
        c.setRequestProperty("X-Api-Key", with)
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
        val code = c.responseCode
        return code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty())
    }
    fun get(path: String): JSONObject = call("GET", path).let { (code, text) -> check(code == 200) { "GET $path -> $code ${text.take(300)}" }; if (text.startsWith("[")) JSONObject().put("items", JSONArray(text)) else JSONObject(text) }
    fun send(method: String, path: String, body: Any? = null): String = call(method, path, body).let { (code, text) -> check(code < 300) { "$method $path -> $code ${text.take(300)}" }; text }

    /** Whether books are asked for by choosing a version, or by name as on older servers. */
    val versions: Boolean by lazy { !plain && get("/app-info").optJSONArray("features").toString().contains("\"edition-requests\"") }

    /** Takes back every request for a book and removes the book itself, so that it can be asked for again. */
    fun forget(title: String) {
        val l = JSONObject(send("GET", "/admin/book-requests?page=1&limit=100")).getJSONArray("items").list().filter { it.optString("title") == title }
        for (r in l) { val id = r.getInt("id"); call("POST", "/book-requests/$id/cancel", JSONObject("""{"deleteFiles":true}""")); call("DELETE", "/admin/book-requests/$id?deleteFiles=true") }
        repeat(6) { val b = find(title) ?: return; call("DELETE", "/books", JSONObject("""{"bookIds":[${b.getInt("id")}]}""")); Thread.sleep(400) }
    }

    /** The right time, from the server. */
    fun now(): Long = (URL("$address/api/v1/server-identity").openConnection() as HttpURLConnection).run { responseCode; date / 1000 }

    fun find(title: String): JSONObject? {
        val rule = JSONObject().put("type", "group").put("join", "AND").put("rules", JSONArray().put(JSONObject().put("type", "rule").put("field", "title").put("operator", "eq").put("value", title)))
        val j = JSONObject(send("POST", "/books/query", JSONObject().put("filter", rule).put("sort", JSONArray()).put("pagination", JSONObject().put("page", 0).put("size", 5))))
        return j.getJSONArray("items").list().firstOrNull()
    }
    fun id(title: String): Int = find(title)?.getInt("id") ?: error("The server has no book called $title")
    fun book(title: String): JSONObject = get("/books/${id(title)}")
    fun status(title: String): String? = book(title).optJSONObject("readStatus")?.optString("status")
    fun progress(title: String): List<JSONObject> = get("/reading-progress?bookId=${id(title)}").getJSONArray("items").list()
    /** How far a book is, reading or listening. BookOrbit 3.13.0 keeps the listening place apart from that of the files. */
    fun percent(title: String): Double = maxOf(progress(title).maxOfOrNull { it.optDouble("percentage", 0.0) } ?: 0.0, runCatching { get("/audiobooks/${id(title)}/playback-state").optDouble("percentage", 0.0) }.getOrDefault(0.0))
    fun marks(title: String): List<JSONObject> = get("/annotations?bookId=${id(title)}&pageSize=100").getJSONArray("items").list()
    /** Achievements earned by earlier tests, or by the test data, would come up in the middle of the next one. */
    fun congratulated() { if (plain) return; repeat(20) { val id = runCatching { JSONObject(call("POST", "/achievements/celebrations/claim").second).optString("claimId") }.getOrDefault(""); if (id.isEmpty() || id == "null") return; call("POST", "/achievements/celebrations/$id/acknowledge") } }

    fun unmark(title: String) { val b = id(title); marks(title).forEach { send("DELETE", "/books/$b/annotations/${it.getInt("id")}") } }
    /** Back to never opened, as "Reset reading" on the web does it. */
    fun reset(title: String) { send("POST", "/books/${id(title)}/reset-reading-state") }
}

fun JSONArray.list(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** Waits for something to become true, such as a change that reaches the server a moment later. */
fun <T : Any> eventually(what: String, seconds: Int = 15, look: () -> T?): T {
    val until = System.currentTimeMillis() + seconds * 1000
    var last: Throwable? = null
    while (true) {
        try { look()?.let { if (it != false) return it } } catch (e: Throwable) { last = e }
        if (System.currentTimeMillis() > until) throw AssertionError("$what did not happen within $seconds s" + (last?.let { ": ${it.message}" } ?: "") + "\nOn screen: ${Phone.names()}")
        Thread.sleep(250)
    }
}
