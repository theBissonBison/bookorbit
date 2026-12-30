package app.perigee.data

import app.perigee.core.EMPTY
import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.bytes
import app.perigee.core.count
import app.perigee.core.d
import app.perigee.core.instant
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.languageName
import app.perigee.core.monthDay
import app.perigee.core.o
import app.perigee.core.objOrEmpty
import app.perigee.core.percent
import app.perigee.core.s
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.time
import app.perigee.core.trim
import app.perigee.core.weekday
import app.perigee.net.Api
import app.perigee.net.ApiError
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId

/** Called after something was ordered. What shows notifications asks for the permission then, because now it is clear what for. */
var afterOrder: ((Order) -> Unit)? = null

// The usual readers of numbers stumble over a text that only begins like one.
private fun J.whole(key: String): Int? = s(key)?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt()
private fun J.many(key: String): Long? = s(key)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.takeIf { d -> d.isFinite() }?.toLong() }

/** One version of a book as a public catalogue lists it: this narrator, this publisher, this year. [raw] is what the server sent and gets back. */
data class Edition(val raw: J) {
    val key = raw.str("key"); val provider = raw.str("provider"); val providerLabel = raw.str("providerLabel")
    val audio = raw.str("kind") == "audiobook"
    val title = raw.str("title").ifBlank { "Untitled" }; val subtitle = raw.s("subtitle")?.ifBlank { null }; val authors = raw.sl("authors").filter { it.isNotBlank() }; val narrators = raw.sl("narrators").filter { it.isNotBlank() }
    val publisher = raw.s("publisher")?.ifBlank { null }; val year = raw.whole("publishedYear"); val date = raw.s("publishedDate"); val language = raw.s("language")?.ifBlank { null }
    /** "unabridged", "abridged", "dramatized" or null when nobody says. */
    val recording = raw.s("recording"); val computerVoice = raw.b("computerVoice")
    val seconds = raw.many("durationSeconds"); val pages = raw.whole("pageCount"); val isbn = raw.s("isbn13"); val asin = raw.s("asin")
    val series = raw.s("seriesName"); val seriesIndex = raw.s("seriesIndex"); val cover = raw.s("coverUrl"); val description = raw.s("description")
    /** Nobody has rated it yet when a catalogue says 0. */
    val rating = raw.d("rating")?.takeIf { it > 0 && it <= 5 }; val ratings = raw.whole("ratingCount")?.takeIf { it > 0 }; val ratingForBook = raw.s("ratingFor") == "book"
    val inLibrary = raw.whole("inLibraryBookId"); val ordered = raw.whole("requestId")

    /** The same for every version of one work: the title without what stands behind it, and the author's last name. */
    val work: String get() = fold(title) + "|" + fold(authors.firstOrNull()?.trim()?.split(' ')?.last())
    /** A full mark from one person says less than 4.7 from a thousand. So ten middling ratings are added to each. */
    val score: Double? get() = rating?.let { r -> val n = ratings ?: 1; (r * n + 3.8 * 10) / (n + 10.0) }
    val byAuthor: String get() = people(authors) ?: "Unknown author"
    val readBy: String get() = people(narrators)?.let { "Read by $it" } ?: "Narrator not given"
    /** "2021 · Greywater Audio" */
    val made: String get() = listOfNotNull(year?.toString(), publisher).joinToString(" · ").ifEmpty { "Year and publisher not given" }
    val rated: String? get() = rating?.let { r -> String.format(java.util.Locale.US, "%.1f", r) + (ratings?.let { " from ${count(it, "rating")}" } ?: "") + if (ratingForBook) " of all versions" else "" }
}

private fun fold(s: String?): String = Normalizer.normalize(s.orEmpty().lowercase().split(':', '(', '[').firstOrNull { it.isNotBlank() }.orEmpty(), Normalizer.Form.NFKD).replace(MARKS, "").replace(OTHER, "")
private val MARKS = Regex("\\p{M}"); private val OTHER = Regex("[^\\p{L}\\p{N}]+")

