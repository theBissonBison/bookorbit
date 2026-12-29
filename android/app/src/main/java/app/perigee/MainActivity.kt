package app.perigee

import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import app.perigee.audio.Player
import app.perigee.core.AppScope
import app.perigee.core.a
import app.perigee.core.jo
import app.perigee.data.Book
import app.perigee.data.Orders
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.net.NotCached
import app.perigee.net.Session
import app.perigee.notify.AskForNotes
import app.perigee.notify.Notify
import app.perigee.ui.Ask
import app.perigee.ui.BookSheets
import app.perigee.ui.LocalNav
import app.perigee.ui.Nav
import app.perigee.ui.Screen
import app.perigee.ui.Tab
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.screens.*
import app.perigee.ui.theme.Bars
import app.perigee.ui.theme.PerigeeTheme
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Ahead
import app.perigee.work.Start
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Page-turn keys go to the open reader first. Returns true when the reader used the key. */
var keyListener: ((KeyEvent) -> Boolean)? = null

/** Holds the pages, so they survive turning the phone. */
class Shell : ViewModel() {
    val nav = Nav(mapOf(Tab.Home to homeScreen(), Tab.Library to libraryScreen(), Tab.Search to searchScreen(), Tab.Requests to requestsTab(), Tab.You to youScreen()))
    override fun onCleared() = nav.close()
}

class MainActivity : ComponentActivity() {
    private val shell: Shell by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { shell.nav.tab == Tab.Home && shell.nav.stack.size == 1 && Start.hold() }
        super.onCreate(savedInstanceState)
        // It is asked again after every turn of the phone. The two colours are Android's own, for phones with three buttons.
        val dark = { r: Resources -> Bars.dark ?: (r.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) }
        enableEdgeToEdge(SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT, dark), SystemBarStyle.auto(Color.argb(0xe6, 0xff, 0xff, 0xff), Color.argb(0x80, 0x1b, 0x1b, 0x1b), dark))
        if (savedInstanceState == null) handle(intent)
        setContent { PerigeeTheme { Root(shell.nav) } }
    }

    override fun onResume() { super.onResume(); val nav = shell.nav; Notify.onPage = { id -> !nav.player && (nav.top.screen.name == "order:$id" || nav.tab == Tab.Requests && nav.stack.size == 1) } }
    override fun onPause() { Notify.onPage = null; super.onPause() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean { Ahead.touched = SystemClock.uptimeMillis(); return super.dispatchTouchEvent(event) }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = if (keyListener?.invoke(event) == true) true else super.dispatchKeyEvent(event)

    private fun handle(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> { val target = intent.getStringExtra("open"); if (target != null) go(target) else intent.data?.let { pendingLink.value = it } }
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { shared(listOf(it)) }
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { shared(it) }
        }
        intent.action = null
    }

    private fun shared(files: List<Uri>) {
        if (Session.state.value == Session.State.Out) return
        shell.nav.show(Tab.You, uploadsScreen(files))
    }

    private fun go(target: String) {
        if (Session.state.value == Session.State.Out) return
        val nav = shell.nav
        val id = target.substringAfter(':', "").toIntOrNull(); val what = target.substringBefore(':')
        // Nothing may lie over the page that is asked for. What reads or plays a book decides about the player itself.
        if (what !in setOf("player", "read", "continue")) { nav.player = false; Ask.collections = null; Ask.newCollection = null; Ask.email = null; Ask.rate = null; Ask.delete = null }
        when (what) {
            "player" -> if (Player.book != null) nav.player = true
            "downloads" -> nav.once(Tab.You, downloadsScreen())
            "uploads" -> nav.show(Tab.You, uploadsScreen(emptyList()))
            "requests" -> nav.once(Tab.Requests, requestsScreen(part = "mine"))
            "order" -> id?.let { nav.once(Tab.Requests, orderScreen(it)) }
            // The book an order became. Only the server knows which one, and when it can't say, the order's page is the next best.
            "ordered" -> id?.let { nav.show(Tab.Requests); lifecycleScope.launch { val book = withTimeoutOrNull(4000) { runCatching { Orders.get(it).book }.getOrNull() }; if (book != null) nav.once(Tab.Home, bookScreen(book, null)) else nav.once(Tab.Requests, orderScreen(it)) } }
            "search" -> nav.show(Tab.Search)
            "scan" -> nav.show(Tab.Search, scannerScreen())
            "book" -> id?.let { nav.show(Tab.Home, bookScreen(it, null)) }
            "read" -> id?.let { AppScope.launch { runCatching { Book.of(try { withContext(FromCache()) { Api.obj("/books/$it") } } catch (_: NotCached) { Api.obj("/books/$it") }) }.onSuccess { b -> nav.show(Tab.Home); nav.read(b) } } }
            "continue" -> AppScope.launch {
                Start.saved()?.current?.firstOrNull { it.id > 0 }?.let { nav.show(Tab.Home); nav.read(it); return@launch }
                runCatching { Api.query("/dashboard/scrollers/batch", jo("items" to listOf("continue-reading", "continue-listening").map { jo("id" to it, "type" to it, "limit" to 1) })).a("items").flatMap { it.a("books") }.map(Book::of).let(app.perigee.data.Versions::tidy).firstOrNull() }.getOrNull()?.let { nav.show(Tab.Home); nav.read(it) }
            }
        }
    }
    /** The same notification tapped twice opens one page, not two. */
    private fun Nav.once(tab: Tab, screen: Screen) { if (this.tab == tab && top.screen.name == screen.name) return; show(tab, screen) }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Root(nav: Nav) {
    val state = Session.state.nowState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(state) { if (state == Session.State.Out) nav.reset() }
    Box(Modifier.fillMaxSize().background(pal.middle).semantics { testTagsAsResourceId = true }) {
        CompositionLocalProvider(LocalNav provides nav) {
            if (state == Session.State.Out) SignInScreen() else {
                Frame(nav)
                BookSheets()
                AskForNotes()
                if (state == Session.State.KeyRefused) KeyRefused()
            }
        }
        if (state == Session.State.Out) ToastHost(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

/** Five tabs, the mini player above them, and whatever covers both. */
@Composable
private fun Frame(nav: Nav) {
    val holder = rememberSaveableStateHolder()
    val top = nav.top
    val full = top.screen.full
    val side = sideways()
    // A page that opens over a text field must not keep the keyboard of the one before it.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current; val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(top.key, nav.player) { if (full || nav.player || nav.stack.size > 1) { focus.clearFocus(); keys?.hide() } }
    val covered = nav.player && Player.book != null
    Back(nav.stack.size > 1) { nav.back() }
    Back(nav.stack.size == 1 && nav.tab != Tab.Home) { nav.select(Tab.Home) }

    val low = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mini = Player.book != null && !full
    // The book that is loaded stands in the side bar when there is one, so it covers nothing.
    val room = if (side) low else low + BAR + if (mini) 70.dp else 0.dp
    val rail by androidx.compose.animation.core.animateDpAsState(if (side && !full) RAIL + WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(androidx.compose.ui.platform.LocalLayoutDirection.current) else 0.dp, tween(180), label = "rail")
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBottomRoom provides if (full) low else room, LocalPageWidth provides androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp - (if (side && !full) RAIL else 0.dp)) {
            AnimatedContent(
                top, Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics { } else Modifier).padding(start = rail).then(if (rail > 0.dp) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Start)) else Modifier), contentKey = { it.key }, label = "page",
                transitionSpec = {
                    when {
                        nav.direction == 0 || targetState.screen.full != initialState.screen.full -> fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                        nav.direction > 0 -> (slideInHorizontally(tween(240)) { it / 5 } + fadeIn(tween(200))) togetherWith fadeOut(tween(160))
                        else -> fadeIn(tween(200)) togetherWith (slideOutHorizontally(tween(220)) { it / 5 } + fadeOut(tween(160)))
                    }
                },
            ) { entry -> holder.SaveableStateProvider(entry.key) { entry.screen.content(entry) } }
        }
        if (!full && side) {
            SideBar(nav, mini, Modifier.align(Alignment.CenterStart).then(if (covered) Modifier.clearAndSetSemantics { } else Modifier))
            Box(Modifier.align(Alignment.BottomCenter).padding(start = RAIL).navigationBarsPadding()) { ToastHost() }
        } else if (!full) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (covered) Modifier.clearAndSetSemantics { } else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
            ToastHost()
            if (mini) MiniPlayer(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { nav.player = true }
            BottomBar(nav)
        }
        AnimatedVisibility(nav.player && Player.book != null, enter = slideInVertically(tween(280)) { it }, exit = slideOutVertically(tween(240)) { it }) { PlayerScreen { nav.player = false } }
        if (full || nav.player) ToastHost(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 90.dp))
    }
}

