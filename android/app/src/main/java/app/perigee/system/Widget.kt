package app.perigee.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.perigee.MainActivity
import app.perigee.R
import app.perigee.audio.Player
import app.perigee.core.AppScope
import app.perigee.core.a
import app.perigee.core.percent
import app.perigee.data.Book
import app.perigee.data.Covers
import app.perigee.data.Kind
import app.perigee.net.Api
import app.perigee.net.FromCache
import app.perigee.net.Session
import app.perigee.work.Notes
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The current book on the phone's home screen. An audiobook can be played and paused from there. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == PLAY) intent.getIntExtra("book", 0).takeIf { it > 0 }?.let { if (Player.book?.id == it) Player.toggle() else Player.open(it) }
    }

    companion object {
        private const val PLAY = "app.perigee.PLAY"

        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, Widget::class.java))
            if (ids.isEmpty()) return
            AppScope.launch {
                val loaded = Player.book
                val book = loaded ?: runCatching { withContext(FromCache()) { current() } }.getOrNull() ?: runCatching { current() }.getOrNull()
                val v = RemoteViews(context.packageName, R.layout.widget)
                if (book == null || Session.state.value == Session.State.Out) {
                    v.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
                    v.setTextViewText(R.id.widget_line, if (Session.state.value == Session.State.Out) "Sign in to see your book" else "Nothing started yet")
                    v.setViewVisibility(R.id.widget_bar, View.GONE); v.setViewVisibility(R.id.widget_play, View.GONE)
                    v.setImageViewResource(R.id.widget_cover, R.drawable.ic_note)
                    v.setOnClickPendingIntent(R.id.widget, Notes.open(context, "home"))
                } else {
                    val audio = loaded != null || book.primary?.kind == Kind.Audio
                    val progress = if (loaded != null && Player.total > 0) Player.position * 100.0 / Player.total else book.progress ?: 0.0
                    v.setTextViewText(R.id.widget_title, book.title)
                    v.setTextViewText(R.id.widget_line, listOf(if (loaded != null) Player.line else book.author, percent(progress)).joinToString(" · "))
                    v.setViewVisibility(R.id.widget_bar, View.VISIBLE)
                    v.setProgressBar(R.id.widget_bar, 100, progress.toInt().coerceIn(1, 100), false)
                    v.setViewVisibility(R.id.widget_play, if (audio) View.VISIBLE else View.GONE)
                    v.setImageViewResource(R.id.widget_play, if (Player.playing) R.drawable.ic_pause else R.drawable.ic_play)
                    v.setOnClickPendingIntent(R.id.widget_play, PendingIntent.getBroadcast(context, 70, Intent(context, Widget::class.java).setAction(PLAY).putExtra("book", book.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    v.setOnClickPendingIntent(R.id.widget, Notes.open(context, if (audio) "book:${book.id}" else "read:${book.id}"))
                    val art = runCatching { withContext(Dispatchers.IO) { SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(Covers.thumb(book)).size(200, 300).allowHardware(false).build()).image?.toBitmap() } }.getOrNull()
                    if (art != null) v.setImageViewBitmap(R.id.widget_cover, art) else v.setImageViewResource(R.id.widget_cover, R.drawable.ic_note)
                }
                ids.forEach { manager.updateAppWidget(it, v) }
            }
        }

        private suspend fun current(): Book? = Api.query("/dashboard/scrollers/batch", app.perigee.core.jo("items" to listOf("continue-reading", "continue-listening").map { app.perigee.core.jo("id" to it, "type" to it, "limit" to 1) })).a("items").flatMap { it.a("books") }.firstOrNull()?.let(Book::of)
    }
}

/** Press and hold the app's icon: the last book, search, the scanner and the downloads. */
object Shortcuts {
    private fun one(context: Context, id: String, label: String, icon: Int, target: String) = ShortcutInfoCompat.Builder(context, id).setShortLabel(label).setIcon(IconCompat.createWithResource(context, icon))
        .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("open", target)).build()

    fun update(context: Context) {
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(
                context,
                listOf(one(context, "continue", "Continue", R.drawable.shortcut_play, "continue"), one(context, "search", "Search", R.drawable.shortcut_search, "search"), one(context, "scan", "Scan a book", R.drawable.shortcut_scan, "scan"), one(context, "downloads", "Downloads", R.drawable.shortcut_download, "downloads")),
            )
        }
    }
    fun clear(context: Context) { runCatching { ShortcutManagerCompat.removeAllDynamicShortcuts(context) } }
}
