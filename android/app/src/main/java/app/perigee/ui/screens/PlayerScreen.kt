package app.perigee.ui.screens

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.composed
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.customActions
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.perigee.audio.Player
import app.perigee.audio.Queue
import app.perigee.audio.Sleep
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.data.Bookmark
import app.perigee.data.Marks
import app.perigee.net.Session
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.LocalPalette
import app.perigee.ui.theme.T
import app.perigee.ui.theme.deep
import app.perigee.ui.theme.lively
import app.perigee.ui.theme.pal
import app.perigee.work.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** The colours of the player, taken from the cover. */
@Composable
private fun playerPalette(b: Book?): app.perigee.ui.theme.Palette {
    val c = coverColour(b); val p = pal
    return remember(c, p) { if (c == null) p else if (p.dark) p.copy(accent = c.lively(), onAccent = Color.Black, top = c.deep(true), middle = lerpColor(c.deep(true), Color.Black, .45f), bottom = lerpColor(c.deep(true), Color.Black, .72f), card = Color.White.copy(alpha = .09f), round = Color.White.copy(alpha = .13f), quietOn = Color.White.copy(alpha = .2f), line = Color.White.copy(alpha = .12f), text = Color.White, text2 = Color.White.copy(alpha = .72f))
        else p.copy(accent = lerpColor(c.deep(true), Color.Black, .1f), onAccent = Color.White, top = c.deep(false), middle = lerpColor(c.deep(false), Color.White, .4f), bottom = lerpColor(c.deep(false), Color.White, .7f), card = Color.White.copy(alpha = .5f), round = Color.Black.copy(alpha = .07f), quietOn = Color.Black.copy(alpha = .13f), line = Color.Black.copy(alpha = .1f)) }
}

@Composable
fun PlayerScreen(close: () -> Unit) {
    val nav = LocalNav.current; val b = Player.book ?: return; val outer = pal
    var sheet by remember { mutableStateOf<String?>(null) }; var drop by remember { mutableFloatStateOf(0f) }
    val wide = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    Back(onBack = close)
    CompositionLocalProvider(LocalPalette provides playerPalette(b), androidx.compose.material3.LocalContentColor provides playerPalette(b).text) {
        Column(Modifier.fillMaxSize().offset { IntOffset(0, drop.roundToInt()) }.testTag("player").background(Brush.verticalGradient(listOf(pal.top, pal.middle, pal.bottom))).pointerInput(Unit) { detectTapGestures { } }.pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (drop > size.height * .16f) close(); drop = 0f }, onDragCancel = { drop = 0f }) { p, d -> drop = (drop + d).coerceAtLeast(0f); if (drop > 0) p.consume() } }.statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box(Modifier.width(98.dp)) { RoundBtn(Lu.ChevronDown, "Shrink player", 46.dp, iconSize = 25.dp, onClick = close) }
                Text(if (Player.total > 0) "${span(((Player.total - Player.position) / Player.speed).toLong())} left" else "", style = T.button, color = pal.text2)
                Row(Modifier.width(98.dp).height(46.dp).clip(Pill).background(pal.round)) { DownloadHalf(b, Modifier.weight(1f)); Box(Modifier.width(1.dp).height(46.dp).background(pal.line)); Box(Modifier.weight(1f), Alignment.Center) { MenuBtn(Lu.Ellipsis, "Player menu", listOf(block(Item("Add bookmark", Lu.BookmarkPlus) { Player.bookmark() }, if (app.perigee.data.Versions.of(b.id) != null) Item("Change version", Lu.Layers2) { Ask.version = b to false } else null, Item("Close player", Lu.X) { Player.close() }), block(Item("Up Next", Lu.ListMusic) { sheet = "queue" }, Item("Listening history", Lu.History) { sheet = "history" }, Item("Book page", Lu.Info) { close(); nav.open(bookScreen(b.id, b)) }), block(Item("Player settings", Lu.SlidersHorizontal) { sheet = "settings" }))) } }
            }
            if (wide) Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(.8f).fillMaxHeight().padding(12.dp), Alignment.Center) { Art(b) }; Column(Modifier.weight(1.2f), horizontalAlignment = Alignment.CenterHorizontally) { Titles(b); Progress(); Controls(); Bottom { sheet = it } } }
            else { Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) { Art(b) }; Titles(b); Progress(); Controls(); Bottom { sheet = it }; Spacer(Modifier.height(8.dp)) }
        }
        Messages()
    }
    CompositionLocalProvider(LocalPalette provides outer) { when (sheet) {
        "chapters" -> ChaptersSheet { sheet = null }; "speed" -> SpeedSheet { sheet = null }; "sleep" -> SleepSheet { sheet = null }; "bookmarks" -> BookmarksSheet(b) { sheet = null }
        "queue" -> QueueSheet { sheet = null }; "history" -> HistorySheet(b) { sheet = null }; "settings" -> PlayerSettings { sheet = null }
    } }
}

