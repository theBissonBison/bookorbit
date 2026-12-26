package app.perigee.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.perigee.core.Db
import app.perigee.core.EMPTY
import app.perigee.core.J
import app.perigee.core.Pref
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.o
import app.perigee.core.obj
import app.perigee.core.objOrEmpty
import app.perigee.core.parseObj
import app.perigee.core.toJson
import app.perigee.core.with
import app.perigee.core.without
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.sync.Outbox
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** What every ebook starts with when nobody changed anything. The first group is stored on the server, the second on this phone. */
val EPUB_SERVER = jo(
    "themeName" to "default", "isDark" to false, "fontFamily" to null, "fontSize" to 16, "lineHeight" to 1.5, "paragraphSpacing" to 0, "letterSpacing" to null, "wordSpacing" to null, "textIndent" to null,
    "maxColumnCount" to 2, "gap" to 0.05, "justify" to true, "hyphenate" to true, "flow" to "paginated", "overrideBookFormatting" to true, "fixedLayoutSpread" to "auto",
)
val EPUB_PHONE = jo(
    "mode" to "auto", "night" to false, "nightTheme" to "default", "dir" to "auto", "margins" to true, "breaks" to true, "header" to "chapter", "footerLeft" to "page", "footerRight" to "percentBook", "bar" to false, "numbers" to "print", "fixedWidth" to false,
)
val CBX_SERVER = jo("scrollMode" to "paginated", "direction" to "ltr", "fitMode" to "fit-page", "bgColor" to "black", "autoAdvance" to false)
val PDF_PHONE = jo("scrollMode" to "page", "spread" to "none", "zoomMode" to "fit-page", "customScale" to 1.0)

/**
 * Settings of one book, on top of the account's defaults, on top of the app's own. A change shows at once and is sent
 * to the server when the server has a field for it.
 *
 * @param file 0 on the settings pages, where only the defaults are changed
 * @param everywhere changes made in a book count for every book, until the reader keeps them to this one
 */
class ReaderPrefs(private val group: String, private val file: Int, private val server: J, private val phone: J, private val phoneDefaults: Pref<J>, private val onServer: Boolean = true, everywhere: Boolean = false) {
    private var defaults by mutableStateOf(EMPTY)
    private var own by mutableStateOf(EMPTY)
    /** What the next changes are saved for. */
    var allBooks by mutableStateOf(file == 0 || everywhere)
    /** What was just changed for every book, with the defaults before. Asked once whether it was meant for this book only. */
    var fresh by mutableStateOf<Map<String, JsonElement?>>(emptyMap()); private set
    fun settle() { fresh = emptyMap() }
    fun onlyHere() { val l = fresh; fresh = emptyMap(); l.forEach { (k, before) -> val now = get(k); setDefault(k, before ?: JsonNull); own = own.with(k to (now ?: JsonNull)); keep(); if (onServer && k in server.keys) Outbox.add("pref", "PATCH", "/reader/preferences/$file", jo("set" to jo(k to (now ?: JsonNull))), dedupe = "pref:$file:$k") } }

    init {
        defaults = parseObj(Db.get("defaults:$group"))
        own = parseObj(Db.get("own:$group:$file"))
    }

    /** The server's copy wins, unless a change made here has not been sent yet. */
    suspend fun load() {
        if (!onServer) return
        val waiting = Outbox.waiting("pref")
        runCatching {
            if (waiting.none { it.path.endsWith("/defaults/$group") }) { val d = Api.obj("/reader/defaults").obj(group).filterKeys { it in server.keys }; defaults = J(defaults.filterKeys { it in phone.keys } + d); keep() }
            if (file > 0 && waiting.none { it.path.endsWith("/preferences/$file") }) { val o = Api.obj("/reader/preferences/$file").obj("settings").filterKeys { it in server.keys }; own = J(own.filterKeys { it in phone.keys } + o); keep() }
        }
    }
    private fun keep() { Db.put("defaults:$group", defaults.toString()); if (file > 0) Db.put("own:$group:$file", own.toString()) }

    private fun base(key: String): JsonElement? = server[key] ?: phone[key]
    fun default(key: String): JsonElement? = (if (key in phone.keys) phoneDefaults.value[key] else defaults[key]) ?: base(key)
    operator fun get(key: String): JsonElement? = own[key] ?: default(key)

