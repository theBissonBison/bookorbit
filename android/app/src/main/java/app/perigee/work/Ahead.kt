package app.perigee.work

import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import app.perigee.App
import app.perigee.audio.Asset
import app.perigee.audio.Player
import app.perigee.audio.Shelf
import app.perigee.audio.Sound
import app.perigee.core.AppScope
import app.perigee.core.Db
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.long
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Covers
import app.perigee.data.Kind
import app.perigee.data.Marks
import app.perigee.data.Versions
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.net.Offline
import app.perigee.net.Quietly
import app.perigee.net.Session
import app.perigee.reader.BookFiles
import app.perigee.reader.Paper
import app.perigee.reader.PictureSource
import app.perigee.ui.kit.Looks
import app.perigee.ui.kit.coverUrl
import app.perigee.ui.screens.libraryFirst
import app.perigee.ui.screens.loadHome
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How much the app may keep to open things quickly. Android may take all of it back when the phone gets full. */
object Room {
    fun free(): Long = StatFs(App.it.filesDir.path).availableBytes
    private fun used(name: String) = File(App.it.cacheDir, name).walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    /** A tenth of what is free, at most 3 GB. On a phone that is nearly full, nothing. */
    fun forSound(): Long = (free() + used("sound")).let { if (it < 1L shl 30) 0 else (it / 10).coerceAtMost(3L shl 30) }
    fun forBooks(): Long = (free() + used("reading")).let { if (it < 1L shl 30) 0 else (it / 20).coerceAtMost(600L shl 20) }
}

/**
 * Gets ready what is likely to be opened next, once the app itself has opened and nobody waits for anything. In this order: the books being
 * read, the reading page, the next minutes of the audiobooks being heard, the library, the books on Home, the other tabs, more covers, and more
 * hours of audio. Whenever a screen asks the server for something, all of this stands back.
 */
object Ahead {
    private var job: Job? = null
    private var last = 0L
    private var carAt = 0L
    private const val MINUTE = 60_000L; private const val HOUR = 60 * MINUTE; private const val DAY = 24 * HOUR

