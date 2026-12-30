package app.perigee.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import app.perigee.ui.kit.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.perigee.App
import app.perigee.core.*
import app.perigee.data.Book
import app.perigee.net.Access
import app.perigee.net.Address
import app.perigee.net.Api
import app.perigee.net.KeyShape
import app.perigee.net.Server
import app.perigee.net.Session
import app.perigee.net.SignIn
import app.perigee.sync.Backup
import app.perigee.sync.Outbox
import app.perigee.ui.*
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import app.perigee.work.Uploads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun youScreen(): Screen = Screen("you") { e -> YouPage(e) }

@Composable
fun ProfileCard(onClick: (() -> Unit)? = null) {
    val u = Session.user.nowState()
    Rows(if (onClick != null) Modifier.clickable(onClickLabel = "Account", onClick = onClick) else Modifier) { Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(Session.name, 58.dp, u.s("avatarUrl")?.let { if (it.startsWith("/api/")) "https://${Server.HOST}$it" else if (it.startsWith("http")) Api.url("/books/cover/proxy", "url" to it) else null })
        Column(Modifier.weight(1f).padding(start = 16.dp)) { Text(Session.name, style = T.page); Text("@${u.str("username")}", style = T.small, color = pal.text2); u.s("email")?.ifBlank { null }?.let { Text(it, style = T.small, color = pal.text2) } }
        if (onClick != null) Ic(Lu.ChevronRight, null, pal.text2, 20.dp)
    } }
}

@Composable
private fun YouPage(e: Entry) {
    val nav = LocalNav.current; val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(nav.again[Tab.You]) { if ((nav.again[Tab.You] ?: 0) > 0) list.animateScrollToItem(0) }
    val waiting = Outbox.pending.nowState(); val access = Session.access.nowState()
    val unread = if (Session.can("notification_access")) e.hold("notes") { Loader(e.scope, { it == Event.Notifications || it == Event.Resume }) { notices() } }.data.orEmpty().count { !it.b("read") } else 0
    Page("You", state = list, actions = { if (Session.can("notification_access")) Box { IconBtn(Lu.Bell, "Notifications") { nav.open(notificationsScreen()) }; if (unread > 0) Badge(unread.coerceAtMost(99)) } }) {
        item {
            ProfileCard { nav.open(accountScreen()) }
            if (access != Access.Full) { Gap(); Notice(if (access == Access.OldServer) "This server has no full access keys, so Activity, Notebook and the AI features are empty." else "Activity, Notebook and the AI features need a key with full access.", Lu.KeyRound, action = "Account", onAction = { nav.open(accountScreen()) }) }
            val stored = app.perigee.work.Downloads.all.nowState().values.filter { it.stored }
            val words = wallCount()
            SectionTitle("Reading"); Rows { LinkRow("Activity", icon = Lu.Activity) { nav.open(activityScreen()) }; Line(); LinkRow("History", icon = Lu.History) { nav.open(historyScreen()) }; Line(); LinkRow("Notebook", icon = Lu.NotebookPen) { nav.open(notebookScreen()) }; Line(); LinkRow("Word wall", icon = Lu.BookA, value = if (words == 0) null else "$words") { nav.open(wordWallScreen()) } }
            SectionTitle("Library"); Rows { LinkRow("Downloads", icon = Lu.HardDrive, value = if (stored.isEmpty()) "None" else "${count(stored.size, "book")} · ${app.perigee.core.bytes(stored.sumOf { it.size })}") { nav.open(downloadsScreen()) }; if (Session.can("library_upload")) { Line(); LinkRow("Uploads", null, Lu.Upload, Uploads.all.nowState().count { it.open }.takeIf { it > 0 }?.toString()) { nav.open(uploadsScreen()) } } }
            SectionTitle("App"); Rows { LinkRow("Settings", icon = Lu.Settings) { nav.open(settingsScreen()) } }
            if (waiting > 0) Footnote("${count(waiting, "change")} on this phone ${if (waiting == 1) "waits" else "wait"} for the server.")
        }
    }
}

// Account

fun accountScreen(): Screen = Screen("account") { e -> AccountPage(e) }

