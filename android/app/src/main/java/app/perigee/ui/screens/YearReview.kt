package app.perigee.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.net.Api
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.launch
import java.io.File
import java.time.DayOfWeek
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Six looks. Swiping up or the palette button goes to the next one. */
private data class Style(val name: String, val a: Color, val b: Color, val ink: Color, val pop: Color, val serif: Boolean)
private val STYLES = listOf(Style("Night sky", Color(0xFF0B1230), Color(0xFF2C2A64), Color(0xFFF3F0FF), Color(0xFFFFC857), true), Style("Print", Color(0xFFF4EAD5), Color(0xFFE8D6B3), Color(0xFF2A1E12), Color(0xFFB3361E), true), Style("Aurora", Color(0xFF0A2A2B), Color(0xFF1F5F54), Color(0xFFE9FFF6), Color(0xFF7DF2B5), false), Style("Poster", Color(0xFFD94F30), Color(0xFFB5321B), Color(0xFFFFF4DF), Color(0xFF1C2541), false), Style("Polar", Color(0xFF2E3440), Color(0xFF434C5E), Color(0xFFECEFF4), Color(0xFF88C0D0), false), Style("Garden", Color(0xFFE7F0DC), Color(0xFFC5DDB1), Color(0xFF21361C), Color(0xFFC2527B), true))
private val PEOPLE = mapOf("night-owl" to ("Night owl" to "The house is quiet, the lamp is on, and you are three chapters in."), "early-bird" to ("Early bird" to "You read before the day gets a word in."), "marathoner" to ("Marathoner" to "One more chapter is never one more chapter."), "listener" to ("Listener" to "Stories come with you: on walks, at the sink, on the road."), "explorer" to ("Explorer" to "No shelf is safe. You go wherever the next good book is."), "devotee" to ("Devotee" to "When you find an author you love, you read all of it."), "daily-ritual" to ("Daily ritual" to "A few pages, every day. That is how libraries get read."), "page-turner" to ("Page turner" to "Books don't stay long on your table. They get finished."), "weekender" to ("Weekender" to "The week is for work. The weekend is for books."), "free-spirit" to ("Free spirit" to "No pattern, no plan. You read when the mood takes you."))

fun yearReviewScreen(year: Int): Screen = Screen("year:$year", full = true) { e -> YearReview(year, e.hold { Loader(e.scope) { Api.obj("/mobile/year-review/$year") } }) }

private class Slide(val title: String, val body: @Composable (Style) -> Unit)

