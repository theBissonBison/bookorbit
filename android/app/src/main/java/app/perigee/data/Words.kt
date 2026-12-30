package app.perigee.data

import android.content.Context
import android.net.Uri
import app.perigee.App
import app.perigee.core.Db
import app.perigee.core.J
import app.perigee.core.a
import app.perigee.core.b
import app.perigee.core.i
import app.perigee.core.jo
import app.perigee.core.joSet
import app.perigee.core.l
import app.perigee.core.lng
import app.perigee.core.num
import app.perigee.core.plain
import app.perigee.core.rows
import app.perigee.core.s
import app.perigee.core.str
import app.perigee.core.values
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import app.perigee.sync.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

/** @param cfi where in the book it was found */
data class Word(val word: String, val meaning: String?, val passage: String?, val book: Int?, val bookTitle: String?, val known: Boolean = false, val at: Long = System.currentTimeMillis(), val cfi: String? = null)
data class Meaning(val text: String, val example: String?)
data class Part(val name: String, val language: String?, val meanings: List<Meaning>)
/** What a dictionary said about a word. */
data class Looked(val word: String, val sound: String?, val parts: List<Part>, val summary: String?, val link: String?, val from: String)
data class Dict(val id: Int, val name: String, val folder: String, val words: Int, val on: Boolean)

/** The words a reader picked, each with the passage it stood in and what it means. They are kept on the server too, by [Backup]. */
object WordWall {
    val changed = MutableStateFlow(0)
    suspend fun all(): List<Word> = Db.io { rows("SELECT * FROM words ORDER BY at DESC") { Word(str("word")!!, str("meaning"), str("sentence"), if (isNull(getColumnIndexOrThrow("book"))) null else num("book"), str("bookTitle"), num("known") == 1, lng("at"), str("cfi")) } }
    suspend fun has(word: String): Boolean = Db.io { rows("SELECT 1 AS n FROM words WHERE word = ? COLLATE NOCASE", word) { 1 }.isNotEmpty() }
    suspend fun count(since: Long = 0): Int = Db.io { rows("SELECT COUNT(*) AS n FROM words WHERE at >= $since") { num("n") }.firstOrNull() ?: 0 }
    suspend fun add(w: Word) {
        Db.io { insertWithOnConflict("words", null, values("word" to w.word, "meaning" to w.meaning?.take(900), "sentence" to w.passage?.ifBlank { null }?.take(900), "book" to w.book, "bookTitle" to w.bookTitle, "known" to w.known, "at" to w.at, "cfi" to w.cfi), android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) }
        told(w.word)
    }
    private fun told(word: String) { changed.value++; Backup.note("word:$word") }
    /** Fills in the meaning of a word that was added before the dictionary had answered. */
    suspend fun explain(word: String, meaning: String) { if (Db.io { update("words", values("meaning" to meaning.take(900)), "word = ? COLLATE NOCASE AND meaning IS NULL", arrayOf(word)) } > 0) named(word).forEach(::told) }
    private suspend fun named(word: String): List<String> = Db.io { rows("SELECT word FROM words WHERE word = ? COLLATE NOCASE", word) { str("word")!! } }
    suspend fun remove(word: String) { val gone = named(word); Db.io { delete("words", "word = ? COLLATE NOCASE", arrayOf(word)) }; gone.forEach(::told) }
    suspend fun known(word: String, on: Boolean) { Db.io { update("words", values("known" to on), "word = ?", arrayOf(word)) }; told(word) }

    /** A word as the server keeps it, and back. */
    fun saved(word: String): J? = Db.it.readableDatabase.rows("SELECT * FROM words WHERE word = ?", word) { joSet("meaning" to str("meaning"), "passage" to str("sentence"), "book" to if (isNull(getColumnIndexOrThrow("book"))) null else num("book"), "bookTitle" to str("bookTitle"), "known" to (num("known") == 1), "at" to lng("at"), "cfi" to str("cfi")) }.firstOrNull()
    fun restore(word: String, w: J?) {
        if (w == null) Db.it.writableDatabase.delete("words", "word = ?", arrayOf(word))
        else Db.it.writableDatabase.insertWithOnConflict("words", null, values("word" to word, "meaning" to w.s("meaning"), "sentence" to w.s("passage"), "book" to w.i("book"), "bookTitle" to w.s("bookTitle"), "known" to w.b("known"), "at" to (w.l("at") ?: 0), "cfi" to w.s("cfi")), android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        changed.value++
    }
}

object LookUp {
    /** Dictionary asks in the server's own order, Free Dictionary and then Wiktionary, so a rare word or one of another language has an answer there too. */
    suspend fun ask(source: String, word: String, lang: String): Looked? {
        val w = word.trim().take(100); val one = source != "free-dictionary"
        // A server that can't be asked for one source has said so in its list of features.
        if (one && !Session.has("dictionary-sources")) throw IOException("This server is too old to look words up in ${if (source == "wikipedia") "Wikipedia" else "Wiktionary"}. Update it, or use Open in another app.")
        try {
            val j = Api.obj("/dictionary", "word" to w, "lang" to lang, "source" to source.takeIf { one })
            return Looked(
                j.s("title") ?: j.str("word", w), j.s("phonetic"), j.a("entries").map { e -> Part(e.str("partOfSpeech"), e.s("language"), e.a("definitions").map { d -> Meaning(plain(d.str("definition")), d.s("example")?.let(::plain)?.ifBlank { null }) }) }, j.s("extract"), j.s("url"),
                when (j.s("provider")) { "wiktionary" -> "Wiktionary"; "wikipedia" -> "Wikipedia"; else -> "Free Dictionary" },
            )
        } catch (e: ApiError) { if (e.status == 404) return null; throw e }
    }
}

/** Dictionaries in the StarDict format, which the user brings along. They work with no connection. */
object Dictionaries {
    suspend fun all(): List<Dict> = Db.io { rows("SELECT * FROM dictionaries ORDER BY id") { Dict(num("id"), str("name")!!, str("folder")!!, num("words"), num("enabled") == 1) } }
    suspend fun enable(id: Int, on: Boolean) = Db.io { update("dictionaries", values("enabled" to on), "id = $id", null) }
    suspend fun remove(d: Dict) { Db.io { delete("dictionary_words", "dict = ${d.id}", null); delete("dictionaries", "id = ${d.id}", null) }; withContext(Dispatchers.IO) { File(d.folder).deleteRecursively() } }

