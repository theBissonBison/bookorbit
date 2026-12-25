package app.perigee

import app.perigee.core.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class TextTest {
    @Before fun english() = Locale.setDefault(Locale.US)

    @Test fun lengths() { assertEquals("24h 31m", span(88_260_000)); assertEquals("4m", span(245_000)); assertEquals("12s", span(12_900)); assertEquals("2h", span(7_200_000)); assertEquals("0s", span(0)) }
    @Test fun clocks() { assertEquals("1:02:03", clock(3_723_000)); assertEquals("4:52", clock(292_000)); assertEquals("0:00", clock(-5)) }
    @Test fun sizes() { assertEquals("999 B", bytes(999)); assertEquals("44 kB", bytes(44_203)); assertEquals("1.9 MB", bytes(1_911_758)); assertEquals("55 MB", bytes(55_100_000)); assertEquals("4.3 GB", bytes(4_294_967_296)) }
    @Test fun counts() { assertEquals("1 book", count(1, "book")); assertEquals("0 books", count(0, "book")); assertEquals("1,204 books", count(1204, "book")); assertEquals("2 entries", count(2, "entry", "entries")) }
    @Test fun shorts() { assertEquals("359K", short(359_400)); assertEquals("5.1M", short(5_100_000)); assertEquals("1.2K", short(1_240)); assertEquals("999", short(999)); assertEquals("2M", short(2_000_000)) }
    @Test fun numbersWithoutNeedlessZeros() { assertEquals("4.5", trim(4.5)); assertEquals("4", trim(4.0)); assertEquals("1.25x", speed(1.25f)); assertEquals("1x", speed(1f)) }
    @Test fun percents() { assertEquals("0%", percent(0.0)); assertEquals("0.9%", percent(0.96)); assertEquals("42%", percent(42.9)); assertEquals("100%", percent(100.0)); assertEquals("33%", percent(32.9999999)) }
    @Test fun days() { val d = LocalDate.of(2026, 12, 25); assertEquals("Today", d.relative(d)); assertEquals("Yesterday", d.minusDays(1).relative(d)); assertEquals("Tuesday", d.minusDays(3).relative(d)) }
    @Test fun agoIsRounded() { val now = 1_800_000_000_000; assertEquals("just now", ago(now - 20_000, now)); assertEquals("1 minute ago", ago(now - 70_000, now)); assertEquals("3 hours ago", ago(now - 3 * 3_600_000 - 5, now)); assertEquals("2 days ago", ago(now - 2 * 86_400_000L, now)) }
    @Test fun greetings() { assertEquals("Good morning", greeting(LocalDateTime.of(2026, 1, 1, 8, 0))); assertEquals("Good evening", greeting(LocalDateTime.of(2026, 1, 1, 2, 0))) }
    @Test fun names() { assertEquals("AC", initials("Agatha Mary Christie")); assertEquals("?", initials(" ")); assertEquals("English", languageName("en")); assertEquals(44, middle("a".repeat(80) + ".epub").length + 1) }
    @Test fun moments() { assertEquals(java.time.Instant.parse("2026-12-25T10:00:00Z"), instant("2026-12-25T12:00:00+02:00")); assertEquals(null, instant("soon")); assertEquals(LocalDate.of(2026, 12, 25), localDay("2026-12-25")) }
}
