package app.perigee.audio

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import app.perigee.App
import app.perigee.BuildConfig
import app.perigee.R
import app.perigee.core.AppScope
import app.perigee.core.Db
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.count
import app.perigee.core.dbl
import app.perigee.core.int
import app.perigee.core.parseObj
import app.perigee.core.percent
import app.perigee.core.span
import app.perigee.data.AUDIO
import app.perigee.data.Book
import app.perigee.data.Books
import app.perigee.data.Sort
import app.perigee.data.Status
import app.perigee.data.rule
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.net.NotCached
import app.perigee.net.Session
import app.perigee.system.CoverProvider
import app.perigee.ui.screens.libraryFirst
import app.perigee.work.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The lists shown in the car. They are made for a glance: four tabs, big covers, what you were listening to first, and
 * never more than three taps to a book.
 */
@OptIn(UnstableApi::class)
internal object Shelf {
    const val ROOT = "root"
    const val LISTEN = "continue"
    const val CHAPTERS = "chapters"
    const val LIBRARY = "all"
    const val PHONE = "phone"
    private const val AGAIN = "again"

    /** How long the car waits for the server when there is nothing else to show, and when there is. */
    private const val PATIENCE = 5000L
    private const val GLANCE = 1200L

    /** By name: a car's own screen stops working when it is given the number of a picture. */
    private fun picture(@DrawableRes icon: Int): Uri = Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE).authority(BuildConfig.APPLICATION_ID).appendPath("drawable").appendPath(App.it.resources.getResourceEntryName(icon)).build()

    fun folder(id: String, title: String, @DrawableRes icon: Int = 0, line: String? = null): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setSubtitle(line).setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS)
            .setArtworkUri(if (icon == 0) null else picture(icon))
            .setExtras(if (icon == 0) null else Bundle().apply { putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM) }).build(),
    ).build()

    fun book(b: Book, group: String? = null): MediaItem {
        val live = Player.book?.id == b.id && Player.total > 0
        val done = if (live) Player.position * 100.0 / Player.total else b.progress ?: 0.0
        val finished = !live && b.status?.finished == true
        val started = !finished && done > 0
        val line = listOfNotNull(b.author, if (started) percent(done) else null).joinToString(" · ")
        val extras = progress(if (finished) 1.0 else done / 100, group).apply { if (Downloads.all.value[b.id]?.stored == true) putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED) }
        return MediaItem.Builder().setMediaId("book:${b.id}").setMediaMetadata(
            MediaMetadata.Builder().setTitle(b.title).setArtist(line).setSubtitle(line).setArtworkUri(CoverProvider.uri(b)).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK).setExtras(extras).build(),
        ).build()
    }

    private fun progress(done: Double, group: String?) = Bundle().apply {
        putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, when { done <= 0 -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED; done >= 1 -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED; else -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED })
        if (done > 0 && done < 1) putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, done)
        if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
    }

    private fun tabs() = listOf(folder(LISTEN, "Listen", R.drawable.ic_headphones), folder(CHAPTERS, "Chapters", R.drawable.ic_chapters), folder(LIBRARY, "Library", R.drawable.ic_library), folder(PHONE, "Downloads", R.drawable.ic_download))

    /** The list behind a number. Media3 looks it up before it lets a car follow the changes of a list, and without an answer the car never hears of any. */
    fun list(id: String): MediaItem? = when {
        id == ROOT -> folder(ROOT, "Perigee")
        id == "authors" -> folder(id, "Authors", R.drawable.ic_person)
        id == "series" -> folder(id, "Series", R.drawable.ic_series)
        id == AGAIN -> silent()
        id.startsWith("author:") || id.startsWith("series:") -> folder(id, id.substringAfter(':'))
        else -> tabs().firstOrNull { it.mediaId == id }
    }

    suspend fun children(id: String): List<MediaItem> = when {
        id == ROOT -> tabs()
        id == LISTEN -> listen()
        id == CHAPTERS -> chapters()
        id == LIBRARY -> library()
        id == PHONE -> stored().map { book(it) }
        id == AGAIN -> library().filter { it.mediaId != AGAIN }.also { PlaybackService.changed(LIBRARY) }
        id == "authors" -> all().books.flatMap { b -> b.authors.map { it to b } }.groupBy({ it.first }, { it.second }).toSortedMap(String.CASE_INSENSITIVE_ORDER).map { (n, l) -> folder("author:$n", n, R.drawable.ic_person, count(l.size, "audiobook")) }
        id == "series" -> all().books.filter { it.series != null }.groupBy { it.series!! }.toSortedMap(String.CASE_INSENSITIVE_ORDER).map { (n, l) -> folder("series:$n", n, R.drawable.ic_series, count(l.size, "audiobook")) }
        id.startsWith("author:") -> id.removePrefix("author:").let { n -> all().books.filter { n in it.authors }.map { book(it) } }
        id.startsWith("series:") -> id.removePrefix("series:").let { n -> all().books.filter { it.series == n }.sortedBy { it.seriesNo?.toDoubleOrNull() ?: Double.MAX_VALUE }.map { book(it) } }
        else -> emptyList()
    }

    /** What is being asked right now, and the last answers. */
    private val asked = HashMap<String, Deferred<List<Any>?>>()
    private val heard = HashMap<String, List<Any>>()
    private var again: Job? = null

    /** After signing out nothing of the account stays. */
    fun forget() { again?.cancel(); asked.clear(); heard.clear() }

    private suspend fun <X> attempt(ask: suspend () -> X): X? = try { ask() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null } catch (_: Exception) { null }

    /**
     * What the server says, or else what was kept of it. Null when there is neither. Nobody who drives can look into what went wrong. So an
     * answer that comes late is still shown once it is there, and a server that gives none is asked again.
     *
     * @param id tells one entry from another
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <X : Any> known(name: String, id: (X) -> Any, ask: suspend () -> List<X>): List<X>? {
        val answer = (asked[name]?.takeIf { it.isActive } ?: AppScope.async { attempt(ask)?.also { heard[name] = it } }.also { asked[name] = it }) as Deferred<List<X>?>
        val kept = attempt { withContext(FromCache()) { ask() } } ?: heard[name] as List<X>?
        withTimeoutOrNull(if (kept == null) PATIENCE else GLANCE) { answer.join() }
        if (answer.isCompleted) return answer.await().also { if (it == null || Api.offline.value) missed() } ?: kept
        AppScope.launch {
            val late = answer.await()
            if (late == null || Api.offline.value) missed()
            if (late != null && late.map(id) != kept?.map(id)) PlaybackService.changed()
        }
        return kept
    }

    /** Asks now and then until the server answers, for about two hours. Then the car looks at its lists again. */
    private fun missed() {
        if (again?.isActive == true) return
        again = AppScope.launch {
            var wait = 8_000L
            repeat(60) { delay(wait); wait = (wait * 2).coerceAtMost(120_000); if (!PlaybackService.watched) return@launch; if (attempt { everything() } != null && !Api.offline.value) { PlaybackService.changed(); return@launch } }
        }
    }

    private fun stored() = Downloads.all.value.values.filter { it.stored && it.audio }.sortedByDescending { it.opened ?: it.done ?: 0 }.map { it.book }
    private val audio get() = rule("format", "includesAny", AUDIO.toList())

    private suspend fun started(limit: Int): List<Book>? = known("started$limit", Book::id) { hearing(limit) }
    private suspend fun hearing(limit: Int) = Api.obj("/dashboard/scrollers/continue-listening", "limit" to limit).a("books").map(Book::of)

    /** What to go on with, and then what could be started. Without a connection the books on this phone come first. */
    private suspend fun listen(): List<MediaItem> = coroutineScope {
        val here = Player.book
        val new = async { known("new", Book::id) { Books.page("/books/query", Books.body(0, Sort("addedAt", "desc"), listOf(audio), size = 60)).items }.orEmpty() }
        val begun = started(12)
        val going = (listOfNotNull(here) + begun.orEmpty()).distinctBy { it.id }.take(12).toMutableList()
        val ids = going.map { it.id }.toSet()
        val fresh = new.await().filter { it.id !in ids && !it.started && it.status?.finished != true && it.status?.inProgress != true }.sortedByDescending { it.status == Status.WantToRead }.take(8)
        val offline = begun == null || Api.offline.value
        val kept = if (offline) stored() else emptyList()
        if (offline) going.sortByDescending { g -> kept.any { it.id == g.id } }
        val rows = going.map { book(it, "Continue listening") } + kept.filter { it.id !in ids }.map { book(it, "On this phone") } + fresh.filter { f -> kept.none { it.id == f.id } }.map { book(it, "Start something new") }
        rows.ifEmpty { if (offline) listOf(silent()) else rows }
    }

    /** The current chapter is the first row, so nobody has to scroll for it. */
    private suspend fun chapters(): List<MediaItem> {
        val id = Player.book?.id ?: last() ?: return emptyList()
        val list = if (Player.book?.id == id) Player.chapters else known("chapters$id", { it.title }) { Player.chaptersOf(id) }.orEmpty()
        val at = if (Player.book?.id == id) Player.position else withContext(Dispatchers.IO) { parseObj(Db.get("audio:$id")).dbl("percent") / 100 * (list.lastOrNull()?.end ?: 0) }.toLong()
        val cover = (Player.book?.takeIf { it.id == id } ?: known("book$id", Book::id) { listOf(Book.of(Books.detail(id))) }?.firstOrNull())?.let(CoverProvider::uri)
        val now = list.indexOfLast { at >= it.start }.coerceAtLeast(0)
        fun row(i: Int, group: String): MediaItem {
            val c = list[i]
            val done = if (i < now) 1.0 else if (i > now || c.length <= 0) 0.0 else ((at - c.start).toDouble() / c.length).coerceIn(0.01, .99)
            return MediaItem.Builder().setMediaId("chapter:$id:$i").setMediaMetadata(MediaMetadata.Builder().setTitle(c.title).setSubtitle(span(c.length)).setArtist(span(c.length)).setArtworkUri(cover).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER).setExtras(progress(done, group)).build()).build()
        }
        return list.indices.drop(now).map { row(it, if (it == now) "Now" else "Next") } + list.indices.take(now).map { row(it, "Earlier") }
    }

    private suspend fun library(): List<MediaItem> {
        val (l, whole) = all()
        return listOfNotNull(if (whole) null else silent(), if (l.isEmpty()) null else folder("authors", "Authors", R.drawable.ic_person), if (l.none { it.series != null }) null else folder("series", "Series", R.drawable.ic_series)) + l.map { book(it, if (whole) "All audiobooks" else "Known on this phone") }
    }

    /** Stands in a list that is empty or not whole, so that it does not look as if there were no books. */
    private fun silent() = folder(AGAIN, "Can’t reach your server", R.drawable.ic_again, "Tap to try again")

    /** @property whole false when the server never said which books there are */
    private data class All(val books: List<Book>, val whole: Boolean)

    /** Every audiobook. As long as the server never said which these are: those stored here, and those seen in the app's own lists. */
    private suspend fun all(): All {
        known("all", Book::id) { everything() }?.let { return All(it, true) }
        val seen = withContext(FromCache()) { buildList { for (p in 0..4) addAll(attempt { libraryFirst(p) } ?: break) } + attempt { hearing(12) }.orEmpty() }
        return All((stored() + seen.filter { it.hasAudio && it.stack < 2 }).distinctBy { it.id }.sortedBy { it.title.lowercase() }, false)
    }

    /** The audiobooks by name, a hundred at a time. The app does this ahead, so the car has its list before anybody drives. */
    suspend fun everything(): List<Book> = buildList {
        for (p in 0..9) {
            val page = try { Books.page("/books/query", Books.body(p, Sort("title", "asc"), listOf(audio), size = 100)) } catch (e: NotCached) { if (p == 0) throw e; break }
            addAll(page.items); if (size >= page.total || page.items.isEmpty()) break
        }
    }

    /** The server knows best what is meant. When it is silent, the words are looked for in the books that are known. */
    suspend fun search(q: String): List<Book> = withTimeoutOrNull(PATIENCE) { attempt { Books.page("/books/query", Books.body(0, Sort("relevance", "desc"), listOf(audio), q, 30)).items } } ?: run {
        val words = q.lowercase().split(Regex("\\W+")).filter { it.isNotEmpty() && it !in FILLERS }
        if (words.isEmpty()) emptyList() else all().books.filter { b -> "${b.title} ${b.author} ${b.series.orEmpty()}".lowercase().let { t -> words.all { it in t } } }
    }
    private val FILLERS = setOf("by", "the", "a", "an", "audiobook", "book")

    /** The book meant by "play" alone: the last one on this phone, or else the newest one the server or the phone knows. */
    suspend fun last(): Int? {
        if (Session.state.value != Session.State.In) return null
        return Prefs.lastPlayed.value.int("id").takeIf { it > 0 } ?: Prefs.lastHeard.value.takeIf { it > 0 } ?: started(1)?.firstOrNull()?.id ?: stored().firstOrNull()?.id
    }

    /** The row for a book of which only the number is known. */
    suspend fun row(id: Int): MediaItem = withTimeoutOrNull(800) { runCatching { withContext(FromCache()) { book(Book.of(Books.detail(id))) } }.getOrNull() } ?: MediaItem.Builder().setMediaId("book:$id").build()
}
