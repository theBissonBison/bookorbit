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
import app.perigee.net.Session
import app.perigee.system.CoverProvider
import app.perigee.work.Downloads
import kotlinx.coroutines.Dispatchers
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

    /** How long the car waits for the server before it shows what is known already. */
    private const val PATIENCE = 5000L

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

    suspend fun children(id: String): List<MediaItem> = when {
        id == ROOT -> listOf(folder(LISTEN, "Listen", R.drawable.ic_headphones), folder(CHAPTERS, "Chapters", R.drawable.ic_chapters), folder(LIBRARY, "Library", R.drawable.ic_library), folder(PHONE, "Downloads", R.drawable.ic_download))
        id == LISTEN -> listen()
        id == CHAPTERS -> chapters()
        id == LIBRARY -> library()
        id == PHONE -> stored().map { book(it) }
        id == "authors" -> all().flatMap { b -> b.authors.map { it to b } }.groupBy({ it.first }, { it.second }).toSortedMap(String.CASE_INSENSITIVE_ORDER).map { (n, l) -> folder("author:$n", n, R.drawable.ic_person, count(l.size, "audiobook")) }
        id == "series" -> all().filter { it.series != null }.groupBy { it.series!! }.toSortedMap(String.CASE_INSENSITIVE_ORDER).map { (n, l) -> folder("series:$n", n, R.drawable.ic_series, count(l.size, "audiobook")) }
        id.startsWith("author:") -> id.removePrefix("author:").let { n -> all().filter { n in it.authors }.map { book(it) } }
        id.startsWith("series:") -> id.removePrefix("series:").let { n -> all().filter { it.series == n }.sortedBy { it.seriesNo?.toDoubleOrNull() ?: Double.MAX_VALUE }.map { book(it) } }
        else -> emptyList()
    }

    private suspend fun <X> known(ask: suspend () -> List<X>): List<X> =
        withTimeoutOrNull(PATIENCE) { runCatching { ask() }.getOrNull() } ?: runCatching { withContext(FromCache()) { ask() } }.getOrDefault(emptyList())

    private fun stored() = Downloads.all.value.values.filter { it.stored && it.audio }.sortedByDescending { it.opened ?: it.done ?: 0 }.map { it.book }
    private val audio get() = rule("format", "includesAny", AUDIO.toList())

    private suspend fun started(limit: Int): List<Book> = known { Api.obj("/dashboard/scrollers/continue-listening", "limit" to limit).a("books").map(Book::of) }

    /** What to go on with, and then what could be started. Without a connection the books on this phone come first. */
    private suspend fun listen(): List<MediaItem> {
        val here = Player.book
        val going = (listOfNotNull(here) + started(12)).distinctBy { it.id }.take(12).toMutableList()
        val ids = going.map { it.id }.toSet()
        val fresh = known { Books.page("/books/query", Books.body(0, Sort("addedAt", "desc"), listOf(audio), size = 60)).items }.filter { it.id !in ids && !it.started && it.status?.finished != true && it.status?.inProgress != true }.sortedByDescending { it.status == Status.WantToRead }.take(8)
        val offline = Api.offline.value
        val kept = if (offline) stored() else emptyList()
        if (offline) going.sortByDescending { g -> kept.any { it.id == g.id } }
        return going.map { book(it, "Continue listening") } + kept.filter { it.id !in ids }.map { book(it, "On this phone") } + fresh.filter { f -> kept.none { it.id == f.id } }.map { book(it, "Start something new") }
    }

    /** The current chapter is the first row, so nobody has to scroll for it. */
    private suspend fun chapters(): List<MediaItem> {
        val id = Player.book?.id ?: last() ?: return emptyList()
        val list = if (Player.book?.id == id) Player.chapters else known { Player.chaptersOf(id) }
        val at = if (Player.book?.id == id) Player.position else withContext(Dispatchers.IO) { parseObj(Db.get("audio:$id")).dbl("percent") / 100 * (list.lastOrNull()?.end ?: 0) }.toLong()
        val cover = (Player.book?.takeIf { it.id == id } ?: known { listOf(Book.of(Books.detail(id))) }.firstOrNull())?.let(CoverProvider::uri)
        val now = list.indexOfLast { at >= it.start }.coerceAtLeast(0)
        fun row(i: Int, group: String): MediaItem {
            val c = list[i]
            val done = if (i < now) 1.0 else if (i > now || c.length <= 0) 0.0 else ((at - c.start).toDouble() / c.length).coerceIn(0.01, .99)
            return MediaItem.Builder().setMediaId("chapter:$id:$i").setMediaMetadata(MediaMetadata.Builder().setTitle(c.title).setSubtitle(span(c.length)).setArtist(span(c.length)).setArtworkUri(cover).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER).setExtras(progress(done, group)).build()).build()
        }
        return list.indices.drop(now).map { row(it, if (it == now) "Now" else "Next") } + list.indices.take(now).map { row(it, "Earlier") }
    }

    private suspend fun library(): List<MediaItem> {
        val l = all()
        return listOfNotNull(if (l.isEmpty()) null else folder("authors", "Authors", R.drawable.ic_person), if (l.none { it.series != null }) null else folder("series", "Series", R.drawable.ic_series)) + l.map { book(it, "All audiobooks") }
    }

    private suspend fun all(): List<Book> = known {
        buildList { for (p in 0..9) { val page = Books.page("/books/query", Books.body(p, Sort("title", "asc"), listOf(audio), size = 100)); addAll(page.items); if (size >= page.total || page.items.isEmpty()) break } }
    }

    suspend fun search(q: String): List<Book> = known { Books.page("/books/query", Books.body(0, Sort("relevance", "desc"), listOf(audio), q, 30)).items }

    /** The book meant by "play" alone: the last one on this phone, or else the newest one the server or the phone knows. */
    suspend fun last(): Int? {
        if (Session.state.value != Session.State.In) return null
        return Prefs.lastPlayed.value.int("id").takeIf { it > 0 } ?: Prefs.lastHeard.value.takeIf { it > 0 } ?: started(1).firstOrNull()?.id ?: stored().firstOrNull()?.id
    }

    /** The row for a book of which only the number is known. */
    suspend fun row(id: Int): MediaItem = withTimeoutOrNull(800) { runCatching { withContext(FromCache()) { book(Book.of(Books.detail(id))) } }.getOrNull() } ?: MediaItem.Builder().setMediaId("book:$id").build()
}
