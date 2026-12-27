package app.perigee.audio

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException

/**
 * Asks the server for a file in bites, small ones first. Asked for all the rest at once, a server sends ahead, and when the player then
 * goes to another place in the file, everything that is already on its way still comes first. On a thin connection that costs seconds.
 */
@OptIn(UnstableApi::class)
internal class Bites(private val real: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var at = 0L
    private var end = 0L
    /** What is left of this bite, or -1 when the server only sends the file whole. */
    private var left = 0L
    private var bite = FIRST

    override fun open(spec: DataSpec): Long {
        this.spec = spec; at = spec.position; bite = FIRST
        val wanted = if (spec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else spec.length
        if (wanted <= bite) { left = -1; return real.open(spec) }
        real.open(spec.buildUpon().setLength(bite).build())
        // "bytes 0-32767/1234567"
        val all = real.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()?.substringAfterLast('/')?.trim()?.toLongOrNull()
        if (all == null) { real.close(); left = -1; return real.open(spec) }
        end = if (wanted < all - at) at + wanted else all
        left = minOf(bite, end - at)
        return end - at
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (left < 0) return real.read(buffer, offset, length)
        if (length == 0) return 0
        if (left == 0L) {
            if (at >= end) return C.RESULT_END_OF_INPUT
            real.close()
            bite = (bite * 2).coerceAtMost(LAST); val n = minOf(bite, end - at)
            real.open(spec!!.buildUpon().setPosition(at).setLength(n).build()); left = n
        }
        val n = real.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n == C.RESULT_END_OF_INPUT) throw EOFException("The server stopped in the middle")
        at += n; left -= n
        return n
    }

    override fun addTransferListener(l: TransferListener) = real.addTransferListener(l)
    override fun getUri(): Uri? = real.uri
    override fun getResponseHeaders(): Map<String, List<String>> = real.responseHeaders
    override fun close() { spec = null; left = 0; real.close() }

    class Factory(private val real: DataSource.Factory) : DataSource.Factory { override fun createDataSource() = Bites(real.createDataSource()) }

    private companion object { const val FIRST = 16L shl 10; const val LAST = 2L shl 20 }
}
