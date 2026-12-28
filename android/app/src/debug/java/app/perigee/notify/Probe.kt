package app.perigee.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64

/**
 * Only in debug builds, and only for root: takes a message as if the push service had delivered it. So a test needs neither Google nor the internet.
 *
 *     adb shell su 0 am broadcast -n app.perigee.reader.debug/app.perigee.notify.Probe --es message "$(base64 -w0 message.json)"
 */
class Probe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val m = Message.of(Base64.decode(intent.getStringExtra("message").orEmpty(), Base64.DEFAULT).decodeToString())
        resultData = if (m == null) "not a message" else "taken"
        if (m != null) Notify.received(m)
    }
}
