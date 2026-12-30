package app.perigee.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.perigee.sync.Backup
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** One setting. It is kept on this phone and, through [app.perigee.sync.Backup], on the server. Reading it in a composable with [now] redraws when it changes. */
class Pref<T>(
    private val store: SharedPreferences,
    val key: String,
    val default: T,
    private val read: SharedPreferences.() -> T,
    private val write: SharedPreferences.Editor.(T) -> Unit,
) {
    private val state = MutableStateFlow(if (store.contains(key)) runCatching { store.read() }.getOrDefault(default) else default)
    val flow: StateFlow<T> = state
    var value: T
        get() = state.value
        set(v) {
            store.edit { write(v) }
            state.value = v
            if (Prefs.travels(key)) Backup.note("pref:$key", key in Prefs.busy)
        }
    val changed: Boolean get() = value != default
    fun reset() {
        if (!store.contains(key)) return
        forget()
        if (Prefs.travels(key)) Backup.note("pref:$key")
    }
    /** Back to the default on this phone only. */
    fun forget() { store.edit { remove(key) }; state.value = default }
    /** The stored value was replaced from outside. */
    fun again() { state.value = if (store.contains(key)) runCatching { store.read() }.getOrDefault(default) else default }

    @Composable
    fun now(): T {
        val v by flow.collectAsState()
        return v
    }
}

private const val OWNER = "owner"

fun Pref<Boolean>.toggle() { value = !value }

object Prefs {
    private lateinit var store: SharedPreferences
    private val all = java.util.concurrent.ConcurrentHashMap<String, Pref<*>>()