    /** Takes the .ifo, .idx and .dict files, or an archive (.zip, .tar, .tar.gz) that holds them. */
    suspend fun import(context: Context, files: List<Uri>): String = withContext(Dispatchers.IO) {
        val folder = File(App.it.filesDir, "dictionaries/${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            for (uri in files) {
                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
                context.contentResolver.openInputStream(uri)?.buffered()?.use { unpack(it, name.lowercase(), folder) }
            }
            val ifo = folder.listFiles()!!.firstOrNull { it.name.endsWith(".ifo") } ?: throw IOException("No StarDict dictionary was found. It has files ending in .ifo, .idx and .dict, or a .zip or .tar.gz with those inside.")
            val base = ifo.path.removeSuffix(".ifo")
            val info = ifo.readLines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            val index = listOf(File("$base.idx"), File("$base.idx.gz")).firstOrNull { it.exists() } ?: throw IOException("The index file (.idx) is missing. Choose all files of the dictionary together.")
            val data = listOf(File("$base.dict"), File("$base.dict.dz")).firstOrNull { it.exists() } ?: throw IOException("The words file (.dict) is missing. Choose all files of the dictionary together.")
            // Compressed words are unpacked once, so a look-up reads only the few bytes it needs.
            if (data.name.endsWith(".dz")) { GZIPInputStream(data.inputStream().buffered()).use { i -> File("$base.dict").outputStream().use { i.copyTo(it) } }; data.delete() }
            val bytes = if (index.name.endsWith(".gz")) GZIPInputStream(index.inputStream()).use { it.readBytes() } else index.readBytes()
            val wide = info["idxoffsetbits"] == "64"
            Db.it.writableDatabase.run {
                beginTransaction()
                try {
                    val id = insert("dictionaries", null, values("name" to (info["bookname"] ?: ifo.nameWithoutExtension), "folder" to folder.path, "words" to 0, "at" to System.currentTimeMillis())).toInt()
                    val add = compileStatement("INSERT INTO dictionary_words (dict, word, off, len) VALUES ($id, ?, ?, ?)")
                    val words = ArrayList<Triple<String, Long, Long>>()
                    var at = 0
                    fun number(size: Int): Long { var n = 0L; repeat(size) { n = n shl 8 or (bytes[at++].toLong() and 0xff) }; return n }
                    while (at < bytes.size) {
                        val from = at; while (at < bytes.size && bytes[at] != 0.toByte()) at++
                        val w = String(bytes, from, at - from, Charsets.UTF_8); at++
                        if (at + (if (wide) 12 else 8) > bytes.size) break
                        val off = number(if (wide) 8 else 4); val len = number(4)
                        words += Triple(w, off, len)
                        add.bindString(1, w); add.bindLong(2, off); add.bindLong(3, len); add.executeInsert()
                    }
                    listOf(File("$base.syn")).firstOrNull { it.exists() }?.readBytes()?.let { syn -> var i = 0; while (i < syn.size) { val f = i; while (i < syn.size && syn[i] != 0.toByte()) i++; val w = String(syn, f, i - f, Charsets.UTF_8); i++; if (i + 4 > syn.size) break; var n = 0; repeat(4) { n = n shl 8 or (syn[i++].toInt() and 0xff) }; words.getOrNull(n)?.let { add.bindString(1, w); add.bindLong(2, it.second); add.bindLong(3, it.third); add.executeInsert() } } }
                    if (words.isEmpty()) throw IOException("This dictionary has no words in it.")
                    update("dictionaries", values("words" to words.size), "id = $id", null)
                    setTransactionSuccessful()
                } finally { endTransaction() }
            }
            index.delete()
            info["bookname"] ?: ifo.nameWithoutExtension
        } catch (e: Exception) { folder.deleteRecursively(); throw e }
    }

