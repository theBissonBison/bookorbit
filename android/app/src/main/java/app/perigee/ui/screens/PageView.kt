package app.perigee.ui.screens

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import app.perigee.ui.kit.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.perigee.reader.PageStore
import app.perigee.reader.PdfMatch
import app.perigee.ui.kit.*
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How pages are laid out. [fit] is width, page, height, actual, auto or custom. */
data class PageLayout(val style: String, val fit: String, val scale: Float = 1f, val spread: String = "none", val rtl: Boolean = false, val turned: Int = 0, val crop: String = "none", val gap: Int = 8, val filter: ColorFilter? = null, val slide: Boolean = true, val back: Color = Color.Black)

private val SEPIA = ColorMatrix(floatArrayOf(.27f, .52f, .1f, 0f, 16f, .25f, .5f, .1f, 0f, 12f, .22f, .45f, .09f, 0f, 8f, 0f, 0f, 0f, 1f, 0f))
fun lookFilter(id: String): ColorFilter? = when (id) {
    "sepia" -> ColorFilter.colorMatrix(SEPIA)
    // Soft white on near black, so pages do not glow in the dark.
    "dark" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-.8f, 0f, 0f, 0f, 224f, 0f, -.8f, 0f, 0f, 224f, 0f, 0f, -.8f, 0f, 224f, 0f, 0f, 0f, 1f, 0f)))
    "grayscale" -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    "invert" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))
    else -> null
}

/** Which pages stand side by side. */
fun spreads(count: Int, kind: String, wide: Boolean): List<List<Int>> = when {
    kind == "none" || kind == "auto" && !wide -> List(count) { listOf(it) }
    kind == "odd" -> (0 until count).chunked(2)
    else -> listOf(listOf(0)) + (1 until count).chunked(2)
}.filter { it.isNotEmpty() && it[0] < count }

/** Moves the open pages from outside: taps, keys, the scrubber and search. */
class PageMover(first: Int) {
    var page by mutableIntStateOf(first)
    /** Set when the user moved, so saving a place does not echo a jump made by the app. */
    var moved by mutableIntStateOf(0)
    internal var wanted by mutableStateOf<Pair<Int, Boolean>?>(null)
    var zoomed by mutableStateOf(false)
    /** What 100% means now, for the Zoom stepper. */
    var percent by mutableFloatStateOf(1f)
    internal var step: ((Boolean) -> Boolean)? = null
    fun go(to: Int, slide: Boolean = false) { wanted = to to slide }
    /** False when there is nowhere to go, such as past the last page. */
    fun turn(forward: Boolean): Boolean = step?.invoke(forward) ?: false
    internal var scroll: (suspend (Float) -> Unit)? = null
}

@Composable
fun PagesView(store: PageStore, l: PageLayout, mover: PageMover, marks: Map<Int, List<PdfMatch>> = emptyMap(), current: PdfMatch? = null, modifier: Modifier = Modifier, onTap: (Float, Float) -> Unit, onPastEnd: () -> Unit = {}) = BoxWithConstraints(modifier.fillMaxSize().background(l.back)) {
    val w = constraints.maxWidth; val h = constraints.maxHeight; val wide = w > h
    val groups = remember(store.source.count, l.spread, wide) { spreads(store.source.count, l.spread, wide) }
    if (l.style == "paged") Paged(store, l, mover, groups, w, h, marks, current, onTap, onPastEnd) else Strip(store, l, mover, groups, w, h, marks, current, onTap)
}

