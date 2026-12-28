package app.perigee.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import app.perigee.R
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.core.s
import app.perigee.core.say
import app.perigee.data.Orders
import app.perigee.net.ApiError
import app.perigee.net.Session
import app.perigee.work.Notes
import app.perigee.work.foreground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** The two buttons of a question. The answer goes to the server through [AnswerWorker], which outlives this process and waits for a connection. */
class Answer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val accept = when (intent.action) { ACCEPT -> true; REFUSE -> false; else -> return }
        val q = Question(intent.getIntExtra("request", 0), intent.getStringExtra("offer").orEmpty(), intent.getStringExtra("book").orEmpty(), emptyList())
        if (q.request <= 0 || q.offer.isEmpty()) return
        Notify.sending(q, accept)
        val done = goAsync()
        AppScope.launch(Dispatchers.IO) {
            try {
                val work = OneTimeWorkRequestBuilder<AnswerWorker>().setInputData(workDataOf("accept" to accept, "request" to q.request, "offer" to q.offer, "book" to q.book))
                    .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).addTag(TAG).build()
                // The first answer to a question counts. A second press finds it on its way.
                WorkManager.getInstance(context).enqueueUniqueWork("answer:${q.request}:${q.offer}", ExistingWorkPolicy.KEEP, work).await()
            } finally { done.finish() }
        }
    }

    companion object {
        const val ACCEPT = "app.perigee.ACCEPT"
        const val REFUSE = "app.perigee.REFUSE"
        const val TAG = "answer"
        /** The address makes the intents of two questions differ. Android ignores extras when it compares them. */
        fun intent(context: Context, what: String, q: Question): Intent = Intent(context, Answer::class.java).setAction(what).setData(Uri.fromParts("offer", "${q.request}/${q.offer}", null))
            .putExtra("request", q.request).putExtra("offer", q.offer).putExtra("book", q.book)
    }
}

class AnswerWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val accept get() = inputData.getBoolean("accept", false)
    private val q get() = Question(inputData.getInt("request", 0), inputData.getString("offer").orEmpty(), inputData.getString("book").orEmpty(), emptyList())

    override suspend fun doWork(): Result {
        if (Session.state.value == Session.State.Out) return Result.success()
        try {
            Notify.taken(q, accept, if (accept) Orders.accept(q.request, q.offer) else Orders.refuse(q.request, q.offer))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val gone = e is ApiError && (e.status == 409 || (e.code ?: e.body.s("code")) == "OFFER_GONE")
            val final = e is ApiError && e.status in 400..499 && e.status != 408 && e.status != 429
            when {
                gone -> { Notify.tooLate(q); runCatching { Notify.look() } }
                !final && runAttemptCount < 12 -> return Result.retry()
                else -> Notify.notSent(q, e.say().trimEnd('.'))
            }
        }
        Bus.send(Event.Requests)
        return Result.success()
    }

    /** Only up to Android 11, where work that starts at once needs a notice of its own. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(43, NotificationCompat.Builder(applicationContext, Notes.TRANSFERS).setSmallIcon(R.drawable.ic_note).setContentTitle("Sending your answer").setContentText(q.book).build())
}