/** "Ada, Ben and 6 more" */
fun people(names: List<String>, most: Int = 3): String? = when { names.isEmpty() -> null; names.size <= most + 1 -> names.joinToString(", "); else -> names.take(most).joinToString(", ") + " and ${names.size - most} more" }
/** "35 h 14 min". Null for what can't be the length of a book. */
fun lasts(seconds: Long?): String? = seconds?.takeIf { it in 1..18_000_000 }?.let { val m = maxOf(1, (it + 30) / 60); if (m < 60) "$m min" else if (m % 60 == 0L) "${m / 60} h" else "${m / 60} h ${m % 60} min" }
fun recordingName(r: String?): String? = when (r) { "unabridged" -> "Unabridged"; "abridged" -> "Abridged"; "dramatized" -> "Dramatized"; else -> null }
fun sameLanguage(a: String?, b: String?): Boolean = a != null && b != null && a.substringBefore('-').equals(b.substringBefore('-'), true)

enum class EditionSort(val label: String) { Best("Best match"), Newest("Newest"), Rated("Best rated") }

/** What a list of versions is narrowed down to. Something nobody knows does not pass: who wants an unabridged reading wants to be sure. */
data class EditionFilter(val whole: Boolean = false, val person: Boolean = false, val language: String? = null, val sort: EditionSort = EditionSort.Best) {
    fun fits(e: Edition) = (!e.audio || (!whole || e.recording == "unabridged") && (!person || !e.computerVoice && e.narrators.isNotEmpty())) && (language == null || sameLanguage(e.language, language))
    fun active(audio: Boolean) = language != null || audio && (whole || person)
    fun of(l: List<Edition>): List<Edition> = l.filter(::fits).let { f -> when (sort) { EditionSort.Best -> f; EditionSort.Newest -> f.sortedByDescending { it.date?.take(10) ?: it.year?.toString() ?: "" }; EditionSort.Rated -> f.sortedByDescending { it.score ?: -1.0 } } }
    fun cleared() = EditionFilter(sort = sort)
}

/** The versions of the work that fits best, and apart from them whatever else came up, one title after the other. [work] is that of the server's first answer. */
fun apart(l: List<Edition>, work: String?): Pair<List<Edition>, List<Edition>> = l.partition { it.work == work }.let { (own, rest) -> own to rest.groupBy { it.work }.values.flatten() }

/** One line of "you want" against "found". [verdict]: same, close, different, unknown. */
data class Compared(val field: String, val verdict: String, val wanted: String?, val found: String?) {
    val name: String get() = this.field.let { f -> when (f) { "duration" -> "Length"; "" -> "Other"; else -> f.replaceFirstChar(Char::uppercase) } }
    val word: String get() = when (verdict) { "same" -> "Same"; "close" -> "Close"; "different" -> "Different"; else -> "Not known" }
    /** For one line of a card: "Narrator: Selma Ward, you want Jonah Reed". */
    val line: String get() = if (found == null) "$name not given" + (wanted?.let { ", you want $it" } ?: "") else "$name: $found" + (wanted?.takeIf { verdict != "same" }?.let { ", you want $it" } ?: "")
    companion object { fun of(j: J) = Compared(j.str("field"), j.str("verdict", "unknown"), j.s("wanted")?.ifBlank { null }, j.s("found")?.ifBlank { null }) }
}

/** A download the server found and waits with until this person says yes. */
data class Offer(val raw: J) {
    val id = raw.str("id"); val release = raw.str("releaseTitle"); val source = raw.str("source"); val narrators = raw.sl("narrators"); val recording = raw.s("recording")
    val format = raw.s("format"); val kbps = raw.whole("bitrateKbps"); val bytes = raw.many("sizeBytes"); val seconds = raw.many("durationSeconds"); val estimated = raw.b("durationEstimated")
    val seeders = raw.whole("seeders"); val files = raw.whole("fileCount"); val posted = raw.s("postedAt"); val page = raw.s("infoUrl"); val match = (raw.whole("match") ?: 0).coerceIn(0, 100); val others = (raw.whole("others") ?: 0).coerceAtLeast(0)
    /** Without the lines that say nothing on either side. */
    val compare = raw.a("compare").map(Compared::of).filter { it.wanted != null || it.found != null }

