package app.perigee.e2e

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

/** Not a test: takes commands over a socket, for trying things out by hand. Only runs with `-e remote yes`. */
@RunWith(AndroidJUnit4::class)
class Remote {
    @Test
    fun listen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("remote") == "yes")
        ServerSocket(9555, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            while (true) server.accept().use { s ->
                val line = s.getInputStream().bufferedReader().readLine() ?: return@use
                val a = line.split('\u0001')
                if (a[0] == "quit") return
                val answer = try { run(a) } catch (e: Throwable) { "FAILED " + e.message }
                s.getOutputStream().write((answer + "\n").toByteArray())
            }
        }
    }

    private fun run(a: List<String>): String = when (a[0]) {
        "see" -> Phone.nodes(a.getOrNull(1) == "deep").filter { it.text.isNotEmpty() || it.label.isNotEmpty() || it.editable }.joinToString("\n")
        "tap" -> { Phone.tap(a[1], 8.0, a.getOrNull(2)?.toInt() ?: 0); "ok" }; "hold" -> { Phone.hold(a[1]); "ok" }; "at" -> { if (a.size > 3) Phone.swipe(a[1].toInt(), a[2].toInt(), a[1].toInt(), a[2].toInt(), a[3].toInt()) else Phone.tapAt(a[1].toInt(), a[2].toInt()); "ok" }
        "wait" -> { Phone.need(a[1], a.getOrNull(2)?.toDouble() ?: 15.0); "ok" }; "gone" -> if (Phone.gone(a[1], a.getOrNull(2)?.toDouble() ?: 15.0)) "ok" else "FAILED still there"; "reach" -> { Phone.reach(a[1]).toString() }
        "type" -> { Phone.type(a[1]); "ok" }; "key" -> { Phone.key(a[1].toInt()); "ok" }; "back" -> { Phone.back(); "ok" }; "down" -> { Phone.down(a.getOrNull(1)?.toDouble() ?: .45); "ok" }; "up" -> { Phone.up(a.getOrNull(1)?.toDouble() ?: .45); "ok" }
        "swipe" -> { Phone.swipe(a[1].toInt(), a[2].toInt(), a[3].toInt(), a[4].toInt(), a.getOrNull(5)?.toInt() ?: 260); "ok" }; "sleep" -> { Thread.sleep((a[1].toDouble() * 1000).toLong()); "ok" }
        "shot" -> { val b = Phone.picture(); val w = a.getOrNull(2)?.toInt() ?: 460; val o = ByteArrayOutputStream(); Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), w, b.height * w / b.width, true).compress(Bitmap.CompressFormat.JPEG, 84, o); "PIC " + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP) }
        "sh" -> Phone.shell(a[1]); "open" -> { Phone.open(); "ok" }; else -> "FAILED unknown ${a[0]}"
    }
}
