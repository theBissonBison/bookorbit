package app.perigee.audio

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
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
import androidx.media3.exoplayer.source.BundledExtractorsAdapter
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import app.perigee.App
import app.perigee.net.Api
import app.perigee.net.Server
import app.perigee.work.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File

/**
 * What was heard, and what is about to be heard, stays on the phone while there is room. The parts not listened to for the longest
 * time go first. Books that were downloaded are not in here: they are kept whole, and for good.
 */
@OptIn(UnstableApi::class)
object Sound {
    private val folder: File get() = File(App.it.cacheDir, "sound")
    @Volatile private var opened = false
    private val cache: SimpleCache by lazy { opened = true; SimpleCache(folder, LeastRecentlyUsedCacheEvictor(Room.forSound().coerceAtLeast(48L shl 20)), StandaloneDatabaseProvider(App.it)) }

    private fun source(client: okhttp3.Call.Factory): DataSource.Factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(Bites.Factory(OkHttpDataSource.Factory(client))).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    /** For the player: files on the phone as they are, everything else through the store. */
    fun source(): DataSource.Factory = DefaultDataSource.Factory(App.it, source(Api.sound))

    fun item(book: Int, asset: Asset, revision: String, stored: File?): MediaItem = MediaItem.Builder().setMediaId(asset.id).setUri(stored?.toURI()?.toString() ?: "${Server.BASE}/audiobooks/$book/assets/${asset.id}/content")
        .apply { if (stored == null) setCustomCacheKey("$book:${asset.id}:$revision") }.build()

    /**
     * Fetches a stretch of a file, with the parts of the index that a player needs for it. It reads the file the way the player will, so
     * exactly what the player will ask for is kept. What is here already is not fetched again.
     */
    suspend fun fetch(item: MediaItem, from: Long, length: Long): Unit = runInterruptible(Dispatchers.IO) { hear(item.localConfiguration!!, from * 1000, (from + length.coerceAtLeast(1000)) * 1000) }

    private fun hear(file: MediaItem.LocalConfiguration, from: Long, until: Long) {
        val data = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory { Patient(Bites(OkHttpDataSource.Factory(Api.quiet as okhttp3.Call.Factory).createDataSource())) }.createDataSource()
        val reader = BundledExtractorsAdapter(LongM4b.factory); val ear = Ear(); val next = PositionHolder(); var at = 0L; var aim: Long? = null; var there = from <= 0
        try {
            while (true) {
                val left = data.open(DataSpec.Builder().setUri(file.uri).setKey(file.customCacheKey).setPosition(at).build())
                reader.init(data, file.uri, data.responseHeaders, at, if (left == C.LENGTH_UNSET.toLong()) left else at + left, ear)
                aim?.let { reader.seek(at, it) }; aim = null
                var result = Extractor.RESULT_CONTINUE
                while (result == Extractor.RESULT_CONTINUE && (there || !ear.ready)) {
                    if (Thread.interrupted()) throw InterruptedException()
                    if (ear.time >= until) return
                    result = reader.read(next)
                }
                data.close()
                val map = ear.map
                if (!there && map != null && ear.ready) { if (!map.isSeekable) return; there = true; aim = from; at = map.getSeekPoints(from).first.position }
                else if (result == Extractor.RESULT_SEEK) at = next.position else return
            }
        } finally { reader.release(); runCatching { data.close() } }
    }

    /** Hears nothing but how far the sound has come. */
    private class Ear : ExtractorOutput {
        var map: SeekMap? = null
        var time = -1L
        private val tracks = mutableMapOf<Int, Track>()
        /** The player goes to its place once every track is described, which for some files is after a look at every chapter. Media3 breaks when that comes sooner. */
        val ready: Boolean get() = map != null && tracks.values.all { it.described }
        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { Track(if (type == C.TRACK_TYPE_AUDIO) this else null) }
        override fun endTracks() { }
        override fun seekMap(m: SeekMap) { map = m }
    }
    private class Track(private val ear: Ear?, private val real: TrackOutput = DiscardingTrackOutput()) : TrackOutput by real {
        var described = false
        override fun format(format: Format) { described = true; real.format(format) }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, data: TrackOutput.CryptoData?) { ear?.time = timeUs }
    }

    /** Throws away what is kept of one file. False when nothing is, so that was not the trouble. */
    fun forget(item: MediaItem): Boolean { val key = item.localConfiguration?.customCacheKey ?: return false; if (!opened || cache.getCachedSpans(key).isEmpty()) return false; cache.removeResource(key); return true }

    fun size(): Long = if (opened) cache.cacheSpace else folder.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    fun clear() { if (opened) cache.keys.toList().forEach { cache.removeResource(it) } else folder.deleteRecursively() }

    /** Stands back while a screen waits for the server, or the book that plays. */
    private class Patient(private val real: DataSource) : DataSource {
        override fun addTransferListener(l: TransferListener) = real.addTransferListener(l)
        override fun open(spec: DataSpec): Long { stand(); return real.open(spec) }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int { stand(); return real.read(buffer, offset, length) }
        override fun getUri(): Uri? = real.uri
        override fun getResponseHeaders(): Map<String, List<String>> = real.responseHeaders
        override fun close() = real.close()
        private fun stand() { var n = 0; while ((Api.busy || Player.hungry) && n++ < 200) Thread.sleep(40) }
    }
}
