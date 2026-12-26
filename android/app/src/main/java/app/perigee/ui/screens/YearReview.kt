package app.perigee.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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

/** Colours for the pages. The palette button goes to the next ones. */
private data class Style(val name: String, val ground: Color, val ink: Color, val pop: Color)
private val STYLES = listOf(Style("dark blue", Color(0xFF14203A), Color(0xFFF3F0FF), Color(0xFFFFC857)), Style("paper", Color(0xFFF4EAD5), Color(0xFF2A1E12), Color(0xFFB3361E)), Style("green", Color(0xFF12403A), Color(0xFFE9FFF6), Color(0xFF7DF2B5)), Style("red", Color(0xFFB93A20), Color(0xFFFFF4DF), Color(0xFFFFD166)), Style("Nord", Color(0xFF2E3440), Color(0xFFECEFF4), Color(0xFF88C0D0)), Style("light green", Color(0xFFDDEBCF), Color(0xFF21361C), Color(0xFFA23A61)))
/** What the server found out about how somebody reads. */
private val PEOPLE = mapOf("night-owl" to ("Night reader" to "Most of your reading was late in the evening."), "early-bird" to ("Morning reader" to "Most of your reading was early in the day."), "marathoner" to ("Long sessions" to "You read for a long time once you start."), "listener" to ("Listener" to "Most of your books were audiobooks."), "explorer" to ("Many genres" to "You read across many kinds of books."), "devotee" to ("One author" to "You read several books by the same author."), "daily-ritual" to ("Every day" to "You read a little nearly every day."), "page-turner" to ("Fast finisher" to "You finish books within days."), "weekender" to ("Weekend reader" to "Most of your reading was at the weekend."), "free-spirit" to ("No fixed pattern" to "You read at all times of day."))

fun yearReviewScreen(year: Int): Screen = Screen("year:$year", full = true) { e -> YearReview(year, e.hold { Loader(e.scope) { Api.obj("/mobile/year-review/$year") } }) }

private class Slide(val title: String, val body: @Composable (Style) -> Unit)

@Composable
private fun YearReview(year: Int, l: Loader<J>) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope(); val d = l.data; val layer = rememberGraphicsLayer()
    var at by remember { mutableIntStateOf(0) }; var look by remember { mutableIntStateOf(0) }; var hold by remember { mutableStateOf(false) }; val time = remember { Animatable(0f) }
    Back { nav.back() }
    if (d == null) { Box(Modifier.fillMaxSize().background(pal.middle), Alignment.Center) { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading(); RoundBtn(Lu.X, "Close", 44.dp, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(14.dp)) { nav.back() } }; return }
    val slides = remember(d) { slides(d, year) }; val s = STYLES[look]
    LaunchedEffect(at, hold) { if (hold) return@LaunchedEffect; time.animateTo(1f, tween(((1 - time.value) * 7000).toInt(), easing = LinearEasing)); if (at < slides.lastIndex) { at++; time.snapTo(0f) } }
    fun to(n: Int) { scope.launch { time.snapTo(0f) }; at = n.coerceIn(0, slides.lastIndex) }
    Box(Modifier.fillMaxSize().background(s.ground)) {
        Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.background(s.ground).pointerInput(slides) { awaitEachGesture { val down = awaitFirstDown(); hold = true; val t = System.currentTimeMillis(); val up = waitForUpOrCancellation(); hold = false; if (up != null && System.currentTimeMillis() - t < 350) to(if (down.position.x < size.width * .33f) at - 1 else at + 1) } }) {
            AnimatedContent(at, label = "slide") { i -> Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(28.dp, 90.dp, 28.dp, 96.dp), Arrangement.Center, Alignment.CenterHorizontally) { Text(slides[i].title, style = T.rowBold, color = s.pop, textAlign = TextAlign.Center); Spacer(Modifier.height(18.dp)); slides[i].body(s) } }
            Text("Perigee · $year", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 34.dp), style = T.tiny, color = s.ink.copy(alpha = .6f))
        }
        Column(Modifier.statusBarsPadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { slides.indices.forEach { i -> Box(Modifier.weight(1f).height(3.dp).clip(Pill).background(s.ink.copy(alpha = .25f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(if (i < at) 1f else if (i == at) time.value else 0f).background(s.ink)) } } }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { IconBtn(Lu.Palette, "Other colours, now ${s.name}", tint = s.ink) { look = (look + 1) % STYLES.size }; Spacer(Modifier.weight(1f)); IconBtn(Lu.Share2, "Share this page", tint = s.ink) { hold = true; scope.launch { runCatching { val b = layer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false); savePicture(context, b, "perigee-$year-${at + 1}") }.onFailure { Toasts.show("The picture could not be made") }; hold = false } }; IconBtn(Lu.X, "Close", tint = s.ink) { nav.back() } }
        }
    }
}