@Composable
private fun crop(store: PageStore, page: Int, kind: String): RectF? {
    var c by remember(store, page, kind) { mutableStateOf<RectF?>(null) }
    if (kind != "none") LaunchedEffect(store, page, kind) { try { c = if (kind == "border") store.border(page) else store.margins(page) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    return c
}

/** One page at a size in pixels. It is drawn again, sharper, a moment after zooming stops. */
@Composable
private fun PageImage(store: PageStore, page: Int, w: Int, h: Int, l: PageLayout, box: RectF?, marks: List<PdfMatch>, current: PdfMatch?, sharp: (() -> androidx.compose.ui.geometry.Rect?)? = null) {
    val d = LocalDensity.current
    var picture by remember(store, page, l.turned, box) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(store, page) { mutableStateOf(false) }; var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(store, page, l.turned, box, w, turn) { if (picture != null) delay(220); try { failed = false; picture = store.page(page, w.coerceIn(160, 2200), l.turned, box) } catch (e: CancellationException) { throw e } catch (_: OutOfMemoryError) { store.clear() } catch (_: Exception) { if (picture == null) failed = true } }
    // Zoomed in far, only the part on screen is drawn again in full detail.
    var part by remember(page, w, l.turned, box) { mutableStateOf<Pair<Bitmap, androidx.compose.ui.geometry.Rect>?>(null) }
    if (sharp != null && w > 2300 && l.turned == 0) LaunchedEffect(page, w, box) { snapshotFlow { sharp() }.collect { r -> part = null; delay(260); if (r != null && r.width > 1 && r.height > 1) try { val c = box ?: RectF(0f, 0f, 1f, 1f); val fw = (w / c.width()).roundToInt(); val fh = (h / c.height()).roundToInt(); store.source.part(page, fw, fh, (c.left * fw + r.left).roundToInt(), (c.top * fh + r.top).roundToInt(), r.width.roundToInt(), r.height.roundToInt())?.let { part = it to r } } catch (e: CancellationException) { throw e } catch (_: Throwable) { } } }
    Box(Modifier.size(with(d) { w.toDp() }, with(d) { h.toDp() }).semantics { contentDescription = "Page ${page + 1}" }.drawWithContent {
        drawContent()
        if (marks.isNotEmpty() && l.turned == 0) { val c = box ?: RectF(0f, 0f, 1f, 1f); for (m in marks) for (b in m.boxes) { val x = (b.left - c.left) / c.width() * size.width; val y = (b.top - c.top) / c.height() * size.height; val s = Size(b.width() / c.width() * size.width, b.height() / c.height() * size.height); drawRect(if (m === current) Color(0x99FB923C) else Color(0x66FACC15), Offset(x - 2, y - 2), Size(s.width + 4, s.height + 4)) } }
    }, Alignment.Center) {
        val p = picture
        if (p != null) Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = l.filter)
        else if (failed) androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("This page could not be loaded.", color = pal.text2); TextBtn("Try again") { turn++ } } else Blob(38.dp)
        part?.let { (b, r) -> Image(b.asImageBitmap(), null, Modifier.align(Alignment.TopStart).offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }.size(with(d) { r.width.toDp() }, with(d) { r.height.toDp() }), contentScale = ContentScale.FillBounds, colorFilter = l.filter) }
    }
}

/** How large one group of pages is when it fits as asked. */
private fun fitted(l: PageLayout, ratio: Float, w: Int, h: Int, natural: Float): Float = when (l.fit) {
    "fit-width" -> w.toFloat(); "fit-height" -> h * ratio; "actual" -> natural; "custom" -> w * l.scale; "auto" -> if (w > h) minOf(w.toFloat(), h * ratio * 1.6f) else w.toFloat(); else -> minOf(w.toFloat(), h * ratio)
}

