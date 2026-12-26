package app.perigee.ui.kit

import android.graphics.Bitmap
import androidx.collection.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.Db
import app.perigee.core.Prefs
import app.perigee.core.initials
import app.perigee.core.jo
import app.perigee.core.parseObj
import app.perigee.core.percent
import app.perigee.core.trim
import app.perigee.data.Book
import app.perigee.data.Covers
import app.perigee.data.Kind
import app.perigee.data.Status
import app.perigee.ui.Lu
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun statusIcon(s: Status?): ImageVector = when (s) {
    Status.WantToRead -> Lu.Bookmark
    Status.Reading -> Lu.BookOpen
    Status.Rereading -> Lu.RotateCw
    Status.OnHold -> Lu.CirclePause
    Status.Read -> Lu.CircleCheck
    Status.Skimmed -> Lu.ChevronsRight
    Status.Abandoned -> Lu.CircleX
    else -> Lu.CircleDashed
}

/** The address of a cover. Changing the epoch, with "Refresh covers", makes every cover load again. */
fun coverUrl(url: String): String = Prefs.coverEpoch.value.let { if (it == 0) url else "$url&e=$it" }

private val RATIOS = LruCache<String, Float>(2000)
private val COLOURS = LruCache<String, Int>(500)

/** The shapes and main colours of covers seen before, so the first picture of a screen is drawn right at once and nothing jumps. */
object Looks {
    @Volatile private var changed = false
    fun load() { for ((url, v) in parseObj(Db.get("looks"))) { val (ratio, colour) = ((v as? JsonPrimitive)?.contentOrNull ?: continue).split(' ').takeIf { it.size == 2 } ?: continue; ratio.toFloatOrNull()?.takeIf { it > 0 }?.let { RATIOS.put(url, it) }; colour.toIntOrNull()?.let { COLOURS.put(url, it) } } }
    fun save() { if (!changed) return; changed = false; val c = COLOURS.snapshot(); val r = RATIOS.snapshot(); Db.put("looks", jo(*(c.keys + r.keys.toList().takeLast(400)).distinct().map { it to "${r[it] ?: 0f} ${c[it] ?: "-"}" }.toTypedArray()).toString()) }
    fun forget() { RATIOS.evictAll(); COLOURS.evictAll() }
    /** Goes up when a picture turned out to be of another kind than its book said, so that shelves are filled anew. */
    var surprises by mutableIntStateOf(0); private set
    internal fun ratio(url: String, x: Float, thought: Float) { if (RATIOS[url] != x) { RATIOS.put(url, x); changed = true; if ((x > SQUARE) != (thought > SQUARE)) surprises++ } }
    internal fun colour(url: String, c: Int) { COLOURS.put(url, c); changed = true }
}

/** The main colour of a cover, found from a tiny copy of it. A pure palette takes it only where it is asked to, for the sky on Home. */
@Composable
fun coverColour(book: Book?, always: Boolean = false): Color? {
    if (pal.pure && !always) return null
    val context = LocalContext.current
    val url = book?.takeIf { it.hasCover }?.let { coverUrl(Covers.thumb(it)) }
    var color by remember(url) { mutableStateOf(url?.let { COLOURS[it] }?.let { Color(it) }) }
    LaunchedEffect(url) {
        if (url == null || color != null) return@LaunchedEffect
        val image = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(64).allowHardware(false).build()).image ?: return@LaunchedEffect
        val found = withContext(Dispatchers.Default) { mainColour(image.toBitmap()) }
        Looks.colour(url, found)
        color = Color(found)
    }
    return color
}

fun mainColour(source: Bitmap): Int {
    val b = Bitmap.createScaledBitmap(source, 24, 24, true)
    val hsv = FloatArray(3)
    val weight = FloatArray(18); val hue = FloatArray(18); val sat = FloatArray(18); val light = FloatArray(18)
    var grey = 0f; var greyLight = 0f
    for (y in 0 until 24) for (x in 0 until 24) {
        val p = b.getPixel(x, y)
        android.graphics.Color.colorToHSV(p, hsv)
        val w = hsv[1] * (.25f + hsv[2])
        if (hsv[1] < .16f || hsv[2] < .1f) { grey += .3f; greyLight += hsv[2] * .3f; continue }
        val i = (hsv[0] / 20).toInt().coerceIn(0, 17)
        weight[i] += w; hue[i] += hsv[0] * w; sat[i] += hsv[1] * w; light[i] += hsv[2] * w
    }
    val best = weight.indices.maxBy { weight[it] }
    if (weight[best] < 8f && grey > weight[best]) return android.graphics.Color.HSVToColor(floatArrayOf(0f, 0f, (greyLight / grey.coerceAtLeast(.1f)).coerceIn(.2f, .8f)))
    return android.graphics.Color.HSVToColor(floatArrayOf(hue[best] / weight[best], sat[best] / weight[best], light[best] / weight[best]))
}