@Composable
private fun YearReview(year: Int, l: Loader<J>) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope(); val d = l.data; val layer = rememberGraphicsLayer()
    var at by remember { mutableIntStateOf(0) }; var look by remember { mutableIntStateOf(0) }; var hold by remember { mutableStateOf(false) }; val time = remember { Animatable(0f) }
    Back { nav.back() }
    if (d == null) { Box(Modifier.fillMaxSize().background(pal.middle), Alignment.Center) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading("Looking back at $year"); RoundBtn(Lu.X, "Close", 44.dp, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(14.dp)) { nav.back() } }; return }
    val slides = remember(d) { slides(d, year) }; val s = STYLES[look]
    LaunchedEffect(at, hold) { if (hold) return@LaunchedEffect; time.animateTo(1f, tween(((1 - time.value) * 7000).toInt(), easing = LinearEasing)); if (at < slides.lastIndex) { at++; time.snapTo(0f) } }
    fun to(n: Int) { scope.launch { time.snapTo(0f) }; at = n.coerceIn(0, slides.lastIndex) }
    Box(Modifier.fillMaxSize().background(s.b)) {
        Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.background(Brush.linearGradient(listOf(s.a, s.b))).pointerInput(slides) { awaitEachGesture { val down = awaitFirstDown(); hold = true; val t = System.currentTimeMillis(); val up = waitForUpOrCancellation(); hold = false; if (up != null && System.currentTimeMillis() - t < 350) to(if (down.position.x < size.width * .33f) at - 1 else at + 1) } }) {
            Canvas(Modifier.fillMaxSize()) { decor(look, s, at) }
            AnimatedContent(at, label = "slide") { i -> Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(28.dp, 90.dp, 28.dp, 96.dp), Arrangement.Center, Alignment.CenterHorizontally) { Text(slides[i].title.uppercase(), style = T.group, color = s.pop, textAlign = TextAlign.Center); Spacer(Modifier.height(18.dp)); slides[i].body(s) } }
            Text("Perigee · $year", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 34.dp), style = T.tiny, color = s.ink.copy(alpha = .6f))
        }
        Column(Modifier.statusBarsPadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { slides.indices.forEach { i -> Box(Modifier.weight(1f).height(3.dp).clip(Pill).background(s.ink.copy(alpha = .25f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(if (i < at) 1f else if (i == at) time.value else 0f).background(s.ink)) } } }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn(Lu.Palette, "Change the look, now ${s.name}", tint = s.ink) { look = (look + 1) % STYLES.size }; Spacer(Modifier.weight(1f)); IconBtn(Lu.Share2, "Share this page", tint = s.ink) { hold = true; scope.launch { runCatching { val b = layer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false); savePicture(context, b, "perigee-$year-${at + 1}") }.onFailure { Toasts.show("The picture could not be made") }; hold = false } }; IconBtn(Lu.X, "Close", tint = s.ink) { nav.back() } }
        }
    }
}

