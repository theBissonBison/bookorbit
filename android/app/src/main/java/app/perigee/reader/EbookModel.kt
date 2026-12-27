package app.perigee.reader

import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.perigee.App
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.EMPTY
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.d
import app.perigee.core.dbl
import app.perigee.core.dl
import app.perigee.core.has
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.long
import app.perigee.core.objects
import app.perigee.core.parseJson
import app.perigee.core.parseObj
import app.perigee.core.plus
import app.perigee.core.percent
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.toJson
import app.perigee.data.Book
import app.perigee.data.BookFile
import app.perigee.data.Bookmark
import app.perigee.data.Books
import app.perigee.data.Highlight
import app.perigee.data.Marks
import app.perigee.net.Api
import app.perigee.speech.Narration
import app.perigee.speech.Script
import app.perigee.speech.Sentence
import app.perigee.speech.Speech
import app.perigee.speech.VoiceInfo
import app.perigee.speech.Voices
import app.perigee.work.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

data class TocRow(val label: String, val href: String?, val depth: Int, val index: Int, val minutes: Int)
data class Here(val cfi: String? = null, val fraction: Double = 0.0, val index: Int = 0, val chapter: String = "", val toc: Int = -1, val page: String = "", val pages: String = "", val print: Boolean = false, val minutesChapter: Int = 0, val minutesBook: Int = 0, val end: Boolean = false, val start: Boolean = false)
data class Selected(val text: String, val cfi: String, val index: Int, val sentence: Int, val context: String, val left: Float, val top: Float, val right: Float, val bottom: Float)
data class Tapped(val mark: Highlight, val left: Float, val top: Float, val right: Float, val bottom: Float)
data class Match(val cfi: String, val pre: String, val hit: String, val post: String, val chapter: String)

/** An open ebook: the page, where the reader is, and everything the bars and sheets need. It lives as long as its screen. */
/** The first WebView that knows everything the page engine uses. */
private const val WEBVIEW = 99

class EbookModel(override val book: Book, val source: BookFile, private val at: String?, val scope: CoroutineScope, private var heardUpTo: Double? = null) : Script, Print {
    override val file: Int get() = source.id
    val prefs = ReaderPrefs("epub", source.id, EPUB_SERVER, EPUB_PHONE, Prefs.epubExtraDefaults, everywhere = true)
    private val places = Places(book.id, source.id)
    val sitting = Sitting(book.id, source.id)

    var loading by mutableStateOf<Float?>(0f); private set
    var error by mutableStateOf<String?>(null); private set
    var ready by mutableStateOf(false); private set
    var here by mutableStateOf(Here()); private set
    var toc by mutableStateOf<List<TocRow>>(emptyList()); private set
    var landmarks by mutableStateOf<List<Pair<String, String>>>(emptyList()); private set
    var ticks by mutableStateOf<List<Float>>(emptyList()); private set
    var printed by mutableStateOf(false); private set
    var fixed by mutableStateOf(false); private set
    var overlay by mutableStateOf(false); private set
    var sections by mutableIntStateOf(0); private set
    var language by mutableStateOf("en"); private set
    var marks by mutableStateOf<List<Highlight>>(emptyList()); private set
    var bookmarks by mutableStateOf<List<Bookmark>>(emptyList()); private set
    var selection by mutableStateOf<Selected?>(null)
    var tapped by mutableStateOf<Tapped?>(null)
    /** Where the reader was before a jump. */
    var back by mutableStateOf<Here?>(null)
    /** Another device is further along. */
    var ahead by mutableStateOf<Place?>(null)
    var controls by mutableStateOf(!Prefs.openHidden.value)
    /** The page follows the voice. */
    var following by mutableStateOf(true)
    val found = mutableStateListOf<Match>()
    var searching by mutableStateOf<Float?>(null)
    var query by mutableStateOf("")
    var stepAt by mutableIntStateOf(-1)
    var pill by mutableStateOf(false)
    var fonts by mutableStateOf<List<J>>(emptyList()); private set
    /** The user turned past the last page. */
    var finished by mutableStateOf(false)
    var onTap: (Float, Float) -> Unit = { _, _ -> }
    var onSwipe: (Boolean) -> Unit = { }

