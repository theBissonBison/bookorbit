package app.perigee.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.perigee.core.Db
import app.perigee.core.J
import app.perigee.core.Prefs
import app.perigee.core.Toasts
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.i
import app.perigee.core.int
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.o
import app.perigee.core.obj
import app.perigee.core.parseObj
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.core.sl
import app.perigee.core.str
import app.perigee.core.toJson
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import app.perigee.sync.Outbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/** A place in the text: section, and characters into it. */
data class Spot(val section: Int, val offset: Int) : Comparable<Spot> { override fun compareTo(other: Spot) = compareValuesBy(this, other, { it.section }, { it.offset }) }
data class Mention(val at: Spot, val length: Int)

/** A person, place or term of the story, as far as it is known. */
data class Star(val key: String, val name: String, val kind: String, val names: List<String>, val line: String?, val profile: String?, val mentions: List<Mention>, val pinned: Boolean, val note: String?, val hidden: Boolean, val fixed: Boolean) {
    val tab: String get() = when (kind) { "character", "group", "person" -> "person"; "place" -> "place"; else -> "term" }
    val first: Spot? get() = mentions.firstOrNull()?.at
    val last: Spot? get() = mentions.lastOrNull()?.at
}
data class Bond(val key: String, val a: String, val b: String, val type: String, val label: String, val group: String, val at: Spot?, val mine: String? = null)

val TIE_GROUPS = listOf("family" to "Family", "love" to "Love", "bonds" to "Bonds", "friends-and-enemies" to "Friends and enemies", "work-and-study" to "Work and study", "belongs-to" to "Belongs to", "owns" to "Owns", "lives-at" to "Lives at")
/** type, group, label read from a to b, and from b to a */
data class TieType(val type: String, val group: String, val label: String, val back: String)
val TIE_TYPES = listOf(
    TieType("parent_of", "family", "parent of", "child of"), TieType("grandparent_of", "family", "grandparent of", "grandchild of"), TieType("aunt_or_uncle_of", "family", "aunt or uncle of", "niece or nephew of"), TieType("sibling_of", "family", "sibling of", "sibling of"), TieType("spouse_of", "family", "spouse of", "spouse of"),
    TieType("betrothed_to", "family", "betrothed to", "betrothed to"), TieType("cousin_of", "family", "cousin of", "cousin of"), TieType("relative_of", "family", "relative of", "relative of"), TieType("loves", "love", "loves", "loved by"), TieType("bonded_to", "bonds", "bonded to", "bonded to"),
    TieType("friend_of", "friends-and-enemies", "friend of", "friend of"), TieType("enemy_of", "friends-and-enemies", "enemy of", "enemy of"), TieType("rival_of", "friends-and-enemies", "rival of", "rival of"), TieType("teaches", "work-and-study", "teaches", "taught by"), TieType("works_for", "work-and-study", "works for", "employs"),
    TieType("studies_at", "work-and-study", "studies at", "where they study:"), TieType("member_of", "belongs-to", "member of", "has as a member"), TieType("owns", "owns", "owns", "owned by"), TieType("lives_at", "lives-at", "lives at", "home of"),
)

/** One of the user's own changes, kept in step with the account. */
data class Edit(val id: String, val kind: String, val data: J, val at: String)

/**
 * The people, places and terms of a book. They come from the story guide on the server when there is one, or are found
 * in the text on the phone. Nothing after [reach] is counted or shown, unless the user asks for the whole book.
 */
class Story(private val m: EbookModel) {
    var busy by mutableStateOf(false); private set
    var progress by mutableStateOf(0f); private set
    var stars by mutableStateOf<List<Star>>(emptyList()); private set
    var ties by mutableStateOf<List<Bond>>(emptyList()); private set
    var guided by mutableStateOf(false); private set
    var summary by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var whole by mutableStateOf(false)
    var here by mutableStateOf<Pair<Spot, Spot>?>(null); private set
    /** The furthest place read. */
    var reach by mutableStateOf(Spot(0, 0)); private set
    var edits by mutableStateOf<List<Edit>>(emptyList()); private set
    val sizes = HashMap<Int, Int>()
    private val texts = HashMap<Int, String>()
    private var guide: J? = null
    private var job: Job? = null
    val limit: Spot get() = if (whole) Spot(Int.MAX_VALUE, 0) else reach

