package app.perigee.core

import android.content.Context
import android.os.SystemClock
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The way out when something saved on the phone stops the app each time it opens. After two such stops in a row the
 * saved answers of the server go, because they are only copies. Downloads, words and waiting changes stay.
 */
object Rescue {
    private const val EARLY = 20_000L

    fun init(context: Context) {
        val mark = File(context.noBackupFilesDir, "stopped"); val from = SystemClock.elapsedRealtime(); val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { if (SystemClock.elapsedRealtime() - from < EARLY) mark.appendText(".") }
            system?.uncaughtException(t, e)
        }
        if (mark.length() >= 2) runCatching { Db.it.writableDatabase.delete("cache", null, null); context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }; mark.delete() }
        AppScope.launch(Dispatchers.IO) { delay(EARLY); mark.delete() }
    }
}