/** The cover in its own shape. */
@Composable
private fun Art(b: Book) = Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
    val nav = LocalNav.current; val text = b.files.firstOrNull { it.overlay }
    // The words as they are spoken: the same narration, at the same moment, in the book's own pages.
    if (text != null) Segmented(listOf(Seg("cover", "Cover"), Seg("text", "Text")), "cover", Modifier.width(210.dp)) { if (it == "text") { val share = if (Player.total > 0) Player.position.toDouble() / Player.total else 0.0; Player.pause(); nav.player = false; nav.open(ebookScreen(b, text, "%${share * 100}", share)) } }
    Box(Modifier.weight(1f)) { Stage(b) }
}

@Composable
private fun Stage(b: Book) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    var ratio by remember(b.id) { mutableFloatStateOf(if (b.square || b.hasAudio && !b.hasCover) 1f else 2f / 3f) }
    val r = ratio.coerceIn(.5f, 1.6f); val w = minOf(maxWidth * .84f, maxHeight * .94f * r, 400.dp * maxOf(r, .8f))
    Box(Modifier.width(w).height(w / r).clip(CardShape).background(pal.card)) { CoverArt(b, Modifier.fillMaxSize(), large = true) { ratio = it } }
}

@Composable
private fun Titles(b: Book) = Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(b.title, style = T.page.copy(fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center); if (b.narrators.isNotEmpty()) Text("Narrated by ${b.narrators.joinToString(", ")}", Modifier.padding(top = 5.dp), color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(Player.error ?: Player.current?.title.orEmpty(), Modifier.padding(top = 5.dp).testTag("player-chapter"), style = T.small, color = if (Player.error != null) pal.warn else pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Progress() {
    val whole = Prefs.barWholeBook.now(); val c = Player.current; val from = if (whole || c == null) 0L else c.start; val length = (if (whole || c == null) Player.total else c.length).coerceAtLeast(1)
    var drag by remember { mutableStateOf<Float?>(null) }; val at = drag?.let { (it * length).toLong() } ?: (Player.position - from).coerceIn(0, length); val v = at.toFloat() / length
    val ink = pal.accent; val back = pal.quietOn; val fromNow by rememberUpdatedState(from); val lengthNow by rememberUpdatedState(length)
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Canvas(Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = "Place in the ${if (whole) "book" else "chapter"}"; progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(v, 0f..1f); setProgress { Player.seek(fromNow + (it * lengthNow).toLong()); true } }
            .pointerInput(Unit) { detectTapGestures { Player.seek(fromNow + (it.x / size.width * lengthNow).toLong()) } }.pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { drag?.let { Player.seek(fromNow + (it * lengthNow).toLong()) }; drag = null }, onDragCancel = { drag = null }) { p, _ -> p.consume(); drag = (p.position.x / size.width).coerceIn(0f, 1f) } }) {
            val y = size.height / 2; val x = size.width * v
            drawLine(back, Offset(x, y), Offset(size.width, y), 4.dp.toPx(), StrokeCap.Round); drawLine(ink, Offset(0f, y), Offset(x, y), 4.dp.toPx(), StrokeCap.Round); drawCircle(ink, if (drag != null) 10.dp.toPx() else 7.dp.toPx(), Offset(x, y))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(clock(at), Modifier.testTag("player-time"), style = T.small, color = pal.text2); Text("-${clock(((length - at) / Player.speed).toLong())}", style = T.small, color = pal.text2) }
    }
}

@Composable
private fun Skip(seconds: Int, back: Boolean) = Box(Modifier.size(58.dp).clip(Pill).background(pal.round).clickable(onClickLabel = "${if (back) "Back" else "Forward"} $seconds seconds") { if (back) Player.back() else Player.forward() }, Alignment.Center) { Ic(if (back) Lu.RotateCcw else Lu.RotateCw, if (back) "Back $seconds seconds" else "Forward $seconds seconds", pal.text, 38.dp); Text("$seconds", style = T.tiny.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp)) }