/** Hands a picture to the phone's share sheet. */
fun savePicture(context: android.content.Context, b: Bitmap, name: String) { val f = File(File(context.cacheDir, "shared").apply { mkdirs() }, "$name.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; share(context, f, "image/png", name) }

@Composable private fun Big(t: String, s: Style, size: Int = 92) = Text(t, style = T.figure.copy(fontSize = size.sp, lineHeight = (size * 1.08f).sp, fontWeight = FontWeight.Bold), color = s.ink, textAlign = TextAlign.Center)
@Composable private fun Say(t: String, s: Style) = Text(t, Modifier.padding(top = 14.dp), style = T.body.copy(fontSize = 18.sp, lineHeight = 26.sp), color = s.ink.copy(alpha = .86f), textAlign = TextAlign.Center)
@Composable private fun Columns(v: List<Pair<String, Float>>, s: Style) = Row(Modifier.fillMaxWidth().height(200.dp).padding(top = 26.dp), Arrangement.spacedBy(5.dp), Alignment.Bottom) { val max = (v.maxOfOrNull { it.second } ?: 0f).coerceAtLeast(.01f); v.forEach { (n, x) -> Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.fillMaxWidth().height((140 * x / max).coerceAtLeast(4f).dp).background(if (x == max) s.pop else s.ink.copy(alpha = .4f), RoundedCornerShape(5.dp))); Text(n, Modifier.padding(top = 5.dp), style = T.tiny, color = s.ink, maxLines = 1, softWrap = false) } } }
@Composable private fun Ranks(l: List<Triple<String, String?, Book?>>, s: Style) = Column(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(14.dp)) { l.forEachIndexed { i, (n, t, b) -> Row(verticalAlignment = Alignment.CenterVertically) { Text("${i + 1}", Modifier.width(38.dp), style = T.figure, color = s.pop); if (b != null) { Thumb(b, 46.dp); Spacer(Modifier.width(14.dp)) }; Column(Modifier.weight(1f)) { Text(n, style = T.rowBold.copy(fontSize = 18.sp), color = s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis); if (t != null) Text(t, style = T.small, color = s.ink.copy(alpha = .75f)) } } } }
private fun light(b: J) = Book.light(b.int("bookId"), b.s("title"), b.sl("authors"), b.s("coverVersion"), b.b("hasCover"))

