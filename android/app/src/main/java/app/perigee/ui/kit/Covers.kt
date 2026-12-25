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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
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
import app.perigee.data.formatColour
import app.perigee.ui.Lu
import app.perigee.ui.theme.T
import app.perigee.ui.theme.fit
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
    internal fun ratio(url: String, x: Float) { if (RATIOS[url] != x) { RATIOS.put(url, x); changed = true } }
    internal fun colour(url: String, c: Int) { COLOURS.put(url, c); changed = true }
}

/** The main colour of a cover, found from a tiny copy of it. */
@Composable
fun coverColour(book: Book?): Color? {
    if (pal.pure) return null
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

/**
 * A cover on a shelf. Slots are 2:3; the user's cover style decides whether the picture keeps its shape, fills the slot
 * or stands on a blurred copy of itself. Badges show only when the book has the information.
 */
@Composable
fun Cover(book: Book, modifier: Modifier = Modifier, badges: Boolean = true, picked: Boolean? = null, corner: Dp = 10.dp, style: String = Prefs.coverStyle.now(), overlay: @Composable BoxScope.() -> Unit = {}) {
    val key = "${book.id}:${book.coverVersion}"
    var ratio by remember(key) { mutableFloatStateOf(RATIOS[key] ?: if (book.square) 1f else 2f / 3f) }
    val learn: (Float) -> Unit = { if (it != ratio) ratio = it; Looks.ratio(key, it) }
    val shape = RoundedCornerShape(corner)
    Box(modifier.aspectRatio(2f / 3f), Alignment.BottomCenter) {
        val natural = style == "natural"
        val body = if (natural) Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(2f / 3f, 1.9f)) else Modifier.fillMaxSize()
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

@Composable
private fun BoxScope.Badges(book: Book, picking: Boolean) {
    val ground = Color(0xB3121212)
    val f = book.primary
    if (Prefs.badgeStatus.now() && book.status != null && book.status != Status.Unread) Box(Modifier.align(Alignment.TopStart).padding(4.dp).size(21.dp).background(ground, Pill), Alignment.Center) { Ic(statusIcon(book.status), book.status.label, if (book.status == Status.Read) pal.fit(Color(0xFF6FD67B)) else Color.White, 14.dp) }
    if (!picking) {
        val audio = Prefs.badgeAudio.now() && book.hasAudio; val format = Prefs.badgeFormat.now() && f?.format != null
        if (audio || format) Row(Modifier.align(Alignment.TopEnd).padding(4.dp).background(ground, Pill).padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
            if (audio) Ic(Lu.Headphones, "Audiobook", pal.fit(formatColour(if (f?.kind == Kind.Audio) f.format else "m4b")), 11.dp)
            if (format) Text(f?.format.orEmpty().uppercase(), style = T.tiny.copy(fontSize = 9.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold), color = Color.White)
        }
    }
    if (Prefs.badgeRating.now() && book.rating != null) Row(Modifier.align(Alignment.BottomStart).padding(5.dp).background(ground, Pill).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Star, "Rating", pal.fit(Color(0xFFF5B94A)), 11.dp); Text(trim(book.rating), Modifier.padding(start = 3.dp), style = T.tiny.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.White) }
    val no = if (book.stack > 1) "${book.stack} books" else if (Prefs.badgeSeries.now()) book.seriesNo?.let { "#$it" } else null
    if (no != null) Text(no, Modifier.align(Alignment.BottomEnd).padding(5.dp).background(ground, Pill).padding(horizontal = 6.dp, vertical = 2.dp), style = T.tiny.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.White)
    else if (book.editions > 1) Row(Modifier.align(Alignment.BottomEnd).padding(5.dp).background(ground, Pill).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Layers2, "Editions", Color.White, 11.dp); Text("${book.editions}", Modifier.padding(start = 3.dp), style = T.tiny.copy(fontSize = 10.sp), color = Color.White) }
    if (Prefs.badgeProgress.now() && book.started) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth((book.progress!! / 100).toFloat().coerceIn(.02f, 1f)).height(3.dp).background(pal.accent))
}