    private val answers = ConcurrentHashMap<String, CompletableDeferred<JsonElement?>>()
    private var local: File? = null
    private var saver: Job? = null
    private var jumped = false
    private var styleSent: String? = null
    private var narration: Map<Int, List<Narration>>? = null
    private var searchId = 0

    init {
        scope.launch { prefs.load(); restyle() }
        scope.launch { reloadMarks() }
        scope.launch { Bus.events.collect { if (it is Event.Marks || it == Event.Resume) reloadMarks() } }
        scope.launch { fonts = (runCatching { Api.get("/fonts").objects().map { it + ("scope" to "user") } }.getOrDefault(emptyList()) + runCatching { Api.get("/server-fonts").objects().map { it + ("scope" to "server") } }.getOrDefault(emptyList())); if (fonts.isNotEmpty()) restyle() }
        Downloads.opened(book, source)
    }

    private suspend fun reloadMarks() {
        runCatching { marks = Marks.highlights(book.id) }
        runCatching { bookmarks = Marks.bookmarks(book.id).filter { it.cfi != null } }
        if (ready) js("R.setMarks(${marksJson()})")
    }
    private fun marksJson() = marks.map { jo("id" to it.id, "cfi" to it.cfi, "color" to it.color, "style" to it.style) }.toJson().toString()

    // The page

    /** Fonts the user uploaded, or the server offers, are kept on the phone once used. */
    private fun fontFile(path: String): File? {
        val f = File(File(App.it.filesDir, "fonts").apply { mkdirs() }, path.replace('/', '-'))
        if (!f.exists()) runCatching { kotlinx.coroutines.runBlocking { Api.file("/" + path.replaceFirst("user/", "fonts/").replaceFirst("server/", "server-fonts/") + "/file", f) } }
        return f.takeIf { it.exists() }
    }

    private var paper: Paper? = null
    val web: WebView? get() = paper?.web

    override fun file(): java.io.InputStream? = local?.inputStream()
    override fun font(path: String): java.io.InputStream? = fontFile(path)?.inputStream()
    override fun torn() {
        paper?.web?.let { holder?.removeView(it) }; paper = null
        // While a book opens, this is the doing of the one before it. A fresh page will do better.
        if (!ready && !again) { again = true; start() } else { ready = false; error = "The page stopped working. Try again." }
    }
    private var again = false

    /** Where the page lies on the screen. It stays when the page itself has to be replaced. */
    private var holder: FrameLayout? = null
    private fun sheet(): Paper = paper ?: Paper.take(App.it).also { it.print = this; paper = it; holder?.addView(it.web) }
    fun attach(context: Context): View {
        val first = holder == null; holder?.removeAllViews(); val h = FrameLayout(context); holder = h
        paper?.let { h.addView(it.web) } ?: sheet()
        if (first) start()
        return h
    }

    fun js(code: String) { paper?.let { if (it.ready.isCompleted) it.web.evaluateJavascript(code, null) } }
    private suspend fun ask(code: (String) -> String, wait: Long = 20_000): JsonElement? {
        val call = "c${System.nanoTime()}"
        val answer = CompletableDeferred<JsonElement?>()
        answers[call] = answer
        withContext(Dispatchers.Main) { js(code(call)) }
        return withTimeoutOrNull(wait) { answer.await() }.also { answers.remove(call) }
    }