@Composable
private fun Paged(store: PageStore, l: PageLayout, mover: PageMover, groups: List<List<Int>>, w: Int, h: Int, marks: Map<Int, List<PdfMatch>>, current: PdfMatch?, onTap: (Float, Float) -> Unit, onPastEnd: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pager = remember(groups) { PagerState(groups.indexOfFirst { mover.page in it }.coerceAtLeast(0)) { groups.size } }
    var held by remember { mutableStateOf(false) }
    val slide by rememberUpdatedState(l.slide)
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { g -> val p = groups[g].first(); if (mover.page !in groups[g]) { mover.page = p; mover.moved++ } } }
    LaunchedEffect(mover.wanted) { mover.wanted?.let { (to, s) -> val g = groups.indexOfFirst { to in it }; if (g >= 0) { if (s && slide) pager.animateScrollToPage(g) else pager.scrollToPage(g) }; mover.page = to.coerceIn(0, store.source.count - 1); mover.wanted = null } }
    val end by rememberUpdatedState(onPastEnd)
    mover.step = { f -> val to = pager.targetPage + if (f) 1 else -1; if (to in groups.indices) { mover.moved++; scope.launch { if (slide) pager.animateScrollToPage(to) else pager.scrollToPage(to) }; true } else { if (f) end(); false } }
    HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, reverseLayout = l.rtl, userScrollEnabled = !held && l.slide, key = { groups[it].first() }) { g ->
        val pages = groups[g]
        val boxes = pages.map { crop(store, it, l.crop) }
        val ratios = pages.mapIndexed { i, p -> store.ratio(p, l.turned, boxes[i]) }
        val ratio = ratios.sum()
        val natural = with(LocalDensity.current) { (store.source as? app.perigee.reader.PdfSource)?.let { s -> pages.sumOf { s.doc.sizes[it].first } * 2.2f * density / 3f } ?: (ratio * h * 1.35f) }
        val base = fitted(l, ratio, w, h, natural)
        var zoom by remember(g, l.fit, l.scale, l.turned) { mutableFloatStateOf(1f) }
        var at by remember(g, l.fit, l.scale, l.turned, base) { mutableStateOf(Offset.Zero) }
        val cw = base * zoom; val ch = cw / ratio
        fun hold(o: Offset, cw: Float = base * zoom, ch: Float = cw / ratio): Offset = Offset(if (cw <= w) (w - cw) / 2 else o.x.coerceIn(w - cw, 0f), if (ch <= h) (h - ch) / 2 else o.y.coerceIn(h - ch, 0f))
        LaunchedEffect(base, ratio) { at = hold(if (l.rtl && base > w) Offset(w - base, 0f) else at) }
        if (g == pager.currentPage) { LaunchedEffect(zoom, base) { mover.zoomed = zoom > 1.02f; mover.percent = base * zoom / w }; LaunchedEffect(current) { if (current != null && current.page in pages && zoom < 1.02f && l.fit == "fit-page") zoom = 1f } }
        val place = hold(at, cw, ch)
        Box(Modifier.fillMaxSize().clipToBounds().pointerInput(g, base, ratio) {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false); var mine = false; var decided = false; var sum = Offset.Zero
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial); val n = e.changes.count { it.pressed }
                    val tw = base * zoom; val th = tw / ratio
                    if (n >= 2) { mine = true; decided = true }
                    if (!decided) { sum += e.calculatePan(); if (sum.getDistance() > viewConfiguration.touchSlop) { decided = true; val now = hold(at, tw, th); val across = abs(sum.x) > abs(sum.y); mine = if (across) tw > w + 1 && !(sum.x > 0 && now.x >= -1f || sum.x < 0 && now.x <= w - tw + 1f) else th > h + 1 } }
                    if (mine) {
                        held = true
                        val z = if (n >= 2) e.calculateZoom() else 1f; val c = e.calculateCentroid(); val to = (zoom * z).coerceIn(if (base < w * .5f) .5f else 1f, 6f); val k = to / zoom
                        val now = hold(at, tw, th); zoom = to
                        at = hold(if (c == Offset.Unspecified) now + e.calculatePan() else (now - c) * k + c + e.calculatePan(), base * to, base * to / ratio)
                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (e.changes.any { it.pressed })
                held = false
                // Without movement between pages, a swipe still turns them.
                if (!mine && !slide && decided && abs(sum.x) > viewConfiguration.touchSlop * 2 && abs(sum.x) > abs(sum.y)) mover.turn((sum.x < 0) != l.rtl)
                else if (!mine && decided && sum.x < 0 != l.rtl && abs(sum.x) > abs(sum.y) * 2 && g == groups.lastIndex) end()
            }
        }.pointerInput(g, base, ratio) { detectTapGestures(onDoubleTap = { p -> val now = hold(at); val to = if (zoom > 1.05f) 1f else 2.5f; val k = to / zoom; at = hold((now - p) * k + p, base * to, base * to / ratio); zoom = to }) { p -> onTap(p.x / w, p.y / h) } }) {
            Row(Modifier.offset { IntOffset(place.x.roundToInt(), place.y.roundToInt()) }.requiredSize(with(LocalDensity.current) { cw.toDp() }, with(LocalDensity.current) { ch.toDp() }).let { it }) {
                (if (l.rtl) pages.indices.reversed() else pages.indices).forEach { i -> val pw = (cw * ratios[i] / ratio).roundToInt(); val before = (if (l.rtl) pages.indices.filter { it > i } else pages.indices.filter { it < i }).sumOf { (cw * ratios[it] / ratio).toDouble() }.toFloat()
                    PageImage(store, pages[i], pw, ch.roundToInt(), l, boxes[i], marks[pages[i]].orEmpty(), current) { val o = hold(at); androidx.compose.ui.geometry.Rect((-(o.x + before)).coerceIn(0f, pw.toFloat()), (-o.y).coerceIn(0f, ch), (w - o.x - before).coerceIn(0f, pw.toFloat()), (h - o.y).coerceIn(0f, ch)).takeIf { it.width > 0 && it.height > 0 } } }
            }
        }
    }
}

