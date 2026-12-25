package app.perigee.ui.screens

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.d
import app.perigee.core.dbl
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.o
import app.perigee.core.obj
import app.perigee.core.percent
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.b
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Status
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.reader.EbookModel
import app.perigee.scan.*
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What was recognised in one place of a photo. */
data class Seen(val title: String, val author: String?, val box: Rect?, val books: List<Book>)

val aiScans: Boolean get() = Session.full && Session.info.value.obj("visionScan").b("enabled")
val scanMode: String get() = if (aiScans && Prefs.photoConsent.value) Prefs.photoScans.value else "device"

object Look {
    private fun clean(lines: List<Line>) = lines.map { it.text.trim().take(200) }.filter { l -> l.count(Char::isLetter) >= 2 }

    suspend fun cover(b: Bitmap, ai: Boolean): List<Seen> {
        if (ai) return vision("cover", b)
        val lines = Reads.turned(b).sortedByDescending { it.box.height() * it.box.width() / it.text.length.coerceAtLeast(1) }
        val code = runCatching { Reads.barcode(b) }.getOrNull()?.takeIf { isbn13(it) }
        val said = clean(lines).distinct().take(24)
        if (said.isEmpty() && code == null) return emptyList()
        val j = Api.query("/mobile/visual-match", joSet("lines" to said.ifEmpty { listOf(code!!) }, "isbn" to code))
        val words = lines.filter { it.text.count(Char::isLetter) >= 3 }
        val author = j.s("author") ?: words.map { it.text }.firstOrNull { t -> t.split(' ').size in 2..3 && t != words.firstOrNull()?.text }
        return listOf(Seen(tidy(words.filter { it.text != author }.take(2).sortedBy { it.box.top }.joinToString(" ") { it.text }), author?.let(::tidy), null, books(j)))
    }

    suspend fun shelf(b: Bitmap, ai: Boolean): List<Seen> {
        if (ai) return vision("shelf", b)
        val spines = spines(Reads.turned(b).filter { l -> l.text.count(Char::isLetter) >= 3 }).take(40)
        if (spines.isEmpty()) return emptyList()
        val j = Api.query("/mobile/shelf-match", jo("spines" to spines.mapIndexed { i, s -> jo("id" to "$i", "lines" to s.map { it.text.trim().take(200) }.take(6)) }))
        val by = j.a("results").associateBy { it.str("id") }
        val seen = spines.mapIndexed { i, s ->
            val r = by["$i"]
            val title = s.maxByOrNull { thickness(it) * minOf(it.text.length, 12) }!!
            val author = r?.s("author") ?: s.firstOrNull { it !== title && thickness(it) < thickness(title) }?.text?.let(::tidy)
            Seen(tidy(title.text), author, s.map { it.box }.reduce { x, c -> Rect(x).apply { union(c) } }, r?.let(::books).orEmpty())
        }
        // An author's name that stands apart from its title is part of the book next to it, not a book of its own.
        val names = seen.flatMap { it.books.flatMap(Book::authors) }.map(::letters)
        return seen.filter { x -> x.books.isNotEmpty() || letters(x.title).let { t -> names.none { n -> close(n, t) } } }
    }