@Composable
private fun AccountPage(e: Entry) {
    val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val addresses = Server.addresses.nowState(); val now = Server.current.nowState(); val key = Session.keyInfo.nowState(); val access = Session.access.nowState()
    var out by remember { mutableStateOf(false) }; var replace by remember { mutableStateOf(false) }; var password by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { val (level, k) = SignIn.capability(Session.info.value); Session.access.value = level; Session.keyInfo.value = k } }
    Page("Account", { nav.back() }) { item {
        ProfileCard(); Gap(16.dp)
        Rows {
            LinkRow("Connection addresses", count(addresses.size, "address", "addresses"), Lu.Waypoints) { nav.open(addressesScreen()) }; Line(); CardRow("Server", null, Lu.Server, now?.label)
            if (Session.withKey) { Line(); CardRow("API key", listOfNotNull(Session.keyHint, when (access) { Access.Full -> "Full access"; Access.OldServer -> "Read and write. This server has no full access keys"; else -> "Can't do everything" }, key.s("expiresAt")?.let { d -> localDay(d)?.let { "Expires ${it.monthDayYear()}" } } ?: if (key.isNotEmpty()) "Never expires" else null).joinToString(" · "), Lu.KeyRound) { TextBtn("Replace") { replace = true } } }
        }
        val saved = Backup.last.nowState(); val open = Backup.left.nowState(); Session.info.nowState()
        Gap(16.dp); Rows { CardRow("Settings and words", when { !Backup.able -> "Only on this phone. Your server needs an update to keep them."; open > 0 && Api.offline.nowState() -> "${count(open, "change")} ${if (open == 1) "waits" else "wait"} for a connection"; open > 0 -> "${count(open, "change")} to save"; saved > 0 -> "Saved on your server ${ago(saved)}"; else -> "Not saved yet" }, if (Backup.able) Lu.Server else Lu.CloudOff, onClick = if (Backup.able) ({ scope.launch { Toasts.show(if (Backup.sync()) "Saved on your server" else "Your server can't be reached right now") } }) else null) }
        if (Session.withKey && access == Access.Limited) Footnote("Activity and Notebook need a key with full access. Create one in the web app under Settings > You > API keys, then tap Replace.")
        if (!Session.withKey) { Gap(16.dp); Rows { LinkRow("Change password", null, Lu.Lock) { password = true } } }
        Gap(16.dp); Rows { ActionRow("Sign out", Lu.LogOut, danger = true) { out = true } }
    } }
    if (out) SignOutConfirm { out = false }
    if (replace) ReplaceKey { replace = false }
    if (password) ChangePassword { password = false }
}

/** Says what is lost before the phone forgets the server. */
@Composable
fun SignOutConfirm(onClose: () -> Unit) {
    val left = Outbox.pending.nowState(); val sending = Uploads.all.nowState().count { it.open }; val words = if (Backup.able && Backup.last.nowState() > 0) 0 else wallCount(); val unsaved = if (Backup.able && Api.offline.nowState()) Backup.left.nowState() else 0
    Confirm("Sign out?", listOfNotNull(if (left > 0) "${count(left, "change")} ${if (left == 1) "has" else "have"} not reached the server yet and will be lost." else null, if (sending > 0) "${count(sending, "upload")} will stop." else null, if (words > 0) "Your word wall with ${count(words, "word")} is only on this phone and will be deleted. To keep the words, share them first." else null, "Downloads and saved pages are removed from this phone.", if (!Backup.able) "Your settings stay on it." else if (unsaved > 0) "${count(unsaved, "change")} to your settings and words can't be saved without a connection and will be lost." else "Your settings and words come back when you sign in again.", if (Session.withKey) "Your key keeps working until you revoke it on the web, under Settings > You > API keys." else null).joinToString("\n\n"), "Sign out", onClose = onClose) { AppScope.launch { App.signOut() } }
}

