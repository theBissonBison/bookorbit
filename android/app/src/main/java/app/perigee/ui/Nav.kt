package app.perigee.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.net.FromCache
import app.perigee.net.NotCached
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab(val label: String, val icon: ImageVector) { Home("Home", Lu.House), Library("Library", Lu.Library), Downloads("Downloads", Lu.Download), Search("Search", Lu.Search), You("You", Lu.CircleUser) }

/** A screen. Its [content] is drawn while it is on top of its tab. Full-screen ones hide the bottom bar. */
@Stable
class Screen(val name: String, val full: Boolean = false, val content: @Composable (Entry) -> Unit)

/** A screen in a stack, with the data it loaded. It lives until the user goes back, also while the phone is turned. */
@Stable
class Entry(val screen: Screen) {
    val key = "${screen.name}#${next++}"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("Perigee", screen.name, e) })
    private val held = HashMap<String, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <V : Any> hold(name: String = "main", make: () -> V): V = held.getOrPut(name, make) as V
    fun close() { scope.cancel(); held.clear() }

    private companion object { var next = 0 }
}

private const val MEMORY = 10 * 60_000L

/** Five tabs, each with its own stack of pages. */
@Stable
class Nav(private val roots: Map<Tab, Screen>) {
    private val stacks: Map<Tab, SnapshotStateList<Entry>> = roots.mapValues { mutableStateListOf(Entry(it.value)) }
    var tab by mutableStateOf(Tab.Home)
        private set
    val stack: SnapshotStateList<Entry> get() = stacks.getValue(tab)
    val top: Entry get() = stack.last()
    /** Goes up when the active tab is tapped again, which scrolls its first page to the top. */
    val again = mutableStateMapOf<Tab, Int>()
    var direction by mutableIntStateOf(0)
        private set
    /** The audiobook player slides up over everything. */
    var player by mutableStateOf(false)

    fun open(screen: Screen) { direction = 1; stack += Entry(screen) }
    fun replace(screen: Screen) { val old = stack.removeAt(stack.lastIndex); stack += Entry(screen); old.close() }
    fun back(): Boolean {
        if (stack.size <= 1) return false
        direction = -1
        stack.removeAt(stack.lastIndex).close()
        return true
    }
    /** When a tab was last looked at. After ten minutes it starts at its first page again, and Home always does. */
    private val left = HashMap<Tab, Long>()
    private fun leave() { left[tab] = android.os.SystemClock.elapsedRealtime() }
    private fun shut(t: Tab) { val s = stacks.getValue(t); while (s.size > 1) s.removeAt(s.lastIndex).close() }
    fun select(t: Tab) {
        if (t == tab) {
            direction = -1
            shut(t)
            again[t] = (again[t] ?: 0) + 1
        } else {
            direction = 0; leave()
            if (t == Tab.Home || android.os.SystemClock.elapsedRealtime() - (left[t] ?: 0) > MEMORY) shut(t)
            tab = t
        }
    }
    /** Shows a page inside a tab, from a notification or a shortcut. */
    fun show(t: Tab, screen: Screen? = null) {
        direction = 0; if (t != tab) leave()
        tab = t
        if (screen != null) stack += Entry(screen)
    }
    /** Every tab starts over, so that after signing out no page still shows something of the account. */
    fun reset() { close(); stacks.forEach { (t, s) -> s.clear(); s += Entry(roots.getValue(t)) }; tab = Tab.Home; direction = 0; player = false }
    fun entries(): Set<String> = stacks.values.flatten().mapTo(HashSet()) { it.key }
    fun close() = stacks.values.flatten().forEach { it.close() }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("no Nav") }

/**
 * Loads something for a screen. The last saved copy shows at once, the server's answer replaces it, and it loads again
 * when one of [on] happens.
 */
@Stable
class Loader<T : Any>(private val scope: CoroutineScope, private val on: (Event) -> Boolean = { it == Event.Resume }, private val early: suspend () -> T? = { null }, private val load: suspend () -> T) {
    var data by mutableStateOf<T?>(null, referentialEqualityPolicy())
    var error by mutableStateOf<Throwable?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** True only while the user pulled down to refresh. */
    var pulled by mutableStateOf(false)
        private set
    private var job: Job? = null

    init {
        refresh()
        scope.launch { Bus.events.collect { if (on(it)) { delay(120); refresh() } } }
    }

    fun refresh(pull: Boolean = false) {
        job?.cancel()
        if (pull) pulled = true
        job = scope.launch {
            busy = true
            try {
                // Also when this is not the first try: whatever ended the one before must not leave the screen empty until the server answers.
                if (data == null) try { data = early() ?: withContext(FromCache()) { load() } } catch (e: CancellationException) { throw e } catch (_: NotCached) { } catch (_: Exception) { }
                val fresh = load(); val shown = data
                // Comparing two large answers takes a while, so that is not done where the screen is drawn. What did not change is not drawn again.
                if (shown == null || !withContext(Dispatchers.Default) { fresh == shown }) data = fresh
                error = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e } finally { busy = false; pulled = false }
        }
    }
}

/** Runs something once for as long as a composable is shown. */
@Composable
fun WhileShown(key: Any?, enter: () -> Unit, leave: () -> Unit) = DisposableEffect(key) { enter(); onDispose(leave) }