    fun init(context: Context) {
        store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    private fun <T> add(p: Pref<T>): Pref<T> = p.also { all[it.key] = it }
    private fun flag(key: String, default: Boolean) = add(Pref(store, key, default, { getBoolean(key, default) }, { putBoolean(key, it) }))
    private fun text(key: String, default: String) = add(Pref(store, key, default, { getString(key, default)!! }, { putString(key, it) }))
    private fun num(key: String, default: Int) = add(Pref(store, key, default, { getInt(key, default) }, { putInt(key, it) }))
    private fun dec(key: String, default: Float) = add(Pref(store, key, default, { getFloat(key, default) }, { putFloat(key, it) }))
    private fun long(key: String, default: Long) = add(Pref(store, key, default, { getLong(key, default) }, { putLong(key, it) }))
    private fun json(key: String, default: J = EMPTY) = add(Pref(store, key, default, { parseObj(getString(key, null)) }, { putString(key, it.toString()) }))
    private fun list(key: String) = add(
        Pref(store, key, JsonArray(emptyList()), { parseJson(getString(key, null)) as? JsonArray ?: JsonArray(emptyList()) }, { putString(key, it.toString()) }),
    )

    // Appearance
    val theme by lazy { text("theme", "system") }
    val finish by lazy { text("finish", "brass") }
    val wallpaper by lazy { flag("wallpaper", false) }
    val appIcon by lazy { text("appIcon", "blue") }

    // Covers
    val coverStyle by lazy { text("coverStyle", "natural") }
    val matchWeb by lazy { flag("matchWeb", true) }
    val webPlaceholder by lazy { text("webPlaceholder", "bauhaus") }
    val placeholder by lazy { text("placeholder", "bauhaus") }
    val badgeProgress by lazy { flag("badgeProgress", true) }
    val badgeFormat by lazy { flag("badgeFormat", true) }
    val badgeRating by lazy { flag("badgeRating", true) }
    val badgeStatus by lazy { flag("badgeStatus", true) }
    val badgeSeries by lazy { flag("badgeSeries", true) }
    val badgeAudio by lazy { flag("badgeAudio", true) }
    val coverEpoch by lazy { num("coverEpoch", 0) }

    // Home
    val homeOrder by lazy { list("homeOrder") }
    val homeOff by lazy { list("homeOff") }
    val homePinned by lazy { list("homePinned") }
    val upNextStyle by lazy { text("upNextStyle", "orbit") }
    val readingStyle by lazy { text("readingStyle", "tiles") }
    val underCovers by lazy { text("underCovers", "none") }

    // Library
    val libraryView by lazy { text("libraryView", "books") }
    val libraryId by lazy { num("libraryId", 0) }
    val libLayout by lazy { text("libLayout", "grid") }
    val libColumns by lazy { num("libColumns", 3) }
    val libTitles by lazy { flag("libTitles", true) }
    val libAuthors by lazy { flag("libAuthors", true) }
    val libGroup by lazy { flag("libGroup", false) }
    val libSort by lazy { text("libSort", "addedAt") }
    val libDir by lazy { text("libDir", "desc") }
    val seriesSort by lazy { text("seriesSort", "name:asc") }
    val seriesBookSort by lazy { text("seriesBookSort", "seriesIndex:asc") }
    val seriesGaps by lazy { flag("seriesGaps", true) }
    val authorSort by lazy { text("authorSort", "name:asc") }
    val genreSort by lazy { text("genreSort", "name:asc") }
    val communityRatings by lazy { flag("communityRatings", true) }

    // Every reader
    val pageTurn by lazy { text("pageTurn", "slide") }
    val keepAwake by lazy { flag("keepAwake", true) }
    val orientation by lazy { text("orientation", "auto") }

    // Ebook reader, this phone
    /** From 0 to 1, or below 0 to leave it to the phone. */
    val pageLight by lazy { dec("pageLight", -1f) }
    val tapZones by lazy { text("tapZones", "sides") }
    val swipeTurns by lazy { flag("swipeTurns", true) }
    val volumeTurns by lazy { flag("volumeTurns", false) }
    val statusBar by lazy { flag("statusBar", false) }
    val openHidden by lazy { flag("openHidden", false) }
    val hlStyle by lazy { text("hlStyle", "glide") }
    val hlUnit by lazy { text("hlUnit", "word") }
    val hlColour by lazy { text("hlColour", "theme") }
    val hlStrength by lazy { text("hlStrength", "standard") }
    val hlMargin by lazy { text("hlMargin", "animated") }
    /** Ebook options the server has no field for. Kept per book and as defaults. */
    val epubExtraDefaults by lazy { json("epubExtraDefaults") }
    val annotationStyle by lazy { text("annotationStyle", "highlight") }
    val autoTurnSeconds by lazy { num("autoTurnSeconds", 30) }
    val searchCase by lazy { flag("searchCase", false) }
    val searchWords by lazy { flag("searchWords", false) }
    val searchAccents by lazy { flag("searchAccents", false) }

    /** For readers whose settings all have a field on the server. */
    val none by lazy { json("none") }

    // PDF reader, this phone
    val pdfDefaults by lazy { json("pdfDefaults") }
    val pdfLook by lazy { text("pdfLook", "original") }
    val pdfDim by lazy { dec("pdfDim", 0f) }
    val pdfCrop by lazy { flag("pdfCrop", false) }

    // Comic reader, this phone
    val comicFilter by lazy { text("comicFilter", "none") }
    val comicDim by lazy { dec("comicDim", 0f) }
    val comicTapZones by lazy { text("comicTapZones", "sides") }
    val comicAutoScroll by lazy { dec("comicAutoScroll", 1f) }
    val comicCrop by lazy { flag("comicCrop", false) }

    // Reading aloud
    val systemVoices by lazy { flag("systemVoices", true) }
    val voice by lazy { json("voice") }
    val speechSpeed by lazy { dec("speechSpeed", 1f) }
    val paragraphPause by lazy { dec("paragraphPause", 0f) }
    val showLastListened by lazy { flag("showLastListened", true) }

    // Audiobook player
    val smartResume by lazy { flag("smartResume", true) }
    val speedPerBook by lazy { flag("speedPerBook", true) }
    val lastSpeed by lazy { dec("lastSpeed", 1f) }
    val bookSpeeds by lazy { json("bookSpeeds") }
    val continueSeries by lazy { flag("continueSeries", true) }
    val barWholeBook by lazy { flag("barWholeBook", false) }
    val shakeExtend by lazy { flag("shakeExtend", true) }
    val sleepRewind by lazy { num("sleepRewind", 0) }
    val sleepCustom by lazy { num("sleepCustom", 20) }
    val voiceBoost by lazy { text("voiceBoost", "off") }
    val skipBack by lazy { num("skipBack", 15) }
    val skipForward by lazy { num("skipForward", 30) }
    val headsetChapters by lazy { flag("headsetChapters", false) }
    val lastPlayed by lazy { json("lastPlayed") }
    /** Stays when the mini player is closed, so that "play" in the car still knows which book is meant. */
    val lastHeard by lazy { num("lastHeard", 0) }
    /** For books that can be both read and heard, by their number: "audio" or "text", whichever was used last, and when in seconds. */
    val ways by lazy { json("ways") }

    // Transfers
    val downloadMobile by lazy { flag("downloadMobile", false) }
    /** On by itself since 1.4.1. Somebody who switched it off keeps it off. */
    val autoDownload by lazy { flag("autoDownload", true) }
    /** On by itself, unless "Include audiobooks" of the versions before was switched off on purpose. */
    val keepHeard by lazy { flag("keepHeard", store.getBoolean("autoAudio", true)) }
    val autoRemove by lazy { flag("autoRemove", false) }
    /** Keep the books being read, and the next hours of audiobooks, on the phone so they open at once. */
    val getReady by lazy { flag("getReady", true) }
    val uploadMobile by lazy { flag("uploadMobile", false) }
    val uploadTargets by lazy { json("uploadTargets") }

    // AI
    val photoScans by lazy { text("photoScans", "device") }
    val photoConsent by lazy { flag("photoConsent", false) }
    val readingHelp by lazy { flag("readingHelp", false) }
    /** Constellations describes a name as soon as its page opens. */
    val autoDescribe by lazy { flag("autoDescribe", false) }
    val storySort by lazy { text("storySort", "mentions") }
    val storyMark by lazy { flag("storyMark", false) }

    // Notifications
    /** "Is this the right one?" before something is downloaded. */
    val noteOffers by lazy { flag("noteOffers", true) }
    /** An ordered book is there, or something went wrong with it. */
    val noteOrders by lazy { flag("noteOrders", true) }
    /** The app that brings messages, by its package name. Empty for the best there is, "none" for looking at the server from time to time. */
    val pushBy by lazy { text("pushBy", "") }
    /** Whether the user was asked for the permission after ordering something, and whether Android has asked its own question. */
    val notesAsked by lazy { flag("notesAsked", false) }
    val notesRequested by lazy { flag("notesRequested", false) }

    // Search and requests
    val recentSearches by lazy { list("recentSearches") }
    val recentRequests by lazy { list("recentRequests") }
    val requestKind by lazy { text("requestKind", "ebook") }
    /** Which version of an audiobook was chosen, and when. */
    val versions by lazy { json("versions") }
    /** Versions are put together by themselves, except those somebody took apart. */
    val groupVersions by lazy { flag("groupVersions", true) }
    val versionsApart by lazy { list("versionsApart") }
    /** The word wall with passages and meanings, or the bare words. */
    val wallCards by lazy { flag("wallCards", true) }
    val providerSearchOnOpen by lazy { flag("providerSearchOnOpen", false) }

    /** Signing out keeps recent searches and the Home layout, and nothing that belongs to the account. */
    fun clearAccount() {
        listOf(voice, bookSpeeds, lastPlayed, lastHeard, ways, libraryId, uploadTargets, webPlaceholder, homePinned, versions, versionsApart).forEach { it.forget() }
    }

    // On the server

    /** Of use to this phone only: what Android was asked, which app brings messages, and what is fetched from the server anyway. */
    private val stays = setOf("pushBy", "notesAsked", "notesRequested", "coverEpoch", "webPlaceholder", "autoAudio", "none", OWNER)
    /** Changes with nearly every book that is opened, so it is sent less often. */
    internal val busy = setOf("lastPlayed", "lastHeard", "ways")
    /** Two phones of one user differ in these. A new phone starts with them all the same. */
    internal val ownHere = setOf("lastPlayed", "lastHeard", "pageLight", "libColumns")
    /** Collections, which are put together when two phones changed them. */
    internal val grows = setOf("bookSpeeds", "ways", "versions", "versionsApart")
    fun travels(key: String): Boolean = key !in stays
    fun names(): Set<String> = store.all.keys.filterTo(HashSet(), ::travels)

    /** A setting with its kind, so that it can be written back as what it was. Null when it was never changed. */
    fun export(key: String): J? = when (val v = store.all[key]) { is Boolean -> jo("b" to v); is Int -> jo("i" to v); is Long -> jo("l" to v); is Float -> jo("f" to v); is String -> jo("s" to v); else -> null }
    fun import(key: String, value: JsonElement) {
        val (kind, v) = (value as? J)?.entries?.firstOrNull()?.let { it.key to (it.value as? JsonPrimitive ?: return) } ?: ("" to null)
        store.edit { when (kind) {
            "b" -> putBoolean(key, v!!.booleanOrNull ?: return); "i" -> putInt(key, v!!.intOrNull ?: return); "l" -> putLong(key, v!!.longOrNull ?: return)
            "f" -> putFloat(key, v!!.floatOrNull ?: return); "s" -> putString(key, v!!.content); else -> if (value == JsonNull) remove(key) else return
        } }
        all[key]?.again()
        if (key == "appIcon") app.perigee.system.useIcon(app.perigee.App.it, appIcon.value)
    }

    /** The settings belong to one user. When somebody else signs in, the app starts as new. */
    fun belongTo(owner: String) {
        val was = store.getString(OWNER, null); if (was == owner) return
        if (was != null) { val gone = names(); store.edit { gone.forEach(::remove) }; gone.forEach { all[it]?.again() }; if ("appIcon" in gone) app.perigee.system.useIcon(app.perigee.App.it, appIcon.value) }
        store.edit { putString(OWNER, owner) }
    }

    fun raw(): SharedPreferences = store
}
