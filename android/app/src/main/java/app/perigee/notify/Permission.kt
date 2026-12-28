package app.perigee.notify

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.perigee.core.Prefs
import app.perigee.ui.kit.AppDialog
import app.perigee.ui.kit.TextBtn
import app.perigee.ui.kit.nowState
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal

private const val PERMISSION = Manifest.permission.POST_NOTIFICATIONS

/** Asks Android for the permission. Where Android does not ask any more, or never did, its own page for this app opens instead. */
@Composable
fun rememberNotePermission(onAnswer: (Boolean) -> Unit = {}): () -> Unit {
    val context = LocalContext.current; val activity = LocalActivity.current
    var hesitated by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Refused without a sign of hesitation before or after: Android showed no question at all.
        val silent = Prefs.notesRequested.value && !hesitated && !reconsiders(activity)
        Prefs.notesRequested.value = true
        if (ok) Notify.changed() else if (silent) notePage(context)
        onAnswer(ok)
    }
    return {
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED) notePage(context)
        else { hesitated = reconsiders(activity); ask.launch(PERMISSION) }
    }
}
/** True after the user refused once. After the second time Android never asks again. */
private fun reconsiders(activity: Activity?): Boolean = Build.VERSION.SDK_INT >= 33 && activity?.shouldShowRequestPermissionRationale(PERMISSION) == true
private fun notePage(context: Context) { runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) } }

/** After the first order, and only then: what the permission is for, and the question. */
@Composable
fun AskForNotes() {
    val ask = rememberNotePermission()
    if (!Notify.askPermission.nowState()) return
    fun done() { Prefs.notesAsked.value = true; Notify.askPermission.value = false }
    AppDialog({ done() }) {
        Text("Allow notifications?", style = T.rowBold)
        Text("Before anything is downloaded, Perigee shows you what it found and asks.", Modifier.padding(top = 9.dp), color = pal.text2)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.End) {
            TextBtn("Not now") { done() }
            Spacer(Modifier.width(6.dp))
            TextBtn("Allow") { done(); ask() }
        }
    }
}
