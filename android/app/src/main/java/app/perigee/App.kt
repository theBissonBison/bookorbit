package app.perigee

import android.app.Application
import android.content.Context
import android.webkit.CookieManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.perigee.audio.Player
import app.perigee.audio.Queue
import app.perigee.audio.Sound
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Db
import app.perigee.core.Event
import app.perigee.core.Prefs
import app.perigee.core.Rescue
import app.perigee.core.Secrets
import app.perigee.core.s
import app.perigee.net.Api
import app.perigee.net.Live
import app.perigee.net.Server
import app.perigee.net.Session
import app.perigee.notify.Notify
import app.perigee.reader.Paper
import app.perigee.speech.Speech
import app.perigee.speech.Voices
import app.perigee.sync.Backup
import app.perigee.sync.Outbox
import app.perigee.system.Shortcuts
import app.perigee.system.Widget
import app.perigee.ui.kit.Looks
import app.perigee.work.Ahead
import app.perigee.work.Downloads
import app.perigee.work.Net
import app.perigee.work.Notes
import app.perigee.work.Start
import app.perigee.work.Uploads
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class App : Application(), SingletonImageLoader.Factory, androidx.work.Configuration.Provider {
    // Set up when something needs it, and not before the first picture.
    override val workManagerConfiguration = androidx.work.Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        it = this
        Prefs.init(this)
        Db.init(this)
        Rescue.init(this)
        Secrets.init(this)
        Server.load()
        Session.load()
        Start.begin()
        Net.watch(this)
        Voices.init(this)
        Speech.init(this)
        Downloads.init(this)
        Uploads.init(this)
        Player.init(this)
        Live.init()
        Notify.init()
        app.perigee.data.afterOrder = Notify::ordered
        AppScope.launch(Dispatchers.Default) { app.perigee.data.Versions.watch() }
        AppScope.launch(Dispatchers.IO) { Notes.channels(this@App); if (Session.state.value == Session.State.In) Queue.load(); Outbox.init(); Backup.init(); app.perigee.system.replaceGone(this@App); Db.trimCache() }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = arrived()
            override fun onStop(owner: LifecycleOwner) { Notify.left(); AppScope.launch(Dispatchers.IO) { Looks.save() }; AppScope.launch { Outbox.flush(); Backup.sync(); delay(20_000); if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { Live.close(); Ahead.stop() } } }
        })
    }

    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= TRIM_MEMORY_BACKGROUND) Paper.drop() }

    /** Pictures use the same signed-in connection as everything else. */
    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { Api.pictures })); add(SvgDecoder.Factory()) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, .2).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers")).maxSizeBytes(400L shl 20).build() }
        .crossfade(120).build()

    companion object {
        lateinit var it: App

        /** The app came to the front: a phone drops its connections in the background, so look again. */
        fun arrived() {
            if (Session.state.value != Session.State.In) return
            val first = !met; met = true
            AppScope.launch {
                // At the start Home asks for its books by itself, and everything else waits until they are there. Later every screen looks again.
                if (first) withTimeoutOrNull(5000) { Start.shown.await(); delay(300); Ahead.calm(); Start.over() }
                Outbox.flush()
                if (!first) Bus.send(Event.Resume)
                coroutineScope {
                    launch { runCatching { Session.updateUser(Api.obj("/auth/me")) } }
                    launch { runCatching { Session.updateInfo(Api.obj("/app-info")) } }
                    launch { runCatching { Api.obj("/user-preferences/display").let { p -> (p.s("placeholderCoverStyle") ?: (p["settings"] as? app.perigee.core.J)?.s("placeholderCoverStyle"))?.let { Prefs.webPlaceholder.value = it } } } }
                }
                withContext(Dispatchers.IO) { Live.connect(); Shortcuts.update(App.it) }
                Backup.sync()
                Widget.update(App.it)
                Notify.arrived(first)
                Ahead.go()
            }
        }
        private var met = false

        /** Removes everything of the account from this phone. The settings stay for whoever used them, and go when somebody else signs in. */
        suspend fun signOut() {
            withTimeoutOrNull(6000) { Outbox.flush(); Backup.sync() }
            Backup.rest()
            Ahead.stop()
            Notify.leave()
            Player.close()
            Speech.stop()
            app.perigee.audio.Shelf.forget()
            Live.close()
            if (!Session.withKey) runCatching { Api.post("/auth/logout") }
            Downloads.clear()
            Uploads.clear()
            withContext(Dispatchers.IO) {
                Db.clearAccount()
                SingletonImageLoader.get(App.it).let { l -> l.memoryCache?.clear(); l.diskCache?.clear() }
                Sound.clear()
                App.it.cacheDir.listFiles()?.forEach { f -> if (f.name != "covers" && f.name != "sound") f.deleteRecursively() }
                Api.forget(); Looks.forget(); Start.forget()
                CookieManager.getInstance().removeAllCookies(null)
            }
            Prefs.clearAccount(); app.perigee.data.Versions.forget()
            Queue.items.value = emptyList()
            Server.clear()
            Session.forget(); Backup.init()
            Notify.forget()
            Shortcuts.clear(App.it)
            Widget.update(App.it)
        }
    }
}