    private fun thickness(l: Line) = minOf(l.box.width(), l.box.height())
    private fun letters(t: String) = t.lowercase().filter(Char::isLetter)
    /** The same name, give or take a letter or two that was read wrong. */
    internal fun close(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 2 || a.length < 4) return false
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) { val next = IntArray(b.length + 1); next[0] = i + 1; for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1); row = next }
        return row[b.length] <= maxOf(1, a.length / 6)
    }

    /** Lines of one spine stand in the same narrow strip, or close beside each other in different sizes, as title and author do. */
    internal fun spines(lines: List<Line>): List<List<Line>> {
        val out = ArrayList<MutableList<Line>>()
        for (l in lines.sortedBy { it.box.centerX() }) {
            val thin = l.box.height() > l.box.width()
            val group = out.lastOrNull()?.takeIf { g ->
                val p = g.last().box; val a = p.width().coerceAtLeast(1); val b = l.box.width().coerceAtLeast(1)
                if (!thin) return@takeIf minOf(p.right, l.box.right) - maxOf(p.left, l.box.left) > minOf(a, b) * .5f && kotlin.math.abs(p.centerY() - l.box.centerY()) < l.box.height() * 4
                if (p.height() <= p.width()) return@takeIf false
                val beside = minOf(p.bottom, l.box.bottom) > maxOf(p.top, l.box.top)
                kotlin.math.abs(p.centerX() - l.box.centerX()) < minOf(a, b) * .8f || beside && l.box.left - p.right < maxOf(a, b) * .75f && minOf(a, b) < maxOf(a, b) * .87f
            }
            if (group != null) group += l else out += mutableListOf(l)
        }
        return out
    }
    private fun tidy(t: String) = t.replace(Regex("\\s+"), " ").trim().let { if (it.uppercase() == it) it.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) } else it }.take(120)
    private fun books(j: J) = j.a("matches").sortedByDescending { it.dbl("confidence") }.map { Book.of(it.obj("book")) }
    private suspend fun vision(kind: String, b: Bitmap): List<Seen> = (Api.post("/mobile/vision-scan", jo("kind" to kind, "image" to Reads.base64(b))) as? J)?.a("books").orEmpty().map { x -> Seen(x.str("title"), x.s("author"), x.o("box")?.let { r -> Rect((r.dbl("x") * b.width).toInt(), (r.dbl("y") * b.height).toInt(), ((r.dbl("x") + r.dbl("width")) * b.width).toInt(), ((r.dbl("y") + r.dbl("height")) * b.height).toInt()) }, books(x)) }

    /** Follows the choice in Settings > Photo scans. */
    suspend fun read(kind: String, b: Bitmap, ask: Boolean = false): List<Seen> {
        suspend fun by(ai: Boolean) = if (kind == "shelf") shelf(b, ai) else cover(b, ai)
        if (ask) return by(true)
        return when (scanMode) {
            "first" -> try { by(true).ifEmpty { by(false) } } catch (e: CancellationException) { throw e } catch (_: Exception) { by(false) }
            "fallback" -> by(false).let { r -> if (r.any { it.books.isNotEmpty() }) r else runCatching { by(true) }.getOrNull()?.ifEmpty { null } ?: r }
            else -> by(false)
        }
    }
}

/** @param pick when set, a scan hands back the ISBN or the title and author instead of opening anything */
fun scannerScreen(pick: ((String, String?) -> Unit)? = null): Screen = Screen("scanner", full = true) { _ -> Scanner(pick) }