    private var opening: Job? = null
    fun start() { opening?.cancel(); opening = scope.launch { open() } }
    private suspend fun open() = coroutineScope {
        error = null
        try {
            loading = 0f
            val known = async { places.soon(scope, ::late) }
            local = BookFiles.open(book, source) { loading = it }
            loading = null
            val page = sheet()
            if (withTimeoutOrNull(20_000) { page.ready.await() } == null) { page.stop(); throw java.io.IOException("The page stopped working. Try again.") }
            val (mine, theirs) = known.await()
            val target = if (at != null) null else choose(mine, theirs)
            val jump = at?.takeIf { !it.startsWith("%") }
            val look = settings()
            styleSent = look.toString()
            js("R.open(" + joSet(
                "url" to "https://appassets.androidplatform.net/book/file", "name" to "book.${if (source.format == "kepub") "epub" else source.format}", "settings" to look,
                "cfi" to (jump?.takeIf { it.startsWith("epubcfi") } ?: target?.cfi), "href" to jump?.takeIf { !it.startsWith("epubcfi") }, "fraction" to ((at?.takeIf { it.startsWith("%") }?.drop(1)?.toDoubleOrNull() ?: target?.percent)?.div(100)), "marks" to parseJson(marksJson()), "dir" to prefs.s("dir").takeIf { it != "auto" },
            ) + ")")
        } catch (e: CancellationException) { throw e } catch (e: Exception) { loading = null; error = if (Api.offline.value) "This book is not on your phone, and the server can't be reached." else e.say() }
    }

    /** Where to open. A newer place from another device is offered, not taken, when this phone has one of its own. */
    private fun choose(mine: Place?, theirs: Place?): Place? = when { mine == null -> theirs; theirs?.at != null && mine.at != null && theirs.at.isAfter(mine.at.plusSeconds(20)) && kotlin.math.abs(theirs.percent - mine.percent) > 1 -> { ahead = theirs; mine }; else -> mine }

    /** The server's answer came after the book was opened at the place known here. */
    private fun late(mine: Place?, theirs: Place?) {
        if (at != null) return
        // Once a page was turned, the reader is somewhere on purpose.
        val still = here.cfi == null || here.cfi == openedAt
        if (mine != null) { choose(mine, theirs) } else if (theirs == null) { if (still) js("R.goFraction(0)") } else if (kotlin.math.abs(theirs.percent - here.fraction * 100) > .5) { if (!still) ahead = theirs else if (theirs.cfi != null) js("R.goTo(${theirs.cfi.toJson()})") else js("R.goFraction(${theirs.percent / 100})") }
    }
    private var openedAt: String? = null

    /** Ebooks are drawn by the phone's own WebView, which is updated through the Play Store, apart from Android itself. */
    private fun tooOld(): String? {
        val name = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(App.it)?.versionName ?: return null
        val version = name.substringBefore('.').toIntOrNull() ?: return null
        return if (version >= WEBVIEW) null else "Ebooks need a newer version of Android System WebView. This phone has version $version, and $WEBVIEW or later is needed. Update it, or Chrome, in the Play Store and open the book again. PDFs, comics and audiobooks work without it."
    }