    fun open() {
        job?.cancel()
        job = m.scope.launch {
            busy = true; error = null
            try {
                val w = m.where()
                here = w
                val saved = parseObj(withContext(Dispatchers.IO) { Db.get("reach:${m.file}") })
                reach = maxOf(Spot(saved.int("s"), saved.int("o")), w?.second ?: Spot(0, 0))
                withContext(Dispatchers.IO) { Db.put("reach:${m.file}", jo("s" to reach.section, "o" to reach.offset).toString()) }
                if (Session.full) { loadEdits(); guide = loadGuide() }
                build()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.say() } finally { busy = false }
        }
    }

    private suspend fun loadGuide(): J? = try { Api.obj("/mobile/books/files/${m.file}/story-guide", "format" to "1").takeIf { it.int("format") == 1 } } catch (e: ApiError) { if (e.status == 404 || e.status == 403) null else throw e } catch (e: java.io.IOException) { null }

    private suspend fun loadEdits() {
        val key = "edits:${m.book.id}"
        val saved = parseObj(withContext(Dispatchers.IO) { Db.get(key) })
        val all = LinkedHashMap<String, J>()
        saved.a("list").forEach { all[it.str("id")] = it }
        var since = saved.s("cursor")
        try {
            while (true) {
                val page = Api.live("/mobile/books/${m.book.id}/story-edits", "since" to since, "limit" to 200) as J
                page.a("edits").forEach { all[it.str("id")] = it }
                since = page.s("cursor"); if (!page.b("hasMore")) break
            }
        } catch (_: java.io.IOException) { }
        for (op in withContext(Dispatchers.IO) { Outbox.waiting("story") }) if ("/books/${m.book.id}/" in op.path) all[op.path.substringAfterLast('/')] = op.json.let { b -> J(b + ("id" to op.path.substringAfterLast('/').toJson())) }
        withContext(Dispatchers.IO) { Db.put(key, jo("cursor" to since, "list" to all.values.toList()).toString()) }
        edits = all.values.filter { !it.b("deleted") }.map { Edit(it.str("id"), it.str("kind"), it.obj("data"), it.str("updatedAt")) }.sortedBy { it.at }
    }

    /** Saves a change of the user's own, or replaces the one it supersedes. */
    fun edit(kind: String, data: J, replaces: (Edit) -> Boolean = { false }) {
        val old = edits.lastOrNull { it.kind == kind && replaces(it) }
        put(Edit(old?.id ?: UUID.randomUUID().toString(), kind, data, Instant.now().toString()), false)
    }
    fun undo(e: Edit) = put(e.copy(at = Instant.now().toString()), true)
    private fun put(e: Edit, gone: Boolean) {
        edits = edits.filter { it.id != e.id } + if (gone) emptyList() else listOf(e)
        Outbox.add("story", "PUT", "/mobile/books/${m.book.id}/story-edits/${e.id}", joSet("kind" to e.kind, "data" to e.data, "position" to m.here.fraction, "updatedAt" to e.at, "deleted" to if (gone) true else null), dedupe = "story:${e.id}")
        m.scope.launch { build() }
    }

    /** A change for every reader of this book. Needs the permission to build story guides. */
    suspend fun fix(kind: String, s: Star, data: J) {
        Api.put("/mobile/books/files/${m.file}/story-guide/fixes/${UUID.randomUUID()}", joSet("kind" to kind, "target" to jo("key" to s.key, "names" to s.names.take(50)), "data" to data, "updatedAt" to Instant.now().toString()))
        guide = loadGuide(); build(); Toasts.show("Changed for everyone")
    }

    private suspend fun text(i: Int): String = texts[i] ?: m.sectionText(i).also { texts[i] = it; sizes[i] = it.length }