/** Hands a picture to the phone's share sheet. */
fun savePicture(context: android.content.Context, b: Bitmap, name: String) { val f = File(File(context.cacheDir, "shared").apply { mkdirs() }, "$name.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; share(context, f, "image/png", name) }

private fun DrawScope.decor(look: Int, s: Style, seed: Int) {
    val r = java.util.Random(seed * 31L + look); val w = size.width; val h = size.height
    when (look) {
        0 -> { repeat(90) { drawCircle(s.ink.copy(alpha = .15f + r.nextFloat() * .5f), 1f + r.nextFloat() * 3.4f, Offset(r.nextFloat() * w, r.nextFloat() * h)) }; drawCircle(s.pop.copy(alpha = .16f), w * .45f, Offset(w * .85f, h * .1f)) }
        1 -> { drawRect(s.ink.copy(alpha = .5f), Offset(w * .05f, h * .09f), Size(w * .9f, h * .83f), style = Stroke(3f)); drawRect(s.ink.copy(alpha = .3f), Offset(w * .065f, h * .1f), Size(w * .87f, h * .81f), style = Stroke(1.5f)) }
        2 -> repeat(7) { i -> rotate(-24f + seed * 4) { drawRoundRect(s.pop.copy(alpha = .06f + i * .012f), Offset(-w * .3f, h * (.05f + i * .13f)), Size(w * 1.8f, h * .1f), CornerRadius(200f)) } }
        3 -> { drawCircle(s.pop, w * .34f, Offset(w * (if (seed % 2 == 0) .92f else .06f), h * .88f)); repeat(9) { i -> drawLine(s.ink.copy(alpha = .16f), Offset(0f, h * i / 9), Offset(w, h * i / 9 + w * .24f), 9f) } }
        4 -> repeat(6) { i -> val x = w * r.nextFloat(); val y = h * r.nextFloat(); for (k in 0 until 6) { val a = k * PI / 3; drawLine(s.pop.copy(alpha = .16f), Offset(x, y), Offset(x + (cos(a) * w * .12f).toFloat(), y + (sin(a) * w * .12f).toFloat()), 4f + i) } }
        else -> repeat(26) { val x = w * r.nextFloat(); val y = if (r.nextBoolean()) h * r.nextFloat() * .16f else h * (.86f + r.nextFloat() * .14f); val c = if (r.nextInt(3) == 0) s.pop else s.ink; repeat(5) { k -> rotate(k * 72f, Offset(x, y)) { drawOval(c.copy(alpha = .22f), Offset(x - 9, y - 36), Size(18f, 34f)) } } }
    }
}

@Composable private fun Big(t: String, s: Style, size: Int = 92) = Text(t, style = T.bookTitle.copy(fontSize = size.sp, lineHeight = (size * 1.08f).sp, fontFamily = if (s.serif) FontFamily.Serif else FontFamily.SansSerif, fontWeight = FontWeight.Black), color = s.ink, textAlign = TextAlign.Center)
@Composable private fun Say(t: String, s: Style) = Text(t, Modifier.padding(top = 14.dp), style = T.body.copy(fontSize = 18.sp, lineHeight = 26.sp), color = s.ink.copy(alpha = .86f), textAlign = TextAlign.Center)
@Composable private fun Columns(v: List<Pair<String, Float>>, s: Style) = Row(Modifier.fillMaxWidth().height(200.dp).padding(top = 26.dp), Arrangement.spacedBy(5.dp), Alignment.Bottom) { val max = (v.maxOfOrNull { it.second } ?: 0f).coerceAtLeast(.01f); v.forEach { (n, x) -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.fillMaxWidth().height((140 * x / max).coerceAtLeast(4f).dp).background(if (x == max) s.pop else s.ink.copy(alpha = .4f), RoundedCornerShape(5.dp))); Text(n, Modifier.padding(top = 5.dp), style = T.tiny, color = s.ink, maxLines = 1, softWrap = false) } } }
@Composable private fun Ranks(l: List<Triple<String, String?, Book?>>, s: Style) = Column(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(14.dp)) { l.forEachIndexed { i, (n, t, b) -> Row(verticalAlignment = Alignment.CenterVertically) { Text("${i + 1}", Modifier.width(38.dp), style = T.bookTitle, color = s.pop); if (b != null) { Thumb(b, 46.dp); Spacer(Modifier.width(14.dp)) }; Column(Modifier.weight(1f)) { Text(n, style = T.rowBold.copy(fontSize = 18.sp), color = s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis); if (t != null) Text(t, style = T.small, color = s.ink.copy(alpha = .75f)) } } } }
private fun light(b: J) = Book.light(b.int("bookId"), b.s("title"), b.sl("authors"), b.s("coverVersion"), b.b("hasCover"))

