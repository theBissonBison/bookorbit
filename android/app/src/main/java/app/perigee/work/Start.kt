package app.perigee.work

import android.os.SystemClock
import app.perigee.App
import app.perigee.core.AppScope
import app.perigee.data.Covers
import app.perigee.net.FromCache
import app.perigee.net.Session
import app.perigee.ui.kit.Looks
import app.perigee.ui.kit.coverUrl
import app.perigee.ui.screens.HomeData
import app.perigee.ui.screens.loadHome
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Size
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The first picture. Android needs a moment to start an app and build its window. In that moment, on other threads, what Home showed the
 * last time is read together with its covers, so the app opens with everything in place. The server is asked right after.
 */
object Start {
    private var home: Deferred<HomeData?>? = null
    /** What Home shows now. */
    @Volatile var last: HomeData? = null
    /** What Home showed the last time. Null when nothing is saved. */
    suspend fun saved(): HomeData? = last ?: home?.await()
    /** Home is there, so what it showed before is not needed any more. */
    fun over() { home = null }
    /** After signing out nothing of the account stays, in memory either. */
    fun forget() { home = null; last = null }
    /** Done when Home can be seen. */
    val shown = CompletableDeferred<Unit>()
    private var waitingSince = 0L

    fun begin() {
        if (Session.state.value != Session.State.In) return
        home = AppScope.async(Dispatchers.Default) {
            async(Dispatchers.IO) { app.perigee.data.Versions.groups.value }.await()
            val looks = async(Dispatchers.IO) { runCatching { Looks.load() } }
            val data = runCatching { withContext(FromCache()) { loadHome() } }.getOrNull()
            looks.await()
            if (data != null) withTimeoutOrNull(250) { covers(data) }
            data
        }
    }

    /** The covers at the top of Home, unpacked. Only from the phone: nothing here waits for the server. */
    private suspend fun covers(d: HomeData) = coroutineScope {
        val loader = SingletonImageLoader.get(App.it)
        (d.current.take(3) + d.rows["continue-reading"].orEmpty().take(3)).filter { it.hasCover }.distinctBy { it.id }.map { b ->
            async(Dispatchers.IO) { loader.execute(ImageRequest.Builder(App.it).data(coverUrl(Covers.thumb(b))).size(Size.ORIGINAL).networkCachePolicy(CachePolicy.DISABLED)
                // Handing pictures to the graphics chip has to wait for it to wake up. These few are drawn from ordinary memory.
                .allowHardware(false).build()) }
        }.awaitAll()
    }

    /** Whether Android's opening picture stays a moment longer, because Home is about to be ready. Never for long. */
    fun hold(): Boolean {
        val h = home ?: return false
        if (shown.isCompleted) return false
        val now = SystemClock.uptimeMillis(); if (waitingSince == 0L) waitingSince = now
        return now - waitingSince < 700 && !(h.isCompleted && last == null)
    }
}
