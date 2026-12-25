package app.perigee.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.perigee.core.Event
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.count
import app.perigee.core.il
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.obj
import app.perigee.core.objOrEmpty
import app.perigee.core.objects
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.str
import app.perigee.core.toJson
import app.perigee.core.with
import app.perigee.data.Account
import app.perigee.data.Books
import app.perigee.net.Api
import app.perigee.net.Session
import app.perigee.ui.Entry
import app.perigee.ui.Loader
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Screen
import app.perigee.ui.kit.*
import app.perigee.ui.shelfIcon
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/** Rows that can be dragged by their handle. Heights may differ. */
@Composable
fun <T> Reorder(items: List<T>, id: (T) -> Any, onMove: (List<T>) -> Unit, row: @Composable (item: T, handle: @Composable () -> Unit) -> Unit) {
    val now by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    var held by remember { mutableStateOf<Any?>(null) }
    var by by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Any, Int>() }
    val haptic = LocalHapticFeedback.current
    fun shift(k: Any, to: Int) { val i = now.indexOfFirst { id(it) == k }; val j = i + to; if (i >= 0 && j in now.indices) move(now.toMutableList().apply { add(j, removeAt(i)) }) }
    Column {
        items.forEach { item ->
            val k = id(item)
            key(k) {
                Box(Modifier.zIndex(if (held == k) 1f else 0f).offset { IntOffset(0, if (held == k) by.roundToInt() else 0) }.onSizeChanged { heights[k] = it.height }.then(if (held == k) Modifier.background(pal.selectedRow, RoundedCornerShape(12.dp)) else Modifier)) {
                    row(item) {
                        Box(
                            Modifier.size(44.dp, 48.dp).semantics { contentDescription = "Drag to reorder"; customActions = listOf(CustomAccessibilityAction("Move up") { shift(k, -1); true }, CustomAccessibilityAction("Move down") { shift(k, 1); true }) }
                                .pointerInput(k) {
                                    detectDragGestures(onDragStart = { held = k; by = 0f; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }, onDragEnd = { held = null; by = 0f }, onDragCancel = { held = null; by = 0f }) { p, d ->
                                        p.consume(); by += d.y
                                        val i = now.indexOfFirst { id(it) == k }
                                        val next = now.getOrNull(i + 1)?.let { heights[id(it)] } ?: 0; val before = now.getOrNull(i - 1)?.let { heights[id(it)] } ?: 0
                                        if (next > 0 && by > next * .6f) { shift(k, 1); by -= next } else if (before > 0 && by < -before * .6f) { shift(k, -1); by += before }
                                    }
                                },
                            Alignment.Center,
                        ) { Ic(Lu.GripVertical, null, pal.text2, 20.dp) }
                    }
                }
            }
        }
    }
}

fun homeSettingsScreen(): Screen = Screen("home-settings") { e -> HomeSettings(e) }

@Composable
private fun HomeSettings(e: Entry) {
    val nav = LocalNav.current
    var part by e.hold("part") { mutableStateOf("on") }
    val home = e.hold("home") { Loader(e.scope) { loadHome() } }
    val libs = e.hold("libs") { Loader(e.scope) { Books.libraries() } }
    val shelves = e.hold("shelves") { Loader(e.scope, { it is Event.Shelves || it == Event.Resume }) { Books.collections().map { it.with("type" to "collection") } + Api.get("/smart-scopes").objects().map { it.with("type" to "scope") } } }
    Page("Home screen", { nav.back() }) {
        item { Segmented(listOf(Seg("on", "On Home"), Seg("styles", "Styles")), part, Modifier.padding(bottom = 4.dp)) { part = it } }
        if (part == "on") item { OnHome(home.data, libs.data.orEmpty(), shelves.data.orEmpty()) } else item { Styles() }
    }
}

