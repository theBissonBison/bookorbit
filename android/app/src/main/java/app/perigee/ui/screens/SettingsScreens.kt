package app.perigee.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
import app.perigee.BuildConfig
import app.perigee.core.*
import app.perigee.data.Account
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Sort
import app.perigee.net.Api
import app.perigee.net.Server
import app.perigee.net.Session
import app.perigee.reader.*
import app.perigee.speech.VoiceInfo
import app.perigee.speech.Voices
import app.perigee.system.ICONS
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
private val SCANS = listOf(Triple("device", "On this device only", "Photos stay on this device. Only the text read from them is sent to your server."), Triple("fallback", "AI when nothing is found", "When this device reads nothing or finds no book, the photo goes to your server's AI."), Triple("ask", "AI when you ask", "Results show a Read with AI button that sends the photo."), Triple("first", "AI first", "Every photo goes to your server's AI, and this device reads it when the AI can't."))

@Composable
private fun SettingsPage(e: Entry) {
    val nav = LocalNav.current; val context = LocalContext.current; val scope = rememberCoroutineScope()
    val epub = e.hold("epub") { ReaderPrefs("epub", 0, EPUB_SERVER, EPUB_PHONE, Prefs.epubExtraDefaults) }; val cbx = e.hold("cbx") { ReaderPrefs("cbx", 0, CBX_SERVER, EMPTY, Pref0) }
    LaunchedEffect(Unit) { epub.load(); cbx.load() }
    val user = Session.user.nowState(); val info = Session.info.nowState()
    var requests by remember(user) { mutableStateOf(showRequests()) }
    val voice = VoiceInfo.of(Prefs.voice.now())
    val badges = listOf(Prefs.badgeProgress, Prefs.badgeFormat, Prefs.badgeRating, Prefs.badgeStatus, Prefs.badgeSeries, Prefs.badgeAudio).count { it.now() }
    val pdf = Prefs.pdfDefaults.now()
    Page("Settings", { nav.back() }) { item {
        val off = Prefs.homeOff.now().size
        GroupLabel("Personalisation"); Card {
            LinkRow("Home screen", if (off == 0) "All sections" else "${homeOrder().size - off} of ${homeOrder().size} sections", Lu.House) { nav.open(homeSettingsScreen()) }; Line()
            LinkRow("Appearance", "${when (Prefs.theme.now()) { "light" -> "Light"; "dark" -> "Dark"; else -> "System" }} · ${if (Prefs.wallpaper.now()) "Wallpaper" else finish(Prefs.finish.now()).metal}", Lu.Palette) { nav.open(appearanceScreen()) }; Line()
            LinkRow("Book covers", "${Prefs.coverStyle.now().replaceFirstChar(Char::uppercase)} · ${when (badges) { 6 -> "All badges"; 0 -> "No badges"; else -> count(badges, "badge") }}", Lu.BookImage) { nav.open(coversScreen()) }
        }
        GroupLabel("Library"); Card {
            ToggleRow("Community ratings", Prefs.communityRatings.now(), "Other sites' scores on book pages") { Prefs.communityRatings.value = it }; Line()
            ToggleRow("Show book requests", requests) { v -> requests = v; scope.launch { try { Account.save(jo("showBookRequests" to v)) } catch (x: Exception) { requests = !v; Toasts.show(x.say()) } } }
        }
        Footnote("Show request pages and prompts. Existing requests keep running when hidden.")
        GroupLabel("Reading and audio"); Card {
            LinkRow("Ebook reader", "${readerTheme(epub.s("themeName")).name} · ${epub.n("fontSize")?.toInt()} px · ${fontName(null, epub.s("fontFamily"))}", Lu.BookOpen) { nav.open(ebookSettingsScreen()) }; Line()
            LinkRow("PDF reader", "${PDF_STYLES.nameOf(pdf.str("scrollMode", "page"))} · ${PDF_ZOOMS.nameOf(pdf.str("zoomMode", "fit-page"))}", Lu.FileText) { nav.open(pdfSettingsScreen()) }; Line()
            LinkRow("Comic reader", "${CBX_STYLES.first { it.first == cbx.s("scrollMode") }.second} · ${if (cbx.s("direction") == "rtl") "RTL" else "LTR"} · ${cbx.s("bgColor").replaceFirstChar(Char::uppercase)}", Lu.MessageCircle) { nav.open(comicSettingsScreen()) }; Line()
            LinkRow("Text to speech", "${voice?.name ?: "Automatic voice"} · ${speed(Prefs.speechSpeed.now())}", Lu.AudioLines) { nav.open(speechSettingsScreen()) }
        }
        GroupLabel("Every reader"); Card {
            val turn = Prefs.pageTurn.now()
            DropdownRow("Page turns", TURNS, turn, when (turn) { "slide" -> "Swipes settle with momentum and tapped pages slide."; "curl" -> "Pages curl over like paper."; else -> "Pages change at once, with no movement." }) { Prefs.pageTurn.value = it }; Line()
            ToggleRow("Keep screen on", Prefs.keepAwake.now(), "While you read, until ten minutes pass without a touch.") { Prefs.keepAwake.value = it }; Line()
            DropdownRow("Screen orientation", ORIENTATIONS, Prefs.orientation.now(), "Lock to portrait or landscape to hold the reading screen in place however the phone is turned, with auto-rotate on or off. The rest of the app turns as usual.") { Prefs.orientation.value = it }
        }
        Footnote("For books, PDFs and comics on this phone. These never leave it.")
        GroupLabel("Downloads"); Card { ToggleRow("Download over mobile data", Prefs.downloadMobile.now(), "When off, downloads wait for Wi-Fi.") { Prefs.downloadMobile.value = it; Downloads.schedule(true) } }
        GroupLabel("Quick opening"); Card {
            var kept by remember { mutableStateOf<Long?>(null) }; val scope = rememberCoroutineScope(); LaunchedEffect(Unit) { kept = withContext(Dispatchers.IO) { Ahead.size() } }
            ToggleRow("Get books ready", Prefs.getReady.now(), "Keeps the books you're reading, and the next hours of your audiobooks, on this phone so they open at once. Uses Wi-Fi, and only while there is room.") { Prefs.getReady.value = it; if (!it) Ahead.stop() }; Line()
            ActionRow("Clear", Lu.Trash2, kept?.let { "${bytes(it)} kept for quick opening. Your downloads stay." } ?: "Your downloads stay.") { scope.launch { Ahead.clear(); kept = Ahead.size() } }
        }
        GroupLabel("Automatic downloads"); Card {
            val auto = Prefs.autoDownload.now()
            ToggleRow("Download books when opened", auto) { Prefs.autoDownload.value = it }; Line(); ToggleRow("Include audiobooks", Prefs.autoAudio.now(), enabled = auto) { Prefs.autoAudio.value = it }; Line(); ToggleRow("Remove when finished", Prefs.autoRemove.now(), enabled = auto) { Prefs.autoRemove.value = it }
        }
        Footnote("Books you open are saved for reading offline. Only these are removed once finished, never downloads you started yourself. Your progress and notes are kept.")
        GroupLabel("Uploads"); Card { ToggleRow("Upload over mobile data", Prefs.uploadMobile.now(), "When off, uploads wait for Wi-Fi. An upload picks up where it stopped after an interruption or a restart.") { Prefs.uploadMobile.value = it; Uploads.schedule(true) } }
        GroupLabel("AI"); Card { LinkRow("Photo scans", SCANS.first { it.first == Prefs.photoScans.now() }.second, Lu.Camera) { nav.open(photoScansScreen()) }; Line(); LinkRow("Reading help", if (Help.on && Prefs.readingHelp.now()) "Your server's AI" else "Off", Lu.Sparkles) { nav.open(readingHelpScreen()) } }
        GroupLabel("Support"); Card { ExternalRow("Feedback and support", "Open a public GitHub issue", Lu.MessageCircle) { browse(context, ISSUES) } }
        Footnote("GitHub issues are public. Don't include passwords, access tokens or private library details.")
        GroupLabel("About"); Card {
            LinkRow("Perigee", "Build ${BuildConfig.VERSION_CODE}", Lu.Orbit, BuildConfig.VERSION_NAME) { nav.open(aboutScreen()) }; Line()
            CardRow("BookOrbit server", Server.current.nowState()?.label, Lu.Server, "v${info.str("version").removePrefix("v")}"); if (info.b("updateAvailable")) { Line(); LinkRow("BookOrbit ${info.str("latestVersion").removePrefix("v")} is out", "See what is new", Lu.Rocket) { nav.open(releaseNotesScreen()) } }
        }
    } }
}
/** Comics keep nothing on the phone that the server does not know. */
internal val Pref0 by lazy { Prefs.none }