@Composable
private fun Strip(store: PageStore, l: PageLayout, mover: PageMover, groups: List<List<Int>>, w: Int, h: Int, marks: Map<Int, List<PdfMatch>>, current: PdfMatch?, onTap: (Float, Float) -> Unit) {
    val scope = rememberCoroutineScope(); val d = LocalDensity.current; val across = l.style == "horizontal"
    val list = remember(groups, across) { LazyListState(groups.indexOfFirst { mover.page in it }.coerceAtLeast(0)) }
    var zoom by remember(l.fit, l.scale, across) { mutableFloatStateOf(1f) }; var side by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(list) { snapshotFlow { list.layoutInfo.let { i -> val mid = (i.viewportStartOffset + i.viewportEndOffset) / 2; if (!list.canScrollForward && i.totalItemsCount > 0) i.totalItemsCount - 1 else i.visibleItemsInfo.firstOrNull { it.offset <= mid && it.offset + it.size >= mid }?.index } }.collect { g -> if (g != null && mover.wanted == null) groups.getOrNull(g)?.let { if (mover.page !in it) { mover.page = it.first(); mover.moved++ } } } }
    LaunchedEffect(mover.wanted) { mover.wanted?.let { (to, _) -> val g = groups.indexOfFirst { to in it }; if (g >= 0) list.scrollToItem(g); mover.page = to.coerceIn(0, store.source.count - 1); mover.wanted = null } }
    mover.step = { f -> val room = (if (across) w else h) * .86f; if (if (f) list.canScrollForward else list.canScrollBackward) { scope.launch { if (l.slide) list.animateScrollBy(if (f) room else -room) else list.scroll { scrollBy(if (f) room else -room) } }; true } else false }
    mover.scroll = { px -> list.scroll { scrollBy(px) } }
    LaunchedEffect(zoom, l.fit) { mover.zoomed = zoom > 1.02f }
    val gesture = Modifier.pointerInput(across) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.changes.count { it.pressed } >= 2) { val z = e.calculateZoom(); val c = e.calculateCentroid(); val to = (zoom * z).coerceIn(.5f, 5f); val k = to / zoom; val pan = e.calculatePan(); zoom = to
                if (across) { side = side * k + pan.y + (h / 2 - c.y) * (k - 1); scope.launch { list.scrollBy(((list.firstVisibleItemScrollOffset + c.x) * (k - 1)) - pan.x) } } else { side = side * k + pan.x + (w / 2 - c.x) * (k - 1); scope.launch { list.scrollBy(((list.firstVisibleItemScrollOffset + c.y) * (k - 1)) - pan.y) } }
                e.changes.forEach { it.consume() } }
                else if (zoom > 1.02f) side += if (across) e.calculatePan().y else e.calculatePan().x } while (e.changes.any { it.pressed })
        }
    }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1.05f) 1f else 2f; side = 0f }) { p -> onTap(p.x / w, p.y / h) } }
    val cell: @Composable (List<Int>) -> Unit = { pages ->
        val boxes = pages.map { crop(store, it, l.crop) }; val ratios = pages.mapIndexed { i, p -> store.ratio(p, l.turned, boxes[i]) }; val ratio = ratios.sum()
        val base = if (across) { if (l.fit == "fit-width") minOf(w.toFloat(), w.toFloat()) else if (l.fit == "custom") w * l.scale else minOf(h * ratio, if (l.fit == "auto") w * 1.2f else w.toFloat()) } else when (l.fit) { "fit-page", "fit-height" -> minOf(w.toFloat(), h * ratio); "custom" -> w * l.scale; else -> w.toFloat() }
        val cw = base * zoom; val ch = cw / ratio
        LaunchedEffect(cw) { mover.percent = cw / w }
        val spare = if (across) ch - h else cw - w; val shift = if (spare > 0) side.coerceIn(-spare / 2, spare / 2).also { if (it != side) side = it } else 0f
        Box((if (across) Modifier.width(with(d) { cw.toDp() }).fillMaxHeight() else Modifier.fillMaxWidth().size(with(d) { w.toDp() }, with(d) { ch.toDp() })), Alignment.Center) { Row(Modifier.requiredSize(with(d) { cw.toDp() }, with(d) { ch.toDp() }).offset { if (across) IntOffset(0, shift.roundToInt()) else IntOffset(shift.roundToInt(), 0) }) { (if (l.rtl) pages.indices.reversed() else pages.indices).forEach { i -> PageImage(store, pages[i], (cw * ratios[i] / ratio).roundToInt(), ch.roundToInt(), l, boxes[i], marks[pages[i]].orEmpty(), current) } } }
    }
    val gap = with(d) { (l.gap).dp }
    if (across) LazyRow(Modifier.fillMaxSize().then(gesture), list, reverseLayout = l.rtl, horizontalArrangement = Arrangement.spacedBy(gap)) { items(groups, { it.first() }) { cell(it) } }
    else LazyColumn(Modifier.fillMaxSize().then(gesture), list, verticalArrangement = Arrangement.spacedBy(gap)) { items(groups, { it.first() }) { cell(it) } }
}
private suspend fun LazyListState.animateScrollBy(px: Float) { scroll { var last = 0f; androidx.compose.animation.core.animate(0f, px, animationSpec = androidx.compose.animation.core.tween(320)) { v, _ -> scrollBy(v - last); last = v } } }
private suspend fun LazyListState.scrollBy(px: Float) { scroll { scrollBy(px) } }