@Composable
private fun OnHome(home: HomeData?, libs: List<J>, shelves: List<J>) {
    val scope = rememberCoroutineScope()
    val off = Prefs.homeOff.now().mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
    Prefs.homeOrder.now()
    val pins = Prefs.homePinned.now().filterIsInstance<J>()
    val config = Session.user.nowState().obj("settings").obj("dashboardConfig")
    var chosen by remember(config) { mutableStateOf(config.il("libraryIds").toSet()) }
    var pick by remember(config) { mutableStateOf(chosen.isNotEmpty()) }
    fun save(ids: Set<Int>) {
        chosen = ids
        scope.launch { try { Account.save(jo("dashboardConfig" to config.with("libraryIds" to ids.toList()))); app.perigee.core.Bus.send(Event.Books(null)) } catch (e: Exception) { Toasts.show(e.say()) } }
    }
    Column(Modifier.fillMaxWidth()) {
        GroupLabel("Home's libraries")
        Card {
            ToggleRow("All libraries", !pick) { all -> pick = !all; if (all) save(emptySet()) else save(libs.map { it.int("id") }.toSet()) }
            if (pick) libs.forEach { l -> Line(); val id = l.int("id"); ToggleRow(l.str("name"), id in chosen, count(l.int("bookCount"), "book")) { on -> val next = if (on) chosen + id else chosen - id; if (next.isEmpty()) Toasts.show("Keep at least one library") else save(next) } }
        }
        Footnote("Only the libraries you choose add books and reading data to Home, here and on the web.")
        GroupLabel("Sections")
        Card {
            Reorder(homeOrder(), { it.id }, { l -> Prefs.homeOrder.value = JsonArray(l.map { JsonPrimitive(it.id) }) }) { s, handle ->
                val empty = home?.empty(s.id) == true
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ToggleRow(s.name, s.id !in off, if (empty) "Nothing to show right now" else s.text, descColor = if (empty) pal.warn else null) { on -> Prefs.homeOff.value = JsonArray((if (on) off - s.id else off + s.id).map(::JsonPrimitive)) } }
                    handle()
                }
            }
        }
        Footnote("Drag a handle to reorder. A section you switch off keeps its place, so you can see where it will come back.")
        GroupLabel("Pinned shelves")
        Card {
            if (shelves.isEmpty()) Text("Create a smart scope or a collection in Library, then pin it here.", Modifier.padding(16.dp), color = pal.text2)
            shelves.forEachIndexed { i, s ->
                if (i > 0) Line()
                val on = pins.any { it.str("type") == s.str("type") && it.int("id") == s.int("id") }
                ToggleRow(s.str("name"), on, if (s.str("type") == "scope") "Smart scope" else "Collection", shelfIcon(s.s("icon"))) { pinShelf(s, it) }
            }
        }
        Footnote("A pinned shelf goes where Pinned shelves sits in the list above.")
        Gap(16.dp)
        Card { ActionRow("Restore defaults", Lu.RotateCcw, enabled = Prefs.homeOff.changed || Prefs.homeOrder.changed || pins.isNotEmpty() || pick) { Prefs.homeOff.reset(); Prefs.homeOrder.reset(); Prefs.homePinned.reset(); if (pick) { pick = false; save(emptySet()) } } }
    }
}

fun isPinned(type: String, id: Int) = Prefs.homePinned.value.filterIsInstance<J>().any { it.str("type") == type && it.int("id") == id }
fun pinShelf(s: J, on: Boolean) {
    val rest = Prefs.homePinned.value.filterIsInstance<J>().filter { !(it.str("type") == s.str("type") && it.int("id") == s.int("id")) }
    Prefs.homePinned.value = JsonArray(if (on) rest + jo("type" to s.str("type"), "id" to s.int("id"), "name" to s.str("name"), "icon" to s.s("icon")) else rest)
}