/** Just the picture, or a drawn cover when there is none. Fills whatever space it gets. */
@Composable
fun CoverArt(book: Book, modifier: Modifier = Modifier, large: Boolean = false, scale: ContentScale = ContentScale.Crop, onRatio: (Float) -> Unit = {}) {
    val epoch = Prefs.coverEpoch.now()
    var failed by remember(book.id, book.coverVersion, epoch) { mutableStateOf(!book.hasCover) }
    if (failed) {
        val style = if (Prefs.matchWeb.now()) Prefs.webPlaceholder.now() else Prefs.placeholder.now()
        Placeholder(style, book.title, book.authors.firstOrNull(), book.series?.let { s -> s + (book.seriesNo?.let { " · $it" } ?: "") }, modifier)
    } else AsyncImage(
        coverUrl(if (large) Covers.large(book) else Covers.thumb(book)), null, modifier, contentScale = scale,
        onSuccess = { val i = it.result.image; if (i.width > 0 && i.height > 0) onRatio(i.width.toFloat() / i.height) },
        onError = { failed = true; onRatio(2f / 3f) },
    )
}

/** From here on a picture counts as square, as those of audiobooks are. */
private const val SQUARE = .84f
/** Halfway between a book, half as tall again as it is wide, and an audiobook, which is square. */
private const val HALFWAY = 1.25f
/** How tall covers stand in a row that scrolls sideways. */
val TALL = 155.dp

/** What is known of a cover's shape: at first what the book says, then what the picture shows. */
@Stable
class CoverShape(private val key: String, square: Boolean) {
    var ratio by mutableFloatStateOf(RATIOS[key] ?: if (square) 1f else 2f / 3f); private set
    fun learn(x: Float) { if (x != ratio) { val before = ratio; ratio = x; Looks.ratio(key, x, before) } }
}
@Composable
fun coverShape(book: Book): CoverShape { val key = "${book.id}:${book.coverVersion}"; return remember(key) { CoverShape(key, book.square) } }
/** The width of a cover on a shelf for every unit of its height. */
fun CoverShape.onShelf(style: String): Float = if (style == "natural") ratio.coerceIn(.58f, 1f) else 1 / HALFWAY

/** Covers of one height, side by side in as many rows as it takes. */
class ShelfRows(books: List<Book>, val width: Dp, columns: Int, style: String, private val least: Dp = 14.dp) {
    val tall: Dp = ((width - least * (columns - 1)) / columns * HALFWAY).let { t -> if (columns == 2 && style == "natural") minOf(t, (width - 10.dp) / 1.75f) else t }
    /** Room kept for a book. Rows are filled by kind, not by the exact picture, so that they stay as they are while pictures arrive. */
    private val room = if (style == "natural") .7f else 1 / HALFWAY
    private val plain = if (style == "natural") 2f / 3f else 1 / HALFWAY
    /** The gap in a row of nothing but books. No row opens wider than that. */
    private val widest: Dp = run { val n = ((width + least) / (tall * room + least)).toInt().coerceAtLeast(1); if (n < 2) least else ((width - tall * plain * n) / (n - 1)).coerceAtLeast(least) }
    val rows: List<List<Book>> = buildList {
        var row = ArrayList<Book>(); var used = 0.dp
        for (b in books) {
            val w = tall * if (style == "natural" && (RATIOS["${b.id}:${b.coverVersion}"] ?: if (b.square) 1f else 0f) > SQUARE) 1f else room
            if (row.isNotEmpty() && used + least + w > width + 1.dp) { add(row); row = ArrayList(); used = 0.dp }
            used += w + if (row.isEmpty()) 0.dp else least; row += b
        }
        if (row.isNotEmpty()) add(row)
    }

    @Composable
    fun Row(row: List<Book>, modifier: Modifier = Modifier, cell: @Composable (Book, Dp) -> Unit) = androidx.compose.ui.layout.Layout({ row.forEach { b -> androidx.compose.runtime.key(b.id) { cell(b, tall) } } }, modifier.fillMaxWidth()) { m, c ->
        val all = m.map { it.measure(androidx.compose.ui.unit.Constraints()) }; val left = c.maxWidth - all.sumOf { it.width }
        val full = row !== rows.last() || all.size > 1 && left < widest.roundToPx() * (all.size - 1)
        val gap = if (all.size < 2) 0 else minOf(widest.roundToPx(), if (full) left / (all.size - 1) else widest.roundToPx()).coerceAtLeast(0)
        layout(c.maxWidth, all.maxOfOrNull { it.height } ?: 0) { var x = 0; all.forEach { it.placeRelative(x, 0); x += it.width + gap } }
    }
}
@Composable
fun shelfRows(books: List<Book>, width: Dp, columns: Int): ShelfRows { val style = Prefs.coverStyle.now(); val surprises = Looks.surprises; val list = books.toList(); return remember(list, width, columns, style, surprises) { ShelfRows(list, width, columns, style) } }

