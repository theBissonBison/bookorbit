package app.perigee

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import app.perigee.audio.Player
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.a
import app.perigee.core.jo
import app.perigee.data.Book
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.net.NotCached
import app.perigee.net.Session
import app.perigee.ui.Ask
import app.perigee.ui.BookSheets
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.Nav
import app.perigee.ui.Tab
import app.perigee.ui.kit.*
import app.perigee.ui.read
import app.perigee.ui.screens.*
import app.perigee.ui.theme.PerigeeTheme
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Ahead
import app.perigee.work.Start
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Page-turn keys go to the open reader first. Returns true when the reader used the key. */
var keyListener: ((KeyEvent) -> Boolean)? = null

/** Holds the pages, so they survive turning the phone. */
class Shell : ViewModel() {
    val nav = Nav(mapOf(Tab.Home to homeScreen(), Tab.Library to libraryScreen(), Tab.Downloads to downloadsScreen(), Tab.Search to searchScreen(), Tab.More to moreScreen()))
    override fun onCleared() = nav.close()
}

class MainActivity : ComponentActivity() {
    private val shell: Shell by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { shell.nav.tab == Tab.Home && shell.nav.stack.size == 1 && Start.hold() }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent { PerigeeTheme { Root(shell.nav) } }
    }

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
        shell.nav.show(Tab.More, uploadsScreen(files))
    }

    private fun go(target: String) {
        if (Session.state.value == Session.State.Out) return
        val nav = shell.nav
        val id = target.substringAfter(':', "").toIntOrNull()
        when (target.substringBefore(':')) {
            "player" -> if (Player.book != null) nav.player = true
            "downloads" -> nav.show(Tab.Downloads)
            "uploads" -> nav.show(Tab.More, uploadsScreen(emptyList()))
            "requests" -> nav.show(Tab.More, requestsScreen(part = "mine"))
            "search" -> nav.show(Tab.Search)
            "scan" -> nav.show(Tab.Search, scannerScreen())
            "book" -> id?.let { nav.show(Tab.Home, bookScreen(it, null)) }
            "read" -> id?.let { AppScope.launch { runCatching { Book.of(try { withContext(FromCache()) { Api.obj("/books/$it") } } catch (_: NotCached) { Api.obj("/books/$it") }) }.onSuccess { b -> nav.show(Tab.Home); nav.read(b) } } }
            "continue" -> AppScope.launch {
                Start.saved()?.current?.firstOrNull { it.id > 0 }?.let { nav.show(Tab.Home); nav.read(it); return@launch }
                runCatching { Api.query("/dashboard/scrollers/batch", jo("items" to listOf("continue-reading", "continue-listening").map { jo("id" to it, "type" to it, "limit" to 1) })).a("items").flatMap { it.a("books") }.firstOrNull()?.let(Book::of) }.getOrNull()?.let { nav.show(Tab.Home); nav.read(it) }
            }
        }
    }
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
                Celebration(nav.top.screen.full || nav.player || WindowInsets.isImeVisible)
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
    var bar by remember { mutableStateOf(true) }
    val top = nav.top
    val full = top.screen.full
    val hide = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -6) bar = false else if (available.y > 6) bar = true
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(top.key) { bar = true }
    // A page that opens over a text field must not keep the keyboard of the one before it.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current; val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(top.key, nav.player) { if (full || nav.player || nav.stack.size > 1) { focus.clearFocus(); keys?.hide() } }
    val covered = nav.player && Player.book != null
    Back(nav.stack.size > 1) { nav.back() }
    Back(nav.stack.size == 1 && nav.tab != Tab.Home) { nav.select(Tab.Home) }

    val low = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mini = Player.book != null && !full
    val room = low + 76.dp + if (mini) 70.dp else 0.dp
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBottomRoom provides if (full) low else room) {
            AnimatedContent(
                top, Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics { } else Modifier).nestedScroll(hide), contentKey = { it.key }, label = "page",
                transitionSpec = {
                    when {
                        nav.direction == 0 || targetState.screen.full != initialState.screen.full -> fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                        nav.direction > 0 -> (slideInHorizontally(tween(240)) { it / 5 } + fadeIn(tween(200))) togetherWith fadeOut(tween(160))
                        else -> fadeIn(tween(200)) togetherWith (slideOutHorizontally(tween(220)) { it / 5 } + fadeOut(tween(160)))
                    }
                },
            ) { entry -> holder.SaveableStateProvider(entry.key) { entry.screen.content(entry) } }
        }
        if (!full) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (covered) Modifier.clearAndSetSemantics { } else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
            ToastHost()
            if (mini) MiniPlayer(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).then(if (bar) Modifier else Modifier.navigationBarsPadding())) { nav.player = true }
            AnimatedVisibility(bar, enter = slideInVertically { it }, exit = slideOutVertically { it }) { BottomBar(nav) }
        }
        AnimatedVisibility(nav.player && Player.book != null, enter = slideInVertically(tween(280)) { it }, exit = slideOutVertically(tween(240)) { it }) { PlayerScreen { nav.player = false } }
        if (full || nav.player) ToastHost(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 90.dp))
    }
}

@Composable
private fun BottomBar(nav: Nav) = Row(
    Modifier.fillMaxWidth().background(pal.card).border(androidx.compose.foundation.BorderStroke(.5.dp, pal.line.copy(alpha = .5f))).navigationBarsPadding().height(76.dp).padding(horizontal = 4.dp),
    Arrangement.SpaceEvenly, Alignment.CenterVertically,
) {
    Tab.entries.forEach { t ->
        val on = nav.tab == t
        Column(Modifier.weight(1f).widthIn(max = 120.dp).testTag("tab-${t.name}").clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).clickable(role = Role.Tab) { nav.select(t) }.semantics(true) { selected = on }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(56.dp, 32.dp).background(if (on) (if (pal.dark) lerpColor(pal.card, pal.accent, .16f) else lerpColor(pal.card, pal.accent, .12f)) else androidx.compose.ui.graphics.Color.Transparent, Pill), Alignment.Center) { Ic(t.icon, null, if (on) pal.accent else pal.text2, 23.dp) }
            Text(t.label, Modifier.padding(top = 4.dp), style = T.tiny.copy(fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, letterSpacing = .3.sp), color = if (on) pal.accent else pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