@Composable
private fun ReplaceKey(onClose: () -> Unit) {
    val scope = rememberCoroutineScope(); var key by remember { mutableStateOf("") }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var scan by remember { mutableStateOf(false) }
    Sheet(onClose, "Replace API key", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", key.isNotEmpty(), busy) { busy = true; scope.launch { val old = withContext(Dispatchers.IO) { Session.keyForUndo() }; try { KeyShape.problem(key)?.let { throw app.perigee.net.SignInError(it) }; Session.useKey(key); SignIn.finish(); Toasts.show("The new key is in use"); c() } catch (x: Exception) { old?.let { Session.useKey(it); runCatching { SignIn.finish() } }; problem = SignIn.keyProblem(x).say() } finally { busy = false } } } }) {
        TextArea(key, { key = KeyShape.clean(it); problem = null }, "bok_…", lines = 2, autoFocus = true); problem?.let { Text(it, Modifier.padding(8.dp), color = pal.warn) }
        TextBtn("Scan a QR code", icon = Lu.QrCode) { scan = true }; Footnote("Create a key in the web app under Settings > You > API keys. Choose Full access.")
    }
    if (scan) app.perigee.scan.CodeScanner({ scan = false }) { key = KeyShape.clean(it) }
}

@Composable
private fun ChangePassword(onClose: () -> Unit) {
    val scope = rememberCoroutineScope(); var old by remember { mutableStateOf("") }; var new by remember { mutableStateOf("") }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    val dots = androidx.compose.ui.text.input.PasswordVisualTransformation()
    Sheet(onClose, "Change password", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", old.isNotEmpty() && new.length >= 6, busy) { busy = true; scope.launch { try { Api.post("/auth/change-password", jo("currentPassword" to old, "newPassword" to new)); Toasts.show("Password changed"); c() } catch (x: Exception) { problem = x.say() } finally { busy = false } } } }) {
        Card(fill = pal.field) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) { Input(old, { old = it }, "Current password", Modifier.fillMaxWidth(), keyboard = KeyboardType.Password, secret = dots); Line(0.dp); Input(new, { new = it }, "New password", Modifier.fillMaxWidth(), keyboard = KeyboardType.Password, secret = dots) } }; problem?.let { Text(it, Modifier.padding(8.dp), color = pal.warn) }
    }
}

fun addressesScreen(): Screen = Screen("addresses") { _ -> Addresses() }

@Composable
private fun Addresses() {
    val nav = LocalNav.current; val list = Server.addresses.nowState(); val now = Server.current.nowState(); val answers = Server.answers.nowState()
    var add by remember { mutableStateOf(false) }; var turn by remember { mutableIntStateOf(0) }; var checked by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }; var edit by remember { mutableStateOf<Address?>(null) }
    fun save(l: List<Address>) { Server.set(Server.instanceId!!, l) }
    LaunchedEffect(list, turn) { checked = emptyMap(); coroutineScope { list.forEach { a -> launch { val ok = runCatching { SignIn.identity(a) }.getOrNull() == Server.instanceId; checked = checked + (a.url to ok) } } } }
    Page("Connection addresses", { nav.back() }, onRefresh = { turn++ }) { item {
        Text("One server can be reached at several addresses, such as one at home and one from outside. The first that answers is used.", Modifier.padding(4.dp, 4.dp, 4.dp, 14.dp), color = pal.text2)
        Rows { Reorder(list, { it.url }, { save(it) }) { a, handle ->
            val ok = checked[a.url]
            CardRow(a.label, listOfNotNull(when (ok) { null -> "Checking"; true -> "Answers"; else -> "Does not answer now" }, if (a.url.startsWith("http://")) "Not encrypted" else null, if (a.headers.isNotEmpty()) count(a.headers.size, "extra header") else null).joinToString(" · "), Lu.Server, descColor = if (ok == true) pal.good else if (ok == false) pal.warn else null) {
                if (a == now) Tag("In use", pal.accent); RoundMenuBtn("Actions for ${a.label}", listOf(block(Item("Make first", Lu.ArrowUp, enabled = list.first() != a) { save(listOf(a) + (list - a)) }, Item("Extra headers", Lu.ListPlus) { edit = a }), block(Item("Remove", Lu.Trash2, enabled = list.size > 1, danger = true) { save(list - a) }))); handle()
            }
        } }
        Gap(14.dp); OutlineBtn("Add address", Modifier.fillMaxWidth(), Lu.Plus) { add = true }
        Footnote("Your key is sent to a new address only after it has proved to be this same server.")
    } }
    if (add || edit != null) AddAddress(edit, { add = false; edit = null }) { a -> save(if (edit != null) list.map { if (it == edit) a else it } else list + a) }
}