/**
 * A cover. With [tall] it stands on a shelf, where all covers have one height and each is as wide as its picture asks. Without, it
 * fills a slot of 2:3. The user's cover style decides whether the picture keeps its shape, is cropped, or stands on a blurred copy of
 * itself. Badges show only when the book has the information.
 */
@Composable
fun Cover(book: Book, modifier: Modifier = Modifier, badges: Boolean = true, picked: Boolean? = null, corner: Dp = 10.dp, style: String = Prefs.coverStyle.now(), tall: Dp? = null, look: CoverShape = coverShape(book), overlay: @Composable BoxScope.() -> Unit = {}) {
    val learn: (Float) -> Unit = look::learn
    val shape = RoundedCornerShape(corner)
    Box(if (tall != null) modifier.size(tall * look.onShelf(style), tall) else modifier.aspectRatio(2f / 3f), Alignment.BottomCenter) {
        val natural = style == "natural"
        val body = if (natural && tall == null) Modifier.fillMaxWidth().aspectRatio(look.ratio.coerceIn(2f / 3f, 1.9f)) else Modifier.fillMaxSize()
        if (book.stack > 1) {
            Box(body.offset(x = 5.dp, y = (-5).dp).clip(shape).background(lerpColor(pal.card, pal.text, .16f)).border(1.dp, pal.line, shape))
            Box(body.offset(x = 2.5.dp, y = (-2.5).dp).clip(shape).background(lerpColor(pal.card, pal.text, .1f)).border(1.dp, pal.line, shape))
        }
        Box(body.then(if (natural) Modifier.shadow(3.dp, shape) else Modifier).clip(shape).background(pal.card).then(if (picked == true) Modifier.border(2.dp, pal.accent, shape) else Modifier)) {
            if (style == "blurred") {
                CoverArt(book, Modifier.fillMaxSize().blur(16.dp).graphicsLayer { scaleX = 1.2f; scaleY = 1.2f; alpha = .8f }, onRatio = learn)
                CoverArt(book, Modifier.fillMaxSize(), scale = ContentScale.Fit)
            } else CoverArt(book, Modifier.fillMaxSize(), onRatio = learn)
            if (badges) Badges(book, picked != null)
            if (picked != null) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).background(if (picked) pal.accent else Color.Black.copy(alpha = .45f), Pill).border(1.5.dp, if (picked) pal.accent else Color.White, Pill), Alignment.Center) { if (picked) Ic(Lu.Check, "Selected", pal.onAccent, 15.dp) }
            overlay()
        }
    }
}

/** Everything a cover says stands along its lower edge, because titles are at the top. The format is named only when it is not an ordinary ebook. */
@Composable
private fun BoxScope.Badges(book: Book, picking: Boolean) {
    val style = T.tiny.copy(fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold)
    @Composable fun Badge(content: @Composable () -> Unit) = Row(Modifier.background(Color(0xCC121212), RoundedCornerShape(5.dp)).heightIn(min = 19.dp).padding(horizontal = 5.dp, vertical = 2.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) { content() }
    val f = book.primary?.format
    val status = book.status?.takeIf { Prefs.badgeStatus.now() && it != Status.Unread }; val rating = book.rating.takeIf { Prefs.badgeRating.now() }
    val audio = Prefs.badgeAudio.now() && book.hasAudio; val format = f?.takeIf { Prefs.badgeFormat.now() && it != "epub" && it != "kepub" && !(audio && book.primary?.kind == Kind.Audio) }
    val no = if (book.stack > 1) "${book.stack} books" else if (Prefs.badgeSeries.now()) book.seriesNo?.let { "#$it" } else null
    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(4.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (status != null) Badge { Ic(statusIcon(status), status.label, Color.White, 12.dp) }
            if (rating != null) Badge { Ic(Lu.Star, "Rating", Color.White, 10.dp); Text(trim(rating), style = style, color = Color.White) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (!picking && (audio || format != null)) Badge { if (audio) Ic(Lu.Headphones, "Audiobook", Color.White, 12.dp); if (format != null) Text(format.uppercase(), style = style, color = Color.White) }
            if (no != null) Badge { Text(no, style = style, color = Color.White) } else if (book.editions > 1) Badge { Ic(Lu.Layers2, "Editions", Color.White, 11.dp); Text("${book.editions}", style = style, color = Color.White) }
        }
    }
    if (Prefs.badgeProgress.now() && book.started) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth((book.progress!! / 100).toFloat().coerceIn(.02f, 1f)).height(3.dp).background(pal.accent))
}