    private fun unpack(input: BufferedInputStream, name: String, to: File) {
        fun keep(n: String) = n.substringAfterLast('/').lowercase().let { it.endsWith(".ifo") || it.endsWith(".idx") || it.endsWith(".idx.gz") || it.endsWith(".dict") || it.endsWith(".dict.dz") || it.endsWith(".syn") }
        // Every file gets the same base name, because some archives and phones change it.
        fun place(n: String) = File(to, "words" + n.substringAfterLast('/').lowercase().let { l -> listOf(".idx.gz", ".dict.dz", ".ifo", ".idx", ".dict", ".syn").first { l.endsWith(it) } })
        when {
            name.endsWith(".zip") -> ZipInputStream(input).use { z -> generateSequence { z.nextEntry }.forEach { e -> if (!e.isDirectory && keep(e.name)) place(e.name).outputStream().use { z.copyTo(it) } } }
            name.endsWith(".tar.gz") || name.endsWith(".tgz") -> tar(GZIPInputStream(input).buffered(), ::keep, ::place)
            name.endsWith(".tar") -> tar(input, ::keep, ::place)
            name.endsWith(".tar.bz2") || name.endsWith(".tar.xz") -> throw IOException("This kind of archive can't be opened on the phone. Use a .zip or .tar.gz, or the dictionary's files themselves.")
            keep(name) -> place(name).outputStream().use { input.copyTo(it) }
        }
    }
    private fun tar(input: BufferedInputStream, keep: (String) -> Boolean, place: (String) -> File) {
        val head = ByteArray(512)
        while (true) {
            var got = 0; while (got < 512) { val n = input.read(head, got, 512 - got); if (n < 0) return; got += n }
            if (head.all { it == 0.toByte() }) return
            val name = String(head, 0, 100).substringBefore('\u0000')
            val size = String(head, 124, 12).trim { it <= ' ' }.ifEmpty { "0" }.toLong(8)
            var left = size
            val out = if (keep(name) && head[156].toInt().toChar() in "0\u0000") place(name).outputStream() else null
            val buffer = ByteArray(16384)
            while (left > 0) { val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt()); if (n < 0) break; out?.write(buffer, 0, n); left -= n }
            out?.close()
            var pad = ((512 - size % 512) % 512); while (pad > 0) { val n = input.skip(pad); if (n <= 0) break; pad -= n }
        }
    }

    /** Meanings from every enabled dictionary, also for the plain form of a word ("tides" finds "tide"). */
    suspend fun find(word: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val w = word.trim().trim('.', ',', ';', ':', '!', '?', '"', '\'', '“', '”', '’')
        val tries = listOf(w, w.removeSuffix("s"), w.removeSuffix("es"), w.removeSuffix("ed"), w.removeSuffix("d"), w.removeSuffix("ing"), w.removeSuffix("'s"), w.removeSuffix("’s")).filter { it.length > 1 || it == w }.distinct()
        all().filter { it.on }.flatMap { d ->
            val file = File(d.folder).listFiles()?.firstOrNull { it.name.endsWith(".dict") } ?: return@flatMap emptyList()
            val type = File(d.folder).listFiles()?.firstOrNull { it.name.endsWith(".ifo") }?.readLines()?.firstOrNull { it.startsWith("sametypesequence=") }?.substringAfter('=')?.trim()
            val hits = tries.firstNotNullOfOrNull { t -> Db.it.readableDatabase.rows("SELECT DISTINCT off, len FROM dictionary_words WHERE dict = ${d.id} AND word = ? LIMIT 6", t) { getLong(0) to getLong(1) }.takeIf { it.isNotEmpty() } }.orEmpty()
            RandomAccessFile(file, "r").use { f -> hits.map { (off, len) -> val b = ByteArray(len.toInt().coerceAtMost(200_000)); f.seek(off); f.readFully(b); d.name to article(b, type) } }
        }
    }
    private fun article(b: ByteArray, types: String?): String {
        val parts = ArrayList<String>()
        var at = 0; var i = 0
        while (at < b.size) {
            val t = types?.getOrNull(i++) ?: if (types == null) (b[at++].toInt().toChar()) else break
            val last = types != null && i == types.length
            if (t.isUpperCase()) { if (last) break; var n = 0; repeat(4) { n = n shl 8 or (b[at++].toInt() and 0xff) }; at += n; continue }
            var end = at; if (last) end = b.size else while (end < b.size && b[end] != 0.toByte()) end++
            val text = String(b, at, end - at, Charsets.UTF_8)
            parts += if (t == 't') "/$text/" else if (t in "hgx") plain(text.replace(Regex("(?i)<br\\s*/?>|</(p|div|li|dt|dd|blockquote)>"), "\n")) else text
            at = end + 1
        }
        return parts.joinToString("\n").trim()
    }
}
