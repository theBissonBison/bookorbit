package app.perigee.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.net.Api
import app.perigee.net.ApiError
import app.perigee.net.Session
import app.perigee.ui.LocalNav
import app.perigee.ui.Lu
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The book's own notebook, once there is something in it or the book was started. */
@Composable
fun NotebookLink(b: Book) {
    val nav = LocalNav.current; var n by remember(b.id) { mutableStateOf<J?>(null) }
    LaunchedEffect(b.id) { if (Session.full) n = runCatching { Api.obj("/notebook/overview", "bookId" to b.id) }.getOrNull(); Bus.events.collect { if (it is Event.Marks) n = runCatching { Api.obj("/notebook/overview", "bookId" to b.id) }.getOrNull() ?: n } }
    val o = n ?: return; val total = o.int("total"); if (total == 0 && !b.started && b.status?.finished != true) return
    SectionTitle("Notebook"); Card { LinkRow(if (total == 0) "Highlights and notes" else count(total, "entry", "entries"), if (total == 0) "Nothing yet" else listOf(o.int("highlights") to "highlight", o.int("journal") to "journal entry", o.int("bookmarks") to "bookmark").filter { it.first > 0 }.joinToString(" · ") { (c, w) -> count(c, w, if (w == "journal entry") "journal entries" else "${w}s") }, Lu.NotebookPen) { nav.open(notebookScreen(b.id, b.title)) } }
}

val mayBuild: Boolean get() = Session.can("library_generate_story_guide") || Session.can("library_generate_read_aloud")

/** Building a story guide or a Read Along on the server, with how far it is. */
@Composable
fun BuildSheet(b: Book, onClose: () -> Unit) = Sheet(onClose, "Guide and narration", b.title, tall = true) {
    if (Session.full && Session.can("library_generate_story_guide")) StoryGuideCard(b)
    if (Session.can("library_generate_read_aloud")) ReadAlongCard(b)
}