/** Small cover for a row. It keeps the picture's shape inside a fixed width. */
@Composable
fun Thumb(book: Book, width: Dp = 46.dp, modifier: Modifier = Modifier) {
    val look = coverShape(book)
    Box(modifier.width(width).aspectRatio(look.ratio.coerceIn(.6f, 1.5f)).clip(RoundedCornerShape(6.dp)).background(pal.card)) { CoverArt(book, Modifier.fillMaxSize(), onRatio = look::learn) }
}

/** A picture from a book site, fetched through the server. */
@Composable
fun RemoteCover(url: String?, title: String, author: String?, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, onSize: (Int, Int) -> Unit = { _, _ -> }) {
    val address = remember(url) { Covers.remote(url) }
    var failed by remember(url) { mutableStateOf(address == null) }
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(pal.quiet), Alignment.Center) {
        if (failed) Ic(Lu.BookText, null, pal.text2, 22.dp) else AsyncImage(address, title, Modifier.fillMaxSize(), contentScale = scale, onError = { failed = true }, onSuccess = { onSize(it.result.image.width, it.result.image.height) })
    }
}

/** A cover with what the user wants under it, no wider than the cover. */
@Composable
fun GridCell(book: Book, tall: Dp, titles: Boolean, authors: Boolean, picked: Boolean? = null, modifier: Modifier = Modifier, extra: String? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val look = coverShape(book); val style = Prefs.coverStyle.now()
    Column(modifier.width(tall * look.onShelf(style)).press(book.title, onLong, onClick)) {
        // Without a title under it, the cover says which book it is to somebody who can't see it.
        Cover(book, if (titles) Modifier else Modifier.semantics { contentDescription = book.title }, picked = picked, style = style, tall = tall, look = look)
        if (titles) Text(if (book.stack > 1) book.series ?: book.title else book.title, Modifier.padding(top = 7.dp), style = T.small.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (authors) Text(book.author, Modifier.padding(top = 1.dp), style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (extra != null) Text(extra, Modifier.padding(top = 5.dp), style = T.tiny.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = pal.text2, maxLines = 1)
    }
}

/** One line about a book: "EPUB · 1% read". */
fun bookLine(b: Book): String = listOfNotNull(b.format?.uppercase(), b.progress?.takeIf { it > 0 }?.let { "${percent(it)} read" }).joinToString(" · ")

/** A book in a list. */
@Composable
fun BookRowCard(book: Book, title: androidx.compose.ui.text.AnnotatedString? = null, line: String? = bookLine(book), note: androidx.compose.ui.text.AnnotatedString? = null, weak: Boolean = false, series: Boolean = false, picked: Boolean? = null, onLong: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null, onClick: () -> Unit) =
    Rows(Modifier) {
        Row(Modifier.fillMaxWidth().background(if (picked == true) pal.selectedRow else Color.Transparent).press(book.title, onLong, onClick).padding(16.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picked != null) Box(Modifier.padding(end = 12.dp).size(24.dp).background(if (picked) pal.accent else Color.Transparent, Pill).border(1.5.dp, if (picked) pal.accent else pal.text2, Pill), Alignment.Center) { if (picked) Ic(Lu.Check, "Selected", pal.onAccent, 15.dp) }
            Thumb(book, 46.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(2.dp)) {
                if (title != null) Text(title, style = T.rowBold, maxLines = 3, overflow = TextOverflow.Ellipsis) else Text(book.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(book.author, style = T.small.copy(fontSize = 14.sp), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (series && book.series != null) Text(book.series + (book.seriesNo?.let { " #$it" } ?: ""), style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!line.isNullOrEmpty()) Text(line, style = T.small, color = pal.text2)
                if (note != null) Text(note, style = T.small, color = pal.text2, maxLines = 2)
                if (weak) Text("Close match", style = T.small, color = pal.text2)
            }
            trailing?.invoke()
        }
        Line(76.dp)
    }

/** An author's picture, or the initials. */
@Composable
fun AuthorPicture(id: Int, name: String, has: Boolean, modifier: Modifier = Modifier) {
    var failed by remember(id) { mutableStateOf(!has) }
    Box(modifier.clip(CardShape).background(pal.quiet), Alignment.Center) {
        if (failed) Text(initials(name), style = T.figure, color = pal.text2)
        else AsyncImage(Covers.author(id), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}

@Composable
fun Avatar(name: String, size: Dp, url: String? = null) {
    var failed by remember(url) { mutableStateOf(url == null) }
    Box(Modifier.size(size).clip(Pill).background(pal.accent), Alignment.Center) {
        if (failed) Text(name.take(1).uppercase(), style = T.figure.copy(fontSize = (size.value * .4f).sp), color = pal.onAccent) else AsyncImage(url, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}
