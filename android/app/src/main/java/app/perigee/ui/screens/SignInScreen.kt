package app.perigee.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.perigee.BuildConfig
import app.perigee.R
import app.perigee.core.say
import app.perigee.net.Found
import app.perigee.net.KeyShape
import app.perigee.net.SignIn
import app.perigee.net.SignInError
import app.perigee.scan.CodeScanner
import app.perigee.ui.Lu
import app.perigee.ui.kit.*
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A link the app was opened with: a code from the web app, or the end of a single sign-on. */
val pendingLink = MutableStateFlow<android.net.Uri?>(null)

/** First the server's address, then the way in. An API key is the first choice and needs nothing else. */
@Composable
fun SignInScreen() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var typed by rememberSaveable { mutableStateOf(BuildConfig.SERVER_URL) }
    var found by remember { mutableStateOf<Found?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var offer by remember { mutableStateOf(false) }
    var side by rememberSaveable { mutableStateOf("key") }
    var key by rememberSaveable { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var keep by rememberSaveable { mutableStateOf(true) }
    var scan by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    var pair by remember { mutableStateOf<Pair<String, String>?>(null) }
    var extra by remember { mutableStateOf(false) }
    var headers by rememberSaveable { mutableStateOf("") }

    fun run(work: suspend () -> Unit) {
        if (busy) return
        busy = true; problem = null; offer = false
        scope.launch { try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.say(); offer = (e as? SignInError)?.offerAddress == true } finally { busy = false } }
    }
    fun check() = run { found = SignIn.find(typed, parseHeaders(headers)) }

    LaunchedEffect(Unit) { if (BuildConfig.SERVER_URL.isNotBlank()) check() }
    LaunchedEffect(Unit) {
        pendingLink.collect { link ->
            if (link == null) return@collect
            pendingLink.value = null
            if (link.scheme == "bookorbit") run { SignIn.finishProvider(link) }
            else if (link.host == "connect") { val s = link.getQueryParameter("server"); val k = link.getQueryParameter("key"); if (s != null && k != null) pair = s to k }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 460.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.padding(top = 26.dp).size(92.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)), Alignment.Center) { Image(painterResource(R.drawable.ic_bg_blue), null, Modifier.size(140.dp)); Image(painterResource(R.drawable.ic_fg_blue), null, Modifier.size(140.dp)) }
                Text("Perigee", Modifier.padding(top = 16.dp), style = T.bookTitle)
                Text("Your BookOrbit library, close by", Modifier.padding(top = 4.dp, bottom = 22.dp), color = pal.text2)
                val f = found
                if (f == null) {
                    Card {
                        LabeledInput("Server address", typed, { typed = it; problem = null }, "books.example.com", single = true, keyboard = KeyboardType.Uri, action = ImeAction.Go, onAction = { if (typed.isNotBlank()) check() })
                        if (extra) { Line(); LabeledInput("Extra headers, one per line", headers, { headers = it }, "CF-Access-Client-Id: …") }
                    }
                    Footnote("Https is tried first. Plain http only works for an address inside your home.")
                    if (!extra) TextBtn("There is a login wall in front of my server", Modifier.padding(top = 4.dp), style = T.small) { extra = true }
                    Gap(14.dp)
                    PrimaryBtn("Continue", Modifier.fillMaxWidth(), enabled = typed.isNotBlank(), busy = busy) { check() }
                } else {
                    Card { CardRow(f.address.label, if (f.address.url.startsWith("https")) "Secure connection" else "Not encrypted. Only for use at home.", Lu.Server, descColor = if (f.address.url.startsWith("https")) null else pal.warn) { TextBtn("Change") { found = null; problem = null } } }
                    if (f.needsSetup) Empty(Lu.UserRound, "This server has no account yet", "Finish the setup in a browser first, then come back.", action = "Check again", onAction = { check() })
                    else {
                        if (f.password) { Gap(16.dp); Segmented(listOf(Seg("key", "API key"), Seg("password", "Password")), side) { side = it; problem = null } }
                        Gap(14.dp)
                        if (side == "key" || !f.password) {
                            val ready = KeyShape.clean(key).isNotEmpty()
                            Card {
                                Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 6.dp)) {
                                    Text("API key", style = T.small, color = pal.text2)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Input(key, { key = KeyShape.clean(it); problem = null }, "bok_…", Modifier.weight(1f), secret = if (show) VisualTransformation.None else PasswordVisualTransformation(), keyboard = KeyboardType.Password, action = ImeAction.Go, onAction = { if (ready) run { SignIn.withKey(f, key) } }, correct = false)
                                        IconBtn(Lu.Import, "Paste", size = 20.dp) { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(context)?.let { key = KeyShape.clean(it.toString()) } }
                                        IconBtn(if (show) Lu.EyeOff else Lu.Eye, if (show) "Hide" else "Show", size = 20.dp) { show = !show }
                                        IconBtn(Lu.QrCode, "Scan a code", size = 20.dp) { scan = true }
                                    }
                                }
                            }
                            Footnote("Make one in the web app under Settings > You > API keys. Choose Full access.")
                            Gap(14.dp)
                            PrimaryBtn("Sign in", Modifier.fillMaxWidth(), enabled = ready, busy = busy) { run { SignIn.withKey(f, key) } }
                        } else {
                            val ready = name.isNotBlank() && password.isNotEmpty()
                            Card {
                                LabeledInput("Username", name, { name = it }, "Username", single = true, action = ImeAction.Next)
                                Line()
                                Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 6.dp)) {
                                    Text("Password", style = T.small, color = pal.text2)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Input(password, { password = it }, "Password", Modifier.weight(1f), secret = if (show) VisualTransformation.None else PasswordVisualTransformation(), keyboard = KeyboardType.Password, action = ImeAction.Go, onAction = { if (ready) run { SignIn.withPassword(f, name, password, keep) } }, correct = false)
                                        IconBtn(if (show) Lu.EyeOff else Lu.Eye, if (show) "Hide" else "Show", size = 20.dp) { show = !show }
                                    }
                                }
                                Line()
                                ToggleRow("Stay signed in with a key", keep, "Makes an API key named after this phone. You can revoke it on the web.") { keep = it }
                            }
                            Gap(14.dp)
                            PrimaryBtn("Sign in", Modifier.fillMaxWidth(), enabled = ready, busy = busy) { run { SignIn.withPassword(f, name, password, keep) } }
                            TextBtn("Forgot password?") { forgot = true }
                        }
                        for (p in f.providers) { Gap(8.dp); OutlineBtn("Continue with ${p.name}", Modifier.fillMaxWidth(), Lu.LogOut) { run { SignIn.startProvider(context, f, p) } } }
                    }
                }
                if (problem != null) { Gap(14.dp); Notice(problem!!, Lu.TriangleAlert, onClose = { problem = null }) }
                if (offer) Row(Modifier.fillMaxWidth(), Arrangement.Center) { TextBtn("Try again") { if (found == null) check() else problem = null }; TextBtn("Change address") { found = null; problem = null; offer = false } }
                Text("Perigee is not an official BookOrbit app.", Modifier.padding(vertical = 24.dp), style = T.small, color = pal.text2, textAlign = TextAlign.Center)
            }
        }
    }
    if (scan) CodeScanner({ scan = false }) { text ->
        scan = false
        val link = android.net.Uri.parse(text)
        if (link.host == "connect" && link.getQueryParameter("key") != null) pair = link.getQueryParameter("server").orEmpty() to link.getQueryParameter("key")!! else key = KeyShape.clean(text)
    }
    if (forgot) AskText("Reset your password", "", "Email address", "Send link", { forgot = false }) { mail -> run { SignIn.forgot(found!!, mail); problem = "If that address has an account, a link is on its way." } }
    pair?.let { (server, k) ->
        Confirm("Sign in to this server?", server.ifBlank { found?.address?.label ?: "" }, "Sign in", danger = false, onClose = { pair = null }) { run { val f = if (server.isBlank()) found!! else SignIn.find(server); found = f; SignIn.withKey(f, k) } }
    }
}

