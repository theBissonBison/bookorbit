package app.perigee.ui.screens

import app.perigee.system.IconChoice
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.perigee.BuildConfig
import app.perigee.core.*
import app.perigee.data.Account
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Versions
import app.perigee.data.Sort
import app.perigee.net.Api
import app.perigee.net.Server
import app.perigee.net.Session
import app.perigee.notify.Notify
import app.perigee.notify.Push
import app.perigee.notify.rememberNotePermission
import app.perigee.reader.*
import app.perigee.speech.VoiceInfo
import app.perigee.speech.Voices
import app.perigee.system.ICONS
import app.perigee.system.icon
import app.perigee.system.useIcon
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.FINISHES
import app.perigee.ui.theme.T
import app.perigee.ui.theme.finish
import app.perigee.ui.theme.isDark
import app.perigee.ui.theme.pal
import app.perigee.ui.theme.wallpaperColours
import app.perigee.work.Ahead
import app.perigee.work.Downloads
import app.perigee.work.Notes
import app.perigee.work.Uploads
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

const val ISSUES = "https://github.com/theBissonBison/bookorbit/issues"

fun settingsScreen(): Screen = Screen("settings") { e -> SettingsPage(e) }

private fun <T> List<Pair<T, String>>.nameOf(v: T) = firstOrNull { it.first == v }?.second.orEmpty()
private val PDF_STYLES = listOf("vertical" to "Vertical", "horizontal" to "Horizontal", "page" to "Page")
private val PDF_ZOOMS = listOf("fit-width" to "Fit width", "fit-page" to "Fit page", "auto" to "Automatic", "custom" to "Custom")
private val CBX_STYLES = listOf(Triple("paginated", "Paged", Lu.BookOpen), Triple("infinite", "Scroll", Lu.Rows3), Triple("long-strip", "Webtoon", Lu.Smartphone))
private val CBX_FITS = listOf("fit-page" to "Page", "fit-width" to "Width", "fit-height" to "Height", "actual" to "Actual")
private val SCANS = listOf(Triple("device", "On this device only", "Only the text read from a photo goes to your server"), Triple("fallback", "AI when nothing is found", "Then the photo goes to your server's AI"), Triple("ask", "AI when you ask", "With a button under the results"), Triple("first", "AI first", "Every photo goes to your server's AI"))

