package app.perigee.system

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import app.perigee.R

data class IconChoice(val id: String, val name: String, val back: Int, val front: Int)

val ICONS = listOf(
    IconChoice("blue", "Orbit Blue", R.drawable.ic_bg_blue, R.drawable.ic_fg_blue), IconChoice("gilded", "Gilded Night", R.drawable.ic_bg_gilded, R.drawable.ic_fg_gilded), IconChoice("aurora", "Aurora", R.drawable.ic_bg_aurora, R.drawable.ic_fg_aurora),
    IconChoice("eclipse", "Eclipse", R.drawable.ic_bg_eclipse, R.drawable.ic_fg_eclipse), IconChoice("rose", "Rose Nebula", R.drawable.ic_bg_rose, R.drawable.ic_fg_rose), IconChoice("emerald", "Emerald Orbit", R.drawable.ic_bg_emerald, R.drawable.ic_fg_emerald), IconChoice("silver", "Silver Orbit", R.drawable.ic_bg_silver, R.drawable.ic_fg_silver),
)

/** Each icon is its own launcher entry, and exactly one is switched on. */
fun useIcon(context: Context, id: String) {
    val pm = context.packageManager
    fun name(i: String) = ComponentName(context.packageName, "app.perigee.Icon${i.replaceFirstChar(Char::uppercase)}")
    pm.setComponentEnabledSetting(name(id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
    for (i in ICONS) if (i.id != id) pm.setComponentEnabledSetting(name(i.id), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
}