    override fun heard(type: String, data: J) {
        val d = data
        when (type) {
            "error" -> { BookFiles.forget(source); error = tooOld() ?: "This book could not be opened. ${d.str("message")}"; loading = null }
            "answer" -> answers.remove(d.str("call"))?.complete(d["value"])
            "opened" -> {
                again = false
                toc = d.a("toc").map { TocRow(it.str("label").ifBlank { "Untitled" }, it.s("href"), it.int("depth"), it.int("index", -1), it.int("minutes")) }
                landmarks = d.a("landmarks").mapNotNull { l -> l.s("href")?.let { h -> landmarkName(l.str("type"), l.str("label")) to h } }.distinctBy { it.first }
                ticks = d.dl("ticks").map { it.toFloat() }
                printed = d.int("pageList") > 0; fixed = d.b("fixed"); overlay = d.b("overlay") || source.overlay; sections = d.int("sections"); language = d.s("lang")?.ifBlank { null } ?: book.raw.s("language") ?: "en"
                ready = true
                restyle()
                heardUpTo?.let { heardUpTo = null; narrateFrom(it) }
                js("R.setMarks(${marksJson()})")
            }
            "place" -> placed(d)
            "touch" -> sitting.touch()
            "tap" -> onTap(d.dbl("x").toFloat(), d.dbl("y").toFloat())
            "swipe" -> onSwipe(d.b("forward"))
            "selection" -> { if (d.s("text") != null) tapped = null; selection = d.s("text")?.let { Selected(it.trim(), d.str("cfi"), d.int("index"), d.int("sentence"), d.str("context"), d.dbl("left").toFloat(), d.dbl("top").toFloat(), d.dbl("right").toFloat(), d.dbl("bottom").toFloat()) } }
            "mark" -> marks.firstOrNull { it.id == d.int("id") || it.cfi == d.s("cfi") }?.let { tapped = Tapped(it, d.dbl("left").toFloat(), d.dbl("top").toFloat(), d.dbl("right").toFloat(), d.dbl("bottom").toFloat()) }
            "jump" -> remember()
            "link" -> app.perigee.ui.screens.browse(App.it, d.str("href"))
            "went" -> if (!d.b("ok")) Toasts.show("This book has no such page")
            "follow" -> following = d.b("following")
            "voiceFrom" -> if (Speech.active) { val i = d.int("sentence"); if (i >= 0) listen(d.int("index"), i) }
            "found" -> if (d.int("id") == searchId) { found += d.a("items").map { Match(it.str("cfi"), it.str("pre"), it.str("match"), it.str("post"), d.str("label")) }; d.d("progress")?.let { searching = it.toFloat() }; if (d.b("done")) searching = null }
        }
    }

    private fun landmarkName(type: String, label: String) = when { "cover" in type -> "Cover"; "bodymatter" in type || "text" in type -> "Beginning"; "toc" in type -> "Table of Contents"; else -> label.ifBlank { type.replaceFirstChar(Char::uppercase) } }

    private fun placed(d: J) {
        val before = here
        here = Here(d.s("cfi"), d.dbl("fraction"), d.int("index"), d.str("chapter"), d.int("toc", -1), d.str("page"), d.str("pages"), d.b("print"), d.int("minutesChapter"), d.int("minutesBook"), d.b("end"), d.b("start"))
        // A tap settles the page too. Only a real change of page closes what is open on it.
        if (here.cfi != before.cfi) { selection = null; tapped = null }
        if (jumped) { jumped = false; back = before.takeIf { it.cfi != null && it.cfi != here.cfi } } else if (back != null && d.str("reason") in setOf("page", "snap") && back?.page == here.page) back = null
        val p = if (here.end) 100.0 else here.fraction * 100
        sitting.touch(p)
        // Opening, and settling once the fonts are there or the text size changed, is not reading.
        if (d.str("reason") in setOf("open", "anchor")) { openedAt = here.cfi; return }
        saver?.cancel()
        saver = scope.launch { places.save(Place(p, here.cfi), false); delay(2500); places.save(Place(p, here.cfi), true) }
        if (here.end) Downloads.finished(book.id)
    }

    fun saveNow() { if (ready) app.perigee.core.AppScope.launch { places.save(Place(if (here.end) 100.0 else here.fraction * 100, here.cfi), true) } }

    /** Closing the book saves the place and ends the voice. */
    fun close() {
        saveNow()
        sitting.pause()
        if (Speech.script === this) Speech.stop()
        paper?.let { holder?.removeAllViews(); it.away() }; paper = null; holder = null
        // Many go on reading soon, this book or another.
        app.perigee.core.AppScope.launch { delay(3000); Paper.lay() }
    }

    // Moving

