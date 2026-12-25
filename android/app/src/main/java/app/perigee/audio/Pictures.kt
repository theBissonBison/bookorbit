package app.perigee.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import app.perigee.core.AppScope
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
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = AppScope.future(Dispatchers.IO) { load(uri.toString(), 640) ?: throw IOException("No cover") }

    private suspend fun load(url: String, size: Int): Bitmap? =
        SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(size, size).allowHardware(false).build()).image?.toBitmap()

    /** Small enough to travel with an entry of a list, which another app such as the car draws. */
    suspend fun small(url: String): ByteArray? = runCatching {
        val b = load(url, 220) ?: return null
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 78, it) }.toByteArray().takeIf { it.size < 40_000 }
    }.getOrNull()
}