@Composable
private fun Scanner(pick: ((String, String?) -> Unit)?) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope(); val shutter = remember { Shutter() }
    var mode by remember { mutableStateOf("barcode") }
    var kind by remember { mutableStateOf(if (Prefs.requestKind.value == "audiobook") "audiobook" else "ebook") }
    var busy by remember { mutableStateOf<String?>(null) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var seen by remember { mutableStateOf<List<Seen>?>(null) }
    var last by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    val modes = listOfNotNull(Seg("barcode", "Barcode"), if (Session.full && Session.has("visual-match")) Seg("cover", "Cover") else null, if (Session.full && Session.has("shelf-match")) Seg("shelf", "Shelf") else null)
    fun request(title: String, author: String?) { if (pick != null) { nav.back(); pick(title, author) } else nav.replace(requestsScreen(title, author, kind)) }
    fun code(text: String) {
        val digits = text.filter { it.isDigit() || it == 'X' }
        if (busy != null || text == last || !(isbn13(digits) || isbn10(digits))) return
        last = text; busy = "Looking for $digits"
        scope.launch {
            try {
                val found = if (pick != null) emptyList() else Books.page("/books/query", Books.body(0, null, listOf(rule("isbn", "is", digits)), size = 5)).items
                val b = found.firstOrNull { (kind == "audiobook") == it.hasAudio } ?: found.firstOrNull()
                if (b != null) nav.replace(bookScreen(b.id, b)) else request(digits, null)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Toasts.show(e.say()); last = "" } finally { busy = null }
        }
    }
    fun look(b: Bitmap, ask: Boolean = false) {
        if (mode == "barcode") { scope.launch { Reads.barcode(b)?.let(::code) ?: Toasts.show("No barcode was found in this photo") }; return }
        photo = b; busy = if (ask) "Your server's AI is reading the photo" else "Reading the photo"; seen = null
        scope.launch { try { seen = Look.read(mode, b, ask) } catch (e: CancellationException) { throw e } catch (e: Exception) { Toasts.show(e.say()); if (seen == null) photo = null } finally { busy = null } }
    }
    fun again() { photo = null; seen = null; last = "" }
    Back { if (photo != null) again() else nav.back() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val p = photo
        if (p == null) {
            CameraView(shutter, codes = mode == "barcode", why = "Allow camera access for Perigee in Settings, or choose a photo.", onPhoto = ::look, onCode = ::code)
            when (mode) { "barcode" -> Frame(.84f, .52f, "Point at the barcode on the back"); "cover" -> Frame(.7f, 1.5f, "Fit the cover or spine in the frame"); else -> Frame(.88f, 1.06f, "Fit one shelf in the frame") }
        } else PhotoWith(p, seen.orEmpty()) { s -> s.books.firstOrNull()?.let { nav.open(bookScreen(it.id, it)) } ?: request(s.title, s.author) }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundBtn(Lu.X, "Close", 44.dp, Color.Black.copy(alpha = .55f), Color.White) { nav.back() }
            Box(Modifier.weight(1f), Alignment.Center) { if (mode == "barcode" && pick == null) Box(Modifier.width(230.dp).clip(Pill).background(Color.Black.copy(alpha = .5f))) { Segmented(listOf(Seg("ebook", "Ebook"), Seg("audiobook", "Audiobook")), kind) { kind = it; Prefs.requestKind.value = it } } }
            if (photo == null && shutter.torch != null) RoundBtn(if (torch) Lu.Zap else Lu.Flashlight, "Light", 44.dp, Color.Black.copy(alpha = .55f), if (torch) pal.accent else Color.White) { torch = !torch; shutter.torch?.invoke(torch) } else Spacer(Modifier.size(44.dp))
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
            if (busy != null) Row(Modifier.clip(Pill).background(pal.card).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Blob(20.dp); Text(busy!!, Modifier.padding(start = 12.dp)) }
            else if (seen != null) Result(mode, seen!!, { nav.replace(bookScreen(it.id, it)) }, { s -> request(s.title, s.author) }, ::again, { list = true }, if (scanMode == "ask") ({ look(photo!!, true) }) else null)
            else if (mode != "barcode") Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { PhotoPicker(::look) { open -> RoundBtn(Lu.Image, "Choose a photo", 52.dp, Color.Black.copy(alpha = .5f), Color.White, 24.dp, onClick = open) }; ShutterBtn(shutter.ready) { scope.launch { try { look(shutter.photo()) } catch (e: Exception) { Toasts.show("The photo could not be taken") } } }; Spacer(Modifier.size(52.dp)) }
            if (photo == null && modes.size > 1) Box(Modifier.clip(Pill).background(Color.Black.copy(alpha = .5f))) { Segmented(modes, mode) { mode = it; last = "" } }
        }
    }
    if (list) Sheet({ list = false }, "On this shelf", tall = true) { Card { seen.orEmpty().forEachIndexed { i, s -> if (i > 0) Line(); val b = s.books.firstOrNull(); CardRow(b?.title ?: s.title, b?.author ?: s.author, onClick = { if (b != null) nav.replace(bookScreen(b.id, b)) else request(s.title, s.author) }) { if (b != null) Tag(state(b), badge(b)) else TextBtn("Request") { request(s.title, s.author) } } } } }
}

private fun state(b: Book) = when { b.status == Status.Read -> "Read"; b.started -> "${percent(b.progress!!)} read"; else -> "In your library" }
@Composable private fun badge(b: Book?): Color = when { b == null -> pal.warn; b.status == Status.Read -> pal.good; b.started || b.status?.inProgress == true -> pal.fit(Color(0xFF38BDF8)); else -> pal.accent }

