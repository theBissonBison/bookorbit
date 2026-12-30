package app.perigee.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.perigee.sync.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everything this phone remembers beyond settings: saved answers, waiting changes, transfers and words. */
class Db(context: Context) : SQLiteOpenHelper(context, "perigee.db", null, 3) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        listOf(
            "CREATE TABLE cache (key TEXT PRIMARY KEY, body TEXT NOT NULL, at INTEGER NOT NULL)",
            "CREATE TABLE outbox (id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, dedupe TEXT, method TEXT NOT NULL, path TEXT NOT NULL, body TEXT, ref TEXT, tries INTEGER NOT NULL DEFAULT 0, at INTEGER NOT NULL, error TEXT)",
            "CREATE TABLE downloads (book INTEGER PRIMARY KEY, title TEXT, author TEXT, kind TEXT, format TEXT, size INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL, auto INTEGER NOT NULL DEFAULT 0, error TEXT, card TEXT, detail TEXT, added INTEGER NOT NULL, opened INTEGER, done INTEGER, progress REAL, status TEXT)",
            "CREATE TABLE download_files (book INTEGER NOT NULL, file INTEGER NOT NULL, part INTEGER NOT NULL DEFAULT 0, name TEXT NOT NULL, format TEXT, url TEXT NOT NULL, path TEXT NOT NULL, size INTEGER NOT NULL DEFAULT 0, have INTEGER NOT NULL DEFAULT 0, etag TEXT, done INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (book, file, part))",
            "CREATE TABLE uploads (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, title TEXT, author TEXT, cover TEXT, format TEXT, size INTEGER NOT NULL, uri TEXT NOT NULL, target TEXT NOT NULL, targetName TEXT, idem TEXT NOT NULL, session TEXT, sent INTEGER NOT NULL DEFAULT 0, state TEXT NOT NULL, error TEXT, book INTEGER, at INTEGER NOT NULL)",
            "CREATE TABLE words (word TEXT PRIMARY KEY, meaning TEXT, sentence TEXT, book INTEGER, bookTitle TEXT, known INTEGER NOT NULL DEFAULT 0, at INTEGER NOT NULL, cfi TEXT)",
            "CREATE TABLE moments (id INTEGER PRIMARY KEY AUTOINCREMENT, book INTEGER NOT NULL, session TEXT NOT NULL, kind TEXT NOT NULL, position INTEGER NOT NULL, chapter TEXT, at INTEGER NOT NULL)",
            "CREATE TABLE places (file INTEGER PRIMARY KEY, body TEXT NOT NULL, at INTEGER NOT NULL)",
            "CREATE TABLE kv (key TEXT PRIMARY KEY, body TEXT NOT NULL)",
            "CREATE TABLE dictionaries (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, folder TEXT NOT NULL, words INTEGER NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, at INTEGER NOT NULL)",
            "CREATE TABLE dictionary_words (dict INTEGER NOT NULL, word TEXT NOT NULL COLLATE NOCASE, off INTEGER NOT NULL, len INTEGER NOT NULL)",
            BACKUP,
            "CREATE INDEX dictionary_words_by_word ON dictionary_words (word, dict)",
            "CREATE INDEX moments_by_book ON moments (book, at)",
        ).forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // The place in the book a word was found at.
        if (old < 2) db.execSQL("ALTER TABLE words ADD COLUMN cfi TEXT")
        if (old < 3) db.execSQL(BACKUP)
    }

    companion object {
        lateinit var it: Db
        /** When each thing was last changed, and whether the server has yet to hear of it. */
        private const val BACKUP = "CREATE TABLE backup (name TEXT PRIMARY KEY, at INTEGER NOT NULL, dirty INTEGER NOT NULL)"
        fun init(context: Context) {
            // Android replaces a damaged database by itself, but not a folder in its place, and then the app would never start again.
            context.getDatabasePath("perigee.db").let { f -> if (f.isDirectory) f.deleteRecursively() }
            it = Db(context.applicationContext)
        }

        suspend fun <T> io(block: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) { it.writableDatabase.block() }

        fun putCache(key: String, body: String) {
            it.writableDatabase.insertWithOnConflict("cache", null, values("key" to key, "body" to body, "at" to System.currentTimeMillis()), SQLiteDatabase.CONFLICT_REPLACE)
        }
        fun getCache(key: String): Pair<String, Long>? = it.readableDatabase.rows("SELECT body, at FROM cache WHERE key = ?", key) { getString(0) to getLong(1) }.firstOrNull()
        fun cachedAt(key: String): Long? = it.readableDatabase.rows("SELECT at FROM cache WHERE key = ?", key) { getLong(0) }.firstOrNull()
        /** Answers nobody has asked for in two months are dropped. */
        fun trimCache() {
            it.writableDatabase.delete("cache", "at < ?", arrayOf((System.currentTimeMillis() - 60L * 86_400_000).toString()))
        }

        fun put(key: String, body: String?) {
            val news = Backup.keeps(key) && (get(key) ?: "{}") != (body ?: "{}")
            store(key, body)
            if (news) Backup.note("kv:$key", key.startsWith("reach:"))
        }
        /** Only on this phone. */
        fun store(key: String, body: String?) {
            if (body == null) it.writableDatabase.delete("kv", "key = ?", arrayOf(key))
            else it.writableDatabase.insertWithOnConflict("kv", null, values("key" to key, "body" to body), SQLiteDatabase.CONFLICT_REPLACE)
        }
        fun get(key: String): String? = it.readableDatabase.rows("SELECT body FROM kv WHERE key = ?", key) { getString(0) }.firstOrNull()

        /** Signing out removes everything of the account, the words included. */
        fun clearAccount() {
            listOf("cache", "outbox", "downloads", "download_files", "uploads", "moments", "places", "kv", "words", "backup").forEach { t -> it.writableDatabase.delete(t, null, null) }
        }
    }
}

fun values(vararg pairs: Pair<String, Any?>) = ContentValues().apply {
    for ((k, v) in pairs) when (v) {
        null -> putNull(k)
        is String -> put(k, v)
        is Int -> put(k, v)
        is Long -> put(k, v)
        is Boolean -> put(k, if (v) 1 else 0)
        is Double -> put(k, v)
        is Float -> put(k, v)
        else -> put(k, v.toString())
    }
}

fun <T> SQLiteDatabase.rows(sql: String, vararg args: Any?, map: Cursor.() -> T): List<T> =
    rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(c.map()) } }

fun Cursor.str(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
fun Cursor.lng(name: String): Long = getLong(getColumnIndexOrThrow(name))
fun Cursor.num(name: String): Int = getInt(getColumnIndexOrThrow(name))
fun Cursor.dblOrNull(name: String): Double? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getDouble(it) }
fun Cursor.lngOrNull(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
