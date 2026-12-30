package app.perigee.system

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import app.perigee.R
import app.perigee.core.Prefs

/** @param drawing what it shows. Each drawing comes in several colours */
data class IconChoice(val id: String, val name: String, val back: Int, val front: Int, val drawing: String = "Orbit, glossy")

val ICONS = listOf(
    IconChoice("matteNord", "Nord", R.drawable.ic_bg_matte_nord, R.drawable.ic_fg_matte_nord, "Orbit, matte"), IconChoice("matteSnow", "Nord light", R.drawable.ic_bg_matte_snow, R.drawable.ic_fg_matte_snow, "Orbit, matte"), IconChoice("matteAurora", "Nord aurora", R.drawable.ic_bg_matte_aurora, R.drawable.ic_fg_matte_aurora, "Orbit, matte"),
    IconChoice("matteGraphite", "Graphite", R.drawable.ic_bg_matte_graphite, R.drawable.ic_fg_matte_graphite, "Orbit, matte"), IconChoice("matteSand", "Sand", R.drawable.ic_bg_matte_sand, R.drawable.ic_fg_matte_sand, "Orbit, matte"), IconChoice("matteForest", "Forest", R.drawable.ic_bg_matte_forest, R.drawable.ic_fg_matte_forest, "Orbit, matte"),
    IconChoice("matteWine", "Wine", R.drawable.ic_bg_matte_wine, R.drawable.ic_fg_matte_wine, "Orbit, matte"), IconChoice("matteOcean", "Ocean", R.drawable.ic_bg_matte_ocean, R.drawable.ic_fg_matte_ocean, "Orbit, matte"), IconChoice("matteInk", "Black", R.drawable.ic_bg_matte_ink, R.drawable.ic_fg_matte_ink, "Orbit, matte"),
    IconChoice("blue", "Orbit Blue", R.drawable.ic_bg_blue, R.drawable.ic_fg_blue), IconChoice("nord", "Orbit Nord", R.drawable.ic_bg_nord, R.drawable.ic_fg_nord), IconChoice("gilded", "Gilded Night", R.drawable.ic_bg_gilded, R.drawable.ic_fg_gilded),
    IconChoice("eclipse", "Eclipse", R.drawable.ic_bg_eclipse, R.drawable.ic_fg_eclipse), IconChoice("rose", "Rose Nebula", R.drawable.ic_bg_rose, R.drawable.ic_fg_rose), IconChoice("emerald", "Emerald Orbit", R.drawable.ic_bg_emerald, R.drawable.ic_fg_emerald),
    // Shelf
    IconChoice("shelfClassic", "Classic", R.drawable.ic_bg_shelf_classic, R.drawable.ic_fg_shelf_classic, "Shelf"), IconChoice("shelfSnow", "Nord light", R.drawable.ic_bg_shelf_snow, R.drawable.ic_fg_shelf_snow, "Shelf"), IconChoice("shelfOcean", "Ocean", R.drawable.ic_bg_shelf_ocean, R.drawable.ic_fg_shelf_ocean, "Shelf"), IconChoice("shelfForest", "Forest", R.drawable.ic_bg_shelf_forest, R.drawable.ic_fg_shelf_forest, "Shelf"), IconChoice("shelfWine", "Wine", R.drawable.ic_bg_shelf_wine, R.drawable.ic_fg_shelf_wine, "Shelf"), IconChoice("shelfInk", "Black", R.drawable.ic_bg_shelf_ink, R.drawable.ic_fg_shelf_ink, "Shelf"),
    // Open book
    IconChoice("openBookClassic", "Classic", R.drawable.ic_bg_open_book_classic, R.drawable.ic_fg_open_book_classic, "Open book"), IconChoice("openBookNord", "Nord", R.drawable.ic_bg_open_book_nord, R.drawable.ic_fg_open_book_nord, "Open book"), IconChoice("openBookSnow", "Nord light", R.drawable.ic_bg_open_book_snow, R.drawable.ic_fg_open_book_snow, "Open book"), IconChoice("openBookOcean", "Ocean", R.drawable.ic_bg_open_book_ocean, R.drawable.ic_fg_open_book_ocean, "Open book"), IconChoice("openBookWine", "Wine", R.drawable.ic_bg_open_book_wine, R.drawable.ic_fg_open_book_wine, "Open book"), IconChoice("openBookInk", "Black", R.drawable.ic_bg_open_book_ink, R.drawable.ic_fg_open_book_ink, "Open book"),
    // Bookmark
    IconChoice("bookmarkClassic", "Classic", R.drawable.ic_bg_bookmark_classic, R.drawable.ic_fg_bookmark_classic, "Bookmark"), IconChoice("bookmarkNord", "Nord", R.drawable.ic_bg_bookmark_nord, R.drawable.ic_fg_bookmark_nord, "Bookmark"), IconChoice("bookmarkSnow", "Nord light", R.drawable.ic_bg_bookmark_snow, R.drawable.ic_fg_bookmark_snow, "Bookmark"), IconChoice("bookmarkForest", "Forest", R.drawable.ic_bg_bookmark_forest, R.drawable.ic_fg_bookmark_forest, "Bookmark"), IconChoice("bookmarkWine", "Wine", R.drawable.ic_bg_bookmark_wine, R.drawable.ic_fg_bookmark_wine, "Bookmark"), IconChoice("bookmarkInk", "Black", R.drawable.ic_bg_bookmark_ink, R.drawable.ic_fg_bookmark_ink, "Bookmark"),
    // Stack
    IconChoice("stackClassic", "Classic", R.drawable.ic_bg_stack_classic, R.drawable.ic_fg_stack_classic, "Stack"), IconChoice("stackNord", "Nord", R.drawable.ic_bg_stack_nord, R.drawable.ic_fg_stack_nord, "Stack"), IconChoice("stackSnow", "Nord light", R.drawable.ic_bg_stack_snow, R.drawable.ic_fg_stack_snow, "Stack"), IconChoice("stackOcean", "Ocean", R.drawable.ic_bg_stack_ocean, R.drawable.ic_fg_stack_ocean, "Stack"), IconChoice("stackWine", "Wine", R.drawable.ic_bg_stack_wine, R.drawable.ic_fg_stack_wine, "Stack"), IconChoice("stackInk", "Black", R.drawable.ic_bg_stack_ink, R.drawable.ic_fg_stack_ink, "Stack"),
    // Read and listen
    IconChoice("listenClassic", "Classic", R.drawable.ic_bg_listen_classic, R.drawable.ic_fg_listen_classic, "Read and listen"), IconChoice("listenNord", "Nord", R.drawable.ic_bg_listen_nord, R.drawable.ic_fg_listen_nord, "Read and listen"), IconChoice("listenSnow", "Nord light", R.drawable.ic_bg_listen_snow, R.drawable.ic_fg_listen_snow, "Read and listen"), IconChoice("listenOcean", "Ocean", R.drawable.ic_bg_listen_ocean, R.drawable.ic_fg_listen_ocean, "Read and listen"), IconChoice("listenForest", "Forest", R.drawable.ic_bg_listen_forest, R.drawable.ic_fg_listen_forest, "Read and listen"), IconChoice("listenInk", "Black", R.drawable.ic_bg_listen_ink, R.drawable.ic_fg_listen_ink, "Read and listen"),
    // Growing book
    IconChoice("growingClassic", "Classic", R.drawable.ic_bg_growing_classic, R.drawable.ic_fg_growing_classic, "Growing book"), IconChoice("growingNord", "Nord", R.drawable.ic_bg_growing_nord, R.drawable.ic_fg_growing_nord, "Growing book"), IconChoice("growingSnow", "Nord light", R.drawable.ic_bg_growing_snow, R.drawable.ic_fg_growing_snow, "Growing book"), IconChoice("growingOcean", "Ocean", R.drawable.ic_bg_growing_ocean, R.drawable.ic_fg_growing_ocean, "Growing book"), IconChoice("growingWine", "Wine", R.drawable.ic_bg_growing_wine, R.drawable.ic_fg_growing_wine, "Growing book"), IconChoice("growingInk", "Black", R.drawable.ic_bg_growing_ink, R.drawable.ic_fg_growing_ink, "Growing book"),
)

private const val FIRST = "blue"
/** Offered up to 1.6.1. */
private val GONE = listOf("aurora", "silver")
fun icon(id: String): IconChoice = ICONS.firstOrNull { it.id == id } ?: ICONS.first { it.id == FIRST }

/** Somebody who had an icon that is no longer offered gets the first one. */
fun replaceGone(context: Context) { if (Prefs.appIcon.value in GONE) { Prefs.appIcon.value = FIRST; useIcon(context, FIRST) } }

/** Each icon is its own launcher entry, and exactly one is switched on. */
fun useIcon(context: Context, wanted: String) {
    val id = icon(wanted).id
    val pm = context.packageManager
    fun name(i: String) = ComponentName(context.packageName, "app.perigee.Icon${i.replaceFirstChar(Char::uppercase)}")
    val off = (ICONS.map { it.id } + GONE - id).filter { pm.getComponentEnabledSetting(name(it)).let { now -> now == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || it == FIRST && now == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT } }
    // The new one first, so that the app is never without an entry.
    pm.setComponentEnabledSetting(name(id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
    for (i in off) pm.setComponentEnabledSetting(name(i), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
}