// Appearance

fun appearanceScreen(): Screen = Screen("appearance") { e ->
    val nav = LocalNav.current; val context = LocalContext.current; var part by e.hold("part") { mutableStateOf("theme") }
    Page("Appearance", { nav.back() }) { item {
        Segmented(listOf(Seg("theme", "Theme"), Seg("icon", "App icon"), Seg("finish", "Finish")), part) { part = it }; Gap(18.dp)
        when (part) {
            "theme" -> { Segmented(listOf(Seg("system", "System", Lu.SunMoon), Seg("light", "Light", Lu.Sun), Seg("dark", "Dark", Lu.Moon)), Prefs.theme.now()) { Prefs.theme.value = it }; Footnote(when (Prefs.theme.now()) { "light" -> "Always light."; "dark" -> "Always dark."; else -> "Follows the phone." }) }
            "icon" -> { GroupLabel("Choose an app icon"); val now = Prefs.appIcon.now(); Grid3(ICONS) { i -> PickCard(i.id == now, i.name, onPick = { Prefs.appIcon.value = i.id; useIcon(context, i.id); Toasts.show("The new icon shows on the home screen in a moment") }) { AppIconArt(i.id, 66.dp) } } }
            else -> {
                val now = finish(Prefs.finish.now()); val wall = Prefs.wallpaper.now()
                Card(pad = PaddingValues(18.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { AppIconArt(Prefs.appIcon.now(), 62.dp); Column(Modifier.padding(start = 18.dp)) { Text("CURRENT FINISH", style = T.group, color = pal.text2); Text(if (wall) "Your wallpaper" else now.metal, style = T.bookTitle); Text(if (wall) "its own colours" else "on ${now.ground}", style = T.section, color = pal.accent) } } }
                Gap(16.dp); Grid3(FINISHES) { f -> PickCard(!wall && f.id == now.id, f.metal, "on ${f.ground}", onPick = { Prefs.wallpaper.value = false; Prefs.finish.value = f.id }) { FinishArt(f.metalColour, f.groundColour) } }
                if (wallpaperColours) { Gap(16.dp); GroupLabel("Colour"); Card { ToggleRow("Use wallpaper colours", wall, "Uses your wallpaper's colours instead of the finish.") { Prefs.wallpaper.value = it } } }
            }
        }
    } }
}

@Composable
private fun <X> Grid3(list: List<X>, cell: @Composable (X) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { list.chunked(3).forEach { row -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { row.forEach { Box(Modifier.weight(1f)) { cell(it) } }; repeat(3 - row.size) { Spacer(Modifier.weight(1f)) } } } }
@Composable
private fun PickCard(on: Boolean, title: String, desc: String? = null, onPick: () -> Unit, drawing: @Composable BoxScope.() -> Unit) = PickCard(on, title, desc, Modifier.fillMaxWidth().pick(on, title, onPick), drawing = drawing)
@Composable
fun AppIconArt(id: String, size: Dp) { val i = ICONS.firstOrNull { it.id == id } ?: ICONS.first(); Box(Modifier.size(size).clip(RoundedCornerShape(size * .24f)), Alignment.Center) { Image(painterResource(i.back), null, Modifier.fillMaxSize()); Image(painterResource(i.front), null, Modifier.size(size * 1.45f)) } }
@Composable
private fun FinishArt(metal: Color, ground: Color) = Canvas(Modifier.size(74.dp, 52.dp)) { drawRoundRect(ground, cornerRadius = CornerRadius(30f)); drawRoundRect(metal.copy(alpha = .35f), cornerRadius = CornerRadius(30f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f)); drawCircle(metal, size.height * .24f); drawOval(metal, Offset(size.width * .16f, size.height * .36f), Size(size.width * .68f, size.height * .28f), style = androidx.compose.ui.graphics.drawscope.Stroke(3.5f)) }

// Book covers

private val COVER_STYLES = listOf(Triple("natural", "Natural", "Keeps each cover's true shape, resting at the bottom of its slot."), Triple("fill", "Fill", "Crops every cover to fill its slot edge to edge."), Triple("blurred", "Blurred", "Shows the whole cover over a soft blurred backdrop."))

fun coversScreen(): Screen = Screen("covers") { e ->
    val nav = LocalNav.current; val context = LocalContext.current
    val books = e.hold { Loader(e.scope) { Books.page("/books/query", Books.body(0, Sort("readProgress", "desc"), size = 40)).items.let { l -> (l.filter { it.hasCover && (it.progress ?: 0.0) > 0 }.take(1) + l.filter { !it.hasCover }.take(1) + l.filter { it.hasAudio }.take(1) + l).distinctBy { it.id }.take(3) } } }
    val style = Prefs.coverStyle.now(); val match = Prefs.matchWeb.now(); val web = Prefs.webPlaceholder.now(); val mine = if (match) web else Prefs.placeholder.now()
    val toggles = listOf(Triple(Prefs.badgeProgress, "Progress bar", "A thin coloured line along the bottom edge."), Triple(Prefs.badgeFormat, "File format", "A colour-coded format badge at the top right."), Triple(Prefs.badgeRating, "Rating", "The star rating at the bottom left."), Triple(Prefs.badgeStatus, "Read status", "The reading status icon at the top left."), Triple(Prefs.badgeSeries, "Series number", "The series position, such as #3, at the bottom right."), Triple(Prefs.badgeAudio, "Audiobook", "Headphones when the book has an audio file."))
    toggles.forEach { it.first.now() }
    Page("Book covers", { nav.back() }) { item {
        GroupLabel("Preview"); Card(pad = PaddingValues(16.dp)) { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { val l = books.data.orEmpty(); repeat(3) { i -> Box(Modifier.weight(1f)) { l.getOrNull(i)?.let { Cover(it, Modifier.fillMaxWidth()) } ?: Box(Modifier.fillMaxWidth().aspectRatio(.66f).background(pal.quiet, RoundedCornerShape(10.dp))) } } } }
        GroupLabel("Cover style"); Segmented(COVER_STYLES.map { Seg(it.first, it.second) }, style) { Prefs.coverStyle.value = it }; Footnote(COVER_STYLES.first { it.first == style }.third)
        GroupLabel("Placeholder style"); Text("Books without cover art are drawn in this style.", Modifier.padding(start = 4.dp, bottom = 8.dp), style = T.small, color = pal.text2)
        Card { ToggleRow("Match web", match, "Uses ${PLACEHOLDERS.nameOf(web)}, the style chosen in the web app.") { Prefs.matchWeb.value = it; if (!it) Prefs.placeholder.value = web } }; Gap()
        Grid3(PLACEHOLDERS) { (id, n) -> PickCard(mine == id, n, onPick = { Prefs.matchWeb.value = false; Prefs.placeholder.value = id }) { Box(Modifier.width(66.dp).aspectRatio(.66f).clip(RoundedCornerShape(6.dp))) { Placeholder(id, "The Lamp", "A. Keeper", null) } } }
        GroupLabel("Information on covers"); Card { toggles.forEachIndexed { i, (p, n, d) -> if (i > 0) Line(); ToggleRow(n, p.value, d) { p.value = it } } }; Footnote("Badges appear only when a book has the information.")
        Gap(16.dp); Card { ActionRow("Refresh covers", Lu.RefreshCw, "Fetches every cover again from your server. Use it when a cover changed on the server but the old one still shows here.") { SingletonImageLoader.get(context).let { l -> l.memoryCache?.clear(); l.diskCache?.clear() }; Prefs.coverEpoch.value++; Toasts.show("Covers are being fetched again") } }
        val changed = Prefs.coverStyle.changed || Prefs.matchWeb.changed || toggles.any { it.first.changed }
        Gap(); Card { ActionRow("Restore defaults", Lu.RotateCcw, enabled = changed, accent = true) { Prefs.coverStyle.reset(); Prefs.matchWeb.reset(); Prefs.placeholder.reset(); toggles.forEach { it.first.reset() } } }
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
        Gap(); Card(pad = PaddingValues(12.dp)) { Stepper("$size", "Text size", canDown = size > 6, canUp = size < 32, onDown = { p.set("fontSize", size - 1) }, onUp = { p.set("fontSize", size + 1) }) }
        GroupLabel("Font"); Card { LinkRow("Family", null, value = p.s("fontFamily").let { f -> families.firstOrNull { it.first == f }?.second ?: fontName(null, f) }) { fonts = true } }
        GroupLabel("Appearance"); Card(pad = PaddingValues(14.dp)) {
            Segmented(listOf(Seg("auto", "Auto", Lu.Contrast), Seg("light", "Light", Lu.Sun), Seg("dark", "Dark", Lu.Moon)), p.s("mode"), quiet = true) { p.set("mode", it); if (it != "auto") p.set("isDark", it == "dark") }
            Row(Modifier.fillMaxWidth().clickable { val on = !p.b("night"); p.set("night", on); if (on && p.s("nightTheme").isEmpty()) p.set("nightTheme", p.s("themeName")) }.padding(vertical = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Different theme at night", style = T.row); Switch(p.b("night")) }
            Swatches(if (p.b("night")) "Theme by day" else "Theme", p, "themeName", if (p.b("night")) false else dark); if (p.b("night")) { Gap(); Swatches("Theme at night", p, "nightTheme", true) }
        }
        GroupLabel("Page"); Card(pad = PaddingValues(14.dp)) {
            Text("Layout", Modifier.padding(bottom = 7.dp)); Segmented(listOf(Seg("paginated", "Paginated"), Seg("scrolled", "Scrolled")), p.s("flow"), quiet = true) { p.set("flow", it) }; Gap()
            SpacingRow(p, "gap")
            Row(Modifier.fillMaxWidth().clickable { p.set("maxColumnCount", if (p.n("maxColumnCount") == 1.0) 2 else 1) }.padding(vertical = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text("Two columns in landscape", style = T.row); Switch(p.n("maxColumnCount") != 1.0) }
            Text("Fixed layout", Modifier.padding(bottom = 7.dp)); Segmented(listOf(Seg(false, "Fit page"), Seg(true, "Fit width")), p.b("fixedWidth"), quiet = true) { p.set("fixedWidth", it) }; Text("For books with fixed pages.", Modifier.padding(top = 7.dp), style = T.small, color = pal.text2)
        }
        GroupLabel("Page header and footer"); Card { listOf("header" to "Header", "footerLeft" to "Footer left", "footerRight" to "Footer right").forEach { (k, n) -> DropdownRow(n, PLACES, p.s(k)) { p.set(k, it) }; Line() }; ToggleRow("Progress bar", p.b("bar")) { p.set("bar", it) }; Line(); DropdownRow("Page numbers", listOf("print" to "Print edition", "screen" to "This screen"), p.s("numbers")) { p.set("numbers", it) } }
        Footnote("Shown on paginated pages while the reading controls are hidden. Print edition uses the page numbers of the printed book when the book includes them.")
        GroupLabel("Text"); Card(pad = PaddingValues(14.dp)) { listOf("lineHeight", "paragraphSpacing", "letterSpacing", "wordSpacing", "textIndent").forEach { SpacingRow(p, it) } }; Gap(8.dp); Card { ToggleRow("Justify text", p.b("justify")) { p.set("justify", it) }; Line(); ToggleRow("Hyphenation", p.b("hyphenate")) { p.set("hyphenate", it) } }
        GroupLabel("Book styling"); Segmented(listOf(Seg(true, "My settings"), Seg(false, "Publisher's")), p.b("overrideBookFormatting"), quiet = true) { p.set("overrideBookFormatting", it) }
        Footnote(if (p.b("overrideBookFormatting")) "Your fonts, text size, spacing, and colours replace the ones the publisher chose." else "The book keeps the fonts, text size, spacing and colours its publisher chose."); Gap(8.dp)
        Card { ToggleRow("Ignore publisher margins", !p.b("margins"), "For a book set in a narrow column: drops the margins around all of its text.") { p.set("margins", !it) }; Line(); ToggleRow("Avoid forced page breaks", !p.b("breaks"), "For a book that leaves pages half empty: lets its text run on past the publisher's breaks.") { p.set("breaks", !it) } }
        GroupLabel("This device"); Card {
            LinkRow("Tap zones", ZONES.first { it.first == Prefs.tapZones.now() }.second) { nav.open(tapZonesScreen(Prefs.tapZones)) }; Line(); ToggleRow("Swipe to turn pages", Prefs.swipeTurns.now(), "Applies to paginated ebooks. Tap zones, buttons and continuous scrolling work independently.") { Prefs.swipeTurns.value = it }; Line()
            ToggleRow("Volume buttons turn pages", Prefs.volumeTurns.now(), "Volume down turns to the next page and volume up to the previous one. While audio plays, the buttons change the volume as usual.") { Prefs.volumeTurns.value = it }; Line()
            ToggleRow("Show status bar", Prefs.statusBar.now(), "Keeps the time and battery on screen while the reading controls are hidden.") { Prefs.statusBar.value = it }; Line(); ToggleRow("Open books with controls hidden", Prefs.openHidden.now()) { Prefs.openHidden.value = it }
        }
        GroupLabel("Narration highlight"); Card(pad = PaddingValues(14.dp)) { val now = Prefs.hlStyle.now(); HL_STYLES.chunked(2).forEach { r -> Row(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) { r.forEach { (id, n, d) -> Column(Modifier.weight(1f).outlined(now == id).pick(now == id, n) { Prefs.hlStyle.value = id }.padding(12.dp)) { HlArt(id); Text(n, Modifier.padding(top = 9.dp), style = T.rowBold); Text(d, style = T.small, color = pal.text2) } } } }; Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { MarkOptions() } }
        GroupLabel("Defaults"); Card { ActionRow("Reset to default settings", Lu.RotateCcw, danger = true) { reset = true } }; Footnote("These apply to every book. A book you change while reading keeps its own settings until you reset it.")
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
    Page("Tap zones", { nav.back() }) { item { ZONES.forEach { (id, n, d) -> Card(Modifier.padding(bottom = 12.dp).then(if (now == id) Modifier.border(2.dp, pal.accent, CardShape) else Modifier)) { Row(Modifier.fillMaxWidth().pick(now == id, n) { pref.value = id }.padding(18.dp), verticalAlignment = Alignment.CenterVertically) { ZoneArt(id, 66, 104); Column(Modifier.padding(start = 20.dp)) { Text(n, style = T.rowBold); Text(d, Modifier.padding(top = 5.dp), color = pal.text2) } } } }; Footnote("Books read from right to left turn the other way round.") } }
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
        GroupLabel("Layout"); Card(pad = PaddingValues(14.dp)) { Text("Reading style", Modifier.padding(bottom = 7.dp)); Segmented(PDF_STYLES.map { Seg(it.first, it.second) }, p.s("scrollMode"), quiet = true) { p.set("scrollMode", it) }; Text("Page spread", Modifier.padding(top = 14.dp, bottom = 7.dp)); Segmented(SPREADS.map { Seg(it.first, it.second) }, p.s("spread"), quiet = true) { p.set("spread", it) }; Text("Odd and Even set which page starts a pair. Auto shows pairs when the phone is held sideways.", Modifier.padding(top = 7.dp), style = T.small, color = pal.text2) }
        GroupLabel("Zoom"); Card(pad = PaddingValues(14.dp)) { val z = p.s("zoomMode"); Segmented(PDF_ZOOMS.map { Seg(it.first, it.second) }, z, quiet = true) { p.set("zoomMode", it) }; if (z == "custom") { var d by remember { mutableStateOf<Float?>(null) }; val v = d ?: (p.n("customScale") ?: 1.0).toFloat(); Gap(); SliderRow("Zoom", v, .25f..4f, "${(v * 100).roundToInt()}%", .05f, onDone = { d?.let { p.set("customScale", Math.round(it * 20) / 20.0) }; d = null }) { d = it } } }
        GroupLabel("Page"); Card(pad = PaddingValues(14.dp)) { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(9.dp)) { LOOKS.forEach { (id, n) -> LookCard(id, n, 58.dp) } }; Gap(); DimRow(Prefs.pdfDim); Row(Modifier.fillMaxWidth().clickable { Prefs.pdfCrop.toggle() }.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Crop margins", style = T.row); Text("Trims blank margins, the same on pages that face the same way. A page with content to its edges stays whole.", style = T.small, color = pal.text2) }; Switch(Prefs.pdfCrop.now()) } }
        Footnote("Auto turns the pages dark while the app is dark. The theme, the dimmer and crop margins stay on this phone, for every PDF.")
        GroupLabel("Defaults"); Card { ActionRow("Reset to default settings", Lu.RotateCcw, danger = true) { reset = true } }; Footnote("These apply to every PDF on this phone without a layout or zoom of its own. A document's rotation always stays with that document.")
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
        GroupLabel("Reading style"); Card { CBX_STYLES.forEachIndexed { i, (id, n, icon) -> if (i > 0) Line(); CheckRow(n, p.s("scrollMode") == id, icon = icon) { p.set("scrollMode", id) } } }
        GroupLabel("Page direction"); Segmented(listOf(Seg("ltr", "Left to right"), Seg("rtl", "Right to left")), p.s("direction"), quiet = true) { p.set("direction", it) }; Footnote("Choose right to left for manga.")
        GroupLabel("Fit"); Segmented(CBX_FITS.map { Seg(it.first, it.second) }, p.s("fitMode"), quiet = true) { p.set("fitMode", it) }; Footnote("Fit applies in paged mode. Scroll and Webtoon fill the width.")
        val z = ZONES.first { it.first == Prefs.comicTapZones.now() }
        GroupLabel("Tap zones"); Card { CardRow(z.second, z.third, onClick = { nav.open(tapZonesScreen(Prefs.comicTapZones)) }) { ZoneArt(z.first); Ic(Lu.ChevronRight, null, pal.text2, 19.dp, Modifier.padding(start = 8.dp).size(19.dp)) } }; Footnote("For Paged mode, on this phone only.")
        GroupLabel("Canvas"); Segmented(listOf(Seg("black", "Black"), Seg("gray", "Gray"), Seg("white", "White")), p.s("bgColor"), quiet = true) { p.set("bgColor", it) }
        GroupLabel("Night"); Card(pad = PaddingValues(14.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FILTERS.forEach { (id, n) -> FilterCard(id, n, Modifier.weight(1f)) } }; Gap(); DimRow(Prefs.comicDim) }; Footnote("The filter and the dimmer stay on this phone, for every comic.")
        GroupLabel("This device"); Card(pad = PaddingValues(14.dp)) { val s = Prefs.comicAutoScroll.now(); SliderRow("Auto-scroll", s, .25f..5f, "%.1f×".format(s), .1f) { Prefs.comicAutoScroll.value = it } }; Gap(8.dp)
        Card { ToggleRow("Crop margins", Prefs.comicCrop.now(), "Trims plain borders in paged mode. A page with art to its edges stays whole.") { Prefs.comicCrop.value = it }; Line(); ToggleRow("Auto-advance", p.b("autoAdvance"), "In paged mode, turning past the last page opens the next issue in the series.") { p.set("autoAdvance", it) } }; Footnote("Tap zones, auto-scroll and crop margins stay on this phone, for every comic.")
        GroupLabel("Defaults"); Card { ActionRow("Reset to default settings", Lu.RotateCcw, danger = true) { reset = true } }; Footnote("These apply to every comic. A comic you change while reading keeps its own settings until you reset it.")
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
        GroupLabel("On-device voices"); Card { ToggleRow("System voices", Prefs.systemVoices.now(), "Use voices installed on this phone. Turn on system voices to listen without a network connection.") { Prefs.systemVoices.value = it } }
        GroupLabel("Default voice"); Card { LinkRow("Current voice", voice?.let { "${it.name} · ${it.group} · ${if (it.onPhone) "On this phone" else it.providerName}" } ?: "Chosen for the language of each book") { voices = true } }; Footnote("Books use this voice unless a different voice is saved from the reader.")
        GroupLabel("Playback speed"); Card(pad = PaddingValues(14.dp)) { Stepper(speed(v), big = true, canDown = v > .5f, canUp = v < 4f, onDown = { pace(v - .05f) }, onUp = { pace(v + .05f) }); Gap(); Presets(SPEEDS.map { it to speed(it) }, v, 4) { pace(it) } }
        GroupLabel("Paragraph pause"); Card(pad = PaddingValues(14.dp)) { val at = PAUSES.indexOfFirst { it.first == pause }.coerceAtLeast(0); Stepper(PAUSES[at].second, big = true, canDown = at > 0, canUp = at < PAUSES.lastIndex, onDown = { Prefs.paragraphPause.value = PAUSES[at - 1].first }, onUp = { Prefs.paragraphPause.value = PAUSES[at + 1].first }); Gap(); Presets(PAUSES, pause, 3) { Prefs.paragraphPause.value = it } }; Footnote("Paragraph pause adds silence after each paragraph before narration continues.")
        GroupLabel("Listening position"); Card { ToggleRow("Show last listening position", Prefs.showLastListened.now(), "When you start listening elsewhere in a book, offer a shortcut to where it last stopped.") { Prefs.showLastListened.value = it } }
    } }
    if (voices) VoiceSheet(voice, java.util.Locale.getDefault().language, { voices = false }) { Prefs.voice.value = it.json; send() }
}

// AI

fun photoScansScreen(): Screen = Screen("photo-scans") { _ ->
    val nav = LocalNav.current; val now = Prefs.photoScans.now(); var ask by remember { mutableStateOf<String?>(null) }; Session.info.nowState(); val ai = aiScans
    Page("Photo scans", { nav.back() }) { item {
        Card { SCANS.forEachIndexed { i, (id, n, d) -> if (i > 0) Line(); CheckRow(n, (if (ai) now else "device") == id, d, enabled = id == "device" || ai) { if (id == "device" || Prefs.photoConsent.value) Prefs.photoScans.value = id else ask = id } } }
        if (!ai) Footnote("Your server doesn't read photos with AI right now, so this device reads them. An admin can turn it on under AI in the web app.")
    } }
    ask?.let { id -> Confirm("Send photos to your server?", "Photos you take in the scanner go to your server's AI, which may pass them to the AI company your server uses.", "Allow", danger = false, onClose = { ask = null }) { Prefs.photoConsent.value = true; Prefs.photoScans.value = id } }
}

fun readingHelpScreen(): Screen = Screen("reading-help") { _ ->
    val nav = LocalNav.current; Session.info.nowState(); val ai = Help.offered; val on = ai && Prefs.readingHelp.now(); var ask by remember { mutableStateOf(false) }
    Page("Reading help", { nav.back() }) { item {
        Card { CheckRow("Off", !on, "No passages leave this phone, so Ask the Book and Story recap are not offered.") { Prefs.readingHelp.value = false }; Line(); CheckRow("Your server's AI", on, "Passages from the pages you've read go to your server's AI, which writes the answers.", enabled = ai) { if (!on) ask = true } }
        if (on) { Gap(16.dp); Card { ToggleRow("Write descriptions automatically", Prefs.autoDescribe.now(), "Constellations describes a person, place or term as soon as you open it.") { Prefs.autoDescribe.value = it } } }
        if (!ai) Footnote("Your server doesn't offer reading help right now, so nothing is written. An admin can turn it on under AI in the web app.")
    } }
    if (ask) Consent({ ask = false }) { ask = false; Prefs.readingHelp.value = true }
}

/** What changed on the server, as the server tells it. */
fun releaseNotesScreen(): Screen = Screen("release-notes") { e ->
    val nav = LocalNav.current; val context = LocalContext.current; val l = e.hold { Loader(e.scope) { Api.obj("/release-notes").a("releases") } }; val list = l.data
    val info = Session.info.nowState()
    Page("What is new", { nav.back() }, onRefresh = { l.refresh(pull = true) }, refreshing = l.pulled) {
        // The server knows the notes of versions up to its own. Those of the newer one are on the project's page.
        if (info.b("updateAvailable")) item { Card { ExternalRow("BookOrbit ${info.str("latestVersion").removePrefix("v")}", "Its notes, and how to update", Lu.Rocket) { browse(context, "https://github.com/bookorbit/bookorbit/releases/tag/${info.str("latestVersion")}") } } }
        if (list == null) item { if (l.error != null) Failed(l.error!!.say()) { l.refresh() } else Loading() }
        else if (list.isEmpty()) item { Empty(Lu.Rocket, "No release notes", "Your server could not fetch them.") }
        else items(list.size) { i -> val r = list[i]
            SectionTitle("BookOrbit ${r.str("name").removePrefix("v")}") { app.perigee.core.localDay(r.s("date"))?.let { CountText(it.monthDayYear()) } }
            Card { r.a("highlights").forEachIndexed { n, h -> if (n > 0) Line(); CardRow(h.str("title"), h.s("body")) }; r.s("changelogUrl")?.let { u -> if (r.a("highlights").isNotEmpty()) Line(); ExternalRow("Everything in this version", null, Lu.FileText) { browse(context, u) } } }
        }
    }
}

// About

fun aboutScreen(): Screen = Screen("about") { _ ->
    val nav = LocalNav.current; val context = LocalContext.current; var licences by remember { mutableStateOf(false) }
    Page("About", { nav.back() }) { item {
        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) { AppIconArt(Prefs.appIcon.now(), 92.dp); Text("Perigee", Modifier.padding(top = 14.dp), style = T.bookTitle); Text("${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}", color = pal.text2); Text("Powered by BookOrbit", Modifier.padding(top = 12.dp), style = T.section, color = pal.accent) }
        Card(pad = PaddingValues(16.dp)) { Text("A reader and player for your own BookOrbit server. It is not made or supported by the BookOrbit project."); Gap(); Text("Everything the app fetches comes from your server. It has no ads, no accounts of its own, sends no crash reports and collects nothing.", color = pal.text2) }
        GroupLabel("Legal"); Card { ExternalRow("Privacy", "What the app keeps, and where it goes", Lu.Eye) { browse(context, "https://github.com/theBissonBison/bookorbit/blob/main/android/PRIVACY.md") }; Line(); ExternalRow("Source code", "GNU Affero General Public License, version 3", Lu.FileText) { browse(context, "https://github.com/theBissonBison/bookorbit") }; Line(); ExternalRow("BookOrbit", "The server this app is for", Lu.Orbit) { browse(context, "https://github.com/bookorbit/bookorbit") }; Line(); LinkRow("Open source parts", "What this app is built with", Lu.Library) { licences = true } }
    } }
    if (licences) Sheet({ licences = false }, "Open source parts", tall = true) { Card { PARTS.forEachIndexed { i, (n, l, u) -> if (i > 0) Line(); ExternalRow(n, l) { browse(context, u) } } } }
}
private val PARTS = listOf(
    Triple("foliate-js", "MIT. The engine that draws ebooks", "https://github.com/johnfactotum/foliate-js"), Triple("AndroidX, Jetpack Compose, Media3, CameraX", "Apache 2.0", "https://developer.android.com/jetpack"), Triple("Kotlin and its libraries", "Apache 2.0", "https://kotlinlang.org"), Triple("OkHttp", "Apache 2.0", "https://square.github.io/okhttp/"), Triple("Coil", "Apache 2.0", "https://coil-kt.github.io/coil/"),
    Triple("Socket.IO client", "MIT", "https://github.com/socketio/socket.io-client-java"), Triple("PDFium and pdfiumandroid", "BSD 3-Clause and Apache 2.0", "https://github.com/johngray1965/PdfiumAndroidKt"), Triple("Lucide icons", "ISC", "https://lucide.dev"), Triple("ML Kit text and barcode reading", "Google terms. Runs on the phone only", "https://developers.google.com/ml-kit/terms"), Triple("Nord colours", "MIT", "https://www.nordtheme.com"),
)