    fun s(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun n(key: String): Double? = (get(key) as? JsonPrimitive)?.doubleOrNull
    fun b(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull ?: false

    /** Settings in which this book differs from the defaults. */
    val changes: List<String> get() = if (file == 0) (server.keys + phone.keys).filter { default(it) != base(it) } else own.keys.filter { own[it] != default(it) }
    fun differs(key: String) = key in changes

    fun set(key: String, value: Any?) {
        val v = value.toJson()
        // What this book has of its own stays its own.
        if (allBooks && (file == 0 || key !in own.keys)) { if (file != 0 && key !in fresh) fresh = fresh + (key to default(key)); setDefault(key, v) } else {
            own = own.with(key to v)
            keep()
            if (onServer && key in server.keys) Outbox.add("pref", "PATCH", "/reader/preferences/$file", jo("set" to jo(key to v)), dedupe = "pref:$file:$key")
        }
    }

    private fun setDefault(key: String, v: JsonElement) {
        if (key in phone.keys) phoneDefaults.value = phoneDefaults.value.with(key to v) else {
            defaults = defaults.with(key to v)
            keep()
            if (onServer) Outbox.add("pref", "PATCH", "/reader/defaults/$group", jo("set" to jo(key to v)), dedupe = "pref:$group:$key")
        }
    }

    private fun unset(key: String) {
        own = own.without(key)
        keep()
        if (onServer && key in server.keys) Outbox.add("pref", "PATCH", "/reader/preferences/$file", jo("unset" to listOf(key)), dedupe = "pref:$file:$key")
    }

    /** Puts one setting back to the user's default, or on the settings pages to the app's own. */
    fun reset(key: String) { if (file == 0) { if (key in phone.keys) phoneDefaults.value = phoneDefaults.value.without(key) else setDefault(key, server[key] ?: JsonNull) } else unset(key) }

    fun resetBook() { own.keys.toList().forEach(::unset) }
    fun makeDefault() { own.forEach { (k, v) -> setDefault(k, v) }; resetBook() }
    fun resetDefaults() {
        phoneDefaults.reset()
        defaults = EMPTY
        keep()
        if (onServer) Outbox.add("pref", "DELETE", "/reader/defaults/$group", null, dedupe = "pref:$group")
    }
}

data class ReaderTheme(val id: String, val name: String, val light: Triple<Long, Long, Long>, val dark: Triple<Long, Long, Long>)

/** Text, page and link colours, as in the web reader. Aurora is made of the Nord colours. */
val READER_THEMES = listOf(
    ReaderTheme("default", "Default", Triple(0x000000, 0xFFFFFF, 0x0066CC), Triple(0xE0E0E0, 0x222222, 0x77BBEE)), ReaderTheme("gray", "Gray", Triple(0x222222, 0xE0E0E0, 0x4488CC), Triple(0xC6C6C6, 0x444444, 0x88CCEE)),
    ReaderTheme("sepia", "Sepia", Triple(0x5B4636, 0xF1E8D0, 0x008B8B), Triple(0xFFD595, 0x342E25, 0x48D1CC)), ReaderTheme("crimson", "Crimson", Triple(0x2F1F25, 0xFDF1F4, 0xDD0031), Triple(0xF3DBE2, 0x3A252D, 0xFF5A86)),
    ReaderTheme("meadow", "Meadow", Triple(0x232C16, 0xD7DBBD, 0x177B4D), Triple(0xD8DEBA, 0x333627, 0xA6D608)), ReaderTheme("rosewood", "Rosewood", Triple(0x4E1609, 0xF0D1D5, 0xDE3838), Triple(0xE5C4C8, 0x462F32, 0xFF646E)),
    ReaderTheme("azure", "Azure", Triple(0x262D48, 0xCEDEF5, 0x2D53E5), Triple(0xBABEE1, 0x282E47, 0xFF646E)), ReaderTheme("dawnlight", "Dawnlight", Triple(0x586E75, 0xFDF6E3, 0x268BD2), Triple(0x93A1A1, 0x002B36, 0x268BD2)),
    ReaderTheme("ember", "Ember", Triple(0x3C3836, 0xFBF1C7, 0x076678), Triple(0xEBDBB2, 0x282828, 0x83A598)), ReaderTheme("aurora", "Aurora", Triple(0x2E3440, 0xECEFF4, 0x5E81AC), Triple(0xD8DEE9, 0x2E3440, 0x88C0D0)),
    ReaderTheme("ocean", "Ocean", Triple(0x0A4D4D, 0xE0F7FA, 0x00838F), Triple(0xB2DFDB, 0x263238, 0x4DD0E1)), ReaderTheme("mist", "Mist", Triple(0x4A148C, 0xF3E5F5, 0x7B1FA2), Triple(0xC7B6DD, 0x3A3150, 0xB39DDB)),
    ReaderTheme("amoled", "Amoled", Triple(0x000000, 0xFFFFFF, 0x0066CC), Triple(0xFFFFFF, 0x000000, 0x77BBEE)),
)
fun readerTheme(id: String) = READER_THEMES.firstOrNull { it.id == id } ?: READER_THEMES.first()
fun hex(c: Long) = "#%06X".format(c)