    private fun remember() { jumped = true }
    fun turn(forward: Boolean) { if (forward && here.end) { finished = true; return }; js(if (forward) "R.next()" else "R.prev()") }
    fun go(target: String) { remember(); js("R.goTo(${target.toJson()})") }
    fun goFraction(f: Float) { remember(); js("R.goFraction($f)") }
    fun goPage(label: String) { remember(); js("R.goPage(${label.toJson()})") }
    fun chapter(step: Int) { remember(); js("R.chapter($step)") }
    fun returnBack() { back?.cfi?.let { back = null; js("R.goTo(${it.toJson()})") } }
    fun goAhead() { ahead?.let { a -> ahead = null; remember(); if (a.cfi != null) js("R.goTo(${a.cfi.toJson()})") else js("R.goFraction(${a.percent / 100})") } }
    fun deselect() { selection = null; tapped = null; js("R.deselect()") }

    // Look

    /** Dark when the user chose it, or when the phone is dark and the mode is Auto. */
    var phoneDark = false
    val dark: Boolean get() = when (prefs.s("mode")) { "light" -> false; "dark" -> true; else -> phoneDark }
    val theme: ReaderTheme get() = readerTheme(if (prefs.b("night") && dark) prefs.s("nightTheme") else prefs.s("themeName"))
    var voiceColour = "#E6C275"
    /** Room for the camera hole and the header line. */
    var topRoom = 40
    var landscape = false

    private fun settings(): J {
        val (fg, bg, link) = theme.let { if (dark) it.dark else it.light }
        val family = prefs.s("fontFamily").ifBlank { null }
        val own = prefs.b("overrideBookFormatting")
        val lineColour = when (Prefs.hlColour.value) { "yellow" -> "#FACC15"; "green" -> "#4ADE80"; "blue" -> "#38BDF8"; "pink" -> "#F472B6"; "orange" -> "#FB923C"; "purple" -> "#C084FC"; else -> hex(link) }
        return joSet(
            "fg" to hex(fg), "bg" to hex(bg), "link" to hex(link), "dark" to dark, "own" to own, "fontSize" to prefs.n("fontSize"), "fontFamily" to family?.let { if (it.startsWith("__")) "'$it', serif" else it }, "fontFaces" to if (family?.startsWith("__") == true) faces(family) else null,
            "lineHeight" to prefs.n("lineHeight"), "paragraphSpacing" to prefs.n("paragraphSpacing"), "letterSpacing" to prefs.n("letterSpacing"), "wordSpacing" to prefs.n("wordSpacing"), "textIndent" to prefs.n("textIndent"), "columns" to prefs.n("maxColumnCount"), "gap" to (prefs.n("gap") ?: .05), "margin" to topRoom,
            "justify" to prefs.b("justify"), "hyphenate" to prefs.b("hyphenate"), "flow" to prefs.s("flow"), "turn" to Prefs.pageTurn.value, "swipe" to Prefs.swipeTurns.value, "noMargins" to !prefs.b("margins"), "noBreaks" to !prefs.b("breaks"), "fixedWidth" to prefs.b("fixedWidth"), "spread" to if (landscape) prefs.s("fixedLayoutSpread") else "none", "print" to (prefs.s("numbers") == "print"),
            "still" to stillWorld(), "voiceInk" to lineColour, "voice" to jo("style" to Prefs.hlStyle.value, "unit" to Prefs.hlUnit.value, "color" to lineColour, "strength" to Prefs.hlStrength.value, "margin" to Prefs.hlMargin.value),
        )
    }

    private fun stillWorld() = runCatching { android.provider.Settings.Global.getFloat(App.it.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)

    /** Sends the look to the page when something in it changed. */
    fun restyle() { if (!ready) return; val s = settings().toString(); if (s != styleSent) { styleSent = s; js("R.style($s)") } }
    fun reopen() { ready = false; scope.launch { places.save(Place(here.fraction * 100, here.cfi), false); start() } }

    fun families(): List<Pair<String, String>> = fonts.map { family(it) to it.str("familyName") }.distinct()
    private fun family(f: J): String = "__${f.str("scope")}font_" + (f.str("familyName").lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "font" })
    private fun faces(css: String): String = fonts.filter { family(it) == css }.joinToString("\n") { f ->
        val weight = if (f.i("weightMin") != null && f.i("weightMax") != null) "${f.int("weightMin")} ${f.int("weightMax")}" else "${f.int("weight", 400)}"
        "@font-face { font-family: \"$css\"; src: url(https://appassets.androidplatform.net/font/${f.str("scope")}/${f.int("id")}); font-weight: $weight; font-style: ${f.str("style", "normal")}; }"
    }