    fun go() {
        if (job?.isActive == true || Session.state.value != Session.State.In || System.currentTimeMillis() - last < 5 * MINUTE) return
        job = AppScope.launch(Dispatchers.Default + Quietly()) { try { work(); last = System.currentTimeMillis() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }
    fun stop() { job?.cancel(); job = null }

    /** Files, sound and masses of covers only where that costs nothing. */
    private fun plenty() = Prefs.getReady.value && (!Net.metered.value || Prefs.downloadMobile.value) && !App.it.getSystemService(PowerManager::class.java).isPowerSaveMode

    /** One thing after another. One that fails is left out, but without a connection everything waits for the next time. */
    private suspend fun step(run: suspend () -> Unit) { calm(); try { run() } catch (e: CancellationException) { throw e } catch (e: Offline) { throw e } catch (_: Exception) { } }
    suspend fun calm() { while (Api.busy || Player.hungry || SystemClock.uptimeMillis() - touched < 700) delay(60) }
    /** When the screen was touched last. Somebody who is tapping and scrolling should not feel any of this. */
    @Volatile var touched = 0L
    /** Asks for something unless the answer kept is young enough. */
    private suspend fun fresh(path: String, vararg query: Pair<String, Any?>, within: Long = HOUR) { if ((Api.age(path, *query) ?: Long.MAX_VALUE) > within) Api.get(path, *query) }

    private suspend fun work() {
        val home = Start.last ?: loadHome()
        val started = (home.current + home.rows["continue-reading"].orEmpty() + home.rows["continue-listening"].orEmpty()).distinctBy { it.id }.filter { it.id > 0 }
        val toRead = started.filter { it.primary != null && it.primary?.kind != Kind.Audio && it.primary?.kind != Kind.None }.take(5)
        // A book can be both read and heard.
        val toHear = (started.filter { it.primary?.kind == Kind.Audio } + home.rows["continue-listening"].orEmpty().filter { it.hasAudio && it.id > 0 }).distinctBy { it.id }.take(3)

        val first = (toRead.take(2) + toHear.take(1) + toRead + toHear).distinctBy { it.id }.map { it.id }
        for (id in first) step { Books.detail(id) }
        toRead.forEachIndexed { i, b -> reading(b.id); if (i == 0 && b.primary?.kind == Kind.Ebook) page() }
        if (toRead.drop(1).any { it.primary?.kind == Kind.Ebook }) page()
        toHear.forEachIndexed { i, b -> hearing(b.id, if (i == 0) 20 * MINUTE else 5 * MINUTE) }
        step { libraryFirst().let { covers(it, 60) } }
        // The car's list, and which books are versions of one another. Whoever drives off may have no connection by the time it is asked for.
        if (System.currentTimeMillis() - carAt > HOUR) step { Versions.sync(); carAt = System.currentTimeMillis() }
        for (b in home.rows.values.flatMap { it.take(6) }.distinctBy { it.id }.filter { it.id > 0 && it.id !in first }.take(if (plenty()) 30 else 8)) step { if ((Api.age("/books/${b.id}") ?: Long.MAX_VALUE) > DAY) Books.detail(b.id) }
        for (path in listOf("/libraries", "/collections", "/smart-scopes")) step { fresh(path) }
        if (Session.can("notification_access")) step { fresh("/notifications", "limit" to 50) }
        withContext(Dispatchers.IO) { Looks.save() }
        toHear.forEachIndexed { i, b -> if (plenty()) hearing(b.id, if (i == 0) 3 * HOUR else HOUR) }
        // Once a day is enough for these.
        val today = java.time.LocalDate.now().toString()
        if (plenty() && withContext(Dispatchers.IO) { Db.get("moreCovers") } != today) {
            for (p in 1..4) { var more = true; step { libraryFirst(p).let { more = it.size >= Books.PAGE; covers(it, 60) } }; if (!more) break }
            withContext(Dispatchers.IO) { Db.put("moreCovers", today) }
        }
    }

    /** What the reader asks for when this book opens, and the book itself. */
    private suspend fun reading(id: Int) {
        // Asked for again instead of kept, so that never more than one of these is in memory.
        val b = try { Book.of(withContext(FromCache()) { Books.detail(id) }) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        val f = b.primary ?: return
        step { Marks.highlights(b.id) }; step { Api.get("/books/${b.id}/bookmarks") }; step { fresh("/reader/defaults") }; step { Api.get("/reader/preferences/${f.id}") }
        if (f.kind == Kind.Ebook) for (path in listOf("/fonts", "/server-fonts")) step { fresh(path) }
        if (!plenty() || Downloads.of(b.id)?.stored == true) return
        if (f.kind == Kind.Comic || f.format == "djvu") step { PictureSource.ahead(f, b.progress ?: 0.0) } else step { BookFiles.ahead(b, f) }
    }
    private suspend fun page() { delay(500); calm(); Paper.lay { calm() } }

    /** The next stretch of an audiobook, from where it was left. */
    private suspend fun hearing(id: Int, length: Long) {
        val m = Api.obj("/audiobooks/$id/manifest"); var at = 0L
        val assets = m.a("assets").sortedBy { it.long("sequence") }.map { a -> Asset(a.str("assetId"), a.long("fileId").toInt(), at, a.long("durationMs"), a.str("format")).also { at += it.length } }.ifEmpty { return }
        step { Api.get("/audiobooks/$id/bookmarks") }
        var place: Pair<String, Long>? = null
        step { Api.obj("/audiobooks/$id/playback-state").let { p -> p.s("assetId")?.let { place = it to p.long("positionMs") } } }
        if (!plenty() || Downloads.of(id)?.stored == true || Player.book?.id == id && Player.playing && length < HOUR) return
        // No more than a third of the room for one book, counting 64 MB for an hour.
        val room = Room.forSound() / 3 / (64L shl 20) * HOUR; if (room < length.coerceAtMost(HOUR)) return
        var i = assets.indexOfFirst { it.id == place?.first }.coerceAtLeast(0); var from = (place?.second ?: 0).coerceAtLeast(0); var left = length.coerceAtMost(room)
        while (left > 0 && i < assets.size) {
            val a = assets[i]; val n = left.coerceAtMost((a.length - from).coerceAtLeast(1000))
            step { Sound.fetch(Sound.item(id, a, m.str("revision"), null), (from - 30_000).coerceAtLeast(0), n + 30_000) }
            left -= n; i++; from = 0
        }
    }

    /** Fetches covers that are not here yet, without unpacking them. */
    private suspend fun covers(books: List<Book>, most: Int) {
        val loader = SingletonImageLoader.get(App.it)
        for (b in books.filter { it.hasCover }.take(most)) {
            val url = coverUrl(Covers.thumb(b))
            if (withContext(Dispatchers.IO) { runCatching { loader.diskCache?.openSnapshot(url)?.use { true } }.getOrNull() } == true) continue
            calm()
            loader.execute(ImageRequest.Builder(App.it).data(url).size(8).memoryCachePolicy(CachePolicy.DISABLED).build())
        }
    }

    fun size(): Long = Sound.size() + listOf("reading", "pages", "covers").sumOf { n -> File(App.it.cacheDir, n).walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
    /** Empties everything that is kept only for speed. */
    suspend fun clear() = withContext(Dispatchers.IO) { stop(); last = 0; carAt = 0; Db.put("moreCovers", null); Sound.clear(); listOf("reading", "pages").forEach { File(App.it.cacheDir, it).deleteRecursively() }; SingletonImageLoader.get(App.it).diskCache?.clear() }
}