    /** An anchor names a section, about how far in, and the words there. */
    private suspend fun spot(j: J?): Spot? {
        if (j == null) return null
        val s = j.int("s")
        if (j.b("end")) return Spot(s, Int.MAX_VALUE)
        val t = text(s); val q = j.str("q").replace(Regex("\\s+"), " "); val near = j.int("o")
        if (q.isNotEmpty()) { val at = nearest(t, q, near); if (at >= 0) return Spot(s, at) }
        return Spot(s, near.coerceAtMost(t.length))
    }
    private fun nearest(t: String, q: String, near: Int): Int { var best = -1; var i = t.indexOf(q); while (i >= 0) { if (best < 0 || kotlin.math.abs(i - near) < kotlin.math.abs(best - near)) best = i; i = t.indexOf(q, i + 1) }; return best }

    private class Raw(val key: String, var name: String, var kind: String, val names: LinkedHashSet<String>, var line: String?, var profile: String?, var pinned: Boolean = false, var note: String? = null, var hidden: Boolean = false, val fixed: Boolean = false, val after: Spot? = null)

    private suspend fun build() {
        val end = limit
        val last = if (whole) m.sections - 1 else reach.section
        for (i in 0..last.coerceAtMost(m.sections - 1)) { text(i); progress = (i + 1f) / (last + 1).coerceAtLeast(1) }
        fun upto(i: Int): String = texts[i].orEmpty().let { if (i == end.section) it.take(end.offset) else it }
        val raw = LinkedHashMap<String, Raw>()
        val bonds = ArrayList<Bond>()
        val g = guide
        if (g != null) {
            suspend fun line(list: List<J>): String? { var out: String? = null; for (l in list) if ((spot(l.o("through")) ?: Spot(0, 0)) <= end) out = l.s("text"); return out }
            val folded = HashMap<String, String>()
            for (e in g.a("entities")) {
                val names = LinkedHashSet<String>()
                for (n in e.a("names")) if ((spot(n.o("at")) ?: Spot(0, 0)) < end) names += n.str("text")
                val r = Raw(e.str("key"), e.str("name"), e.str("kind"), names, line(e.a("lines")), line(e.a("profiles")), fixed = e.b("fixed"))
                // Two names that turn out to be one: they stay two until the page that says so.
                for (j in e.a("joins")) {
                    val known = (spot(j.o("at")) ?: Spot(0, 0)) < end
                    val other = LinkedHashSet<String>(); for (n in j.a("names")) if ((spot(n.o("at")) ?: Spot(0, 0)) < end) other += n.str("text")
                    if (known) { r.names += other; folded[j.str("key")] = r.key } else if (other.isNotEmpty()) raw[j.str("key")] = Raw(j.str("key"), j.str("name"), e.str("kind"), other, line(j.a("lines")), line(j.a("profiles")))
                }
                if (r.names.isNotEmpty()) { if (r.name !in r.names && !whole) r.name = r.names.maxBy { it.length }; raw[r.key] = r }
            }
            for (t in g.a("ties")) { val at = spot(t.o("at")); if ((at ?: Spot(0, 0)) < end) { val info = TIE_TYPES.firstOrNull { it.type == t.str("type") }; bonds += Bond(t.str("key"), folded[t.str("a")] ?: t.str("a"), folded[t.str("b")] ?: t.str("b"), t.str("type"), t.str("label"), info?.group ?: "bonds", at) } }
            summary = line(g.a("summaries"))
        } else for ((name, kind) in withContext(Dispatchers.Default) { Names.find((0..last.coerceAtMost(m.sections - 1)).map { upto(it) }) }) raw[Names.key(name)] = Raw(Names.key(name), name, kind, linkedSetOf(name), null, null)
        guided = g != null

        // The user's own changes, oldest first
        fun find(k: String?): Raw? = raw[k] ?: raw.values.firstOrNull { r -> r.names.any { Names.key(it) == k } }
        for (e in edits) {
            val d = e.data
            when (e.kind) {
                "add" -> { val k = Names.key(d.str("name")); if (raw[k] == null) raw[k] = Raw(k, d.str("name"), d.str("kind", "character"), linkedSetOf(d.str("name")), null, null) }
                "merge" -> { val from = find(d.s("key")); val to = find(d.s("into")); if (from != null && to != null && from !== to) { to.names += from.names; raw.remove(from.key); bonds.replaceAll { b -> b.copy(a = if (b.a == from.key) to.key else b.a, b = if (b.b == from.key) to.key else b.b) } } }
                "split" -> find(d.s("key"))?.let { r -> val n = d.str("name"); if (r.names.size > 1 && r.names.remove(n)) { val k = Names.key(n); raw[k] = Raw(k, n, r.kind, linkedSetOf(n), null, null) } }
                "rename" -> find(d.s("key"))?.name = d.str("name"); "kind" -> find(d.s("key"))?.kind = d.str("kind"); "pin" -> find(d.s("key"))?.pinned = true; "note" -> find(d.s("key"))?.note = d.s("text"); "hide" -> find(d.s("key"))?.hidden = true
                "line" -> find(d.s("key"))?.line = d.s("text"); "line-hide" -> find(d.s("key"))?.let { it.line = null; it.profile = null }
                "tie" -> TIE_TYPES.firstOrNull { it.type == d.str("type") }?.let { t -> val a = find(d.s("a")); val b = find(d.s("b")); if (a != null && b != null) bonds += Bond(e.id, a.key, b.key, t.type, t.label, t.group, null, e.id) }
                "tie-hide" -> bonds.removeAll { it.key == d.str("tie") }
            }
        }
        val done = withContext(Dispatchers.Default) {
            val index = raw.values.flatMap { r -> r.names.map { it to r.key } }.sortedByDescending { it.first.length }
            val hits = HashMap<String, MutableList<Mention>>()
            if (index.isNotEmpty()) {
                val by = index.toMap()
                val look = Regex("(?<![\\p{L}\\p{N}])(?:${index.joinToString("|") { Regex.escape(it.first) }})(?![\\p{L}\\p{N}])")
                for (i in 0..last.coerceAtMost(m.sections - 1)) for (f in look.findAll(upto(i))) hits.getOrPut(by.getValue(f.value)) { ArrayList() } += Mention(Spot(i, f.range.first), f.value.length)
            }
            raw.values.map { r -> Star(r.key, r.name, r.kind, r.names.toList(), r.line, r.profile, hits[r.key].orEmpty(), r.pinned, r.note, r.hidden, r.fixed) }.filter { it.mentions.isNotEmpty() || it.pinned || guided || edits.any { e -> e.kind == "add" && Names.key(e.data.str("name")) == it.key } }
        }
        stars = done
        val keys = done.map { it.key }.toSet()
        ties = bonds.filter { it.a in keys && it.b in keys && it.a != it.b }.distinctBy { listOf(it.a, it.b, it.type) }
        mark(Prefs.storyMark.value)
    }