private fun slides(d: J, year: Int): List<Slide> = buildList {
    val t = d.obj("totals"); val hours = t.long("totalSeconds") / 3600.0
    add(Slide("Year in review") { s -> Big("$year", s, 104); if (d.b("partial")) Say("so far", s) })
    if (t.int("sessions") == 0 && t.int("booksFinished") == 0) { add(Slide("Books") { s -> Big("0", s); Say("No reading was recorded in $year.", s) }); return@buildList }
    add(Slide("Books finished") { s -> Big("${t.int("booksFinished")}", s, 128); val p = d.o("previousYear"); Say(listOfNotNull(if (t.int("pages") > 0) "${grouped(t.long("pages"))} pages." else null, p?.let { val x = t.int("booksFinished") - it.int("booksFinished"); if (x > 0) "$x more than in ${it.int("year")}." else if (x < 0) "${-x} fewer than in ${it.int("year")}." else "As many as in ${it.int("year")}." }, d.o("goal")?.let { g -> if (g.int("reached") >= g.int("target")) "You reached your goal of ${g.int("target")}." else "Your goal was ${g.int("target")}." }).joinToString(" "), s); d.a("finishedBooks").takeLast(8).takeIf { it.isNotEmpty() }?.let { l -> Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(8.dp)) { l.takeLast(5).forEach { Thumb(light(it), 52.dp) } } } })
    if (hours >= 1) add(Slide("Time with books") { s -> Big(trim(hours, if (hours < 10) 1 else 0), s, 116); Say("hours on ${count(t.int("activeDays"), "day")}" + (if (t.long("listeningSeconds") > 600) ", ${(t.long("listeningSeconds") * 100 / t.long("totalSeconds"))}% of them listening" else ""), s) })
    if (hours > 0) add(Slide("Month by month") { s -> Columns(d.a("months").map { monthName(it.int("month"), java.time.format.TextStyle.NARROW_STANDALONE) to it.long("seconds").toFloat() }, s); d.i("busiestMonth")?.let { Say("Most in ${monthName(it)}", s) } })
    if (hours > 0) add(Slide("When you read") { s -> val h = d.dl("hours"); Columns(h.chunked(3).mapIndexed { i, x -> "${i * 3}" to x.sum().toFloat() }, s); Say(listOfNotNull(d.i("busiestHour")?.let { "Mostly around ${java.time.LocalTime.of(it.coerceIn(0, 23), 0).atDate(java.time.LocalDate.now()).atZone(java.time.ZoneId.systemDefault()).toInstant().time()}" }, d.i("busiestWeekday")?.let { "on ${DayOfWeek.of(if (it == 0) 7 else it.coerceIn(1, 7)).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())}s" }).joinToString(", ") + ".", s) })
    d.o("longestStreak")?.takeIf { it.int("days") > 1 }?.let { x -> add(Slide("Longest streak") { s -> Big("${x.int("days")}", s, 128); Say("days in a row, from ${localDay(x.s("startDay"))?.monthDay()} to ${localDay(x.s("endDay"))?.monthDay()}." + (d.o("longestSession")?.let { " Longest session: ${spanSeconds(it.long("seconds"))}${it.o("book")?.s("title")?.let { b -> " with $b" } ?: ""}." } ?: ""), s) }) }
    d.a("topBooks").takeIf { it.isNotEmpty() }?.let { l -> add(Slide("Most time spent on") { s -> Ranks(l.take(5).map { Triple(it.s("title") ?: "Untitled", spanSeconds(it.long("seconds")), light(it)) }, s) }) }
    d.a("topAuthors").takeIf { it.isNotEmpty() }?.let { l -> add(Slide("Authors") { s -> Ranks(l.take(5).map { Triple(it.str("name"), "${count(it.int("books"), "book")} · ${spanSeconds(it.long("seconds"))}", null) }, s) }) }
    d.a("topGenres").takeIf { it.isNotEmpty() }?.let { l -> add(Slide("Genres") { s -> Ranks(l.take(5).map { Triple(it.str("name"), "${count(it.int("books"), "book")} · ${spanSeconds(it.long("seconds"))}", null) }, s) }) }
    d.o("highlight")?.let { x -> add(Slide("A highlight") { s -> Text("“${x.str("text").take(320)}”", style = T.bookTitle.copy(fontWeight = FontWeight.Normal), color = s.ink, textAlign = TextAlign.Center); Say(x.obj("book").s("title").orEmpty(), s) }) }
    d.o("personality")?.let { x -> val (n, text) = PEOPLE[x.str("code")] ?: return@let; add(Slide("How you read") { s -> Big(n, s, 58); Say(text, s) }) }
    add(Slide("$year in all") { s -> Column(horizontalAlignment = Alignment.CenterHorizontally) { listOf("${t.int("booksFinished")}" to "books", trim(hours, 0) to "hours", grouped(t.long("pages")) to "pages", "${t.int("highlights")}" to "highlights").forEach { (v, n) -> Row(verticalAlignment = Alignment.Bottom) { Big(v, s, 46); Text("  $n", Modifier.padding(bottom = 9.dp), color = s.pop, style = T.rowBold) } } } })
}
