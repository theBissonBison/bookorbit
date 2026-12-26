package app.perigee.system

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.perigee.BuildConfig
import app.perigee.audio.Pictures
import app.perigee.data.Book
import app.perigee.data.Covers
import app.perigee.net.Session
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hands covers to the car's screen, which can't ask the server itself. It is closed to other apps: only the one that was
 * just given a list of books may open the covers of that list.
 */
class CoverProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun getType(uri: Uri): String = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = uri.lastPathSegment?.toIntOrNull(); val version = uri.getQueryParameter("v").orEmpty(); val title = uri.getQueryParameter("title")
        if (mode != "r" || id == null || Session.state.value != Session.State.In) throw FileNotFoundException()
        val shelf = File(context!!.cacheDir, "car").apply { mkdirs() }
        val file = File(shelf, "$id-${(title ?: version).hashCode()}.jpg")
        if (!file.exists()) {
            val bytes = if (title != null) Pictures.named(title, 480) else runBlocking(Dispatchers.IO) { withTimeoutOrNull(12_000) { Pictures(context!!).square(Covers.large(id, version), 480) } } ?: throw FileNotFoundException()
            shelf.listFiles()?.takeIf { it.size > 400 }?.sortedBy { it.lastModified() }?.take(200)?.forEach { it.delete() }
            File.createTempFile("cover", null, shelf).let { it.writeBytes(bytes); if (!it.renameTo(file)) it.delete() }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, a: Array<out String>?, b: String?, c: Array<out String>?, d: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<out String>?) = 0
    override fun delete(uri: Uri, a: String?, b: Array<out String>?) = 0

    companion object {
        /** Where the app itself finds the cover that one of these addresses stands for. */
        fun source(u: Uri): String? = if (u.authority != "${BuildConfig.APPLICATION_ID}.covers" || u.getQueryParameter("title") != null) null else u.lastPathSegment?.toIntOrNull()?.let { Covers.large(it, u.getQueryParameter("v")) }
        /** A book without a cover gets its title instead. */
        fun uri(b: Book): Uri = Uri.Builder().scheme("content").authority("${BuildConfig.APPLICATION_ID}.covers").appendPath("${b.id}").apply { if (b.hasCover) appendQueryParameter("v", b.coverVersion.orEmpty()) else appendQueryParameter("title", b.title) }.build()
        fun allow(context: Context, app: String, uris: List<Uri>) { if (app != context.packageName) uris.forEach { runCatching { context.grantUriPermission(app, it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } } }
    }
}