@Composable
private fun PhotoWith(p: Bitmap, seen: List<Seen>, onTap: (Seen) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val s = minOf(constraints.maxWidth / p.width.toFloat(), constraints.maxHeight / p.height.toFloat())
    val x = (constraints.maxWidth - p.width * s) / 2; val y = (constraints.maxHeight - p.height * s) / 2
    Image(p.asImageBitmap(), "Your photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    val half = with(LocalDensity.current) { 15.dp.roundToPx() }
    Box(Modifier.fillMaxSize()) { for (f in seen) f.box?.let { b -> val book = f.books.firstOrNull(); Box(Modifier.offset { IntOffset((x + b.centerX() * s).toInt() - half, (y + b.centerY() * s).toInt() - half) }.size(30.dp).background(badge(book), Pill).border(2.dp, Color.White, Pill).clickable(onClickLabel = book?.title ?: f.title) { onTap(f) }, Alignment.Center) { Ic(if (book == null) Lu.Plus else if (book.status == Status.Read) Lu.Check else Lu.BookOpen, book?.title ?: "Request ${f.title}", Color.White, 16.dp) } } }
}

@Composable
private fun Result(mode: String, seen: List<Seen>, onOpen: (Book) -> Unit, onRequest: (Seen) -> Unit, onAgain: () -> Unit, onAll: () -> Unit, onAi: (() -> Unit)?) = Card(pad = PaddingValues(18.dp)) {
    val have = seen.filter { it.books.isNotEmpty() }
    if (seen.isEmpty()) { Text("Nothing could be read", style = T.rowBold); Text(if (mode == "shelf") "Try closer, with the light on the spines." else "Try closer, with the title in the frame.", color = pal.text2) }
    else if (mode == "shelf") { Text("${have.size} in your library", style = T.rowBold); Text(listOf("${have.count { it.books[0].status == Status.Read }} read", "${have.count { it.books[0].started || it.books[0].status?.inProgress == true }} reading", "${seen.size - have.size} not owned").joinToString(" · "), color = pal.text2) }
    else { val s = seen.first(); val b = s.books.firstOrNull(); Row(verticalAlignment = Alignment.CenterVertically) { if (b != null) Thumb(b, 54.dp) else Box(Modifier.width(54.dp).aspectRatio(.66f)) { Placeholder(Prefs.placeholder.value, s.title, s.author, null) }; Column(Modifier.padding(start = 14.dp)) { Text(b?.title ?: s.title.ifBlank { "Unknown book" }, style = T.rowBold); Text(b?.author ?: s.author ?: "Unknown author", color = pal.text2); Text(if (b != null) state(b) else "Not in your library", Modifier.padding(top = 4.dp), style = T.small, color = badge(b)) } }
        s.books.drop(1).take(3).takeIf { it.isNotEmpty() }?.let { more -> Gap(10.dp); Text("Or is it", style = T.small, color = pal.text2); more.forEach { o -> Text(o.title, Modifier.fillMaxWidth().clickable { onOpen(o) }.padding(vertical = 9.dp), color = pal.accent, maxLines = 1) } } }
    Gap(16.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuietBtn("Scan again", Modifier.weight(1f), Lu.RotateCcw, onClick = onAgain)
        if (seen.isNotEmpty()) { if (mode == "shelf") PrimaryBtn("All books", Modifier.weight(1f), height = 48.dp, onClick = onAll) else { val s = seen.first(); PrimaryBtn(if (s.books.isNotEmpty()) "Open book" else "Request", Modifier.weight(1f), height = 48.dp) { s.books.firstOrNull()?.let(onOpen) ?: onRequest(s) } } }
    }
    if (onAi != null) TextBtn("Read with AI", Modifier.fillMaxWidth(), Lu.Sparkles, onClick = onAi)
}

/** Finds the page of a printed copy in the ebook. */
@Composable
fun FindYourPage(m: EbookModel, onClose: () -> Unit) {
    val shutter = remember { Shutter() }; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }; var photo by remember { mutableStateOf<Bitmap?>(null) }; var problem by remember { mutableStateOf<String?>(null) }
    fun go(b: Bitmap) {
        photo = b; problem = null; busy = "Reading the page"
        scope.launch {
            try {
                val text = Reads.text(b).sortedWith(compareBy({ it.box.top / 24 }, { it.box.left })).joinToString(" ") { it.text }.replace(Regex("(\\p{L})- (?=\\p{Ll})"), "$1").trim()
                if (text.length < 24) { problem = "No text could be read. Hold the phone straight above the page, with good light."; return@launch }
                busy = "Looking for it in the book"
                val cfi = (if (Session.full) runCatching { ((Api.post("/mobile/books/files/${m.file}/locate-text", jo("text" to text.take(4000))) as? J)?.o("match"))?.takeIf { (it.d("confidence") ?: 0.0) >= .3 }?.s("cfi") }.getOrNull() else null)
                if (cfi != null) { m.go(cfi); m.controls = true; Toasts.show("This is the page"); onClose(); return@launch }
                val at = here(m, text)
                if (at != null) { m.goText(at.first, at.second); m.controls = true; Toasts.show("This is the page"); onClose() } else problem = "This page was not found in the ebook. It may be another edition, or a page without much text."
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.say() } finally { busy = null }
        }
    }
    androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (photo == null) { CameraView(shutter, why = "Allow camera access for Perigee in Settings, or choose a photo of the page.", onPhoto = ::go); Frame(.82f, 1.45f, "Fit one printed page in the frame") } else Image(photo!!.asImageBitmap(), "Your photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(14.dp), verticalAlignment = Alignment.CenterVertically) { RoundBtn(Lu.X, "Close", 44.dp, Color.Black.copy(alpha = .55f), Color.White, onClick = onClose); Box(Modifier.weight(1f), Alignment.Center) { Text("Find Your Page", Modifier.background(Color.Black.copy(alpha = .55f), Pill).padding(horizontal = 18.dp, vertical = 10.dp), color = Color.White, style = T.button) }; Spacer(Modifier.size(44.dp)) }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (busy != null) Row(Modifier.clip(Pill).background(pal.card).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Blob(20.dp); Text(busy!!, Modifier.padding(start = 12.dp)) }
                else if (problem != null) Card(pad = PaddingValues(18.dp)) { Text(problem!!, textAlign = TextAlign.Center); Gap(); PrimaryBtn("Try again", Modifier.fillMaxWidth()) { photo = null; problem = null } }
                else if (photo == null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { PhotoPicker(::go) { open -> RoundBtn(Lu.Image, "Choose a photo", 52.dp, Color.Black.copy(alpha = .5f), Color.White, 24.dp, onClick = open) }; ShutterBtn(shutter.ready) { scope.launch { try { go(shutter.photo()) } catch (e: Exception) { Toasts.show("The photo could not be taken") } } }; Spacer(Modifier.size(52.dp)) }
            }
        }
    }
}

/** Without the server's help: the section and place that share the most runs of three words with the photo. */
private suspend fun here(m: EbookModel, text: String): Pair<app.perigee.reader.Spot, Int>? {
    val word = Regex("[\\p{L}\\p{N}]+")
    val said = word.findAll(text.lowercase()).map { it.value }.toList(); if (said.size < 6) return null
    val runs = said.windowed(3).map { it.joinToString(" ") }.toSet()
    var best: Triple<Int, Int, Int>? = null
    for (i in 0 until m.sections) {
        val t = m.sectionText(i); val w = word.findAll(t.lowercase()).toList(); if (w.size < 3) continue
        val hits = w.windowed(3).withIndex().filter { (_, x) -> x.joinToString(" ") { it.value } in runs }.map { it.index }
        for (h in hits) { val n = hits.count { it in h..h + said.size * 2 }; if (n > (best?.third ?: 0)) best = Triple(i, w[h].range.first, n) }
    }
    return best?.takeIf { it.third >= maxOf(4, runs.size / 5) }?.let { app.perigee.reader.Spot(it.first, it.second) to 12 }
}