fun parseHeaders(text: String): Map<String, String> = text.lines().mapNotNull { l -> l.split(':', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0].trim() to it[1].trim() } }.toMap()

/** The key stopped working. Downloads and waiting changes are kept while a new one is entered. */
@Composable
fun KeyRefused() {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var out by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(5000); app.perigee.net.Session.reconsider() } }
    if (out) { SignOutConfirm { out = false }; return }
    AppDialog({ }) {
        val withKey = app.perigee.net.Session.withKey
        Text(if (withKey) "Your key no longer works" else "You were signed out", style = T.rowBold)
        Text(if (withKey) "It may have been revoked or have expired. Enter a new key to go on. Your downloads and changes are kept." else "Enter an API key to go on, or sign out and sign in again. Your downloads and changes are kept until you do.", Modifier.padding(top = 8.dp, bottom = 12.dp), color = pal.text2)
        TextArea(key, { key = KeyShape.clean(it); problem = null }, "bok_…", lines = 2)
        if (problem != null) Text(problem!!, Modifier.padding(top = 8.dp), color = pal.warn)
        Gap(14.dp)
        PrimaryBtn("Enter a new key", Modifier.fillMaxWidth(), enabled = key.isNotEmpty(), busy = busy) {
            busy = true
            scope.launch { try { KeyShape.problem(key)?.let { throw SignInError(it) }; app.perigee.net.Session.useKey(key); SignIn.finish() } catch (e: Exception) { problem = SignIn.keyProblem(e).say() } finally { busy = false } }
        }
        TextBtn("Sign out", Modifier.fillMaxWidth(), color = pal.danger) { out = true }
    }
}