    /** "Same title, author and narrator" */
    val same: String? get() = compare.filter { it.verdict == "same" }.map { it.name.lowercase() }.let { l -> when (l.size) { 0 -> null; 1 -> "Same ${l[0]}"; else -> "Same " + l.dropLast(1).joinToString(", ") + " and " + l.last() } }
    /** What to look at before saying yes, the worst first. Of what nobody knows only that which makes a version what it is. */
    val doubts: List<Compared> get() = compare.filter { it.verdict in setOf("different", "close") || it.verdict != "same" && it.wanted != null && it.field in setOf("title", "author", "narrator", "recording", "duration") }.sortedBy { when (it.verdict) { "different" -> 0; "close" -> 1; else -> 2 } }
    /** "92% match · M4B · 312 MB" */
    val brief: String get() = listOfNotNull("$match% match", format?.uppercase(), bytes?.takeIf { it > 0 }?.let { bytes(it) }).joinToString(" · ")
}

/** [state]: pending, searching, offered, waiting, fetching, downloading, importing, available, needs_review, failed, cancelled. */
data class Order(val raw: J) {
    val id = (raw.whole("requestId") ?: 0); val joined = raw.b("joined"); val state = raw.str("state", "searching")
    val edition = Edition(raw.o("edition") ?: EMPTY); val offer = raw.o("offer")?.let(::Offer); val note = raw.s("note")?.ifBlank { null }
    val searchedAt = raw.s("searchedAt"); val nextAt = raw.s("nextSearchAt"); val percent = raw.d("progressPercent")?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0); val book = raw.whole("bookId")
    val created = raw.s("createdAt"); val updated = raw.s("updatedAt")
    /** When the last piece of a download arrived, once the server calls it stalled. That is after an hour without anything new. */
    val stalledSince = instant(raw.s("stalledSince")).takeIf { state == "downloading" }; val stalled get() = stalledSince != null
    val open get() = state !in setOf("available", "failed", "cancelled")
    /** Whether this person has to say yes or no. */
    val asks get() = state == "offered" && offer != null && offer.id.isNotEmpty() && !joined
    /** Until something is being downloaded another version can still be chosen. */
    val changeable get() = state in setOf("pending", "searching", "offered", "waiting") && !joined

    val headline: String get() = when (state) {
        "pending" -> "Waits for approval"; "searching" -> "Looking for a download"; "offered" -> if (asks) "Is this the right one?" else "A download was found"; "waiting" -> "Nothing that fits yet"; "fetching" -> "Starting the download"
        "downloading" -> if (stalled) "Stalled" else "Downloading"; "importing" -> "Going into the library"; "available" -> "In your library"; "needs_review" -> "Needs a look"; "failed" -> "That did not work"; "cancelled" -> "Cancelled"; else -> "In progress"
    }
    fun explain(now: Instant = Instant.now()): String? = when (state) {
        "pending" -> note ?: "An administrator decides about it first."
        "searching" -> "The server searches in the background. You will be asked before anything is downloaded."
        "offered" -> if (joined) "The person who asked for it first decides." else null
        "waiting" -> listOfNotNull(note ?: "No download fits this version well enough.", again(now)).joinToString(" ")
        "fetching" -> "The server hands it to the download program."
        "downloading" -> stalledSince?.let { stalledFor(it, now) } ?: note
        "importing" -> "The download is complete."
        "needs_review" -> note ?: "The file arrived, but the server is not sure that it is the right one."
        "failed" -> note ?: "Look again, or choose another version."
        else -> note
    }
    /** "The server looks again tomorrow at 2:30 PM." */
    fun again(now: Instant = Instant.now()): String? {
        val t = instant(nextAt) ?: return null; if (t < now.plusSeconds(60)) return "The server looks again in a moment."
        val zone = ZoneId.systemDefault(); val day = t.atZone(zone).toLocalDate(); val days = day.toEpochDay() - now.atZone(zone).toLocalDate().toEpochDay()
        return "The server looks again " + (when { days <= 0 -> ""; days == 1L -> "tomorrow "; days < 7 -> "on ${day.weekday()} "; else -> "on ${day.monthDay()} " }) + "at ${t.time()}."
    }
    /** For one line in a list. */
    fun line(now: Double? = percent): String = when { asks -> "Waits for your answer"; state == "downloading" && now != null -> if (stalled) "Stalled at ${percent(now)}" else "Downloading, ${percent(now)}"; else -> headline }
}

