package app.perigee

import app.perigee.core.Prefs
import app.perigee.core.jo
import app.perigee.core.parseJson
import app.perigee.core.s
import app.perigee.core.J
import app.perigee.sync.Backup
import app.perigee.system.ICONS
import app.perigee.system.icon
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.*
import org.junit.Test

/** What goes to the server, and what becomes of two phones that changed the same thing. */
class BackupTest {
    private fun kept(text: String) = jo("s" to text)
    private fun both(theirs: String, mine: String) = parseJson((Backup.merged(kept(theirs), kept(mine)) as J).s("s"))

    @Test fun collectionsArePutTogether() {
        assertEquals("This phone's change is the newer one", parseJson("""{"1":1.5,"2":2,"3":1}"""), both("""{"1":1,"2":2}""", """{"1":1.5,"3":1}"""))
        assertEquals(parseJson("""["1-2","3-4","5-6"]"""), both("""["1-2","3-4"]""", """["3-4","5-6"]"""))
        assertEquals("Nothing here yet", kept("{}"), Backup.merged(kept("{}"), null))
        assertEquals("Removed elsewhere, but added to here", kept("""{"1":1}"""), Backup.merged(JsonNull, kept("""{"1":1}""")))
        assertEquals("Not a collection", kept("""{"1":1}"""), Backup.merged(kept("[1]"), kept("""{"1":1}""")))
    }
    @Test fun onlyNotesAboutBooksTravel() {
        for (k in listOf("voice:7", "own:epub:12", "turned:4", "reach:9", "helpConsent", "queue")) assertTrue(k, Backup.keeps(k))
        for (k in listOf("user", "server", "oidc", "looks", "audio:7", "defaults:epub", "mark:-1", "backup:cursor", "keyInfo", "info", "access")) assertFalse(k, Backup.keeps(k))
        for (k in listOf("pushBy", "notesAsked", "owner", "coverEpoch")) assertFalse(k, Prefs.travels(k))
        for (k in listOf("theme", "homeOrder", "shelfSort:collection:3", "versions")) assertTrue(k, Prefs.travels(k))
    }
    @Test fun everyDrawingHasItsColours() {
        assertEquals("Each icon once", ICONS.size, ICONS.map { it.id }.toSet().size); val by = ICONS.groupBy { it.drawing }
        for (d in listOf("Shelf", "Open book", "Bookmark", "Stack", "Read and listen", "Growing book")) { assertEquals(d, 6, by.getValue(d).size); assertEquals("The first is the classic one", "Classic", by.getValue(d)[0].name) }
        for (gone in listOf("aurora", "silver", "", "of a newer app")) assertEquals("blue", icon(gone).id)
    }
}