private fun slides(d: J, year: Int): List<Slide> = buildList {
    val t = d.obj("totals"); val hours = t.long("totalSeconds") / 3600.0
    add(Slide("Your $year") { s -> Big("$year", s, 104); Say(if (d.b("partial")) "The year isn't over yet. Here is how it has gone so far." else "This was your year in books.", s) })
    if (t.int("sessions") == 0 && t.int("booksFinished") == 0) { add(Slide("A blank page") { s -> Big("0", s); Say("No reading was recorded in $year. The next book is one tap away.", s) }); return@buildList }
    add(Slide("Books finished") { s -> Big("${t.int("booksFinished")}", s, 128); val p = d.o("previousYear"); Say(listOfNotNull(if (t.int("pages") > 0) "${grouped(t.long("pages"))} pages." else null, p?.let { val x = t.int("booksFinished") - it.int("booksFinished"); if (x > 0) "$x more than in ${it.int("year")}." else if (x < 0) "${-x} fewer than in ${it.int("year")}." else "As many as in ${it.int("year")}." }, d.o("goal")?.let { g -> if (g.int("reached") >= g.int("target")) "You reached your goal of ${g.int("target")}." else "Your goal was ${g.int("target")}." }).joinToString(" "), s); d.a("finishedBooks").takeLast(8).takeIf { it.isNotEmpty() }?.let { l -> Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(8.dp)) { l.takeLast(5).forEach { Thumb(light(it), 52.dp) } } } })
    if (hours >= 1) add(Slide("Time with books") { s -> Big(trim(hours, if (hours < 10) 1 else 0), s, 116); Say("hours, over ${count(t.int("activeDays"), "day")}. " + (if (t.long("listeningSeconds") > 600) "${(t.long("listeningSeconds") * 100 / t.long("totalSeconds"))}% of it was listening." else "That is ${trim(hours / 24, 1)} whole days."), s) })
    if (hours > 0) add(Slide("Month by month") { s -> Columns(d.a("months").map { monthName(it.int("month"), java.time.format.TextStyle.NARROW_STANDALONE) to it.long("seconds").toFloat() }, s); d.i("busiestMonth")?.let { Say("${monthName(it)} was your biggest month.", s) } })
    if (hours > 0) add(Slide("When you read") { s -> val h = d.dl("hours"); Columns(h.chunked(3).mapIndexed { i, x -> "${i * 3}" to x.sum().toFloat() }, s); Say(listOfNotNull(d.i("busiestHour")?.let { "Most of all around ${java.time.LocalTime.of(it.coerceIn(0, 23), 0).atDate(java.time.LocalDate.now()).atZone(java.time.ZoneId.systemDefault()).toInstant().time()}" }, d.i("busiestWeekday")?.let { "on ${DayOfWeek.of(if (it == 0) 7 else it.coerceIn(1, 7)).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())}s" }).joinToString(", ") + ".", s) })
    d.o("longestStreak")?.takeIf { it.int("days") > 1 }?.let { x -> add(Slide("Longest streak") { s -> Big("${x.int("days")}", s, 128); Say("days in a row, from ${localDay(x.s("startDay"))?.monthDay()} to ${localDay(x.s("endDay"))?.monthDay()}." + (d.o("longestSession")?.let { " Your longest sitting: ${spanSeconds(it.long("seconds"))}${it.o("book")?.s("title")?.let { b -> " with $b" } ?: ""}." } ?: ""), s) }) }
    d.a("topBooks").takeIf { it.isNotEmpty() }?.let { l -> add(Slide("The books you lived in") { s -> Ranks(l.take(5).map { Triple(it.s("title") ?: "Untitled", spanSeconds(it.long("seconds")), light(it)) }, s) }) }
    d.a("topAuthors").takeIf { it.isNotEmpty() }?.let { l -> add(Slide("Your authors") { s -> Ranks(l.take(5).map { Triple(it.str("name"), "${count(it.int("books"), "book")} · ${spanSeconds(it.long("seconds"))}", null) }, s) }) }
    d.a("topGenres").takeIf { it.isNotEmpty() }?.let { l -> add(Slide("Your genres") { s -> Ranks(l.take(5).map { Triple(it.str("name"), "${count(it.int("books"), "book")} · ${spanSeconds(it.long("seconds"))}", null) }, s) }) }
    d.o("highlight")?.let { x -> add(Slide("A line you kept") { s -> Text("“${x.str("text").take(320)}”", style = T.bookTitle.copy(fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif, fontSize = 25.sp), color = s.ink, textAlign = TextAlign.Center); Say(x.obj("book").s("title").orEmpty(), s) }) }
    d.o("personality")?.let { x -> val (n, text) = PEOPLE[x.str("code")] ?: return@let; add(Slide("What kind of reader are you?") { s -> Big(n, s, 58); Say(text, s) }) }
    add(Slide("That was $year") { s -> Column(horizontalAlignment = Alignment.CenterHorizontally) { listOf("${t.int("booksFinished")}" to "books", trim(hours, 0) to "hours", grouped(t.long("pages")) to "pages", "${t.int("highlights")}" to "highlights").forEach { (v, n) -> Row(verticalAlignment = Alignment.Bottom) { Big(v, s, 46); Text("  $n", Modifier.padding(bottom = 9.dp), color = s.pop, style = T.rowBold) } } }; Say("Here is to the next one.", s) })
}