@Composable
private fun Controls() = Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconBtn(Lu.SkipBack, "Previous chapter", size = 27.dp) { Player.previousChapter() }; Skip(Prefs.skipBack.now(), true)
        Box(Modifier.size(82.dp).clip(Pill).background(pal.accent).testTag("play-pause").clickable(onClickLabel = if (Player.playing) "Pause" else "Play") { Player.toggle() }, Alignment.Center) { if (Player.loading) Busy(34.dp, pal.onAccent) else Ic(if (Player.playing) Lu.Pause else Lu.Play, if (Player.playing) "Pause" else "Play", pal.onAccent, 38.dp) }
        Skip(Prefs.skipForward.now(), false); IconBtn(Lu.SkipForward, "Next chapter", Player.chapter < Player.chapters.lastIndex, size = 27.dp) { Player.nextChapter() }
    }
    if (Player.chapters.isNotEmpty()) Text("${Player.chapter + 1} of ${Player.chapters.size}", Modifier.padding(top = 6.dp), style = T.small, color = pal.text2)
}

@Composable
private fun Bottom(onOpen: (String) -> Unit) {
    val context = LocalContext.current; val sleeping = Player.sleep != null
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Box(Modifier.size(56.dp, 48.dp).clip(Pill).clickable(onClickLabel = "Speed") { onOpen("speed") }, Alignment.Center) { Text(speed(Player.speed), style = T.rowBold) }
        IconBtn(Lu.ListOrdered, "Chapters", Player.chapters.isNotEmpty()) { onOpen("chapters") }; IconBtn(Lu.Bookmark, "Bookmarks") { onOpen("bookmarks") }
        if (sleeping) Box(Modifier.height(48.dp).clip(Pill).background(pal.quietOn).clickable(onClickLabel = "Sleep timer") { onOpen("sleep") }.padding(horizontal = 14.dp), Alignment.Center) { Row(verticalAlignment = Alignment.CenterVertically) { Ic(Lu.Moon, "Sleep timer", pal.accent, 17.dp); Text("  " + clock(Player.sleepLeft), style = T.button) } } else IconBtn(Lu.Moon, "Sleep timer") { onOpen("sleep") }
        IconBtn(Lu.Speaker, "Sound output") { output(context) }
    }
}