/** Small cover for a row. It keeps the picture's shape inside a fixed width. */
@Composable
fun Thumb(book: Book, width: Dp = 46.dp, modifier: Modifier = Modifier) {
    val key = "${book.id}:${book.coverVersion}"
    var ratio by remember(key) { mutableFloatStateOf(RATIOS[key] ?: if (book.square) 1f else 2f / 3f) }
    Box(modifier.width(width).aspectRatio(ratio.coerceIn(.6f, 1.5f)).clip(RoundedCornerShape(6.dp)).background(pal.card)) { CoverArt(book, Modifier.fillMaxSize(), onRatio = { ratio = it; Looks.ratio(key, it) }) }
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

/** A cover with what the user wants under it. */
@Composable
fun GridCell(book: Book, titles: Boolean, authors: Boolean, picked: Boolean? = null, modifier: Modifier = Modifier, extra: String? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) =
    Column(modifier.press(book.title, onLong, onClick)) {
        // Without a title under it, the cover says which book it is to somebody who can't see it.
        Cover(book, Modifier.fillMaxWidth().then(if (titles) Modifier else Modifier.semantics { contentDescription = book.title }), picked = picked)
        if (titles) Text(if (book.stack > 1) book.series ?: book.title else book.title, Modifier.padding(top = 7.dp), style = T.small.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (authors) Text(book.author, Modifier.padding(top = 1.dp), style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (extra != null) Text(extra, Modifier.padding(top = 5.dp), style = T.tiny.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = pal.text2, maxLines = 1)
    }

/** One line about a book: "EPUB · 1% read". */
fun bookLine(b: Book): String = listOfNotNull(b.format?.uppercase(), b.progress?.takeIf { it > 0 }?.let { "${percent(it)} read" }).joinToString(" · ")

@Composable
fun BookRowCard(book: Book, title: androidx.compose.ui.text.AnnotatedString? = null, line: String? = bookLine(book), note: androidx.compose.ui.text.AnnotatedString? = null, weak: Boolean = false, series: Boolean = false, picked: Boolean? = null, onLong: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null, onClick: () -> Unit) =
    Card(Modifier.then(if (picked == true) Modifier.border(2.dp, pal.accent, CardShape) else Modifier)) {
        Row(Modifier.fillMaxWidth().press(book.title, onLong, onClick).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picked != null) Box(Modifier.padding(end = 12.dp).size(24.dp).background(if (picked) pal.accent else Color.Transparent, Pill).border(1.5.dp, if (picked) pal.accent else pal.text2, Pill), Alignment.Center) { if (picked) Ic(Lu.Check, "Selected", pal.onAccent, 15.dp) }
            Thumb(book, 48.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(2.dp)) {
                if (title != null) Text(title, style = T.rowBold, maxLines = 3, overflow = TextOverflow.Ellipsis) else Text(book.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(book.author, style = T.small.copy(fontSize = 14.sp), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (series && book.series != null) Text(book.series + (book.seriesNo?.let { " #$it" } ?: ""), style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!line.isNullOrEmpty()) Text(line, style = T.small.copy(fontWeight = FontWeight.Medium), color = pal.text2)
                if (note != null) Text(note, style = T.small, color = pal.text2, maxLines = 2)
                if (weak) Text("Close match", style = T.small.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic), color = pal.text2)
            }
            trailing?.invoke()
        }
    }

/** An author's picture, or initials on a colour made from the name with a faint person behind. */
@Composable
fun AuthorPicture(id: Int, name: String, has: Boolean, modifier: Modifier = Modifier) {
    var failed by remember(id) { mutableStateOf(!has) }
    val hue = ((name.hashCode() % 360) + 360) % 360
    val a = Color.hsv(hue.toFloat(), .42f, if (pal.dark) .42f else .7f); val b = Color.hsv((hue + 35) % 360f, .5f, if (pal.dark) .26f else .55f)
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(a, b))), Alignment.Center) {
        if (failed) { Ic(Lu.UserRound, null, Color.White.copy(alpha = .13f), 84.dp); Text(initials(name), style = T.figure, color = Color.White) }
        else AsyncImage(Covers.author(id), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}

@Composable
fun Avatar(name: String, size: Dp, url: String? = null) {
    var failed by remember(url) { mutableStateOf(url == null) }
    Box(Modifier.size(size).clip(Pill).background(Brush.linearGradient(listOf(pal.fit(Color(0xFF5B8CFF)), pal.fit(Color(0xFFE05BD0))))), Alignment.Center) {
        if (failed) Text(name.take(1).uppercase(), style = T.figure.copy(fontSize = (size.value * .4f).sp), color = Color.White) else AsyncImage(url, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
    }
}