/** "Nothing new has arrived for 3 hours. ..." */
fun stalledFor(since: Instant, now: Instant = Instant.now()): String {
    val hours = maxOf(1, (now.epochSecond - since.epochSecond) / 3600)
    return "Nothing new has arrived for ${if (hours < 48) count(hours.toInt(), "hour") else count((hours / 24).toInt(), "day")}. After a day without anything new, the server uses the book if it is complete. If part of it is missing, it looks for another download."
}

/** [silent] names the catalogues that did not answer, out of [asked]. */
data class Editions(val list: List<Edition>, val silent: List<String>, val asked: Int = 0) {
    val languages: List<String> get() = list.mapNotNull { it.language?.substringBefore('-')?.lowercase() }.distinct().sortedBy { languageName(it) }
}

/** What the server says about an order it could not take or an offer that is gone: ALREADY_ORDERED, OFFER_GONE. */
fun Throwable.orderCode(): String? = (this as? ApiError)?.let { it.body.s("code") ?: it.code }
/** The server has no library of its own choice for new books, so somebody has to name one. */
fun Throwable.needsLibrary(): Boolean = orderCode()?.let { "DESTINATION" in it || it == "NEEDS_LIBRARY" } == true
/** The order this person already has. A number without a code is only that of the call itself. */
fun Throwable.orderId(): Int? = (this as? ApiError)?.takeIf { orderCode() == "ALREADY_ORDERED" }?.body?.let { it.o("errorMeta")?.whole("requestId") ?: it.whole("requestId") }

object Orders {
    private const val PATH = "/edition-requests"

    suspend fun editions(text: String, audio: Boolean, author: String? = null): Editions =
        Api.live("$PATH/editions", "q" to text, "kind" to if (audio) "audiobook" else "ebook", "author" to author).objOrEmpty().let { j -> Editions(j.a("editions").map(::Edition), j.a("sources").filter { !it.b("ok") }.map { it.str("label") }, j.a("sources").size) }

    suspend fun order(edition: Edition, replace: Boolean = false, library: Int? = null): Order = one(Api.post(PATH, joSet("edition" to edition.raw, "replace" to if (replace) true else null, "libraryId" to library))).also { afterOrder?.invoke(it) }
    /** Kept like other lists, so that it shows at once and without a connection. */
    suspend fun mine(open: Boolean? = null): List<Order> = Api.obj(PATH, "open" to open).a("items").map(::Order)
    /** The ones that wait for a yes. Small, for a phone that looks now and then. */
    suspend fun offers(): List<Order> = Api.live("$PATH/offers").objOrEmpty().a("items").map(::Order)
    suspend fun get(id: Int): Order = one(Api.get("$PATH/$id"))
    suspend fun accept(id: Int, offer: String): Order = one(Api.post("$PATH/$id/accept", jo("offerId" to offer)))
    suspend fun refuse(id: Int, offer: String): Order = one(Api.post("$PATH/$id/refuse", jo("offerId" to offer)))
    suspend fun search(id: Int): Order = one(Api.post("$PATH/$id/search"))
    suspend fun cancel(id: Int): Order = one(Api.post("$PATH/$id/cancel"))

    private fun one(answer: Any?): Order = Order(answer as? J ?: EMPTY)
}