@Composable
private fun StoryGuideCard(b: Book) {
    val scope = rememberCoroutineScope(); var s by remember { mutableStateOf<J?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var gone by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; val base = "/books/${b.id}/story-guide"
    suspend fun load() { try { s = Api.live(base) as J; problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.say() } }
    fun act(what: suspend () -> Unit) { busy = true; scope.launch { try { what() } catch (e: ApiError) { if (e.status != 409) Toasts.show(e.say()) } catch (e: Exception) { Toasts.show(e.say()) }; load(); busy = false } }
    LaunchedEffect(Unit) { load(); launch { Bus.events.collect { if (it is Event.StoryGuide) load() } }; while (true) { delay(5000); if (s?.has("job") == true) load() } }
    GroupLabel("Story guide"); Card(pad = PaddingValues(16.dp)) {
        val d = s; if (d == null) { Text(problem ?: "Looking", color = pal.text2); return@Card }; val g = d.o("guide"); val j = d.o("job"); val build = d.obj("build"); val file = d.i("fileId")
        Text("People, places and terms for Constellations, written by your server's AI from the whole book. Readers only see what they've read.", style = T.small, color = pal.text2); Gap(10.dp)
        if (g != null) { val c = g.obj("counts"); Text("Built ${localDay(g.s("builtAt"))?.relative()?.lowercase().orEmpty()}", style = T.rowBold); Text(listOf(c.int("people") to "people", c.int("places") to "places", c.int("terms") to "terms", c.int("ties") to "ties").joinToString(" · ") { "${it.first} ${it.second}" } + if (g.b("outdated")) " · an update is available" else "", style = T.small, color = pal.text2) }
        if (j != null) { val done = j.int("done"); val total = j.int("total"); Gap(8.dp); Text(when (j.str("state")) { "queued" -> "Waiting its turn" + (j.i("position")?.let { ", number $it" } ?: ""); "paused" -> "Paused" + (j.s("reason")?.let { ": $it" } ?: ""); "failed" -> "It failed" + (j.s("reason")?.let { ": $it" } ?: ""); else -> (j.s("phase")?.replace('-', ' ')?.replaceFirstChar(Char::uppercase) ?: "Working") + (j.i("minutesLeft")?.let { ", about ${count(it, "minute")} left" } ?: "") }, style = T.rowBold); if (total > 0) Bar(done.toFloat() / total, Modifier.padding(vertical = 9.dp), height = 6.dp)
            Row { if (j.str("state") in setOf("failed", "paused")) TextBtn("Try again", enabled = !busy) { act { Api.post("$base/retry", joSet("fileId" to file)) } }; TextBtn(if (j.str("state") == "failed") "Dismiss" else "Cancel", color = pal.danger, enabled = !busy) { act { Api.post("$base/cancel", joSet("fileId" to file)) } } } }
        else if (build.b("allowed")) { val est = d.o(if (g == null) "estimate" else "updateEstimate"); est?.i("minutes")?.let { Text("Takes about ${count(it, "minute")}.", Modifier.padding(top = 6.dp), style = T.small, color = pal.text2) }; Gap(); if (g == null) PrimaryBtn("Build the guide", Modifier.fillMaxWidth(), Lu.Sparkles, busy = busy) { act { Api.post(base, joSet("fileId" to file, "kind" to "build")) } } else Row { if (g.b("outdated")) TextBtn("Update", enabled = !busy) { act { Api.post(base, joSet("fileId" to file, "kind" to "update")) } }; TextBtn("Rebuild", enabled = !busy) { act { Api.post(base, joSet("fileId" to file, "kind" to "rebuild")) } }; TextBtn("Delete", color = pal.danger, enabled = !busy) { gone = true } } }
        else { Gap(8.dp); Text(when (build.s("reason")) { "off" -> "An admin can turn story guides on under AI in the web app."; "no-text-file" -> "This book has no ebook file to read."; "language" -> "Guides can't be made in this book's language."; "too-short" -> "This book is too short for a guide."; "too-long", "too-large" -> "This book is too long for a guide."; "unreadable" -> "The text of this book can't be read."; "checking" -> "The server is reading the book. Look again in a moment."; else -> "A guide can't be built now." }, color = pal.text2); if (g != null) TextBtn("Delete the guide", color = pal.danger, enabled = !busy) { gone = true } }
        d.o("offer")?.let { x -> Gap(8.dp); Text("Another copy, ${x.obj("source").s("title")}, has a guide that fits.", style = T.small); Row { TextBtn("Use it") { act { Api.post("$base/match", joSet("fileId" to file, "use" to true)) } }; TextBtn("No", color = pal.text2) { act { Api.post("$base/match", joSet("fileId" to file, "use" to false)) } } } }
    }
    if (gone) Confirm("Delete the story guide?", "Everyone on this server loses it. Changes made for everyone are kept for the next guide.", "Delete", onClose = { gone = false }) { act { Api.delete(base, null, "fixes" to "keep", "copies" to "all", "fileId" to s?.i("fileId")) } }
}

@Composable
private fun ReadAlongCard(b: Book) {
    val scope = rememberCoroutineScope(); var s by remember { mutableStateOf<J?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var word by remember { mutableStateOf(true) }; var language by remember { mutableStateOf<String?>(b.raw.s("language")?.take(2)) }; var ebook by remember { mutableStateOf<Int?>(null) }
    suspend fun load() { try { s = Api.live("/books/${b.id}/read-aloud") as J; problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.say() } }
    fun act(what: suspend () -> Unit) { busy = true; scope.launch { try { what() } catch (e: Exception) { Toasts.show(e.say()) }; load(); busy = false } }
    LaunchedEffect(Unit) { load(); while (true) { delay(4000); if (s?.o("latestJob")?.str("status") in setOf("queued", "processing")) load() } }
    GroupLabel("Read Along"); Card(pad = PaddingValues(16.dp)) {
        val d = s; if (d == null) { Text(problem ?: "Looking", color = pal.text2); return@Card }; val j = d.o("latestJob")?.takeIf { !it.has("dismissedAt") }; val job = "/read-aloud-jobs/${j?.str("id")}"
        Text("Joins the ebook and the audiobook, so the narrator reads while the words light up on the page.", style = T.small, color = pal.text2); Gap(10.dp)
        d.a("existingReadAlongs").firstOrNull()?.let { Text("This book has a Read Along", style = T.rowBold); Text(it.str("filename"), style = T.small, color = pal.text2) }
        if (j != null && j.str("status") !in setOf("completed", "cancelled")) {
            val st = j.str("status"); Text(when (st) { "queued" -> "Waiting its turn" + (j.i("queuePosition")?.let { ", number $it" } ?: ""); "processing" -> if (j.has("pausedAt")) "Paused" else mapOf("preparing_audio" to "Preparing the audio", "downloading_model" to "Fetching the speech model", "generating_emissions" to "Listening to the audiobook", "marking_up_ebook" to "Marking the text", "aligning" to "Matching voice and words", "validating" to "Checking", "publishing" to "Saving")[j.str("stage")] ?: "Working"; "awaiting_review" -> "Ready for you to check"; "completed_with_warnings" -> "Done, with some parts not matched"; else -> "It failed: ${j.s("errorCode")?.replace('_', ' ') ?: "unknown reason"}" }, style = T.rowBold)
            if (st in setOf("queued", "processing")) Bar((j.dbl("progress") / if (j.dbl("progress") > 1) 100 else 1).toFloat(), Modifier.padding(vertical = 9.dp), height = 6.dp); j.o("report")?.let { r -> Text("${r.int("matchedSentences")} of ${r.int("sentences")} sentences matched", style = T.small, color = pal.text2) }
            Row { when (st) { "queued", "processing" -> { TextBtn(if (j.has("pausedAt")) "Go on" else "Pause", enabled = !busy) { act { Api.post("$job/${if (j.has("pausedAt")) "resume" else "pause"}") } }; if (j.b("cancellable")) TextBtn("Cancel", color = pal.danger, enabled = !busy) { act { Api.delete(job) } } }; "awaiting_review" -> { TextBtn("Add it to the book", enabled = !busy) { act { Api.post("$job/publish"); Bus.send(Event.Books(setOf(b.id))) } }; TextBtn("Discard", color = pal.danger, enabled = !busy) { act { Api.delete(job) } } }; else -> { if (j.has("retryableUntil")) TextBtn("Try again", enabled = !busy) { act { Api.post("$job/retry") } }; TextBtn("Dismiss", color = pal.text2, enabled = !busy) { act { Api.post("$job/dismiss") } } } } }
        } else if (d.b("eligible")) { val l = d.sl("supportedLanguages").map { it to (languageName(it) ?: it) }.sortedBy { it.second }; Card(fill = pal.quiet) { if (d.a("epubFiles").size > 1) { DropdownRow("Ebook", d.a("epubFiles").map { it.int("id") to it.str("filename") }, ebook ?: d.a("epubFiles")[0].int("id")) { ebook = it }; Line() }; DropdownRow("Language of the narration", l, language ?: "en") { language = it }; Line(); ToggleRow("Light up each word", word, "Off lights up whole sentences") { word = it } }; Gap(); PrimaryBtn("Make a Read Along", Modifier.fillMaxWidth(), Lu.AudioLines, d.l("estimatedOutputBytes")?.let { "About ${bytes(it)}" }, busy = busy) { act { Api.post("/books/${b.id}/read-aloud-jobs", joSet("epubFileId" to (ebook ?: d.a("epubFiles").firstOrNull()?.i("id")), "audioFileIds" to d.a("audioFiles").map { it.int("id") }, "language" to (language ?: "en"), "granularity" to if (word) "word" else "sentence", "replaceFileId" to d.a("existingReadAlongs").firstOrNull()?.i("fileId"))) } } }
        else { Gap(8.dp); Text(when (d.s("reason")) { "worker_not_configured" -> "This server has no Read Along worker. An admin can add one."; "worker_unavailable" -> "The Read Along worker does not answer right now."; "worker_incompatible" -> "The Read Along worker needs an update."; "no_epub" -> "This book has no EPUB. Add one first."; "no_audiobook" -> "This book has no audiobook. Add one first."; "too_many_audio_files" -> "The audiobook has too many files."; "library_read_only" -> "This library can't be changed."; "single_file_library" -> "This library keeps one file per book."; "epub_not_allowed" -> "This library does not take EPUB files."; "job_active" -> "Another one is being made for this book."; else -> "A Read Along can't be made for this book." }, color = pal.text2) }
    }
}
