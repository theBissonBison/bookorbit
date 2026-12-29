package app.perigee.data

import androidx.compose.runtime.Immutable
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.d
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.l
import app.perigee.core.o
import app.perigee.core.s
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.trim
import kotlinx.serialization.json.JsonPrimitive

val AUDIO = setOf("m4b", "mp3", "m4a", "opus", "ogg", "flac")
val COMICS = setOf("cbz", "cbr", "cb7", "cbx")
val EBOOKS = setOf("epub", "kepub", "mobi", "azw3", "azw", "fb2", "fbz", "txt")
val DOCUMENTS = setOf("pdf", "djvu")

enum class Kind { Audio, Ebook, Pdf, Comic, None }

fun kindOf(format: String?): Kind = when (format?.lowercase()) {
    in AUDIO -> Kind.Audio
    in COMICS -> Kind.Comic
    in EBOOKS -> Kind.Ebook
    in DOCUMENTS -> Kind.Pdf
    else -> Kind.None
}

@Immutable
data class BookFile(val id: Int, val format: String?, val role: String, val size: Long, val name: String?, val seconds: Double?, val overlay: Boolean) {
    val kind: Kind get() = kindOf(format)
    val content: Boolean get() = role == "content" || role == "primary"

    companion object {
        fun of(j: J) = BookFile(j.int("id"), j.s("format")?.lowercase(), j.str("role"), j.l("sizeBytes") ?: 0, j.s("filename"), j.d("durationSeconds"), j.o("mediaOverlay")?.b("available") == true)
    }
}

enum class Status(val key: String, val label: String) {
    Unread("unread", "Unread"), WantToRead("want_to_read", "Want to read"), Reading("reading", "Reading"), Rereading("rereading", "Rereading"),
    OnHold("on_hold", "On hold"), Read("read", "Read"), Skimmed("skimmed", "Skimmed"), Abandoned("abandoned", "Abandoned");

    val inProgress: Boolean get() = this == Reading || this == Rereading
    val finished: Boolean get() = this == Read || this == Skimmed || this == Abandoned

    companion object {
        fun of(key: String?): Status? = entries.firstOrNull { it.key == key }
    }
}

/** A book as lists show it. The server's own object is kept in [raw], so a stored book shows the same offline. */
@Immutable
data class Book(
    val id: Int,
    val title: String,
    val subtitle: String?,
    val authors: List<String>,
    val narrators: List<String>,
    val library: Int?,
    val seriesId: Int?,
    val series: String?,
    val seriesNo: String?,
    val files: List<BookFile>,
    val rating: Double?,
    val progress: Double?,
    val status: Status?,
    val addedAt: String?,
    val coverVersion: String?,
    val hasCover: Boolean,
    val square: Boolean,
    val stack: Int,
    val editions: Int,
    val raw: J,
) {
    val author: String get() = authors.joinToString(", ").ifEmpty { "Unknown author" }
    /** The file that opens when nothing else is said. */
    val primary: BookFile? get() = files.firstOrNull { it.role == "primary" } ?: files.firstOrNull { it.content && it.kind != Kind.None } ?: files.firstOrNull { it.kind != Kind.None }
    val hasAudio: Boolean get() = files.any { it.kind == Kind.Audio && it.content }
    val readable: BookFile? get() = primary?.takeIf { it.kind != Kind.Audio } ?: files.firstOrNull { it.content && it.kind != Kind.Audio && it.kind != Kind.None }
    /** Whether going on means listening. A book that is both an ebook and an audiobook goes on the way it was used last. */
    val heard: Boolean get() = hasAudio && (readable == null || when (Prefs.ways.value.s("$id")?.substringBefore(' ')) { "audio" -> true; "text" -> false; else -> primary?.kind == Kind.Audio })
    val format: String? get() = primary?.format
    val started: Boolean get() = (progress ?: 0.0) > 0 && status?.finished != true
    val size: Long get() = files.filter { it.content }.sumOf { it.size }

    companion object {
        fun of(j: J): Book {
            val collapsed = j.o("collapsedSeries")
            return Book(
                id = j.int("id"),
                title = j.s("title")?.ifBlank { null } ?: j.a("files").firstNotNullOfOrNull { it.s("filename") }?.let(::fileTitle) ?: "Untitled",
                subtitle = j.s("subtitle"),
                authors = j.sl("authors").ifEmpty { j.a("authors").mapNotNull { it.s("name") } },
                narrators = j.sl("narrators").ifEmpty { j.o("audioMetadata")?.a("narrators")?.mapNotNull { it.s("name") }.orEmpty() },
                library = j.i("libraryId"),
                seriesId = j.i("seriesId"),
                series = j.s("seriesName"),
                seriesNo = j.s("seriesIndex")?.let { n -> n.toDoubleOrNull()?.let { trim(it) } ?: n },
                files = j.a("files").map(BookFile::of),
                rating = j.d("ratingExact") ?: j.d("rating"),
                progress = j.d("readingProgress"),
                status = Status.of(j.o("readStatus")?.s("status")),
                addedAt = j.s("addedAt"),
                coverVersion = j.s("coverVersion") ?: j.s("updatedAt"),
                hasCover = if (j.containsKey("hasCover")) j.b("hasCover") else j.containsKey("coverSource") && j.s("coverSource") != null,
                square = j.s("coverAspectRatio") == "1/1",
                stack = collapsed?.i("bookCount") ?: 0,
                editions = j.o("linked")?.let { it.i("memberCount") ?: (it.a("books").size + 1) } ?: 0,
                raw = j,
            )
        }

        /** For places that only know an id and a title, such as the queue or a statistic. */
        fun light(id: Int, title: String?, authors: List<String> = emptyList(), version: String? = null, hasCover: Boolean = true, format: String? = null) = Book(
            id, title ?: "Untitled", null, authors, emptyList(), null, null, null, null,
            listOfNotNull(format?.let { BookFile(0, it, "primary", 0, null, null, false) }), null, null, null, null, version, hasCover, false, 0, 0, app.perigee.core.EMPTY,
        )
    }
}