@Composable
private fun SettingsPage(e: Entry) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope()
    val epub = e.hold("epub") { ReaderPrefs("epub", 0, EPUB_SERVER, EPUB_PHONE, Prefs.epubExtraDefaults) }; val cbx = e.hold("cbx") { ReaderPrefs("cbx", 0, CBX_SERVER, EMPTY, Pref0) }
    LaunchedEffect(Unit) { epub.load(); cbx.load() }
    val user = Session.user.nowState(); val info = Session.info.nowState()
    var requests by remember(user) { mutableStateOf(showRequests()) }; var storage by remember { mutableStateOf(false) }
    val voice = VoiceInfo.of(Prefs.voice.now())
    val pdf = Prefs.pdfDefaults.now()
    Page("Settings", { nav.back() }) { item {
        SectionTitle("Personalisation"); Rows {
            LinkRow("Home screen", icon = Lu.House) { nav.open(homeSettingsScreen()) }; Line()
            LinkRow("Appearance", "${when (Prefs.theme.now()) { "light" -> "Light"; "dark" -> "Dark"; else -> "System" }} · ${if (Prefs.wallpaper.now()) "Wallpaper" else finish(Prefs.finish.now()).name}", Lu.Palette) { nav.open(appearanceScreen()) }; Line()
            LinkRow("Book covers", icon = Lu.BookImage) { nav.open(coversScreen()) }
        }
        SectionTitle("Library"); Rows {
            if (Versions.mayLink) { ToggleRow("Group versions of an audiobook", Prefs.groupVersions.now(), "Two recordings of one book become one entry, for everybody on your server") { on -> Prefs.groupVersions.value = on; if (on) scope.launch { runCatching { Versions.sync() } } }; Line() }
            ToggleRow("Community ratings", Prefs.communityRatings.now()) { Prefs.communityRatings.value = it }; Line()
            ToggleRow("Show book requests", requests) { v -> requests = v; scope.launch { try { Account.save(jo("showBookRequests" to v)) } catch (x: Exception) { requests = !v; Toasts.show(x.say()) } } }
        }
        SectionTitle("Reading and audio"); Rows {
            LinkRow("Ebook reader", "${readerTheme(epub.s("themeName")).name} · ${epub.n("fontSize")?.toInt()} px · ${fontName(null, epub.s("fontFamily"))}", Lu.BookOpen) { nav.open(ebookSettingsScreen()) }; Line()
            LinkRow("PDF reader", "${PDF_STYLES.nameOf(pdf.str("scrollMode", "page"))} · ${PDF_ZOOMS.nameOf(pdf.str("zoomMode", "fit-page"))}", Lu.FileText) { nav.open(pdfSettingsScreen()) }; Line()
            LinkRow("Comic reader", "${CBX_STYLES.first { it.first == cbx.s("scrollMode") }.second} · ${if (cbx.s("direction") == "rtl") "RTL" else "LTR"} · ${cbx.s("bgColor").replaceFirstChar(Char::uppercase)}", Lu.MessageCircle) { nav.open(comicSettingsScreen()) }; Line()
            LinkRow("Text to speech", "${voice?.name ?: "Automatic voice"} · ${speed(Prefs.speechSpeed.now())}", Lu.AudioLines) { nav.open(speechSettingsScreen()) }
        }
        SectionTitle("Every reader"); Rows {
            val turn = Prefs.pageTurn.now()
            DropdownRow("Page turns", TURNS, turn) { Prefs.pageTurn.value = it }; Line()
            ToggleRow("Keep screen on", Prefs.keepAwake.now()) { Prefs.keepAwake.value = it }; Line()
            DropdownRow("Screen orientation", ORIENTATIONS, Prefs.orientation.now()) { Prefs.orientation.value = it }
        }
        SectionTitle("Downloads"); Rows {
            val stored = Downloads.all.nowState().values.filter { it.stored }; LinkRow("Storage", icon = null, value = bytes(stored.sumOf { it.size })) { storage = true }; Line()
            ToggleRow("Download over mobile data", Prefs.downloadMobile.now()) { Prefs.downloadMobile.value = it; Downloads.schedule(true) }; Line()
            var kept by remember { mutableStateOf<Long?>(null) }; val scope = rememberCoroutineScope(); LaunchedEffect(Unit) { kept = withContext(Dispatchers.IO) { Ahead.size() } }
            ToggleRow("Prepare books", Prefs.getReady.now(), "Loads what you're reading ahead of time, on Wi-Fi") { Prefs.getReady.value = it; if (!it) Ahead.stop() }; Line()
            ActionRow("Clear prepared books", desc = kept?.let { "${bytes(it)}. Your downloads stay." } ?: "Your downloads stay.") { scope.launch { Ahead.clear(); kept = Ahead.size() } }
            Line(); val auto = Prefs.autoDownload.now(); val heard = Prefs.keepHeard.now()
            ToggleRow("Download books when opened", auto) { Prefs.autoDownload.value = it }; Line(); ToggleRow("Download audiobooks when started", heard) { Prefs.keepHeard.value = it }; Line(); ToggleRow("Remove when finished", Prefs.autoRemove.now(), "Only those downloaded by themselves", enabled = auto || heard) { Prefs.autoRemove.value = it }
        }
        NotificationRows()
        SectionTitle("Uploads"); Rows { ToggleRow("Upload over mobile data", Prefs.uploadMobile.now()) { Prefs.uploadMobile.value = it; Uploads.schedule(true) } }
        SectionTitle("AI"); Rows { LinkRow("Photo scans", icon = Lu.Camera) { nav.open(photoScansScreen()) }; Line(); LinkRow("Reading help", icon = Lu.MessageCircle) { nav.open(readingHelpScreen()) } }
        SectionTitle("Support"); Rows { ExternalRow("Feedback and support", icon = Lu.MessageCircle) { browse(context, ISSUES) } }
        SectionTitle("About"); Rows {
            LinkRow("About Books", "Build ${BuildConfig.VERSION_CODE}", Lu.Info, BuildConfig.VERSION_NAME) { nav.open(aboutScreen()) }; Line()
            CardRow("BookOrbit server", Server.current.nowState()?.label, Lu.Server, "v${info.str("version").removePrefix("v")}"); if (info.b("updateAvailable")) { Line(); LinkRow("BookOrbit ${info.str("latestVersion").removePrefix("v")} is out", "What's new", Lu.Rocket) { nav.open(releaseNotesScreen()) } }
        }
    } }
    if (storage) StorageSheet(Downloads.all.nowState().values.filter { it.stored }) { storage = false }
}
/** Which messages this phone shows, and the way they take to it. */
@Composable
private fun NotificationRows() {
    if (!Session.can("book_request_access")) return
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val editions = Session.has("edition-requests"); val push = Session.has("push")
    var allowed by remember { mutableStateOf(Notes.allowed(context)) }; LifecycleResumeEffect(Unit) { allowed = Notes.allowed(context); onPauseOrDispose { } }
    val ask = rememberNotePermission { allowed = Notes.allowed(context) }
    SectionTitle("Notifications"); Rows {
        if (!allowed) { ActionRow("Allow notifications", Lu.Bell, "Android holds them back", accent = true) { ask() }; Line() }
        if (editions) { val on = Prefs.noteOffers.now(); ToggleRow("Downloads to confirm", on, if (on) null else "The question waits in the app") { Prefs.noteOffers.value = it; Notify.changed() }; Line() }
        ToggleRow("Books that are ready", Prefs.noteOrders.now()) { Prefs.noteOrders.value = it; Notify.changed() }
        if (push) {
            var services by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }; val now by produceState(EMPTY) { withContext(Dispatchers.IO) { Push.now }.collect { value = it } }
            LaunchedEffect(Unit) { services = withContext(Dispatchers.IO) { (Push.services() + Push.NONE).map { it to Push.name(it) } } }
            val by = now.s("by"); val works = Push.works(now); val none = Prefs.pushBy.now() == Push.NONE || services.size == 1
            Line(); DropdownRow("How they arrive", services, if (none) Push.NONE else by ?: services.firstOrNull()?.first.orEmpty(), when {
                none -> "Only while you wait for a book"; !works -> "Not connected yet"; by == context.packageName -> "Google sees that a message comes, not what it says"; else -> null
            }, enabled = services.size > 1) { Push.choose(it) }
            var busy by remember { mutableStateOf(false) }
            Line(); ActionRow("Send a test message", enabled = allowed && works && !busy) { busy = true; scope.launch { Toasts.show(try { Push.test() } catch (x: Exception) { x.say() }); busy = false } }
        } else if (editions) { Line(); CardRow("How they arrive", "Only while you wait for a book", value = Push.name(null)) }
    }
}
/** Comics keep nothing on the phone that the server does not know. */
internal val Pref0 by lazy { Prefs.none }

// Appearance

