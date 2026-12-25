package app.perigee.reader

import app.perigee.core.Prefs
import app.perigee.core.J
import app.perigee.core.b
import app.perigee.core.int
import app.perigee.core.joSet
import app.perigee.core.obj
import app.perigee.core.parseObj
import app.perigee.core.str
import app.perigee.net.Api
import app.perigee.net.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.IOException

/** Answers about a book, written by the server's AI from pages the user has read already. */
object Help {
    val info: J get() = Session.info.value.obj("readingHelp")
    /** The server offers it to this key. */
    val offered: Boolean get() = Session.full && info.b("enabled")
    val on: Boolean get() = offered && Prefs.readingHelp.value
    val careful: Boolean get() = info.b("careful")
    private fun budget(careful: Boolean) = if (careful) 60_000 else (info.int("passageTokens", 8000) * 3).coerceIn(4_000, 24_000)

    /** @return the answer so far, growing as it is written */
    fun ask(m: EbookModel, kind: String, term: String? = null, scope: String? = null, question: String? = null, notes: List<String> = emptyList(), careful: Boolean = false, about: List<String> = emptyList()): Flow<String> = flow {
        val room = budget(careful)
        val read = m.textBefore(if (kind.startsWith("recap")) room else 400_000, scope == "chapter" || kind == "recap-stop")
        val passages = pick(read, listOfNotNull(term) + about + words(question), room)
        if (passages.isEmpty()) throw IOException("There is nothing to read yet. Read a few pages first.")
        val sofar = StringBuilder()
        Api.events("POST", "/mobile/reading-help", joSet("kind" to kind, "fileId" to m.file, "language" to java.util.Locale.getDefault().toLanguageTag().take(35), "careful" to if (careful) true else null, "term" to term?.take(120), "scope" to scope, "question" to question?.take(300), "notes" to notes.filter { it.isNotBlank() }.map { it.take(1000) }.takeLast(4).ifEmpty { null }, "passages" to passages)).collect { e ->
            val d = parseObj(e.data)
            when (d.str("type")) { "delta" -> { sofar.append(d.str("text")); emit(sofar.toString()) }; "done" -> emit(d.str("text").ifEmpty { sofar.toString() }); "error" -> throw IOException(problem(d.str("errorCode"), d.str("message"))) }
        }
        if (sofar.isEmpty()) emit("")
    }

    private fun problem(code: String, message: String) = when (code) {
        "READING_HELP_OFF" -> "Reading help is off on this server."; "READING_HELP_CAREFUL_OFF" -> "This server has no stronger model for careful answers."; "READING_HELP_BUDGET" -> "The server's budget for AI is used up for now."; "READING_HELP_READER_CAP" -> "You've asked as much as the server allows for now. Try again later."
        "READING_HELP_TIMEOUT" -> "The answer took too long. Try again."; "READING_HELP_REFUSED" -> "The model would not answer this."; "READING_HELP_TOO_LONG" -> "The passage is too long for the model."; else -> message.ifBlank { "The server's AI could not answer." }
    }
    private fun words(q: String?) = q?.split(Regex("[^\\p{L}\\p{N}'’]+"))?.filter { it.length > 3 }.orEmpty()

    /** The passages that name what was asked about, and the last pages read. At most 24, each at most 12,000 characters. */
    internal fun pick(read: List<String>, about: List<String>, room: Int): List<String> {
        val all = read.joinToString("\n")
        if (all.isBlank()) return emptyList()
        val size = (room / 12).coerceIn(600, 3000)
        if (all.length <= room) return all.chunked(12_000).filter { it.isNotBlank() }.take(24)
        val cut = all.chunked(size)
        val last = cut.takeLast(if (about.isEmpty()) room / size else 3)
        if (about.isEmpty()) return last.joinToString("").chunked(12_000).take(24)
        val best = cut.dropLast(3).withIndex().map { (i, c) -> i to about.sumOf { w -> Regex.fromLiteral(w).findAll(c).count() + if (w.lowercase() != w) 0 else Regex(Regex.escape(w), RegexOption.IGNORE_CASE).findAll(c).count() } }.filter { it.second > 0 }.sortedByDescending { it.second }.take((room / size - 3).coerceIn(1, 21)).map { it.first }.sorted()
        return (best.map { cut[it] } + last).filter { it.isNotBlank() }.map { it.take(12_000) }.take(24)
    }
}
