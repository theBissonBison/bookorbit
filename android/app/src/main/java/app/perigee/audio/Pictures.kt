package app.perigee.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint as TextPen
import android.text.TextUtils
import androidx.media3.common.util.BitmapLoader
import app.perigee.core.AppScope
import app.perigee.system.CoverProvider
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.future

/**
 * Covers for the notification, the lock screen and the car. The phone's own loader knows neither the server's address nor
 * the key, so the app loads them the way it does everywhere else, and from its store when there is no connection.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Pictures(private val context: Context) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")
    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = AppScope.future(Dispatchers.IO) { BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw IOException("Not a picture") }
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = AppScope.future(Dispatchers.IO) { uri.getQueryParameter("title")?.let { draw(it, 480) } ?: load(CoverProvider.source(uri) ?: uri.toString(), 640) ?: throw IOException("No cover") }

    private suspend fun load(url: String, size: Int): Bitmap? =
        SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(size, size).allowHardware(false).build()).image?.toBitmap()

    /**
     * A cover as a small square file, for the car. The car cuts everything to a square, which would take the title off a tall
     * cover. So the whole cover stands in front of a blurred copy of itself.
     */
    suspend fun square(url: String, size: Int): ByteArray? = runCatching {
        val b = load(url, size) ?: return null
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val canvas = Canvas(out); val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val side = minOf(b.width, b.height)
        val tiny = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side).let { Bitmap.createScaledBitmap(it, 48, 48, true) }.let { Bitmap.createScaledBitmap(it, 6, 6, true) }.let { Bitmap.createScaledBitmap(it, 48, 48, true) }
        canvas.drawBitmap(tiny, null, RectF(0f, 0f, size.toFloat(), size.toFloat()), smooth); canvas.drawColor(0x59000000)
        val scale = size.toFloat() / maxOf(b.width, b.height); val w = b.width * scale; val h = b.height * scale
        canvas.drawBitmap(b, null, RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), smooth)
        jpeg(out)
    }.getOrNull()

    companion object {
        private fun jpeg(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 84, it) }.toByteArray()
        fun named(title: String, size: Int): ByteArray = jpeg(draw(title, size))

        private fun draw(title: String, size: Int): Bitmap {
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val canvas = Canvas(out); val edge = size / 10
            canvas.drawColor(0xFF1C2638.toInt())
            val pen = TextPen(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFECEFF4.toInt(); textSize = size / 8f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD) }
            val text = StaticLayout.Builder.obtain(title, 0, title.length, pen, size - 2 * edge).setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            canvas.translate(edge.toFloat(), (size - text.height) / 2f); text.draw(canvas)
            return out
        }
    }
}