    // Marks

    fun highlight(s: Selected, color: String, style: String, note: String? = null) { val h = Marks.add(book.id, source.id, s.cfi, s.text, color, style, note, here.chapter.ifBlank { null }); marks = marks + h; js("R.setMarks(${marksJson()})"); deselect() }
    fun recolour(h: Highlight, color: String = h.color, style: String = h.style, note: String? = h.note) { marks = marks.map { if (it.id == h.id) it.copy(color = color, style = style, note = note) else it }; tapped = tapped?.let { t -> t.copy(mark = marks.firstOrNull { it.id == h.id } ?: t.mark) }; Marks.edit(book.id, h.id, jo("color" to color, "style" to style, "note" to note)); js("R.setMarks(${marksJson()})") }
    fun unmark(h: Highlight) { marks = marks.filter { it.id != h.id }; tapped = null; Marks.delete(book.id, h.id); js("R.setMarks(${marksJson()})"); if (h.id > 0) Toasts.show("Highlight deleted", "Undo") { scope.launch { delay(700); runCatching { Api.post("/annotations/${h.id}/restore") }; reloadMarks() } } }
    val bookmarkHere: Bookmark? get() = bookmarks.firstOrNull { it.cfi == here.cfi && here.cfi != null }
    fun toggleBookmark() {
        val b = bookmarkHere
        if (b != null) { bookmarks = bookmarks - b; Marks.deleteBookmark(book.id, b.id); Toasts.show("Bookmark removed") }
        else here.cfi?.let { cfi -> bookmarks = bookmarks + Marks.bookmark(book.id, source.id, listOf(here.chapter, "Page ${here.page}").filter { it.isNotBlank() }.joinToString(" · "), cfi); Toasts.show("Bookmark added") }
    }
    fun removeBookmark(b: Bookmark) { bookmarks = bookmarks - b; Marks.deleteBookmark(book.id, b.id) }

    // Search

    fun search(q: String) {
        query = q; found.clear(); stepAt = -1
        val id = ++searchId
        if (q.trim().length < 2) { searching = null; js("R.clearSearch()"); return }
        searching = 0f
        js("R.search($id, ${q.trim().toJson()}, ${jo("case" to Prefs.searchCase.value, "words" to Prefs.searchWords.value, "accents" to Prefs.searchAccents.value)})")
    }
    fun stopSearch() { searchId++; searching = null; js("R.stopSearch()") }
    fun step(i: Int) { val m = found.getOrNull(i) ?: return; stepAt = i; pill = true; go(m.cfi) }
    fun endSearch() { pill = false; searchId++; searching = null; found.clear(); query = ""; js("R.clearSearch()") }

    // Reading aloud

    override val chapterCount: Int get() = sections
    override fun title(chapter: Int): String = toc.lastOrNull { it.index in 0..chapter }?.label ?: book.title
    override fun percent(chapter: Int, sentence: Int, of: Int): Double = here.fraction * 100
    override fun mark(chapter: Int, sentence: Int, from: Int?, to: Int?) {
        val fragment = if (Speech.narrated) narration?.get(chapter)?.getOrNull(sentence)?.fragment else null
        js("R.mark(${joSet("index" to chapter, "sentence" to sentence, "from" to from, "to" to to, "fragment" to fragment)})")
    }
    override fun unmark() = js("R.unmark()")