private val BAR = 72.dp
private val RAIL = 84.dp

@Composable
private fun TabButton(t: Tab, nav: Nav, modifier: Modifier) {
    val on = nav.tab == t
    // The longest name fits at every size of letters.
    val scale = LocalDensity.current.fontScale; val most = (LocalConfiguration.current.screenWidthDp / 260f).coerceIn(1f, 1.4f)
    Column(modifier.testTag("tab-${t.name}").clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).clickable(role = Role.Tab) { nav.select(t) }.semantics(true) { selected = on }.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp, 30.dp).background(if (on) lerpColor(pal.card, pal.accent, if (pal.dark) .16f else .12f) else androidx.compose.ui.graphics.Color.Transparent, Pill), Alignment.Center) { Ic(t.icon, null, if (on) pal.accent else pal.text2, 23.dp) }
        Text(t.label, Modifier.padding(top = 3.dp), style = T.tiny.copy(fontSize = (12 * minOf(scale, most) / scale).sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), color = if (on) pal.accent else pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The tabs at the side, for a phone held sideways and for tablets. */
@Composable
private fun SideBar(nav: Nav, mini: Boolean, modifier: Modifier) = Column(
    modifier.fillMaxHeight().background(pal.card).windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Start + androidx.compose.foundation.layout.WindowInsetsSides.Vertical)).width(RAIL).padding(horizontal = 6.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState()), Arrangement.spacedBy(if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp > 560) 10.dp else 0.dp)) { Tab.entries.forEach { TabButton(it, nav, Modifier.fillMaxWidth()) } }
    if (mini) SidePlayer { nav.player = true }
}

/** The whole bar belongs to its tabs: beside a button or below it, the nearest one opens. */
@Composable
private fun BottomBar(nav: Nav) {
    val turned = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl; val tabs = if (turned) Tab.entries.reversed() else Tab.entries
    Row(
        Modifier.fillMaxWidth().background(pal.card).pointerInput(nav, turned) { detectTapGestures { nav.select(tabs[(it.x * tabs.size / size.width).toInt().coerceIn(tabs.indices)]) } }
            .border(androidx.compose.foundation.BorderStroke(.5.dp, pal.line.copy(alpha = .5f))).navigationBarsPadding().height(BAR).padding(horizontal = 4.dp),
        Arrangement.SpaceEvenly, Alignment.CenterVertically,
    ) { Tab.entries.forEach { TabButton(it, nav, Modifier.weight(1f).widthIn(max = 120.dp)) } }
}