@Composable
private fun Styles() {
    val up = Prefs.upNextStyle.now(); val reading = Prefs.readingStyle.now(); val under = Prefs.underCovers.now()
    val ink = pal.text2; val gold = pal.accent
    Column(Modifier.fillMaxWidth()) {
        GroupLabel("Current book")
        Card(pad = androidx.compose.foundation.layout.PaddingValues(10.dp)) {
            listOf(listOf(Triple("glass", "Glass", "One book, on glass"), Triple("bookshelf", "Bookshelf", "With what's next")), listOf(Triple("fan", "Fan", "Flick between books"), Triple("orbit", "Orbit", "The sky turns too"))).forEachIndexed { i, row ->
                if (i > 0) Gap(10.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { (id, name, text) -> PickCard(up == id, name, text, Modifier.weight(1f).pick(up == id, name) { Prefs.upNextStyle.value = id }, side = true) { Mini(46, 42) { styleArt(id, ink, gold) } } } }
            }
        }
        GroupLabel("Your reading")
        Card(pad = androidx.compose.foundation.layout.PaddingValues(10.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { listOf(Triple("week", "Week", "A chart of the week"), Triple("pages", "Pages", "Days as page stacks"), Triple("tiles", "Tiles", "One tile a figure")).forEach { (id, name, text) -> PickCard(reading == id, name, text, Modifier.weight(1f).pick(reading == id, name) { Prefs.readingStyle.value = id }) { Mini(80, 50) { styleArt(id, ink, gold) } } } } }
        GroupLabel("Under covers")
        Card(pad = androidx.compose.foundation.layout.PaddingValues(10.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { listOf(Triple("none", "None", "Artwork alone"), Triple("title", "Title", "One line"), Triple("author", "Title and author", "Two lines")).forEach { (id, name, text) -> PickCard(under == id, name, text, Modifier.weight(1f).pick(under == id, name) { Prefs.underCovers.value = id }) { Mini(80, 50) { styleArt("u-$id", ink, gold) } } } } }
        Footnote("Shelves show artwork alone by default. Titles show up to two lines.")
        Gap(16.dp)
        Card { ActionRow("Restore defaults", Lu.RotateCcw, enabled = Prefs.upNextStyle.changed || Prefs.readingStyle.changed || Prefs.underCovers.changed) { Prefs.upNextStyle.reset(); Prefs.readingStyle.reset(); Prefs.underCovers.reset() } }
    }
}

@Composable
fun Mini(w: Int, h: Int, draw: DrawScope.() -> Unit) = Canvas(Modifier.size(w.dp, h.dp)) { draw() }

/** Small drawings on the style cards. */
private fun DrawScope.styleArt(id: String, ink: Color, gold: Color) {
    val w = size.width; val h = size.height
    fun box(x: Float, y: Float, bw: Float, bh: Float, c: Color = ink, r: Float = .03f) = drawRoundRect(c, Offset(x * w, y * h), Size(bw * w, bh * h), CornerRadius(r * w))
    val covers = listOf(Color(0xFF3A6EA5), Color(0xFFA8402F), Color(0xFFD1A646))
    when (id) {
        "glass" -> { drawRoundRect(ink.copy(alpha = .3f), Offset(0f, h * .12f), Size(w, h * .76f), CornerRadius(w * .1f)); box(.1f, .24f, .3f, .52f); box(.5f, .36f, .38f, .08f); box(.5f, .54f, .26f, .08f) }
        "bookshelf" -> { box(.06f, .1f, .34f, .72f); box(.46f, .24f, .12f, .58f, ink.copy(alpha = .7f)); box(.62f, .16f, .12f, .66f, ink.copy(alpha = .7f)); box(.78f, .28f, .12f, .54f, ink.copy(alpha = .7f)); box(0f, .86f, 1f, .06f, gold) }
        "fan" -> for (i in -1..1) rotate(i * 16f, Offset(w / 2, h)) { box(.34f, .14f, .32f, .7f, if (i == 0) Color.White.copy(alpha = .85f) else ink) }
        "orbit" -> { drawArc(ink.copy(alpha = .6f), 200f, 140f, false, Offset(w * .02f, h * .08f), Size(w * .96f, h * .96f), style = Stroke(2f)); listOf(.2f to .16f, .5f to .06f, .78f to .14f, .9f to .36f).forEach { (x, y) -> drawCircle(gold, w * .02f, Offset(x * w, y * h)) }; box(.33f, .26f, .32f, .6f, Color.White.copy(alpha = .9f)); rotate(12f, Offset(w * .8f, h * .7f)) { box(.68f, .44f, .22f, .4f) } }
        "week" -> { box(.04f, .3f, .2f, .08f); box(.04f, .5f, .12f, .08f); listOf(.2f, .5f, .3f, .7f, .4f, .85f).forEachIndexed { i, v -> box(.36f + i * .1f, .85f - v * .6f, .06f, v * .6f, if (i == 5) gold else ink) } }
        "pages" -> listOf(2, 4, 3, 5, 1, 6).forEachIndexed { i, n -> repeat(n) { k -> box(.06f + i * .15f, .84f - k * .11f, .11f, .07f, if (i == 5) gold else ink, .01f) } }
        "tiles" -> repeat(3) { i -> drawRoundRect(ink, Offset(w * (.02f + i * .34f), h * .1f), Size(w * .28f, h * .8f), CornerRadius(w * .05f), style = Stroke(2.5f)); box(.07f + i * .34f, .26f, .18f, .1f, gold); box(.07f + i * .34f, .5f, .12f, .1f); box(.07f + i * .34f, .68f, .18f, .06f) }
        else -> { val lines = when (id) { "u-title" -> 1; "u-author" -> 2; else -> 0 }; val ch = if (lines == 0) .84f else .84f - lines * .13f; repeat(3) { i -> box(.04f + i * .33f, .06f, .26f, ch, covers[i]); if (lines > 0) box(.04f + i * .33f, .06f + ch + .07f, .26f, .06f); if (lines > 1) box(.04f + i * .33f, .06f + ch + .2f, .18f, .06f, ink.copy(alpha = .6f)) } }
    }
}