fun appearanceScreen(): Screen = Screen("appearance") { e ->
    val nav = LocalNav.current; val context = LocalContext.current; var all by e.hold("all") { mutableStateOf(false) }
    Page("Appearance", { nav.back() }) { item {
        Segmented(listOf(Seg("system", "System", Lu.SunMoon), Seg("light", "Light", Lu.Sun), Seg("dark", "Dark", Lu.Moon)), Prefs.theme.now()) { Prefs.theme.value = it }
        val now = finish(Prefs.finish.now()); val wall = Prefs.wallpaper.now()
        SectionTitle("Colours")
        // The first two rows are enough for most. The one in use is always among them.
        val few = remember { FINISHES.take(6).let { f -> if (now in f) f else f.take(5) + now } }
        Grid3(if (all) FINISHES else few) { f -> PickCard(!wall && f.id == now.id, f.name, onPick = { Prefs.wallpaper.value = false; Prefs.finish.value = f.id }) { FinishArt(f.metalColour, f.groundColour) } }
        TextBtn(if (all) "Show fewer" else "All ${FINISHES.size} colours", Modifier.fillMaxWidth()) { all = !all }
        if (wallpaperColours) Rows { ToggleRow("Use wallpaper colours", wall) { Prefs.wallpaper.value = it } }
        val icon = icon(Prefs.appIcon.now()); fun use(i: IconChoice) { if (i == icon) return; Prefs.appIcon.value = i.id; useIcon(context, i.id); Toasts.show("The icon changes in a moment") }
        SectionTitle("App icon"); Grid3(ICONS.distinctBy { it.drawing }) { i -> val on = i.drawing == icon.drawing; PickCard(on, i.drawing, onPick = { if (!on) use(i) }) { AppIconArt(if (on) icon.id else i.id, 66.dp) } }
        SectionTitle("Colours of the icon"); Grid3(ICONS.filter { it.drawing == icon.drawing }) { i -> PickCard(i == icon, i.name, null, Modifier.fillMaxWidth().pick(i == icon, "${i.drawing}, ${i.name}") { use(i) }) { AppIconArt(i.id, 66.dp) } }
    } }
}

@Composable
private fun <X> Grid3(list: List<X>, cell: @Composable (X) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { list.chunked(3).forEach { row -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { row.forEach { Box(Modifier.weight(1f)) { cell(it) } }; repeat(3 - row.size) { Spacer(Modifier.weight(1f)) } } } }
@Composable
private fun PickCard(on: Boolean, title: String, desc: String? = null, onPick: () -> Unit, drawing: @Composable BoxScope.() -> Unit) = PickCard(on, title, desc, Modifier.fillMaxWidth().pick(on, title, onPick), drawing = drawing)
@Composable
fun AppIconArt(id: String, size: Dp) { val i = icon(id); Box(Modifier.size(size).clip(RoundedCornerShape(size * .24f)), Alignment.Center) { Image(painterResource(i.back), null, Modifier.fillMaxSize()); Image(painterResource(i.front), null, Modifier.size(size * 1.45f)) } }
@Composable
private fun FinishArt(metal: Color, ground: Color) = Canvas(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(8.dp))) { drawRect(ground); drawRect(metal, Offset(size.width / 2, 0f)) }

// Book covers

private val COVER_STYLES = listOf(Triple("natural", "Own shape", ""), Triple("fill", "Cropped", ""), Triple("blurred", "Blurred edges", ""))

fun coversScreen(): Screen = Screen("covers") { e ->
    val nav = LocalNav.current; val context = LocalContext.current
    val books = e.hold { Loader(e.scope) { Books.page("/books/query", Books.body(0, Sort("readProgress", "desc"), size = 40)).items.let { l -> (l.filter { it.hasCover && (it.progress ?: 0.0) > 0 }.take(1) + l.filter { !it.hasCover }.take(1) + l.filter { it.hasAudio }.take(1) + l).distinctBy { it.id }.take(3) } } }
    val style = Prefs.coverStyle.now(); val match = Prefs.matchWeb.now(); val web = Prefs.webPlaceholder.now(); val mine = if (match) web else Prefs.placeholder.now()
    val toggles = listOf(Triple(Prefs.badgeProgress, "Progress bar", null), Triple(Prefs.badgeFormat, "File format", "Not shown for EPUB"), Triple(Prefs.badgeRating, "Rating", null), Triple(Prefs.badgeStatus, "Read status", null), Triple(Prefs.badgeSeries, "Series number", null), Triple(Prefs.badgeAudio, "Audiobook", null))
    toggles.forEach { it.first.now() }
    Page("Book covers", { nav.back() }) { item {
        SectionTitle("Preview"); Body { val l = books.data.orEmpty(); if (l.isEmpty()) Spacer(Modifier.height(146.dp)) else { val w = LocalPageWidth.current - 32.dp; val rows = shelfRows(l, w, across(w, 3)); rows.Row(rows.rows[0]) { b, tall -> Cover(b, tall = tall) } } }
        SectionTitle("Cover style"); Segmented(COVER_STYLES.map { Seg(it.first, it.second) }, style) { Prefs.coverStyle.value = it }
        SectionTitle("Books without a cover")
        Rows { ToggleRow("Same as in the web app", match, PLACEHOLDERS.nameOf(web)) { Prefs.matchWeb.value = it; if (!it) Prefs.placeholder.value = web } }; Gap()
        Grid3(PLACEHOLDERS) { (id, n) -> PickCard(mine == id, n, onPick = { Prefs.matchWeb.value = false; Prefs.placeholder.value = id }) { Box(Modifier.width(66.dp).aspectRatio(.66f).clip(RoundedCornerShape(6.dp))) { Placeholder(id, "The Lamp", "A. Keeper", null) } } }
        SectionTitle("Shown on covers"); Rows { toggles.forEachIndexed { i, (p, n, d) -> if (i > 0) Line(); ToggleRow(n, p.value, d) { p.value = it } } }
        Gap(16.dp); Rows { ActionRow("Load all covers again", Lu.RefreshCw) { SingletonImageLoader.get(context).let { l -> l.memoryCache?.clear(); l.diskCache?.clear() }; Prefs.coverEpoch.value++; Toasts.show("Covers are being fetched again") } }
        val changed = Prefs.coverStyle.changed || Prefs.matchWeb.changed || toggles.any { it.first.changed }
        Gap(); Rows { ActionRow("Restore defaults", Lu.RotateCcw, enabled = changed, accent = true) { Prefs.coverStyle.reset(); Prefs.matchWeb.reset(); Prefs.placeholder.reset(); toggles.forEach { it.first.reset() } } }
    } }
}