@Composable
private fun AddAddress(old: Address?, onClose: () -> Unit, onSave: (Address) -> Unit) {
    val scope = rememberCoroutineScope(); var url by remember { mutableStateOf(old?.url ?: "") }; var headers by remember { mutableStateOf(old?.headers?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }.orEmpty()) }; var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    Sheet(onClose, if (old == null) "Add address" else "Extra headers", left = { c -> TextBtn("Cancel", onClick = c) }, right = { c -> SheetAction("Save", url.isNotBlank(), busy) { busy = true; problem = null; scope.launch { try {
        var found: Address? = null; var other = false
        val urls = try { SignIn.addresses(url) } catch (x: app.perigee.net.SignInError) { problem = x.say(); return@launch }
        for (u in urls) { val a = Address(u, parseHeaders(headers)); val id = try { SignIn.identity(a) } catch (x: CancellationException) { throw x } catch (_: Exception) { null }; if (id == Server.instanceId) { found = a; break } else if (id != null) other = true }
        when { found != null && old == null && Server.addresses.value.any { it.url == found.url } -> problem = "This address is on the list already."; found != null -> { onSave(found); c() }; other -> problem = "A different BookOrbit server answers at this address. It was not saved."; else -> problem = "This server did not answer at this address." }
    } finally { busy = false } } } }) {
        if (old == null) Card(fill = pal.field) { LabeledInput("Address", url, { url = it; problem = null }, "books.example.com", single = true, keyboard = KeyboardType.Uri) } else Text(old.label, style = T.rowBold)
        SectionTitle("Extra headers"); TextArea(headers, { headers = it; problem = null }, "CF-Access-Client-Id: …", lines = 3); Footnote("Only for a login wall in front of the server, such as Cloudflare Access. One per line, as Name: value.")
        problem?.let { Gap(); Notice(it, Lu.CircleAlert) }
    }
}

// Notifications

/** What the server has to say. Its achievements have no place in this app. */
private suspend fun notices(): List<J> = Api.obj("/notifications", "limit" to 50).let { it.a("items").ifEmpty { it.a("notifications") } }.filter { "achievement" !in it.str("type") }

fun notificationsScreen(): Screen = Screen("notifications") { e ->
    val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val list = e.hold { Loader(e.scope, { it == Event.Notifications || it == Event.Resume }) { notices() } }
    fun act(what: suspend () -> Unit) { scope.launch { try { what(); Bus.send(Event.Notifications) } catch (x: Exception) { Toasts.show(x.say()) } } }
    Page("Notifications", { nav.back() }, onRefresh = { list.refresh(pull = true) }, refreshing = list.pulled, actions = { if (!list.data.isNullOrEmpty()) MenuBtn(Lu.EllipsisVertical, "More", listOf(block(Item("Mark all as read", Lu.CheckCheck) { act { Api.patch("/notifications/read-all") } }), block(Item("Clear all", Lu.Trash2, danger = true) { act { Api.delete("/notifications") } }))) }) {
        val l = list.data
        if (l == null) item { if (list.error != null) Failed(list.error!!.say()) { list.refresh() } else Loading() } else if (l.isEmpty()) item { Empty(Lu.Bell, "No notifications") }
        items(l.orEmpty(), { it.str("id") }) { n ->
            val read = n.b("read"); val meta = n.obj("meta"); val book = meta.i("bookId") ?: n.i("bookId"); val type = n.str("type")
            Rows { CardRow(n.s("title") ?: type.replace('_', ' ').replaceFirstChar(Char::uppercase), listOfNotNull(n.s("message") ?: n.s("body"), instant(n.s("createdAt"))?.let { ago(it.toEpochMilli()) }).joinToString("\n"), if ("request" in type) Lu.Inbox else if ("upload" in type || "dock" in type) Lu.Upload else Lu.Bell, titleColor = if (read) pal.text2 else null, onClick = { if (!read) act { Api.patch("/notifications/${n.str("id")}/read") }; when { book != null -> nav.open(bookScreen(book, null)); "request" in type -> nav.open(requestsScreen(part = "mine")) } }) { if (!read) Dot(); IconBtn(Lu.X, "Dismiss", tint = pal.text2, size = 17.dp) { act { Api.delete("/notifications/${n.str("id")}") } } }
            Line() }
        }
    }
}
