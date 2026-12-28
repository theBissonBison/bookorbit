package app.perigee.notify

import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.i
import app.perigee.core.instant
import app.perigee.core.jo
import app.perigee.core.l
import app.perigee.core.o
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.data.Compared
import app.perigee.data.Order
import kotlinx.serialization.json.JsonPrimitive

// What a message says and whether it is news. Nothing here touches the phone, so all of it is covered by unit tests.

enum class About(val key: String) {
    Offer("offer"), Available("available"), Waiting("waiting"), Failed("failed"), Review("needs_review"), Test("test");
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } }
}

/** What the server sends through a push service. */
data class Message(val about: About, val request: Int?, val offer: String?, val title: String, val text: String, val audio: Boolean?, val compare: List<Compared>) {
    /** A message carries no name for the book. The title that was wanted is in the comparison, and the server's own words name it otherwise. */
    fun question(): Question? = if (about != About.Offer || request == null || offer == null) null else
        Question(request, offer, compare.firstOrNull { it.field == "title" }?.let { it.wanted ?: it.found } ?: text.ifBlank { title }, compare)

    companion object {
        /** Null for anything this version does not know, or that lacks what is needed to act on it. */
        fun of(text: String): Message? {
            val j = parseObj(text)
            val about = About.of(j.str("type")) ?: return null
            val m = Message(about, j.i("requestId"), j.s("offerId")?.ifBlank { null }, j.str("title").trim(), j.str("text").trim(), j.s("kind")?.let { it == "audiobook" }, j.a("compare").map(Compared::of))
            return m.takeIf { about == About.Test || m.request != null && (about != About.Offer || m.offer != null) }
        }
    }
}

/** "Is this the right one?", for one order and one download found for it. */
data class Question(val request: Int, val offer: String, val book: String, val compare: List<Compared>)

fun Order.question(): Question? = offer?.takeIf { state == "offered" && !joined && it.id.isNotBlank() }?.let { Question(id, it.id, edition.title, it.compare) }

/** One line of the comparison, such as "Length" and "32 h 58 min instead of 35 h 14 min". */
data class Fact(val label: String, val noun: String, val text: String, val differs: Boolean, val unclear: Boolean)

private val NAMES = mapOf(
    "title" to ("Title" to "title"), "author" to ("Author" to "author"), "narrator" to ("Read by" to "narrator"), "recording" to ("Recording" to "recording"),
    "duration" to ("Length" to "length"), "language" to ("Language" to "language"), "format" to ("Format" to "format"), "year" to ("Year" to "year"),
)

private val MINOR = setOf("language", "year", "format")

private fun clip(text: String, most: Int): String = text.replace(Regex("\\s+"), " ").trim().let { if (it.length <= most) it else it.take(most - 1).trimEnd() + "…" }

/** What differs comes first, because the end of a long notification is cut off. */
fun facts(compare: List<Compared>): List<Fact> = compare.mapNotNull { c ->
    val wanted = c.wanted?.ifBlank { null }?.let { clip(it, 60) }; val found = c.found?.ifBlank { null }?.let { clip(it, 60) }
    val (label, noun) = NAMES[c.field] ?: (c.field.replace('_', ' ').replaceFirstChar(Char::uppercase) to c.field.replace('_', ' '))
    fun fact(text: String, differs: Boolean = false, unclear: Boolean = false, rank: Int) = rank to Fact(label, noun, text, differs, unclear)
    when {
        wanted == null && found == null -> null
        // Few downloads name their language or year, and when one was posted says little. That is no reason to hesitate.
        c.verdict == "unknown" && c.field in MINOR -> if (found == null || c.field == "year") null else fact(found, rank = 4)
        c.verdict == "same" -> fact("${found ?: wanted} (as wanted)", rank = 3)
        found == null -> fact("not stated, wanted $wanted", unclear = true, rank = 1)
        wanted == null -> fact(found, rank = 4)
        c.verdict == "different" -> fact("$found instead of $wanted", differs = true, rank = 0)
        c.verdict == "close" -> fact(if (found.equals(wanted, true)) "$found (as wanted)" else "$found, close to $wanted", rank = 2)
        else -> fact("$found, wanted $wanted", unclear = true, rank = 1)
    }
}.sortedBy { it.first }.map { it.second }

