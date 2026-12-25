package app.perigee.e2e

import java.util.Random
import org.junit.Test

/**
 * Wanders through the whole app, touching whatever it finds, while the server's answers are spoiled in ever new ways. A crash is
 * written down and the walk goes on, so one round names every weak place it came across.
 */
class WanderTest : Harm() {
    private fun wander(seed: Int, rate: Double, steps: Int = 260) {
        val r = Random(seed.toLong()); val found = LinkedHashMap<String, String>(); chaos("mutate", "seed" to seed, "rate" to rate)
        fun look() { crash()?.let { c ->
            val l = c.lines(); val why = l.firstOrNull { "Exception" in it || "Error" in it || "froze" in it }.orEmpty().trim().take(200); val at = l.filter { "app.perigee" in it && "Process:" !in it && "ExternalSynthetic" !in it && "\$r8\$" !in it }.take(4).joinToString(" < ") { it.trim().removePrefix("at ").substringAfterLast("app.perigee.").take(90) }
            found.putIfAbsent(why.take(60) + at.take(120), "$why  <<  $at"); Phone.shell("logcat -b crash -c"); Phone.shell("logcat -b events -c"); Phone.stop(); Phone.open(); Thread.sleep(2200)
        } }
        for (i in 0 until steps) {
            look()
            if (i % 13 == 0) { repeat(4) { if (!Phone.has("Downloads")) { Phone.back(); Thread.sleep(200) } }; corner(i / 13 % 5); Thread.sleep(700) }
            if (Phone.shell("dumpsys activity activities | grep -m1 ResumedActivity").let { it.isNotBlank() && "app.perigee.reader" !in it }) { Phone.open(); Thread.sleep(700) }
            val s = Phone.size(); val l = runCatching { Phone.nodes() }.getOrDefault(emptyList()).filter { it.enabled && it.name.isNotBlank() && !it.editable && !HANDS_OFF.containsMatchIn(it.name) && it.box.centerY() in 60..(s.y * .9).toInt() }
            when (r.nextInt(12)) { 0 -> Phone.back(); 1, 2 -> Phone.down(); 3 -> Phone.up(); else -> if (l.isEmpty()) Phone.back() else l[r.nextInt(l.size)].let { Phone.tapAt(it.box.centerX(), it.box.centerY()) } }
            Thread.sleep(260)
        }
        look(); chaos("pass"); if (found.isNotEmpty()) throw AssertionError("${found.size} different crashes: \n" + found.values.joinToString("\n"))
    }
    @Test fun a_aFewOddAnswers() = wander(101, .06)
    @Test fun b_someOddAnswers() = wander(102, .12)
    @Test fun c_manyOddAnswers() = wander(103, .25)
    @Test fun d_mostlyNonsense() = wander(104, .5)
    @Test fun e_onceMoreOtherwise() = wander(105, .09, 400)

    private companion object { val HANDS_OFF = Regex("sign out|log out|delete|remove|reset|clear|merge|move|save|approve|decline|deny|cancel request|replace|write|fix|apply|restore|metadata|refresh|fetch|edit|lock", RegexOption.IGNORE_CASE) }
}
