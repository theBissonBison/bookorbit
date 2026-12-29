package app.perigee.core

import app.perigee.net.ApiError
import app.perigee.net.NotCached
import app.perigee.net.Offline
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** "24h 31m", "4m", "12s". */
fun span(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = s % 3600 / 60
    return when {
        h > 0 -> if (m > 0) "${h}h ${m}m" else "${h}h"
        m > 0 -> "${m}m"
        else -> "${s}s"
    }
}
fun spanSeconds(s: Long) = span(s * 1000)

/** "1:02:03" or "4:52". */
fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val h = s / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Decimal units, as the phone's own storage page counts. */
fun bytes(n: Long): String = when {
    n >= 1_000_000_000 -> "%.1f GB".format(n / 1e9)
    n >= 10_000_000 -> "%d MB".format((n / 1e6).roundToLong())
    n >= 1_000_000 -> "%.1f MB".format(n / 1e6)
    n >= 1000 -> "%d kB".format(n / 1000)
    else -> "$n B"
}

fun count(n: Int, one: String, many: String = one + "s"): String = "${grouped(n.toLong())} ${if (n == 1) one else many}"
fun grouped(n: Long): String = NumberFormat.getIntegerInstance().format(n)

/** "359K", "5.1M". */
fun short(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1e6).replace(".0M", "M")
    n >= 10_000 -> "${n / 1000}K"
    n >= 1_000 -> "%.1fK".format(n / 1e3).replace(".0K", "K")
    else -> "$n"
}

/** "4.5", "4", without a needless ".0". */
fun trim(n: Double, digits: Int = 2): String = "%.${digits}f".format(Locale.ROOT, n).trimEnd('0').trimEnd('.')
fun speed(n: Float): String = trim(n.toDouble()) + "x"
/** Small steps early in a book still show: "0.9%", then "2%". */
fun percent(p: Double): String = if (p > 0 && p < 1) "${trim(floor(p * 10) / 10, 1).ifEmpty { "0" }}%" else "${floor(p + 1e-6).toInt()}%"

fun instant(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() ?: runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }
/** The day a text names, also when it is only a month. */
fun localDay(iso: String?): LocalDate? = iso?.let { if (it.length == 10) runCatching { LocalDate.parse(it) }.getOrNull() else instant(it)?.atZone(ZoneId.systemDefault())?.toLocalDate() }

private fun pattern(skeleton: String): DateTimeFormatter =
    DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton), Locale.getDefault())

fun LocalDate.monthDay(): String = format(pattern("MMMd"))
fun LocalDate.monthDayYear(): String = format(pattern("yMMMd"))
fun LocalDate.weekdayFull(): String = format(pattern("yMMMEd"))
fun LocalDate.weekdayShort(): String = format(pattern("MMMEd"))
fun LocalDate.monthYear(): String = format(pattern("yMMMM"))
fun LocalDate.weekday(style: TextStyle = TextStyle.FULL): String = dayOfWeek.getDisplayName(style, Locale.getDefault())
/** "Jan", "Feb": three letters in every language that has as many. */
fun monthShort(m: Int): String = monthName(m, TextStyle.SHORT_STANDALONE).trimEnd('.').let { s -> s.take(s.offsetByCodePoints(0, minOf(3, s.codePointCount(0, s.length)))) }
fun monthName(m: Int, style: TextStyle = TextStyle.FULL_STANDALONE): String = java.time.Month.of(m.coerceIn(1, 12)).getDisplayName(style, Locale.getDefault())
fun Instant.time(): String = atZone(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
fun millisTime(ms: Long): String = Instant.ofEpochMilli(ms).time()

/** "Today", "Yesterday", "Tuesday", then the date. */
fun LocalDate.relative(today: LocalDate = LocalDate.now()): String = when (val d = today.toEpochDay() - toEpochDay()) {
    0L -> "Today"
    1L -> "Yesterday"
    in 2..6 -> weekday()
    else -> if (d < 0 || year == today.year) monthDay() else monthDayYear()
}

fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
    val d = Duration.ofMillis(abs(now - ms))
    return when {
        d.toMinutes() < 1 -> "just now"
        d.toMinutes() < 60 -> count(d.toMinutes().toInt(), "minute") + " ago"
        d.toHours() < 24 -> count(d.toHours().toInt(), "hour") + " ago"
        d.toDays() < 30 -> count(d.toDays().toInt(), "day") + " ago"
        else -> Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().monthDayYear()
    }
}

fun languageName(code: String?): String? {
    if (code.isNullOrBlank()) return null
    if (code.length > 3 && !code.contains('-')) return code.replaceFirstChar(Char::uppercase)
    val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
    return if (name.isBlank() || name.equals(code, true)) code else name
}

/** Shortens a file name in the middle, so its ending still shows. */
fun middle(name: String, max: Int = 44): String = if (name.length <= max) name else name.take(max / 2 - 1) + "…" + name.takeLast(max / 2 - 1)

fun initials(name: String): String = name.split(' ').filter { it.isNotBlank() }.let { p ->
    when (p.size) { 0 -> "?"; 1 -> p[0].take(1); else -> p.first().take(1) + p.last().take(1) }
}.uppercase()

/** Descriptions come as HTML from some sites. */
fun plain(html: String?): String = html?.let {
    if (!it.contains('<') && !it.contains('&')) it
    else android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim().replace(Regex("\n{3,}"), "\n\n")
}.orEmpty().trim()

/** What to tell the person. Decided by the error's code, not by its wording. */
fun Throwable.say(): String = when (this) {
    is ApiError -> when (code) {
        "API_KEY_READ_ONLY" -> "This key can only read. Create one with read and write access."
        "API_KEY_ROUTE_FORBIDDEN" -> "This key has limited access. Create a full access key for everything."
        "API_KEYS_DISABLED" -> "API keys are turned off on this server."
        "APP_ATTEST_REQUIRED" -> "This server keeps that for its own apps. Update it to the version with full access keys."
        else -> when (status) {
            429 -> "Too many tries. Wait a minute."
            404 -> if (code == null) message ?: "Not found" else message.orEmpty()
            in 500..599 -> "The server had a problem. Try again."
            else -> message ?: "That did not work"
        }
    }
    is Offline -> "Can't reach the server"
    is NotCached -> "Nothing saved for this yet"
    else -> message?.takeIf { it.isNotBlank() } ?: "Something went wrong"
}

fun roundTo(n: Float, step: Float): Float = (n / step).roundToInt() * step