    fun rebuild() = m.scope.launch { busy = true; try { build() } finally { busy = false } }

    /** Underlines the known names on the page. */
    fun mark(on: Boolean) = m.js("R.names(${stars.filter { !it.hidden }.flatMap { it.names }.toJson()}, $on)")

    /** The words around a mention. */
    fun around(n: Mention, room: Int = 90): Triple<String, String, String> { val t = texts[n.at.section].orEmpty(); val a = (n.at.offset - room).coerceAtLeast(0); val e = (n.at.offset + n.length).coerceAtMost(t.length); return Triple(t.substring(a, n.at.offset.coerceAtMost(t.length)).replace(Regex("\\s+"), " "), t.substring(n.at.offset.coerceAtMost(t.length), e), t.substring(e, (e + room).coerceAtMost(t.length)).replace(Regex("\\s+"), " ")) }
    fun chapter(s: Spot): String = m.title(s.section)

    /** How far a place is into what may be shown, 0 to 1. */
    fun along(s: Spot, till: Spot = if (whole) Spot(m.sections, 0) else reach): Float {
        fun chars(x: Spot): Long { var n = 0L; for (i in 0 until x.section.coerceAtMost(m.sections)) n += sizes[i] ?: 0; return n + x.offset.coerceAtMost(sizes[x.section] ?: 0) }
        return (chars(s).toFloat() / chars(till).coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    /** Who shows up close to whom: how often two names are within a few hundred characters. */
    fun company(limit: Int = 60, from: List<Star> = stars): Map<Pair<String, String>, Int> {
        val top = from.filter { !it.hidden }.sortedByDescending { it.mentions.size }.take(limit)
        val all = top.flatMap { s -> s.mentions.map { it.at to s.key } }.sortedBy { it.first }
        val out = HashMap<Pair<String, String>, Int>()
        for (i in all.indices) { var j = i + 1; while (j < all.size && all[j].first.section == all[i].first.section && all[j].first.offset - all[i].first.offset < 500) { if (all[j].second != all[i].second) { val p = listOf(all[i].second, all[j].second).sorted(); out.merge(p[0] to p[1], 1, Int::plus) }; j++ } }
        return out
    }
}

/** Finds names in a story without any help: words with a capital that also have one in the middle of a sentence. */
internal object Names {
    fun key(name: String) = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')
    private val STOP = ("I I'm I'll I've I'd The A An And But Or So If When Then There Here He She It They We You My Your His Her Its Our Their This That These Those What Who Why How Where Which Yes No Not Oh Ah Well Now Chapter Part Book Volume Page God Lord Sir Mr Mrs Ms Miss Dr Madam Monday Tuesday Wednesday Thursday Friday Saturday Sunday " +
        "January February March April May June July August September October November December English French German Christmas Sundays CHAPTER PART BOOK One Two Three Four Five Six Seven Eight Nine Ten Der Die Das Und Ich Er Sie Es Wir Ein Eine Mein Ihr Le La Les Un Une Il Elle Je Et Mais El Los Las Y Pero").split(' ').toSet()
    private val TITLES = setOf("Mr", "Mrs", "Ms", "Miss", "Dr", "Sir", "Lady", "Lord", "Captain", "Professor", "Doctor", "King", "Queen", "Prince", "Princess", "Count", "Father", "Mother", "Aunt", "Uncle", "Colonel", "Major", "Inspector", "Madame", "Monsieur", "Saint", "St")
    private val PLACES = setOf("in", "at", "from", "to", "near", "towards", "toward", "of", "into", "through")
    private val NAME = Regex("(?:(?:${TITLES.joinToString("|")})\\.?\\s+)?\\p{Lu}[\\p{L}'’]+(?:[\\s-]+(?:of|the|de|von|van|la|du)?\\s*\\p{Lu}[\\p{L}'’]+){0,3}")

    /** @return names with a guess of what they are, most mentioned first */
    fun find(sections: List<String>): List<Pair<String, String>> {
        val middle = HashMap<String, Int>(); val all = HashMap<String, Int>(); val inPlace = HashMap<String, Int>(); val small = HashMap<String, Int>()
        for (t in sections) {
            Regex("(?<![\\p{L}])\\p{Ll}[\\p{L}]+").findAll(t).forEach { small.merge(it.value, 1, Int::plus) }
            for (f in NAME.findAll(t)) {
                val words = f.value.replace(Regex("\\s+"), " ").removeSuffix("'s").removeSuffix("’s").split(' ').dropWhile { it in STOP && it.removeSuffix(".") !in TITLES }
                if (words.isEmpty()) continue
                val n = words.joinToString(" ").trimEnd('\'', '’')
                if (n.length < 3 || n in STOP || n.removeSuffix(".") in TITLES || n.uppercase() == n && n.length > 4) continue
                all.merge(n, 1, Int::plus)
                var i = f.range.first - 1; while (i >= 0 && t[i].isWhitespace()) i--
                val opens = i < 0 || t[i] in ".!?:“\"'‘”’»«—-…" || t.substring(i + 1, f.range.first).contains('\n')
                if (!opens || words.size < f.value.split(Regex("\\s+")).size) middle.merge(n, 1, Int::plus)
                val before = t.substring((i - 9).coerceAtLeast(0), (i + 1).coerceAtLeast(0)).split(' ').last()
                if (before in PLACES) inPlace.merge(n, 1, Int::plus)
            }
        }
        return all.entries.filter { (n, c) -> (middle[n] ?: 0) >= 2 && c >= 3 && (small[n.lowercase()] ?: 0) < c }.sortedByDescending { it.value }.take(150).map { (n, c) ->
            n to when { n.split(' ').first().removeSuffix(".") in TITLES -> "character"; (inPlace[n] ?: 0) * 2 > c -> "place"; else -> "character" }
        }
    }
}
