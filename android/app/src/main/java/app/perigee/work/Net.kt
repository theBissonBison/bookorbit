package app.perigee.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import app.perigee.App
import app.perigee.MainActivity
import app.perigee.R
import app.perigee.core.AppScope
import app.perigee.core.Bus
import app.perigee.core.Event
import app.perigee.net.Api
import app.perigee.net.Live
import app.perigee.net.Server
import app.perigee.sync.Backup
import app.perigee.sync.Outbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the phone is connected to. */
object Net {
    val connected = MutableStateFlow(true)
    /** Mobile data, or a hotspot that counts what is used. */
    val metered = MutableStateFlow(false)

    fun watch(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        // Android reports the network that was there all along as if it were new. Acting on that would load every screen a second time.
        var known: Network? = manager.activeNetwork
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (network == known) { connected.value = true; Api.networkIs(true); return }
                known = network
                // First, or it would end the connection that follows as soon as the server has answered here.
                Live.drop()
                Server.networkChanged()
                connected.value = true; Api.networkIs(true)
                AppScope.launch { Api.networkChanged(); Outbox.flush(); Backup.sync(); Bus.send(Event.Resume) }
            }
            override fun onLost(network: Network) { known = null; connected.value = false; Api.networkIs(false) }
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                val now = !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                if (metered.value != now) { metered.value = now; Bus.send(Event.Transfers) }
            }
        })
        connected.value = known != null; Api.networkIs(connected.value)
        metered.value = manager.isActiveNetworkMetered && manager.activeNetwork != null
    }
}

object Notes {
    const val TRANSFERS = "transfers"
    const val DONE = "done"
    const val PLAYBACK = "playback"
    const val REQUESTS = "requests"
    const val OFFERS = "offers"

    fun channels(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(
        listOf(
            NotificationChannel(TRANSFERS, "Downloads and uploads", NotificationManager.IMPORTANCE_LOW).apply { description = "Progress while files are on their way" },
            NotificationChannel(DONE, "Finished uploads", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(PLAYBACK, "Listening", NotificationManager.IMPORTANCE_LOW).apply { description = "Controls while a book plays"; setShowBadge(false) },
            NotificationChannel(REQUESTS, "Book requests", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When a book you asked for is ready" },
            NotificationChannel(OFFERS, "Downloads to confirm", NotificationManager.IMPORTANCE_HIGH).apply { description = "Asks whether a download is the version you want"; enableVibration(true) },
        ),
    )

    fun open(context: Context, target: String): PendingIntent = PendingIntent.getActivity(
        context, target.hashCode(), Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("open", target).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(context: Context, title: String, text: String, percent: Int, cancel: String, target: String): Notification = NotificationCompat.Builder(context, TRANSFERS)
        .setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setProgress(100, percent.coerceIn(0, 100), percent < 0)
        .setContentIntent(open(context, target)).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, "Cancel", PendingIntent.getBroadcast(context, cancel.hashCode(), Intent(context, CancelReceiver::class.java).setAction(cancel), PendingIntent.FLAG_IMMUTABLE)).build()

    /** By the permission of Android 13 and later, and by the switch in the system's settings. */
    fun allowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    @Suppress("MissingPermission")
    fun show(context: Context, id: Int, channel: String, title: String, text: String, target: String) {
        if (!allowed(context)) return
        NotificationManagerCompat.from(context).notify(id, NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(open(context, target)).build())
    }
}

/** The Cancel button in a progress notification. */
class CancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "downloads" -> Downloads.cancelAll()
            "uploads" -> Uploads.cancelAll()
        }
    }
}

/** Android refuses a foreground notice when the app was started in the background. The work itself still runs. */
suspend fun CoroutineWorker.tryForeground(id: Int, note: Notification) {
    runCatching { setForeground(foreground(id, note)) }
}
fun foreground(id: Int, note: Notification) = ForegroundInfo(id, note, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)