/** What to call a book whose file names no title. Newer servers do this themselves. */
fun fileTitle(name: String): String? = name.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { null }

/** Remembers whether [book] was read or heard last. Only books that can be both need it. */
fun used(book: Book, audio: Boolean) { if (book.hasAudio && book.readable != null) remember(mapOf(book.id to audio), System.currentTimeMillis() / 1000) }

/**
 * What the server knows: a book that is only among those being heard was not read, and the other way round. It lists a
 * book only after some progress, so what was done on this phone within the last day counts more.
 */
fun learnWays(read: List<Book>, heard: List<Book>, now: Long = System.currentTimeMillis() / 1000) {
    val r = read.map { it.id }.toSet(); val h = heard.map { it.id }.toSet(); val known = Prefs.ways.value
    remember((read + heard).filter { it.hasAudio && it.readable != null && (it.id in r) != (it.id in h) && now - (known.s("${it.id}")?.substringAfter(' ')?.toLongOrNull() ?: 0) > 86_400 }.associate { it.id to (it.id in h) }, 0)
}

private fun remember(new: Map<Int, Boolean>, at: Long) = synchronized(Prefs) {
    val old = Prefs.ways.value; val all = old.filterKeys { it.toIntOrNull() !in new } + new.map { (id, audio) -> "$id" to JsonPrimitive("${if (audio) "audio" else "text"} $at") }
    if (all != old) Prefs.ways.value = J(all.entries.toList().takeLast(300).associate { it.key to it.value })
}

data class Page(val items: List<Book>, val total: Int) {
    companion object {
        fun of(j: J) = Page(j.a("items").map(Book::of), j.int("total"))
    }
}

val FORMAT_COLOURS = mapOf(
    "epub" to 0xFF16A34A, "read-along" to 0xFF0F766E, "kepub" to 0xFF0D9488, "mobi" to 0xFF6366F1, "azw3" to 0xFF14B8A6, "azw" to 0xFF0EA5E9, "fb2" to 0xFFEC4899,
    "djvu" to 0xFF64748B, "txt" to 0xFF78716C, "pdf" to 0xFFDC2626, "cbz" to 0xFF3B82F6, "cbr" to 0xFFF97316, "cb7" to 0xFF8B5CF6, "m4b" to 0xFFF59E0B,
    "m4a" to 0xFFEAB308, "mp3" to 0xFF22C55E, "opus" to 0xFF06B6D4, "ogg" to 0xFF84CC16, "flac" to 0xFF10B981,
)
fun formatColour(format: String?): androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(FORMAT_COLOURS[format?.lowercase()] ?: 0xFF6B7280)

/** Highlight colours, in the order the reader shows them. */
val HIGHLIGHTS = listOf(
    "yellow" to "#FACC15", "green" to "#4ADE80", "blue" to "#38BDF8", "pink" to "#F472B6", "orange" to "#FB923C",
    "red" to "#F87171", "olive" to "#84CC16", "cyan" to "#22D3EE", "purple" to "#C084FC", "gray" to "#9CA3AF",
)
