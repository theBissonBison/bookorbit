package app.perigee.e2e

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Something on screen. */
class Node(val text: String, val label: String, val id: String, val box: Rect, val enabled: Boolean, val on: Boolean, val editable: Boolean, val kind: String) {
    val name: String get() = text.ifEmpty { label }
    override fun toString() = (if (enabled) "" else "(off) ") + (if (on) "[on] " else "") + "'$text'" + (if (label.isNotEmpty() && label != text) " / '$label'" else "") + (if (id.isNotEmpty()) " #$id" else "") + " @${box.centerX()},${box.centerY()}"
}

/** The phone as a person uses it: look, tap, type, swipe. */
object Phone {
    val app: String get() = InstrumentationRegistry.getArguments().getString("app") ?: "app.perigee.reader.debug"
    private val test get() = InstrumentationRegistry.getInstrumentation()
    private val hands: UiAutomation by lazy { test.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).also { a -> a.serviceInfo = a.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS } } }

    fun shell(command: String): String = hands.executeShellCommand(command).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText() }

    /** Several commands in the shell's own language, inside the app's folder. [shell] cuts at every space and knows no quotes, so they travel as one word. */
    fun inside(commands: String): String = shell("run-as $app sh -c echo\${IFS}${android.util.Base64.encodeToString("exec 2>&1; $commands".toByteArray(), android.util.Base64.NO_WRAP)}|base64\${IFS}-d|sh").trim()
    /** Spoils files of the app, and makes sure that it happened. */
    fun spoil(find: String, harm: String) { val said = inside("n=0; for f in \$(find $find -type f 2>/dev/null); do $harm; n=\$((n+1)); done; echo spoiled \$n"); check(Regex("spoiled [1-9]\\d*").containsMatchIn(said)) { "Nothing was spoiled: $said" } }

    /** Everything that can be seen, front window first. The text inside a book is left out unless [deep]. */
    fun nodes(deep: Boolean = false): List<Node> {
        // Android remembers old answers. Without this a screen that changed can look as it did before.
        if (android.os.Build.VERSION.SDK_INT >= 34) hands.clearCache()
        val old = android.os.Build.VERSION.SDK_INT < 34; val out = ArrayList<Node>(); val screen = size()
        fun walk(n: AccessibilityNodeInfo?, web: Boolean) {
            if (n == null || old && !n.refresh()) return
            val b = Rect().also(n::getBoundsInScreen); val t = n.text?.toString().orEmpty(); val d = n.contentDescription?.toString().orEmpty(); val id = n.viewIdResourceName?.substringAfter(":id/").orEmpty()
            val inside = web || n.className == "android.webkit.WebView"
            if ((t.isNotEmpty() || d.isNotEmpty() || id.isNotEmpty() || n.isEditable) && b.width() > 0 && b.height() > 0 && b.bottom > 0 && b.top < screen.y && b.right > 0 && b.left < screen.x) out += Node(t, d, id, b, n.isEnabled, n.isChecked || n.isSelected, n.isEditable, n.className?.toString().orEmpty())
            if (!inside || deep) for (i in 0 until n.childCount) walk(n.getChild(i), inside)
        }
        val windows = runCatching { hands.windows }.getOrDefault(emptyList()).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM }.sortedByDescending { it.layer }
        for (w in windows) { val r = w.root ?: continue; if (r.packageName != "com.android.systemui" || windows.size == 1) walk(r, false); if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && !isPopup(w)) break }
        return out
    }
    private fun isPopup(w: AccessibilityWindowInfo): Boolean { val b = Rect().also(w::getBoundsInScreen); return b.width() * b.height() < size().x * size().y * 7 / 10 }

    fun size(): Point = Point().also { @Suppress("DEPRECATION") (test.context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0)).getRealSize(it) }

    /** Best match first: the whole text, then its start, then a part of it. */
    fun all(what: String, deep: Boolean = false): List<Node> { val l = nodes(deep); return l.filter { what == it.text || what == it.label || what == it.id }.ifEmpty { l.filter { it.text.startsWith(what) || it.label.startsWith(what) } }.ifEmpty { l.filter { it.text.contains(what, true) || it.label.contains(what, true) } } }
    /** "Back", but not "Back 15 seconds". */
    fun exactly(what: String) = nodes().any { it.text == what || it.label == what }
    fun names(): String = nodes().joinToString(" | ") { it.name }.take(1200)
    fun has(what: String, deep: Boolean = false): Boolean = all(what, deep).isNotEmpty()

    fun find(what: String, seconds: Double = 10.0, nth: Int = 0, deep: Boolean = false): Node? { val until = SystemClock.uptimeMillis() + (seconds * 1000).toLong(); do { all(what, deep).getOrNull(nth)?.let { return it }; Thread.sleep(80) } while (SystemClock.uptimeMillis() < until); return null }
    fun need(what: String, seconds: Double = 10.0, nth: Int = 0): Node = find(what, seconds, nth) ?: throw AssertionError("'$what' did not show. On screen: ${nodes().joinToString(" | ") { it.name }.take(1500)}")
    fun gone(what: String, seconds: Double = 10.0): Boolean { val until = SystemClock.uptimeMillis() + (seconds * 1000).toLong(); while (SystemClock.uptimeMillis() < until) { if (!has(what)) return true; Thread.sleep(80) }; return false }

    /** Waits until a thing has stopped moving, so that a tap lands on it. */
    private fun still(what: String, seconds: Double, nth: Int): Node { var n = need(what, seconds, nth); repeat(12) { Thread.sleep(70); val m = all(what).getOrNull(nth) ?: return n; if (m.box == n.box) return m; n = m }; return n }
    fun tap(what: String, seconds: Double = 10.0, nth: Int = 0) { val n = still(what, seconds, nth); tapAt(n.box.centerX(), n.box.centerY()) }
    fun hold(what: String, seconds: Double = 10.0) { val n = still(what, seconds, 0); swipe(n.box.centerX(), n.box.centerY(), n.box.centerX(), n.box.centerY(), 750) }

    private fun event(action: Int, down: Long, x: Float, y: Float) { val e = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = android.view.InputDevice.SOURCE_TOUCHSCREEN }; hands.injectInputEvent(e, true); e.recycle() }
    fun tapAt(x: Int, y: Int) { val t = SystemClock.uptimeMillis(); event(0, t, x.toFloat(), y.toFloat()); Thread.sleep(45); event(1, t, x.toFloat(), y.toFloat()); Thread.sleep(120) }
    fun tapFast(x: Int, y: Int) { val t = SystemClock.uptimeMillis(); event(0, t, x.toFloat(), y.toFloat()); event(1, t, x.toFloat(), y.toFloat()) }
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int = 260) { val t = SystemClock.uptimeMillis(); event(0, t, x1.toFloat(), y1.toFloat()); val n = (ms / 16).coerceAtLeast(2); for (i in 1..n) { Thread.sleep(14); event(2, t, x1 + (x2 - x1) * i / n.toFloat(), y1 + (y2 - y1) * i / n.toFloat()) }; event(1, t, x2.toFloat(), y2.toFloat()); Thread.sleep(200) }
    fun down(share: Double = .45) { val s = size(); swipe(s.x / 2, (s.y * .72).toInt(), s.x / 2, (s.y * (.72 - share)).toInt()); Thread.sleep(260) }
    fun up(share: Double = .45) { val s = size(); swipe(s.x / 2, (s.y * .3).toInt(), s.x / 2, (s.y * (.3 + share)).toInt()); Thread.sleep(260) }
    /** Scrolls down until something shows, clear of the bar at the bottom. */
    fun reach(what: String, tries: Int = 14): Node { repeat(tries) { find(what, .4)?.takeIf { it.box.centerY() < size().y * .84 }?.let { return it }; down(.35) }; return need(what, 1.0) }

    fun key(code: Int, down: Boolean = true) { val t = SystemClock.uptimeMillis(); if (down) hands.injectInputEvent(android.view.KeyEvent(t, t, 0, code, 0), true); hands.injectInputEvent(android.view.KeyEvent(t, SystemClock.uptimeMillis(), 1, code, 0), true); Thread.sleep(120) }
    fun back() = key(4)
    /** Puts text into the field that has the cursor, replacing what is there. */
    fun type(text: String) {
        fun focused(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? { if (n == null || android.os.Build.VERSION.SDK_INT < 34 && !n.refresh()) return null; if (n.isEditable && n.isFocused) return n; for (i in 0 until n.childCount) focused(n.getChild(i))?.let { return it }; return null }
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            if (android.os.Build.VERSION.SDK_INT >= 34) hands.clearCache()
            val f = hands.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.firstNotNullOfOrNull { focused(it.root) }
            if (f != null) { f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }); Thread.sleep(150); return }
            Thread.sleep(100)
        }
        throw AssertionError("No field has the cursor")
    }
    /** Touches a field and fills it in. A phone that is still busy starting may miss the first touch. */
    fun fill(field: String, text: String, seconds: Double = 25.0) { for (i in 1..4) { tap(field, seconds); try { return type(text) } catch (e: AssertionError) { if (i == 4) throw e } } }
    fun enter() = key(66)

    fun picture(): Bitmap = hands.takeScreenshot()
    fun write(name: String, text: String) = File(test.context.getExternalFilesDir(null), name).writeText(text)
    fun save(name: String) { File(test.context.getExternalFilesDir(null), "$name.png").outputStream().use { picture().compress(Bitmap.CompressFormat.PNG, 100, it) } }

    fun open(vararg extra: Pair<String, String>, clear: Boolean = false) { shell("settings put secure immersive_mode_confirmations confirmed"); if (clear) { shell("pm clear $app"); shell("pm grant $app android.permission.POST_NOTIFICATIONS"); shell("pm grant $app android.permission.CAMERA") }; val i = Intent(Intent.ACTION_MAIN).setClassName(app, "app.perigee.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); extra.forEach { i.putExtra(it.first, it.second) }; test.context.startActivity(i) }
    fun online(on: Boolean) {
        shell(if (on) "svc wifi enable" else "svc wifi disable"); shell(if (on) "svc data enable" else "svc data disable")
        val until = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < until) { val up = shell("dumpsys connectivity").substringAfter("Active default network: ").take(4).trim(); if ((up != "none") == on) break; Thread.sleep(300) }
    }
    private var wide = false
    /** The test image of Android 17 crashes when it is turned, so there the screen is given a wide shape instead. */
    fun turn(sideways: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 37) { if (sideways != wide) { val s = size(); shell(if (sideways) "wm size ${s.y}x${s.x}" else "wm size reset"); wide = sideways; Thread.sleep(2500) }; return }
        hands.setRotation(if (sideways) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0); Thread.sleep(900)
    }
    fun stop() { shell("am force-stop $app") }
    /** Whether the app is what a person looks at, and not the home screen or another app. */
    fun inFront(): Boolean = shell("dumpsys activity activities").lines().firstOrNull { "ResumedActivity" in it }?.contains(app) ?: false
    /** The app only obeys players that Android trusts, as a car or a watch is. Unknown apps may look, but not touch. */
    fun trusted(yes: Boolean) { if (yes) hands.adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL") else hands.dropShellPermissionIdentity() }
}