/** The one line that shows before the notification is opened. */
fun Question.short(): String {
    val all = facts(compare); val differs = all.filter { it.differs }; val unclear = all.filter { it.unclear }
    return clip(book, 40) + when {
        differs.isNotEmpty() -> ". Different: " + differs.joinToString(", ") { it.noun }
        unclear.isNotEmpty() -> ". Not certain: " + unclear.joinToString(", ") { it.noun }
        all.isNotEmpty() -> ". Everything fits"
        else -> ""
    }
}

/** The lines below the name of the book. The title is only worth one when it is another one. */
fun Question.lines(): List<Fact> = facts(compare).filter { f -> f.noun != "title" || f.differs || f.unclear }

fun headline(about: About, audio: Boolean?): String = when (about) {
    About.Offer -> "Is this the right one?"
    About.Available -> if (audio == true) "Ready to listen" else "Ready to read"
    About.Waiting -> "Nothing found yet"
    About.Failed -> "The download failed"
    About.Review -> "A download needs a look"
    About.Test -> "Messages arrive"
}

/**
 * What this phone was told already. A message can come through the push service, from a look at the server and from the live connection. All of
 * them ask here first, so nobody hears the same thing twice.
 */
class Told(val offers: List<String> = emptyList(), val states: Map<Int, String> = emptyMap()) {
    /** Null when this offer was shown before. */
    fun offer(id: String): Told? = if (id in offers) null else Told((offers + id).takeLast(MOST), states)

    fun with(request: Int, state: String): Told = if (states[request] == state) this else Told(offers, (states - request + (request to state)).let { m -> if (m.size <= MOST) m else m.entries.drop(m.size - MOST).associate { it.key to it.value } })
    fun without(request: Int): Told = Told(offers, states - request)

    /**
     * Whether the new state of an order is worth a message. A phone that never heard of the order stays quiet about what it finds by itself,
     * or it would announce the whole past after signing in. What the server [sent] is news in any case.
     */
    fun news(request: Int, state: String, sent: Boolean = false): Boolean = About.of(state).let { it != null && it != About.Offer && it != About.Test } && states[request].let { it != state && (it != null || sent) }

    fun json(): J = jo("offers" to offers, "states" to states)

    companion object {
        const val MOST = 200
        fun of(j: J) = Told(j.sl("offers"), j.o("states")?.entries?.mapNotNull { (k, v) -> k.toIntOrNull()?.let { id -> (v as? JsonPrimitive)?.content?.let { id to it } } }?.toMap().orEmpty())
    }
}

/** States after which nothing more happens to an order by itself. */
val OVER = setOf("available", "failed", "cancelled")
private val MOVING = setOf("searching", "offered", "fetching", "downloading", "importing")

/**
 * How many minutes until the phone looks by itself again, or null for not at all. A push service only leaves the case that a message got lost.
 * Without one, looking is the only way to hear of a book that was ordered on another device.
 */
fun minutesUntilNextLook(open: Collection<String>, push: Boolean): Long? = when {
    open.any { it in MOVING } -> 15
    open.isNotEmpty() -> if (push) 180 else 15
    else -> if (push) null else 360
}

/** A book that arrived for a request made in the old way, from the server's list of notifications. */
data class Arrival(val request: Int?, val book: Int?, val title: String)

/**
 * The arrivals nobody was told about, and the number to remember.
 *
 * @param seen the newest number of the last time, or null when this phone looks for the first time. Then only what came after [since], the moment
 *   somebody signed in, is new
 */
fun arrivals(items: List<J>, seen: Long?, since: Long): Pair<List<Arrival>, Long> {
    val fresh = items.filter { n -> if (seen != null) (n.l("id") ?: 0) > seen else (instant(n.s("createdAt"))?.toEpochMilli() ?: 0) > since }
    return fresh.filter { it.str("type") == "book_request_available" && !it.b("read") }.map { n ->
        val meta = n.o("meta")
        Arrival(meta?.i("requestId"), meta?.i("bookId") ?: n.i("bookId"), meta?.s("bookTitle") ?: n.s("message") ?: "A book you asked for has arrived")
    } to maxOf(seen ?: 0, items.maxOfOrNull { it.l("id") ?: 0 } ?: 0)
}

/** Which push service to use: the one that was chosen, the one this phone uses for everything, the only one there is, and Google's as the last. */
fun pickService(installed: List<String>, own: String, wish: String, usual: String?, refused: Set<String>): String? {
    if (wish == Push.NONE) return null
    if (wish in installed) return wish
    val fit = installed.filter { it !in refused }; val others = fit.filter { it != own }
    return usual?.takeIf { it in fit } ?: others.singleOrNull() ?: own.takeIf { it in fit } ?: others.firstOrNull()
}