    override suspend fun sentences(chapter: Int): List<Sentence> {
        if (Speech.narrated) return narration?.get(chapter).orEmpty().mapIndexed { i, n -> Sentence("", i, null, n) }
        return (ask({ "R.sentences('$it', $chapter)" }) as? JsonArray)?.filterIsInstance<J>()?.map { Sentence(it.str("t"), it.int("p"), it.s("c")) }.orEmpty()
    }

    /** The book's own narration, from the stored file when it is on the phone. */
    private suspend fun loadNarration(): Boolean {
        if (narration != null) return narration!!.isNotEmpty()
        val list = runCatching { Api.obj("/epub/${book.id}/media-overlay", "fileId" to source.id).a("items") }.getOrDefault(emptyList())
        val stored = withContext(Dispatchers.IO) { Downloads.file(book.id, source.id) }
        val out = HashMap<String, String>()
        suspend fun sound(href: String): String = out.getOrPut(href) {
            if (stored == null) "${app.perigee.net.Server.BASE}/epub/${book.id}/media-overlay/file/${Uri.encode(href, "/")}?fileId=${source.id}"
            else withContext(Dispatchers.IO) { val f = File(File(App.it.cacheDir, "narration/${source.id}").apply { mkdirs() }, href.replace('/', '_')); if (!f.exists()) ZipFile(stored).use { z -> z.getInputStream(z.getEntry(href) ?: throw java.io.IOException("missing sound")).use { i -> f.outputStream().use { i.copyTo(it) } } }; Uri.fromFile(f).toString() }
        }
        narration = runCatching { list.groupBy { it.int("sectionIndex") }.mapValues { (_, items) -> items.sortedBy { it.int("index") }.map { Narration(sound(it.str("audioHref")), (it.dbl("clipBeginSeconds") * 1000).toLong(), it.d("clipEndSeconds")?.let { s -> (s * 1000).toLong() }, it.s("textFragment")) } } }.getOrDefault(emptyMap())
        return narration!!.isNotEmpty()
    }

    var speechSpeed by mutableFloatStateOf(1f)
    var voiceChoice by mutableStateOf<VoiceInfo?>(null)
    var useNarration by mutableStateOf(true)
    /** Where listening last stopped in this book, offered when starting somewhere else. */
    var lastHeard by mutableStateOf<String?>(null)

    /** The voice saved for this book, else the one for all books, else the best there is. */
    private suspend fun pickVoice(): VoiceInfo? {
        voiceChoice?.let { return it }
        val mine = VoiceInfo.of(parseObj(withContext(Dispatchers.IO) { Db.get("voice:${book.id}") }))
        val saved = runCatching { Api.obj("/tts/preferences/book/${book.id}") }.getOrNull()
        speechSpeed = saved?.takeIf { it.b("isBookOverride") || it.has("bookId") }?.d("speed")?.toFloat() ?: Prefs.speechSpeed.value
        val phone = if (Prefs.systemVoices.value) Voices.phone() else emptyList()
        val server = runCatching { Voices.server() }.getOrDefault(emptyList())
        val all = server + phone
        fun has(v: VoiceInfo?) = v?.let { x -> all.firstOrNull { it.id == x.id && it.provider == x.provider } }
        val lang = language.take(2).lowercase()
        val home = java.util.Locale.getDefault()
        return (has(mine) ?: saved?.s("voiceId")?.let { id -> server.firstOrNull { it.id == id } } ?: has(VoiceInfo.of(Prefs.voice.value)) ?: server.firstOrNull { it.locale.lowercase().startsWith(lang) }
            ?: phone.firstOrNull { it.locale.equals(home.toLanguageTag(), true) && it.locale.lowercase().startsWith(lang) } ?: phone.firstOrNull { it.locale.lowercase().startsWith(lang) } ?: all.firstOrNull()).also { voiceChoice = it }
    }

