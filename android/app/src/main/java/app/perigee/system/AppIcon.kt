package app.perigee.system

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import app.perigee.R

/** @param matte flat colours and thick lines, without shine or stars */
data class IconChoice(val id: String, val name: String, val back: Int, val front: Int, val matte: Boolean = false)

val ICONS = listOf(
    IconChoice("matteNord", "Nord", R.drawable.ic_bg_matte_nord, R.drawable.ic_fg_matte_nord, true), IconChoice("matteSnow", "Nord light", R.drawable.ic_bg_matte_snow, R.drawable.ic_fg_matte_snow, true), IconChoice("matteAurora", "Nord aurora", R.drawable.ic_bg_matte_aurora, R.drawable.ic_fg_matte_aurora, true),
    IconChoice("matteGraphite", "Graphite", R.drawable.ic_bg_matte_graphite, R.drawable.ic_fg_matte_graphite, true), IconChoice("matteSand", "Sand", R.drawable.ic_bg_matte_sand, R.drawable.ic_fg_matte_sand, true), IconChoice("matteForest", "Forest", R.drawable.ic_bg_matte_forest, R.drawable.ic_fg_matte_forest, true),
    IconChoice("matteWine", "Wine", R.drawable.ic_bg_matte_wine, R.drawable.ic_fg_matte_wine, true), IconChoice("matteOcean", "Ocean", R.drawable.ic_bg_matte_ocean, R.drawable.ic_fg_matte_ocean, true), IconChoice("matteInk", "Black", R.drawable.ic_bg_matte_ink, R.drawable.ic_fg_matte_ink, true),
    IconChoice("blue", "Orbit Blue", R.drawable.ic_bg_blue, R.drawable.ic_fg_blue), IconChoice("nord", "Orbit Nord", R.drawable.ic_bg_nord, R.drawable.ic_fg_nord), IconChoice("gilded", "Gilded Night", R.drawable.ic_bg_gilded, R.drawable.ic_fg_gilded), IconChoice("aurora", "Aurora", R.drawable.ic_bg_aurora, R.drawable.ic_fg_aurora),
    IconChoice("eclipse", "Eclipse", R.drawable.ic_bg_eclipse, R.drawable.ic_fg_eclipse), IconChoice("rose", "Rose Nebula", R.drawable.ic_bg_rose, R.drawable.ic_fg_rose), IconChoice("emerald", "Emerald Orbit", R.drawable.ic_bg_emerald, R.drawable.ic_fg_emerald), IconChoice("silver", "Silver Orbit", R.drawable.ic_bg_silver, R.drawable.ic_fg_silver),
)

/** Each icon is its own launcher entry, and exactly one is switched on. */
fun useIcon(context: Context, id: String) {
    val pm = context.packageManager
    fun name(i: String) = ComponentName(context.packageName, "app.perigee.Icon${i.replaceFirstChar(Char::uppercase)}")
    pm.setComponentEnabledSetting(name(id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
    for (i in ICONS) if (i.id != id) pm.setComponentEnabledSetting(name(i.id), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
}