// Ebook reader

fun ebookSettingsScreen(): Screen = Screen("ebook-settings") { e ->
    val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val p = e.hold { ReaderPrefs("epub", 0, EPUB_SERVER, EPUB_PHONE, Prefs.epubExtraDefaults) }
    var fonts by remember { mutableStateOf(false) }; var reset by remember { mutableStateOf(false) }; var families by e.hold("fonts") { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(Unit) { p.load(); families = listOf("user" to "/fonts", "server" to "/server-fonts").flatMap { (s, path) -> runCatching { Api.get(path).objects() }.getOrDefault(emptyList()).map { f -> "__${s}font_" + f.str("familyName").lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "font" } to f.str("familyName") } }.distinct() }
    val dark = when (p.s("mode")) { "light" -> false; "dark" -> true; else -> isDark() }
    Page("Ebook reader", { nav.back() }, header = { Preview(p, dark) }) { item {
        val size = p.n("fontSize")?.toInt() ?: 16
        Gap(); Body { Stepper("$size", "Text size", canDown = size > 6, canUp = size < 32, less = "Smaller text", more = "Larger text", onDown = { p.set("fontSize", size - 1) }, onUp = { p.set("fontSize", size + 1) }) }
        SectionTitle("Font"); Rows { LinkRow("Family", null, value = p.s("fontFamily").let { f -> families.firstOrNull { it.first == f }?.second ?: fontName(null, f) }) { fonts = true } }
        SectionTitle("Appearance"); Body {
            Segmented(listOf(Seg("auto", "Auto", Lu.Contrast), Seg("light", "Light", Lu.Sun), Seg("dark", "Dark", Lu.Moon)), p.s("mode"), quiet = true) { p.set("mode", it); if (it != "auto") p.set("isDark", it == "dark") }
            Row(Modifier.fillMaxWidth().clickable { val on = !p.b("night"); p.set("night", on); if (on && p.s("nightTheme").isEmpty()) p.set("nightTheme", p.s("themeName")) }.padding(vertical = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Different theme at night", style = T.row); Switch(p.b("night")) }
            Swatches(if (p.b("night")) "Theme by day" else "Theme", p, "themeName", if (p.b("night")) false else dark); if (p.b("night")) { Gap(); Swatches("Theme at night", p, "nightTheme", true) }
        }
        SectionTitle("Page"); Body {
            Text("Layout", Modifier.padding(bottom = 7.dp)); Segmented(listOf(Seg("paginated", "Paginated"), Seg("scrolled", "Scrolled")), p.s("flow"), quiet = true) { p.set("flow", it) }; Gap()
            SpacingRow(p, "gap")
            Row(Modifier.fillMaxWidth().clickable { p.set("maxColumnCount", if (p.n("maxColumnCount") == 1.0) 2 else 1) }.padding(vertical = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Two columns in landscape", style = T.row); Switch(p.n("maxColumnCount") != 1.0) }
            Text("Fixed layout", Modifier.padding(bottom = 7.dp)); Segmented(listOf(Seg(false, "Fit page"), Seg(true, "Fit width")), p.b("fixedWidth"), quiet = true) { p.set("fixedWidth", it) }; Text("For books with fixed pages.", Modifier.padding(top = 7.dp), style = T.small, color = pal.text2)
        }
        SectionTitle("Page header and footer"); Rows { listOf("header" to "Header", "footerLeft" to "Footer left", "footerRight" to "Footer right").forEach { (k, n) -> DropdownRow(n, PLACES, p.s(k)) { p.set(k, it) }; Line() }; ToggleRow("Progress bar", p.b("bar")) { p.set("bar", it) }; Line(); DropdownRow("Page numbers", listOf("print" to "Print edition", "screen" to "This screen"), p.s("numbers")) { p.set("numbers", it) } }
        SectionTitle("Text"); Body { listOf("lineHeight", "paragraphSpacing", "letterSpacing", "wordSpacing", "textIndent").forEach { SpacingRow(p, it) } }; Gap(8.dp); Rows { ToggleRow("Justify text", p.b("justify")) { p.set("justify", it) }; Line(); ToggleRow("Hyphenation", p.b("hyphenate")) { p.set("hyphenate", it) } }
        SectionTitle("Fonts and spacing from"); Segmented(listOf(Seg(true, "My settings"), Seg(false, "The publisher")), p.b("overrideBookFormatting"), quiet = true) { p.set("overrideBookFormatting", it) }
        Gap(8.dp)
        Rows { ToggleRow("Ignore publisher margins", !p.b("margins"), "For books set in a narrow column") { p.set("margins", !it) }; Line(); ToggleRow("Avoid forced page breaks", !p.b("breaks"), "For books that leave pages half empty") { p.set("breaks", !it) } }
        SectionTitle("This device"); Rows {
            LinkRow("Tap zones", ZONES.first { it.first == Prefs.tapZones.now() }.second) { nav.open(tapZonesScreen(Prefs.tapZones)) }; Line(); ToggleRow("Swipe to turn pages", Prefs.swipeTurns.now()) { Prefs.swipeTurns.value = it }; Line()
            ToggleRow("Volume buttons turn pages", Prefs.volumeTurns.now(), "Not while audio plays") { Prefs.volumeTurns.value = it }; Line()
            ToggleRow("Show status bar", Prefs.statusBar.now(), "Time and battery while you read") { Prefs.statusBar.value = it }; Line(); ToggleRow("Open books with controls hidden", Prefs.openHidden.now()) { Prefs.openHidden.value = it }
        }
        SectionTitle("Narration highlight"); Body { val now = Prefs.hlStyle.now(); HL_STYLES.chunked(2).forEach { r -> Row(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) { r.forEach { (id, n) -> Column(Modifier.weight(1f).outlined(now == id).pick(now == id, n) { Prefs.hlStyle.value = id }.padding(12.dp)) { HlArt(id); Text(n, Modifier.padding(top = 9.dp), style = T.button) } } } }; Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { MarkOptions() } }
        Gap(16.dp); Rows { ActionRow("Reset to default settings", Lu.RotateCcw, danger = true) { reset = true } }
    } }
    if (fonts) FontSheet(null, p, families) { fonts = false }
    if (reset) Confirm("Reset the ebook reader?", "Every default for ebooks goes back to how it came, on this phone and on your account.", "Reset", onClose = { reset = false }) { p.resetDefaults(); listOf(Prefs.tapZones, Prefs.swipeTurns, Prefs.volumeTurns, Prefs.statusBar, Prefs.openHidden, Prefs.hlStyle, Prefs.hlUnit, Prefs.hlColour, Prefs.hlStrength, Prefs.hlMargin).forEach { it.reset() } }
}

@Composable
private fun SpacingRow(p: ReaderPrefs, key: String) {
    val (name, range, step) = when (key) { "gap" -> Triple("Margins", 0f..(.5f), .01f); "lineHeight" -> Triple("Line height", .8f..3f, .1f); "paragraphSpacing" -> Triple("Paragraph", .1f..2f, .1f); "letterSpacing" -> Triple("Letter", 0f..(.2f), .01f); "wordSpacing" -> Triple("Word", 0f..(.5f), .05f); else -> Triple("Indent", 0f..4f, .25f) }
    val book = key != "gap" && key != "lineHeight"; val low = if (book) range.start - step else range.start
    var drag by remember(key) { mutableStateOf<Float?>(null) }; val v = drag ?: p.n(key)?.toFloat()?.takeIf { !(key == "paragraphSpacing" && it == 0f) } ?: low
    SliderRow(name, v, low..range.endInclusive, if (book && v < range.start) "Book" else if (key == "gap") "${(v * 100).roundToInt()}%" else trim(v.toDouble()), step, onDone = { drag?.let { d -> p.set(key, if (book && d < range.start) (if (key == "paragraphSpacing") 0 else null) else Math.round((d / step).roundToInt() * step.toDouble() * 1000) / 1000.0) }; drag = null }) { drag = it }
}

@Composable
private fun Swatches(title: String, p: ReaderPrefs, key: String, dark: Boolean) {
    Text(title, Modifier.padding(bottom = 7.dp)); Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { READER_THEMES.forEach { t -> val c = if (dark) t.dark else t.light; val on = p.s(key) == t.id; Column(Modifier.width(62.dp).pick(on, t.name) { p.set(key, t.id) }, horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.size(52.dp).then(if (on) Modifier.border(2.5.dp, pal.accent, Pill) else Modifier).padding(4.dp).background(Color(0xFF000000 or c.second), Pill).border(1.dp, pal.text2.copy(alpha = .3f), Pill), Alignment.Center) { Text("Aa", color = Color(0xFF000000 or c.first), style = T.button) }; Text(t.name, Modifier.padding(top = 5.dp), style = T.tiny, color = if (on) pal.text else pal.text2, maxLines = 1, softWrap = false) } } }
}

/** A page of a well-known story that follows every change. */
@Composable
private fun Preview(p: ReaderPrefs, dark: Boolean) {
    val t = readerTheme(if (p.b("night") && dark) p.s("nightTheme") else p.s("themeName")).let { if (dark) it.dark else it.light }; val ink = Color(0xFF000000 or t.first); val own = p.b("overrideBookFormatting")
    val size = if (own) (p.n("fontSize") ?: 16.0).toFloat() else 16f; val family = when (p.s("fontFamily")) { "sans-serif" -> FontFamily.SansSerif; "monospace" -> FontFamily.Monospace; else -> FontFamily.Serif }
    val style = T.body.copy(color = ink, fontSize = size.sp, lineHeight = (size * (p.n("lineHeight") ?: 1.5).toFloat()).sp, fontFamily = if (own) family else FontFamily.Serif, letterSpacing = (p.n("letterSpacing") ?: 0.0).em, textAlign = if (p.b("justify")) TextAlign.Justify else TextAlign.Start, hyphens = if (p.b("hyphenate")) androidx.compose.ui.text.style.Hyphens.Auto else androidx.compose.ui.text.style.Hyphens.None, lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph)
    Box(Modifier.fillMaxWidth().background(pal.middle).padding(16.dp, 4.dp, 16.dp, 10.dp)) { Column(Modifier.fillMaxWidth().height(172.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF000000 or t.second)).border(1.dp, pal.line, RoundedCornerShape(18.dp)).padding(horizontal = (14 + (p.n("gap") ?: .05) * 200).dp, vertical = 12.dp)) {
        Text("A Study in Scarlet", Modifier.fillMaxWidth(), style = style.copy(fontSize = (size * 1.35f).sp, lineHeight = (size * 1.6f).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)); Gap(6.dp)
        Text("In the year 1878 I took my degree of Doctor of Medicine of the University of London, and proceeded to Netley to go through the course prescribed for surgeons in the army.", style = style); Spacer(Modifier.height(((p.n("paragraphSpacing") ?: 0.0) * size).dp))
        Text("Having completed my studies there, I was duly attached to the Fifth Northumberland Fusiliers as Assistant Surgeon.", style = style.copy(textIndent = TextIndent(firstLine = (p.n("textIndent") ?: 1.0).em)))
    } }
}

fun tapZonesScreen(pref: Pref<String>): Screen = Screen("tap-zones") { _ ->
    val nav = LocalNav.current; val now = pref.now()
    Page("Tap zones", { nav.back() }) { item { ZONES.forEach { (id, n, d) -> Card(Modifier.padding(bottom = 12.dp).then(if (now == id) Modifier.border(2.dp, pal.accent, CardShape) else Modifier)) { Row(Modifier.fillMaxWidth().pick(now == id, n) { pref.value = id }.padding(18.dp), verticalAlignment = Alignment.CenterVertically) { ZoneArt(id, 66, 104); Column(Modifier.padding(start = 20.dp)) { Text(n, style = T.rowBold); Text(d, Modifier.padding(top = 5.dp), color = pal.text2) } } } } } }
}

// PDF reader

val LOOKS = listOf("auto" to "Auto", "original" to "Original", "sepia" to "Sepia", "dark" to "Dark", "grayscale" to "Grayscale")
@Composable
fun LookCard(id: String, name: String, w: Dp = 46.dp, modifier: Modifier = Modifier, page: androidx.compose.ui.graphics.ImageBitmap? = null) { val on = Prefs.pdfLook.now() == id; Column(modifier.outlined(on).pick(on, name) { Prefs.pdfLook.value = id }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) { LookArt(if (id == "auto") (if (isDark()) "dark" else "original") else id, w, page); Text(name, Modifier.padding(top = 6.dp), style = T.tiny, maxLines = 1, softWrap = false) } }
@Composable
private fun LookArt(id: String, w: Dp, page: androidx.compose.ui.graphics.ImageBitmap?) = if (page != null) Image(page, null, Modifier.width(w).aspectRatio(.72f).clip(RoundedCornerShape(4.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop, colorFilter = lookFilter(id)) else Canvas(Modifier.width(w).aspectRatio(.72f)) { val (bg, ink) = when (id) { "sepia" -> Color(0xFFF1E3C4) to Color(0xFF5B4636); "dark" -> Color(0xFF1B1B1B) to Color(0xFFD5D5D5); "grayscale" -> Color(0xFFF2F2F2) to Color(0xFF555555); else -> Color.White to Color(0xFF222222) }; drawRoundRect(bg, cornerRadius = CornerRadius(8f)); drawRect(if (id == "original") Color(0xFF3B82F6) else ink.copy(alpha = .6f), Offset(size.width * .15f, size.height * .12f), Size(size.width * .7f, size.height * .22f)); repeat(5) { drawRect(ink.copy(alpha = .7f), Offset(size.width * .15f, size.height * (.44f + it * .1f)), Size(size.width * (if (it == 4) .4f else .7f), size.height * .035f)) } }

fun pdfSettingsScreen(): Screen = Screen("pdf-settings") { e ->
    val nav = LocalNav.current; val p = e.hold { ReaderPrefs("pdf", 0, EMPTY, PDF_PHONE, Prefs.pdfDefaults, false) }; var reset by remember { mutableStateOf(false) }; Prefs.pdfDefaults.now()
    Page("PDF reader", { nav.back() }) { item {
        SectionTitle("Layout"); Body { Text("Reading style", Modifier.padding(bottom = 7.dp)); Segmented(PDF_STYLES.map { Seg(it.first, it.second) }, p.s("scrollMode"), quiet = true) { p.set("scrollMode", it) }; Text("Page spread", Modifier.padding(top = 14.dp, bottom = 7.dp)); Segmented(SPREADS.map { Seg(it.first, it.second) }, p.s("spread"), quiet = true) { p.set("spread", it) };  }
        SectionTitle("Zoom"); Body { val z = p.s("zoomMode"); Segmented(PDF_ZOOMS.map { Seg(it.first, it.second) }, z, quiet = true) { p.set("zoomMode", it) }; if (z == "custom") { var d by remember { mutableStateOf<Float?>(null) }; val v = d ?: (p.n("customScale") ?: 1.0).toFloat(); Gap(); SliderRow("Zoom", v, .25f..4f, "${(v * 100).roundToInt()}%", .05f, onDone = { d?.let { p.set("customScale", Math.round(it * 20) / 20.0) }; d = null }) { d = it } } }
        SectionTitle("Page"); Body { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(9.dp)) { LOOKS.forEach { (id, n) -> LookCard(id, n, 58.dp) } }; Gap(); DimRow(Prefs.pdfDim); Row(Modifier.fillMaxWidth().clickable { Prefs.pdfCrop.toggle() }.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Crop margins", style = T.row);  }; Switch(Prefs.pdfCrop.now()) } }
        Gap(16.dp); Rows { ActionRow("Reset to default settings", Lu.RotateCcw, danger = true) { reset = true } }
    } }
    if (reset) Confirm("Reset the PDF reader?", "Every default for PDFs goes back to how it came.", "Reset", onClose = { reset = false }) { p.resetDefaults(); Prefs.pdfLook.reset(); Prefs.pdfDim.reset(); Prefs.pdfCrop.reset() }
}
val SPREADS = listOf("none" to "Single", "odd" to "Odd", "even" to "Even", "auto" to "Auto")

@Composable
fun DimRow(pref: Pref<Float>, desc: String? = null) { val v = pref.now(); SliderRow("Dim", v, 0f..(.8f), if (v < .01f) "Off" else "${(v * 100).roundToInt()}%", .05f, desc) { pref.value = it } }

// Comic reader

val FILTERS = listOf("none" to "None", "sepia" to "Sepia", "grayscale" to "Grayscale", "invert" to "Invert")
@Composable
fun FilterCard(id: String, name: String, modifier: Modifier = Modifier) { val on = Prefs.comicFilter.now() == id; Column(modifier.outlined(on).pick(on, name) { Prefs.comicFilter.value = id }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) { Canvas(Modifier.fillMaxWidth().height(34.dp)) { val c = when (id) { "sepia" -> listOf(0xFFB08A5B, 0xFFD9BE95, 0xFF7A5B36); "grayscale" -> listOf(0xFF777777, 0xFFBBBBBB, 0xFF444444); "invert" -> listOf(0xFF1AB5C4, 0xFF0A1FB0, 0xFFC4381A); else -> listOf(0xFFE54A3B, 0xFFF5E04F, 0xFF3BC7E5) }; c.forEachIndexed { i, x -> drawRect(Color(x), Offset(size.width / 3 * i, 0f), Size(size.width / 3 + 1, size.height)) } }; Text(name, Modifier.padding(top = 6.dp), style = T.tiny, maxLines = 1, softWrap = false) } }

fun comicSettingsScreen(): Screen = Screen("comic-settings") { e ->
    val nav = LocalNav.current; val p = e.hold { ReaderPrefs("cbx", 0, CBX_SERVER, EMPTY, Pref0) }; var reset by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { p.load() }
    Page("Comic reader", { nav.back() }) { item {
        SectionTitle("Reading style"); Rows { CBX_STYLES.forEachIndexed { i, (id, n, icon) -> if (i > 0) Line(); CheckRow(n, p.s("scrollMode") == id, icon = icon) { p.set("scrollMode", id) } } }
        SectionTitle("Page direction"); Segmented(listOf(Seg("ltr", "Left to right"), Seg("rtl", "Right to left")), p.s("direction"), quiet = true) { p.set("direction", it) }
        SectionTitle("Fit"); Segmented(CBX_FITS.map { Seg(it.first, it.second) }, p.s("fitMode"), quiet = true) { p.set("fitMode", it) }
        val z = ZONES.first { it.first == Prefs.comicTapZones.now() }
        SectionTitle("Tap zones"); Rows { CardRow(z.second, z.third, onClick = { nav.open(tapZonesScreen(Prefs.comicTapZones)) }) { ZoneArt(z.first); Ic(Lu.ChevronRight, null, pal.text2, 19.dp, Modifier.padding(start = 8.dp).size(19.dp)) } }
        SectionTitle("Background"); Segmented(listOf(Seg("black", "Black"), Seg("gray", "Gray"), Seg("white", "White")), p.s("bgColor"), quiet = true) { p.set("bgColor", it) }
        SectionTitle("Night"); Body { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FILTERS.forEach { (id, n) -> FilterCard(id, n, Modifier.weight(1f)) } }; Gap(); DimRow(Prefs.comicDim) }
        SectionTitle("This device"); Body { val s = Prefs.comicAutoScroll.now(); SliderRow("Auto-scroll", s, .25f..5f, "%.1f×".format(s), .1f) { Prefs.comicAutoScroll.value = it } }; Gap(8.dp)
        Rows { ToggleRow("Crop margins", Prefs.comicCrop.now()) { Prefs.comicCrop.value = it }; Line(); ToggleRow("Go on with the next issue", p.b("autoAdvance")) { p.set("autoAdvance", it) } }
        Gap(16.dp); Rows { ActionRow("Reset to default settings", Lu.RotateCcw, danger = true) { reset = true } }
    } }
    if (reset) Confirm("Reset the comic reader?", "Every default for comics goes back to how it came, on this phone and on your account.", "Reset", onClose = { reset = false }) { p.resetDefaults(); Prefs.comicFilter.reset(); Prefs.comicDim.reset(); Prefs.comicTapZones.reset(); Prefs.comicAutoScroll.reset(); Prefs.comicCrop.reset() }
}

// Text to speech

private val SPEEDS = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 2.75f, 3f, 3.5f, 4f)

fun speechSettingsScreen(): Screen = Screen("speech-settings") { _ ->
    val nav = LocalNav.current; var voices by remember { mutableStateOf(false) }
    val v = Prefs.speechSpeed.now(); val pause = Prefs.paragraphPause.now(); val voice = VoiceInfo.of(Prefs.voice.now())
    LaunchedEffect(Unit) { runCatching { val s = Api.live("/tts/preferences") as? J; if (s != null && Prefs.voice.value.isEmpty()) Voices.server().firstOrNull { it.id == s.s("voiceId") && it.provider == s.s("providerId") }?.let { Prefs.voice.value = it.json; s.d("speed")?.let { x -> Prefs.speechSpeed.value = x.toFloat() } } } }
    fun send() { val now = VoiceInfo.of(Prefs.voice.value); app.perigee.sync.Outbox.add("tts", "PUT", "/tts/preferences", joSet("providerId" to now?.provider, "voiceId" to now?.takeIf { it.provider != null }?.id, "speed" to Prefs.speechSpeed.value), dedupe = "tts") }
    fun pace(x: Float) { Prefs.speechSpeed.value = Math.round(x * 20) / 20f; send() }
    Page("Text to speech", { nav.back() }) { item {
        Rows { ToggleRow("Voices of this phone", Prefs.systemVoices.now(), "Work without a connection") { Prefs.systemVoices.value = it } }
        Rows { LinkRow("Voice", voice?.let { "${it.name} · ${it.group} · ${if (it.onPhone) "On this phone" else it.providerName}" } ?: "Chosen for the language of each book") { voices = true } }
        SectionTitle("Speed"); Body { Stepper(speed(v), big = true, canDown = v > .5f, canUp = v < 4f, onDown = { pace(v - .05f) }, onUp = { pace(v + .05f) }); Gap(); Presets(SPEEDS.map { it to speed(it) }, v, 4) { pace(it) } }
        SectionTitle("Pause between paragraphs"); Body { val at = PAUSES.indexOfFirst { it.first == pause }.coerceAtLeast(0); Stepper(PAUSES[at].second, big = true, canDown = at > 0, canUp = at < PAUSES.lastIndex, onDown = { Prefs.paragraphPause.value = PAUSES[at - 1].first }, onUp = { Prefs.paragraphPause.value = PAUSES[at + 1].first }); Gap(); Presets(PAUSES, pause, 3) { Prefs.paragraphPause.value = it } }
        Gap(); Rows { ToggleRow("Offer the last listening place", Prefs.showLastListened.now(), "When you start somewhere else in the book") { Prefs.showLastListened.value = it } }
    } }
    if (voices) VoiceSheet(voice, java.util.Locale.getDefault().language, { voices = false }) { Prefs.voice.value = it.json; send() }
}

// AI

fun photoScansScreen(): Screen = Screen("photo-scans") { _ ->
    val nav = LocalNav.current; val now = Prefs.photoScans.now(); var ask by remember { mutableStateOf<String?>(null) }; Session.info.nowState(); val ai = aiScans
    Page("Photo scans", { nav.back() }) { item {
        Rows { SCANS.forEachIndexed { i, (id, n, d) -> if (i > 0) Line(); CheckRow(n, (if (ai) now else "device") == id, d, enabled = id == "device" || ai) { if (id == "device" || Prefs.photoConsent.value) Prefs.photoScans.value = id else ask = id } } }
        if (!ai) Footnote("AI is off on your server. An admin can turn it on in the web app.")
    } }
    ask?.let { id -> Confirm("Send photos to your server?", "Photos you take in the scanner go to your server's AI, which may pass them to the AI company your server uses.", "Allow", danger = false, onClose = { ask = null }) { Prefs.photoConsent.value = true; Prefs.photoScans.value = id } }
}

fun readingHelpScreen(): Screen = Screen("reading-help") { _ ->
    val nav = LocalNav.current; Session.info.nowState(); val ai = Help.offered; val on = ai && Prefs.readingHelp.now(); var ask by remember { mutableStateOf(false) }
    Page("Reading help", { nav.back() }) { item {
        Rows { CheckRow("Off", !on, "No text leaves this phone") { Prefs.readingHelp.value = false }; Line(); CheckRow("Your server's AI", on, "Passages from the pages you've read go to it", enabled = ai) { if (!on) ask = true } }
        if (on) { Gap(16.dp); Rows { ToggleRow("Describe characters and places", Prefs.autoDescribe.now(), "As soon as you open one") { Prefs.autoDescribe.value = it } } }
        if (!ai) Footnote("AI is off on your server. An admin can turn it on in the web app.")
    } }
    if (ask) Consent({ ask = false }) { ask = false; Prefs.readingHelp.value = true }
}

/** What changed on the server, as the server tells it. */
fun releaseNotesScreen(): Screen = Screen("release-notes") { e ->
    val nav = LocalNav.current; val context = LocalContext.current; val l = e.hold { Loader(e.scope) { Api.obj("/release-notes").a("releases") } }; val list = l.data
    val info = Session.info.nowState()
    Page("What's new", { nav.back() }, onRefresh = { l.refresh(pull = true) }, refreshing = l.pulled) {
        // The server knows the notes of versions up to its own. Those of the newer one are on the project's page.
        if (info.b("updateAvailable")) item { Rows { ExternalRow("BookOrbit ${info.str("latestVersion").removePrefix("v")}", "What's new, and how to update", Lu.Rocket) { browse(context, "https://github.com/bookorbit/bookorbit/releases/tag/${info.str("latestVersion")}") } } }
        if (list == null) item { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() }
        else if (list.isEmpty()) item { Empty(Lu.Rocket, "No release notes", "Your server could not fetch them.") }
        else items(list.size) { i -> val r = list[i]
            SectionTitle("BookOrbit ${r.str("name").removePrefix("v")}") { app.perigee.core.localDay(r.s("date"))?.let { CountText(it.monthDayYear()) } }
            Rows { r.a("highlights").forEachIndexed { n, h -> if (n > 0) Line(); CardRow(h.str("title"), h.s("body")) }; r.s("changelogUrl")?.let { u -> if (r.a("highlights").isNotEmpty()) Line(); ExternalRow("Everything in this version", null, Lu.FileText) { browse(context, u) } } }
        }
    }
}

// About

fun aboutScreen(): Screen = Screen("about") { _ ->
    val nav = LocalNav.current; val context = LocalContext.current; var licences by remember { mutableStateOf(false) }
    Page("About", { nav.back() }) { item {
        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) { AppIconArt(Prefs.appIcon.now(), 92.dp); Text("Books", Modifier.padding(top = 14.dp), style = T.page); Text("${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}", color = pal.text2) }
        Body { Text("A reader and player for your own BookOrbit server. It is not made or supported by the BookOrbit project."); Gap(); Text("It only talks to your server. It has no ads and collects nothing.", color = pal.text2) }
        SectionTitle("Legal"); Rows { ExternalRow("Privacy", null, Lu.Eye) { browse(context, "https://github.com/theBissonBison/bookorbit/blob/main/android/PRIVACY.md") }; Line(); ExternalRow("Source code", "GNU Affero General Public License, version 3", Lu.FileText) { browse(context, "https://github.com/theBissonBison/bookorbit") }; Line(); ExternalRow("BookOrbit", "The server this app is for", Lu.Orbit) { browse(context, "https://github.com/bookorbit/bookorbit") }; Line(); LinkRow("Open source parts", "What this app is built with", Lu.Library) { licences = true } }
    } }
    if (licences) Sheet({ licences = false }, "Open source parts", tall = true) { Rows { PARTS.forEachIndexed { i, (n, l, u) -> if (i > 0) Line(); ExternalRow(n, l) { browse(context, u) } } } }
}
private val PARTS = listOf(
    Triple("foliate-js", "MIT. The engine that draws ebooks", "https://github.com/johnfactotum/foliate-js"), Triple("AndroidX, Jetpack Compose, Media3, CameraX", "Apache 2.0", "https://developer.android.com/jetpack"), Triple("Kotlin and its libraries", "Apache 2.0", "https://kotlinlang.org"), Triple("OkHttp", "Apache 2.0", "https://square.github.io/okhttp/"), Triple("Coil", "Apache 2.0", "https://coil-kt.github.io/coil/"),
    Triple("Socket.IO client", "MIT", "https://github.com/socketio/socket.io-client-java"), Triple("PDFium and pdfiumandroid", "BSD 3-Clause and Apache 2.0", "https://github.com/johngray1965/PdfiumAndroidKt"), Triple("Lucide icons", "ISC", "https://lucide.dev"), Triple("ML Kit text and barcode reading", "Google terms. Runs on the phone only", "https://developers.google.com/ml-kit/terms"), Triple("Nord colours", "MIT", "https://www.nordtheme.com"),
)