/** Android has its own sheet for where sound goes. */
private fun output(context: android.content.Context) {
    val opened = runCatching { if (android.os.Build.VERSION.SDK_INT >= 34) android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher() else { context.sendBroadcast(android.content.Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui").putExtra("package_name", context.packageName)); android.os.Build.VERSION.SDK_INT >= 31 } }.getOrDefault(false)
    if (!opened) runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Toasts.show("Choose where sound goes in the phone's volume panel") }
}

@Composable
private fun DownloadHalf(b: Book, modifier: Modifier) {
    val d = Downloads.all.nowState()[b.id]; val may = Session.can("library_download")
    Box(modifier.fillMaxHeight(), Alignment.Center) { when { d == null -> IconBtn(Lu.ArrowDownToLine, "Download", may) { Downloads.add(listOf(b)) }; d.stored -> MenuBtn(Lu.CircleCheck, "Downloaded", listOf(block(Item("Remove download", Lu.Trash2, bytes(d.size), danger = true) { Downloads.remove(listOf(b.id)) })), Color(0xFF5CC46A)); d.state == "failed" -> IconBtn(Lu.RotateCw, "Try the download again") { Downloads.retry(b.id) }; else -> Box(Modifier.size(44.dp).clickable(onClickLabel = "Cancel download") { Downloads.remove(listOf(b.id)) }, Alignment.Center) { Ring(d.fraction, 26.dp) { Box(Modifier.size(8.dp).background(pal.accent, RoundedCornerShape(2.dp))) } } } }
}

/** What needs an answer: another device was further, or the next book starts in a moment. */
@Composable
private fun Messages() {
    Player.elsewhere?.let { at -> AppDialog({ Player.elsewhere = null }) { Text("Go on from another device?", style = T.rowBold); Text("This book was played to ${clock(at)} on another device. Here it is at ${clock(Player.position)}.", Modifier.padding(vertical = 12.dp), color = pal.text2); Row(Modifier.fillMaxWidth(), Arrangement.End) { TextBtn("Stay here", color = pal.text2) { Player.elsewhere = null }; TextBtn("Go to ${clock(at)}") { Player.elsewhere = null; Player.seek(at) } } } }
}

/** "Next in the series" with the seconds left and a Cancel button. Shown over any screen. */
@Composable
fun UpcomingCard(modifier: Modifier = Modifier) { val b = Player.upcoming ?: return; Row(modifier.fillMaxWidth().shadow(10.dp, CardShape).clip(CardShape).background(pal.card).border(1.dp, pal.line, CardShape).padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(b, 42.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text("Next in ${Player.upcomingIn} seconds", style = T.small, color = pal.accent); Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }; TextBtn("Cancel") { Player.cancelUpcoming() } } }

/** A small step back, where a slip does no harm. */
@Composable
fun MiniBack() { val n = Prefs.skipBack.now(); Box(Modifier.size(48.dp).clip(Pill).clickable(onClickLabel = "Back $n seconds") { Player.back() }.semantics(true) { contentDescription = "Back $n seconds" }, Alignment.Center) { Ic(Lu.RotateCcw, null, pal.text, 26.dp); Text("$n", style = T.tiny.copy(fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold), color = pal.text) } }

@Composable
fun MiniPlayer(modifier: Modifier = Modifier, open: () -> Unit) {
    if (Player.upcoming != null) { UpcomingCard(modifier); return }
    val b = Player.book ?: return; val c = coverColour(b); val fill = if (c == null) lerpColor(pal.card, pal.accent, .12f) else if (pal.dark) lerpColor(c.deep(true), Color.Black, .15f) else c.deep(false)
    Row(modifier.fillMaxWidth().swipeAway { Player.close() }.shadow(6.dp, CardShape).clip(CardShape).background(fill).testTag("mini-player").clickable(onClickLabel = "Open player", onClick = open).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(b, 42.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(b.title, style = T.rowBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(Player.line, style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        MiniBack(); if (Player.loading) Box(Modifier.size(48.dp), Alignment.Center) { Busy(24.dp) } else IconBtn(if (Player.playing) Lu.Pause else Lu.Play, if (Player.playing) "Pause" else "Play") { Player.toggle() }
    }
}

/** The small player as it stands in the side bar. */
@Composable
fun SidePlayer(open: () -> Unit) {
    val b = Player.book ?: return
    Row(Modifier.swipeAway { Player.close() }.testTag("mini-player").height(50.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(36.dp).fillMaxHeight().clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "Open player", onClick = open).semantics { contentDescription = b.title }, Alignment.Center) { Thumb(b, 34.dp) }
        Box(Modifier.width(40.dp).fillMaxHeight().clip(Pill).clickable(onClickLabel = if (Player.playing) "Pause" else "Play") { Player.toggle() }, Alignment.Center) { if (Player.loading) Busy(20.dp) else Ic(if (Player.playing) Lu.Pause else Lu.Play, if (Player.playing) "Pause" else "Play", size = 23.dp) }
    }
}

/** Pushed down far enough, a thing goes away. */
fun Modifier.swipeAway(away: () -> Unit): Modifier = composed {
    var by by remember { mutableFloatStateOf(0f) }; val gone by rememberUpdatedState(away); val scope = rememberCoroutineScope()
    offset { androidx.compose.ui.unit.IntOffset(0, by.toInt()) }.alpha((1f - by / 420f).coerceIn(.2f, 1f))
        .semantics { customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Close player") { gone(); true }) }
        .pointerInput(Unit) { fun end() { if (by > 44.dp.toPx()) { by = 0f; gone() } else scope.launch { androidx.compose.animation.core.animate(by, 0f) { v, _ -> by = v } } }; detectVerticalDragGestures(onDragEnd = ::end, onDragCancel = ::end) { c, d -> c.consume(); by = (by + d).coerceAtLeast(0f) } }
}

// Sheets

@Composable
private fun ChaptersSheet(onClose: () -> Unit) = Sheet(onClose, "Chapters", tall = true, scroll = false) { close ->
    var q by remember { mutableStateOf("") }; val now = Player.chapter; val list = rememberLazyListState(); LaunchedEffect(Unit) { if (now > 3) list.scrollToItem(now - 2) }
    SearchBox(q, { q = it }, "Search chapters", outlined = true)
    LazyColumn(Modifier.weight(1f), list, PaddingValues(vertical = 12.dp)) { itemsIndexed(Player.chapters) { i, c -> if (q.isBlank() || c.title.contains(q, true)) { val on = i == now; Column(Modifier.clickable { Player.seek(c.start); Player.resume(); close() }) { Row(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { if (on) { Waves(Player.playing); Spacer(Modifier.width(12.dp)) }; Text(c.title, Modifier.weight(1f), style = T.row, color = if (on) pal.accent else pal.text); Text(clock(c.length), color = pal.text2) }; if (on) Bar(((Player.position - c.start).toFloat() / c.length.coerceAtLeast(1)).coerceIn(0f, 1f), height = 3.dp) else Line(0.dp) } } } }
}

/** Four bars that move while something plays. */
@Composable
fun Waves(on: Boolean, color: Color = pal.accent) { val t = if (on) rememberInfiniteTransition(label = "bars").animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(900, easing = LinearEasing)), label = "bars").value else 1f; Canvas(Modifier.size(20.dp)) { repeat(4) { i -> val h = size.height * (.35f + .3f * (1 + sin(t + i * 1.7f)) / 2 * 1.6f).coerceIn(.2f, 1f); drawLine(color, Offset(size.width * (i + .5f) / 4, (size.height - h) / 2), Offset(size.width * (i + .5f) / 4, (size.height + h) / 2), 2.6.dp.toPx(), StrokeCap.Round) } } }

@Composable
private fun SpeedSheet(onClose: () -> Unit) = Sheet(onClose, "Playback speed") { val v = Player.speed; fun to(x: Float) = Player.changeSpeed(Math.round(x * 20) / 20f)
    Stepper(speed(v), big = true, canDown = v > .5f, canUp = v < 4f, onDown = { to(v - .05f) }, onUp = { to(v + .05f) }); Gap(16.dp)
    Presets(listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 2.75f, 3f, 3.5f, 4f).map { it to trim(it.toDouble()) }, v, 4) { to(it) }
}

@Composable
private fun SleepSheet(onClose: () -> Unit) {
    var page by remember { mutableStateOf("main") }
    fun at(place: Long): String { val left = Player.timeUntil(place); return "Pauses at ${millisTime(System.currentTimeMillis() + left)}, in ${span(left)}" }
    Sheet(onClose, when (page) { "custom" -> "Custom timer"; "choose" -> "Choose chapter"; else -> "Sleep timer" }, left = if (page == "main") null else ({ IconBtn(Lu.ArrowLeft, "Back") { page = "main" } }), tall = page == "choose", scroll = page != "choose") { close ->
        when (page) {
            "main" -> {
                if (Player.sleep != null) { Body { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Text(clock(Player.sleepLeft), style = T.figure.copy(fontSize = 34.sp, lineHeight = 42.sp)); Text((Player.sleep as? Sleep.Place)?.let { "Until the end of a chapter" } ?: "left", color = pal.text2); Gap(); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietBtn(if (Player.sleep is Sleep.Place) "One more chapter" else "Add 15 minutes", Modifier.weight(1f)) { Player.sleepMore() }; OutlineBtn("Turn off", Modifier.weight(1f)) { Player.sleepOff() } } } } }
                SectionTitle("Duration"); Rows { listOf(15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour").forEach { (n, t) -> CardRow(t, onClick = { Player.sleepIn(n); close() }); Line() }; LinkRow("Custom", value = span(Prefs.sleepCustom.now() * 60_000L)) { page = "custom" } }
                if (Player.chapters.isNotEmpty()) { SectionTitle("Chapters"); Rows { for (n in 1..3) Player.chapters.getOrNull(Player.chapter + n - 1)?.let { c -> CardRow(if (n == 1) "End of chapter" else "End of $n chapters", at(c.end), onClick = { Player.sleepAtChapterEnd(n); close() }); Line() }; LinkRow("Choose chapter") { page = "choose" } } }
            }
            "custom" -> { val v = Prefs.sleepCustom.now(); Text(span(v * 60_000L).ifEmpty { "0 min" }, Modifier.fillMaxWidth().padding(16.dp), style = T.figure.copy(fontSize = 38.sp, lineHeight = 46.sp), textAlign = TextAlign.Center); SliderRow("Hours", (v / 60).toFloat(), 0f..11f, "${v / 60}", 1f) { Prefs.sleepCustom.value = it.roundToInt() * 60 + v % 60 }; SliderRow("Minutes", (v % 60).toFloat(), 0f..59f, "${v % 60}", 1f) { Prefs.sleepCustom.value = v / 60 * 60 + it.roundToInt() }; Gap(18.dp); PrimaryBtn("Start timer", Modifier.fillMaxWidth(), Lu.Moon, enabled = v > 0) { Player.sleepIn(v); close() } }
            else -> LazyColumn { itemsIndexed(Player.chapters) { i, c -> if (i >= Player.chapter) Rows { CardRow(c.title, at(c.end), onClick = { Player.sleepAt(c.end, i - Player.chapter + 1); close() }); Line() } } }
        }
    }
}

@Composable
private fun BookmarksSheet(b: Book, onClose: () -> Unit) {
    var list by remember { mutableStateOf<List<Bookmark>?>(null) }; var turn by remember { mutableIntStateOf(0) }; var edit by remember { mutableStateOf<Pair<Bookmark, Boolean>?>(null) }
    LaunchedEffect(turn) { list = runCatching { Marks.bookmarks(b.id, true).sortedBy { it.seconds } }.getOrDefault(list ?: emptyList()) }
    LaunchedEffect(Unit) { Bus.events.collect { if (it == Event.Marks) turn++ } }
    Sheet(onClose, "Bookmarks", tall = true, left = { IconBtn(Lu.Plus, "Bookmark this moment", tint = pal.accent) { Player.bookmark(); turn++ } }) { close ->
        val l = list; if (l == null) Loading() else if (l.isEmpty()) Empty(Lu.Bookmark, "No bookmarks", "Tap + to save your current spot.")
        l.orEmpty().forEach { m -> Rows { CardRow(m.title, listOfNotNull(m.seconds?.let { clock((it * 1000).toLong()) }, m.note).joinToString(" · "), Lu.Bookmark, onClick = { m.seconds?.let { Player.seek((it * 1000).toLong()) }; close() }) { RoundMenuBtn("Bookmark actions", listOf(block(Item("Rename", Lu.Pencil) { edit = m to false }, Item(if (m.note == null) "Add note" else "Edit note", Lu.NotebookPen) { edit = m to true }), block(Item("Delete", Lu.Trash2, danger = true) { list = l!! - m; Marks.deleteBookmark(b.id, m.id, true) }))) }; Line() } }
    }
    edit?.let { (m, note) -> AskText(if (note) "Note" else "Rename bookmark", if (note) m.note.orEmpty() else m.title, if (note) "Add a note" else "Name", onClose = { edit = null }, long = note) { t -> if (note) Marks.editBookmark(b.id, m.id, null, t, true) else Marks.editBookmark(b.id, m.id, t, null, true); list = list?.map { if (it.id == m.id) (if (note) it.copy(note = t) else it.copy(title = t)) else it } } }
}

@Composable
private fun QueueSheet(onClose: () -> Unit) {
    val items = Queue.items.nowState(); val nav = LocalNav.current
    Sheet(onClose, "Up Next", left = if (items.isNotEmpty()) ({ TextBtn("Clear", color = pal.danger) { Queue.set(emptyList()) } }) else null, tall = items.size > 3) { close ->
        SectionTitle("Queue") { if (items.isNotEmpty()) CountText(count(items.size, "book")) }
        if (items.isEmpty()) Body { Text("Nothing queued. Add an audiobook from its menu.", color = pal.text2) }
        else Rows { Reorder(items, { it.id }, { Queue.set(it) }) { q, handle -> Row(Modifier.fillMaxWidth().clickable { close(); nav.open(bookScreen(q.id, null)) }.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) { Thumb(Book.light(q.id, q.title, listOf(q.author), q.version), 46.dp); Column(Modifier.weight(1f).padding(horizontal = 13.dp)) { Text(q.title, style = T.rowBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(q.author, style = T.small, color = pal.text2, maxLines = 1) }; IconBtn(Lu.X, "Remove ${q.title}", tint = pal.text2, size = 18.dp) { Queue.remove(q.id) }; handle() } } }
        SectionTitle("Series"); Rows { ToggleRow("Continue the series", Prefs.continueSeries.now(), "When nothing is queued") { Prefs.continueSeries.value = it } }
    }
}

private data class Moment(val kind: String, val at: Long, val position: Long, val chapter: String?)

@Composable
private fun HistorySheet(b: Book, onClose: () -> Unit) {
    var sessions by remember { mutableStateOf<List<J>?>(null) }; var moments by remember { mutableStateOf<List<Moment>>(emptyList()) }; var open by remember { mutableStateOf(true) }; var problem by remember { mutableStateOf<String?>(null) }; var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(turn) { problem = null; try { sessions = loadSessions(b.id) } catch (e: Exception) { problem = e.say(); sessions = sessions ?: emptyList() } }
    LaunchedEffect(Player.playing, turn) { delay(250); moments = withContext(Dispatchers.IO) { Db.it.readableDatabase.rows("SELECT * FROM moments WHERE book = ${b.id} ORDER BY at DESC LIMIT 60") { Moment(str("kind")!!, lng("at"), lng("position"), str("chapter")) } } }
    Sheet(onClose, "Listening history", tall = true) { close ->
        val s = sessions; if (s == null) { Loading(); return@Sheet }
        problem?.let { Notice(it, Lu.CloudOff, action = "Try again", onAction = { turn++ }); Gap() }
        val live = Player.liveSession?.let { (_, start) -> val total = Player.total.coerceAtLeast(1); LiveSitting(start, Player.liveSeconds, Player.liveFrom, Player.position * 100.0 / total, Player.current?.title.orEmpty(), true) }
        TimelineContent(s.filter { it.str("sessionType") == "listen" && it.s("startedAt")?.let { i -> instant(i)?.toEpochMilli()?.div(1000) } != live?.startedAt?.div(1000) }, live, Player.position * 100.0 / Player.total.coerceAtLeast(1), { p -> Player.seek((p / 100 * Player.total).toLong()); close() }) {
            if (moments.isNotEmpty()) { Gap(14.dp); Rows { Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Plays and pauses", style = T.rowBold); Ic(if (open) Lu.ChevronUp else Lu.ChevronDown, if (open) "Fold" else "Unfold", pal.text2, 18.dp) }
                if (open) moments.take(25).forEach { m -> Line(); Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("${m.kind.replaceFirstChar(Char::uppercase)} ${millisTime(m.at)}", style = T.button); Text("${clock(m.position)} ${m.chapter.orEmpty()}", style = T.small, color = pal.text2, maxLines = 1) }; TextBtn("Go back", icon = Lu.Undo2) { Player.seek(m.position); close() } } } } }
        }
    }
}

private val SKIPS = listOf(5, 10, 15, 20, 30, 45, 60, 90).map { it to "$it seconds" }

@Composable
fun PlayerSettings(onClose: () -> Unit) = Sheet(onClose, "Player settings", tall = true) {
    SectionTitle("Listening"); Rows { ToggleRow("Smart resume", Prefs.smartResume.now(), "Goes back a little after a long pause") { Prefs.smartResume.value = it }; Line(); ToggleRow("Remember speed per book", Prefs.speedPerBook.now()) { Prefs.speedPerBook.value = it } }
    SectionTitle("Up Next"); Rows { ToggleRow("Continue the series", Prefs.continueSeries.now(), "When nothing is queued") { Prefs.continueSeries.value = it } }
    SectionTitle("Progress bar"); Segmented(listOf(Seg(false, "Chapter"), Seg(true, "Whole book")), Prefs.barWholeBook.now()) { Prefs.barWholeBook.value = it; Player.face.changed() }
    SectionTitle("Sleep timer"); Rows { ToggleRow("Shake to extend", Prefs.shakeExtend.now(), "By 15 minutes or one chapter") { Prefs.shakeExtend.value = it }; Line(); DropdownRow("Rewind when it stops", listOf(0 to "Off", 30 to "30 seconds", 60 to "1 minute", 120 to "2 minutes", 300 to "5 minutes"), Prefs.sleepRewind.now()) { Prefs.sleepRewind.value = it } }
    SectionTitle("Voice boost"); Segmented(listOf(Seg("off", "Off"), Seg("balanced", "Balanced"), Seg("strong", "Strong")), Prefs.voiceBoost.now()) { Prefs.voiceBoost.value = it; Player.applyBoost() }
    SectionTitle("Skip buttons"); Rows { DropdownRow("Back", SKIPS, Prefs.skipBack.now()) { Prefs.skipBack.value = it }; Line(); DropdownRow("Forward", SKIPS, Prefs.skipForward.now()) { Prefs.skipForward.value = it } }
    SectionTitle("Previous and next on headphones and in the car"); Segmented(listOf(Seg(false, "Skip"), Seg(true, "Change chapter")), Prefs.headsetChapters.now()) { Prefs.headsetChapters.value = it }
}
