package app.perigee.audio

import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.preload.PreCacheHelper
import app.perigee.App
import app.perigee.net.Api
import app.perigee.net.Server
import app.perigee.work.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * What was heard, and what is about to be heard, stays on the phone while there is room. The parts not listened to for the longest
 * time go first. Books that were downloaded are not in here: they are kept whole, and for good.
 */
@OptIn(UnstableApi::class)
object Sound {
    private val folder: File get() = File(App.it.cacheDir, "sound")
    @Volatile private var opened = false
    private val cache: SimpleCache by lazy { opened = true; SimpleCache(folder, LeastRecentlyUsedCacheEvictor(Room.forSound().coerceAtLeast(48L shl 20)), StandaloneDatabaseProvider(App.it)) }
    private val threads by lazy { Executors.newFixedThreadPool(2) }

    private fun source(client: okhttp3.Call.Factory): DataSource.Factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(OkHttpDataSource.Factory(client)).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    /** For the player: files on the phone as they are, everything else through the store. */
    fun source(): DataSource.Factory = DefaultDataSource.Factory(App.it, source(Api.sound))

    fun item(book: Int, asset: Asset, revision: String, stored: File?): MediaItem = MediaItem.Builder().setMediaId(asset.id).setUri(stored?.toURI()?.toString() ?: "${Server.BASE}/audiobooks/$book/assets/${asset.id}/content")
        .apply { if (stored == null) setCustomCacheKey("$book:${asset.id}:$revision") }.build()

    /** Fetches a stretch of a file, with the index a player needs before it can start. What is here already is not fetched again. */
    suspend fun fetch(item: MediaItem, from: Long, length: Long): Unit = withContext(Dispatchers.Main) {
        withContext(Dispatchers.IO) { cache }
        suspendCancellableCoroutine { next ->
            var helper: PreCacheHelper? = null
            fun end(e: IOException?) { helper?.release(false); helper = null; if (next.isActive) if (e == null) next.resume(Unit) else next.resumeWith(Result.failure(e)) }
            val upstream = OkHttpDataSource.Factory(Api.quiet as okhttp3.Call.Factory)
            helper = PreCacheHelper.Factory(App.it, cache, DataSource.Factory { Patient(upstream.createDataSource()) }, Looper.getMainLooper()).setDownloadExecutor(threads).setListener(object : PreCacheHelper.Listener {
                override fun onPreCacheCompleted(item: MediaItem) = end(null)
                override fun onPrepareError(item: MediaItem, e: IOException) = end(e)
                override fun onDownloadError(item: MediaItem, e: IOException) = end(e)
            }).create(item).also { it.preCache(from, length.coerceAtLeast(1000)) }
            next.invokeOnCancellation { AppMain.post { helper?.release(false); helper = null } }
        }
    }

    /** Throws away what is kept of one file. False when nothing is, so that was not the trouble. */
    fun forget(item: MediaItem): Boolean { val key = item.localConfiguration?.customCacheKey ?: return false; if (!opened || cache.getCachedSpans(key).isEmpty()) return false; cache.removeResource(key); return true }

    fun size(): Long = if (opened) cache.cacheSpace else folder.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    fun clear() { if (opened) cache.keys.toList().forEach { cache.removeResource(it) } else folder.deleteRecursively() }

    private val AppMain by lazy { android.os.Handler(Looper.getMainLooper()) }

    /** Stands back while a screen waits for the server. */
    private class Patient(private val real: DataSource) : DataSource {
        override fun addTransferListener(l: TransferListener) = real.addTransferListener(l)
        override fun open(spec: DataSpec): Long { stand(); return real.open(spec) }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int { stand(); return real.read(buffer, offset, length) }
        override fun getUri(): Uri? = real.uri
        override fun getResponseHeaders(): Map<String, List<String>> = real.responseHeaders
        override fun close() = real.close()
        private fun stand() { var n = 0; while (Api.busy && n++ < 200) Thread.sleep(40) }
    }
}