    fun listen(index: Int? = null, sentence: Int? = null) = scope.launch {
        try {
            val own = useNarration && overlay && loadNarration()
            val voice = if (own) null else pickVoice()
            if (!own && voice == null) { Toasts.show("No voice was found. Install one in the phone's settings, or add a speech service on the server."); return@launch }
            val start = if (index != null) index to (sentence ?: 0) else (ask({ "R.firstSentence('$it')" }) as? J)?.let { it.int("index") to it.int("sentence") } ?: (here.index to 0)
            if (!Speech.active && Prefs.showLastListened.value) lastHeard = runCatching { (Api.live("/tts/position/$file") as? J)?.s("cfi") }.getOrNull()?.takeIf { cfi -> (ask({ "R.sentenceOf('$it', ${cfi.toJson()})" }) as? J)?.let { p -> p.int("index") != start.first || kotlin.math.abs(p.int("sentence") - start.second) > 8 } == true }
            following = true
            Speech.start(this@EbookModel, start.first, if (own) (start.second.coerceAtMost((narration?.get(start.first)?.size ?: 1) - 1)).coerceAtLeast(0) else start.second, voice, own, speechSpeed)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Toasts.show(e.say()) }
    }
    /** Goes on with the book's own narration at a share of the whole, 0 to 1, where the audiobook player was. */
    private fun narrateFrom(share: Double) = scope.launch {
        if (!loadNarration()) return@launch
        val all = narration!!.toSortedMap().flatMap { (i, l) -> l.mapIndexed { n, x -> Triple(i, n, ((x.endMs ?: x.startMs) - x.startMs).coerceAtLeast(0)) } }
        var left = (all.sumOf { it.third } * share).toLong()
        val here = all.firstOrNull { left -= it.third; left < 0 } ?: all.last()
        useNarration = true; listen(here.first, here.second)
    }
    fun listenFromLast() = scope.launch { val cfi = lastHeard ?: return@launch; lastHeard = null; (ask({ "R.sentenceOf('$it', ${cfi.toJson()})" }) as? J)?.let { listen(it.int("index"), it.int("sentence")) } }

    fun chooseVoice(v: VoiceInfo, all: Boolean) {
        voiceChoice = v; useNarration = false
        if (all) Prefs.voice.value = v.json else scope.launch(Dispatchers.IO) { Db.put("voice:${book.id}", v.json.toString()) }
        if (v.provider != null) app.perigee.sync.Outbox.add("tts", "PUT", if (all) "/tts/preferences" else "/tts/preferences/book/${book.id}", joSet("providerId" to v.provider, "voiceId" to v.id, "speed" to speechSpeed))
        if (Speech.active) Speech.change(v, false)
    }
    fun chooseSpeed(v: Float) { speechSpeed = v; Speech.changeSpeed(v); app.perigee.sync.Outbox.add("tts", "PUT", "/tts/preferences/book/${book.id}", joSet("providerId" to voiceChoice?.provider, "voiceId" to voiceChoice?.takeIf { it.provider != null }?.id, "speed" to v), dedupe = "ttsbook:${book.id}") }

    // For reading help and Constellations

    val story by lazy { Story(this) }
    /** The open page as characters into its section, from and to. */
    suspend fun where(): Pair<Spot, Spot>? = (ask({ "R.where('$it')" }) as? J)?.let { Spot(it.int("index"), it.int("from")) to Spot(it.int("index"), it.int("to")) }
    fun goText(at: Spot, length: Int) { remember(); js("R.goText(${at.section}, ${at.offset}, $length)") }

    suspend fun textBefore(limit: Int, chapterOnly: Boolean = false): List<String> = (ask({ "R.textBefore('$it', $limit, $chapterOnly)" }, 40_000) as? JsonArray)?.map { (it as kotlinx.serialization.json.JsonPrimitive).content }.orEmpty().filter { it.isNotBlank() }
    suspend fun pageText(): String = (ask({ "R.pageText('$it')" }) as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
    suspend fun sectionText(i: Int): String = (ask({ "R.sectionText('$it', $i)" }) as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
}
