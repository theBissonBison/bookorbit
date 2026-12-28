package app.perigee.notify

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.perigee.App
import app.perigee.core.Db
import app.perigee.net.ApiError
import app.perigee.net.Session
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Looks at the server while the app is closed. Phones without a push service depend on it, and for all others it catches what got lost. */
internal object Rounds {
    private const val REGULAR = "rounds"
    private const val KEY = "rounds"
    private val SOON = listOf(1L, 3L, 8L)
    private val manager get() = WorkManager.getInstance(App.it)
    private val connected = Constraints(requiredNetworkType = NetworkType.CONNECTED)

    /** Null ends it. The first round comes after one interval, because whoever sets it has just looked. */
    @Synchronized fun every(minutes: Long?) {
        val now = minutes?.toString()
        if (Db.get(KEY) == now) return
        Db.put(KEY, now)
        if (minutes == null) manager.cancelUniqueWork(REGULAR) else manager.enqueueUniquePeriodicWork(
            REGULAR, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<RoundWorker>(minutes, TimeUnit.MINUTES).setInitialDelay(minutes, TimeUnit.MINUTES).setConstraints(connected).build(),
        )
    }

    /** After an order the first find often takes a minute or two. */
    fun soon() = SOON.forEach { m ->
        manager.enqueueUniqueWork("round-$m", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<RoundWorker>().setInitialDelay(m, TimeUnit.MINUTES).setConstraints(connected).setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).addTag(ONCE).build())
    }

    fun stop() {
        Db.put(KEY, null)
        manager.cancelUniqueWork(REGULAR); SOON.forEach { manager.cancelUniqueWork("round-$it") }; manager.cancelAllWorkByTag(Answer.TAG); Push.stopTrying(manager)
    }

    const val ONCE = "once"
}

class RoundWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (Session.state.value == Session.State.Out) { Rounds.stop(); return Result.success() }
        return try { Notify.look(); Result.success() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // A key that was taken back stays that way until somebody opens the app.
            if ((e as? ApiError)?.status == 401) { Rounds.every(360); return Result.success() }
            if (Rounds.ONCE in tags && runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}
