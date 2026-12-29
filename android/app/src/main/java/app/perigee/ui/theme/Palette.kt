package app.perigee.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import app.perigee.core.Prefs

/** Every colour the app draws with. A finish fills all of them, once for the dark theme and once for the light one. */
@Immutable
data class Palette(
    val dark: Boolean,
    val accent: Color, val onAccent: Color,
    val top: Color, val middle: Color, val bottom: Color,
    val card: Color, val sheet: Color,
    val selectedRow: Color, val onSelectedRow: Color,
    val quiet: Color, val quietOn: Color, val onQuiet: Color,
    val line: Color, val field: Color, val round: Color,
    val text: Color, val text2: Color,
    val warn: Color, val danger: Color, val good: Color, val star: Color,
    /** Only the colours of the palette itself. Pages do not take a tint from a book's cover then. */
    val pure: Boolean = false,
)

/**
 * Colours that carry a meaning of their own, such as a file format or a rarity. A pure palette allows no others beside
 * its own, so there each becomes the Frost or Aurora colour of the same hue.
 */
fun Palette.fit(c: Color): Color {
    if (!pure) return c
    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(c.toArgb(), it) }
    if (hsv[1] < .12f) return text2
    val ink = when (hsv[0]) { in 8f..<30f -> 0xD08770; in 30f..<75f -> 0xEBCB8B; in 75f..<165f -> 0xA3BE8C; in 165f..<185f -> 0x8FBCBB; in 185f..<200f -> 0x88C0D0; in 200f..<225f -> 0x81A1C1; in 225f..<250f -> 0x5E81AC; in 250f..<330f -> 0xB48EAD; else -> 0xBF616A }
    return c(ink.toLong())
}

/** A set of colours, made from one for what can be tapped and one for the ground. The ids are those of the first version. */
data class Finish(val id: String, val name: String, val metalColour: Color, val groundColour: Color)

private fun c(hex: Long) = Color(0xFF000000 or hex)

val FINISHES = listOf(
    Finish("brass", "Sand", c(0xD1B47E), c(0x110E08)),
    Finish("nord", "Nord", c(0x88C0D0), c(0x191D24)),
    Finish("gold", "Gold", c(0xDFC068), c(0x090804)),
    Finish("vellum", "Cream", c(0xCFC6B4), c(0x0E0C09)),
    Finish("electrum", "Olive", c(0xC3BF8C), c(0x0D0C07)),
    Finish("copper", "Copper", c(0xC78259), c(0x120907)),
    Finish("rosegold", "Rose", c(0xDB9D91), c(0x110C0B)),
    Finish("garnet", "Wine red", c(0xAB5066), c(0x0F0508)),
    Finish("verdigris", "Sea green", c(0x77B19D), c(0x080E0C)),
    Finish("malachite", "Green", c(0x5EA170), c(0x060D09)),
    Finish("steelblue", "Light blue", c(0x81ACD0), c(0x0A0D14)),
    Finish("lapis", "Blue", c(0x6A80C6), c(0x070914)),
    Finish("titanium", "Violet", c(0xB481D0), c(0x0D0A12)),
    Finish("amethyst", "Lavender", c(0x9F87D4), c(0x0B0912)),
    Finish("silver", "Silver", c(0xC1C8D0), c(0x101316)),
    Finish("pewter", "Stone", c(0xA8A397), c(0x0F0E0D)),
    Finish("gunmetal", "Steel grey", c(0x969DA4), c(0x0D0E10)),
    Finish("niello", "Grey", c(0xA0A0A7), c(0x09090B)),
    Finish("irongall", "Mauve", c(0x908289), c(0x090809)),
    Finish("obsidian", "Brown", c(0x887D6F), c(0x080706)),
)
fun finish(id: String) = FINISHES.firstOrNull { it.id == id } ?: FINISHES.first()

/** The Nord colours, by their official names. The Nord finish uses nothing else, but for the two deeper shades of nord0 under everything in the dark. */
object Nord {
    val n0 = c(0x2E3440); val n1 = c(0x3B4252); val n2 = c(0x434C5E); val n3 = c(0x4C566A)
    /** nord0, with the same hue, further into the night. On nord0 itself cards and text stand out too little. */
    val night = c(0x191D24); val dusk = c(0x242933)
    val n4 = c(0xD8DEE9); val n5 = c(0xE5E9F0); val n6 = c(0xECEFF4)
    val n7 = c(0x8FBCBB); val n8 = c(0x88C0D0); val n9 = c(0x81A1C1); val n10 = c(0x5E81AC)
    val n11 = c(0xBF616A); val n12 = c(0xD08770); val n13 = c(0xEBCB8B); val n14 = c(0xA3BE8C); val n15 = c(0xB48EAD)

    /** Polar Night backgrounds, Snow Storm text, Frost for what can be tapped, Aurora for states. */
    val dark = Palette(
        dark = true, accent = n8, onAccent = n0, top = dusk, middle = night, bottom = night, card = dusk, sheet = night,
        selectedRow = n1, onSelectedRow = n6, quiet = n0, quietOn = n2, onQuiet = n6, line = n1, field = n0, round = n0,
        text = n6, text2 = n4, warn = n13, danger = lerp(n11, n6, .3f), good = n14, star = n13, pure = true,
    )
    /** Snow Storm backgrounds, Polar Night text. */
    val light = Palette(
        dark = false, accent = n10, onAccent = n6, top = n6, middle = n5, bottom = n4, card = n6, sheet = n6,
        selectedRow = n4, onSelectedRow = n0, quiet = n4, quietOn = n9, onQuiet = n0, line = n4, field = n4, round = n4,
        text = n0, text2 = n3, warn = n12, danger = n11, good = lerp(n14, n0, 0.35f), star = n12, pure = true,
    )
}

private val BRASS_DARK = Palette(
    dark = true, accent = c(0xE6C275), onAccent = Color.Black, top = c(0x322C22), middle = c(0x131009), bottom = c(0x100D08), card = c(0x272118), sheet = c(0x181410),
    selectedRow = c(0x35312B), onSelectedRow = c(0xF4E3BE), quiet = c(0x31291D), quietOn = c(0x4D412A), onQuiet = c(0xF6E7C6), line = c(0x3A3326), field = c(0x31291D), round = c(0x3A3225),
    text = c(0xF3EEE4), text2 = c(0xB8B0A2), warn = c(0xE8744A), danger = c(0xFFC4C1), good = c(0x5CC46A), star = c(0xE8744A),
)
private val BRASS_LIGHT = Palette(
    dark = false, accent = c(0x8C651A), onAccent = Color.White, top = c(0xFEFDFA), middle = c(0xF4EDE0), bottom = c(0xEBE3D1), card = c(0xEFE7D8), sheet = c(0xF7F1E6),
    selectedRow = c(0xE2D6BC), onSelectedRow = c(0x4A3610), quiet = c(0xE3D9C5), quietOn = c(0xCDBB92), onQuiet = c(0x2A2008), line = c(0xDCD1BB), field = c(0xE6DCC9), round = c(0xE2DBCF),
    text = c(0x1F1B16), text2 = c(0x5C554B), warn = c(0xB8481D), danger = c(0xA8322C), good = c(0x2F7D3B), star = c(0xC0561F),
)

private fun Color.hsl(): FloatArray = FloatArray(3).also { ColorUtils.colorToHSL(toArgb(), it) }
private fun hsl(h: Float, s: Float, l: Float) = Color(ColorUtils.HSLToColor(floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))))
fun contrast(a: Color, b: Color): Double = ColorUtils.calculateContrast(a.copy(alpha = 1f).toArgb(), b.copy(alpha = 1f).toArgb())

/** The metal, made a little brighter for the dark theme, or darkened until white text on it can be read. */
private fun palette(f: Finish, dark: Boolean): Palette {
    val (mh, ms, ml) = f.metalColour.hsl()
    val (gh, gs, _) = f.groundColour.hsl()
    val tint = gs.coerceAtMost(0.34f)
    return if (dark) {
        val accent = hsl(mh, (ms * 1.25f).coerceAtMost(0.8f), (ml + 0.09f).coerceIn(0.62f, 0.86f))
        BRASS_DARK.copy(
            accent = accent, onAccent = Color.Black,
            top = hsl(gh, tint, 0.165f), middle = f.groundColour, bottom = lerp(f.groundColour, Color.Black, 0.18f),
            card = hsl(gh, tint, 0.125f), sheet = hsl(gh, tint, 0.078f),
            selectedRow = hsl(gh, tint * .7f, 0.19f), onSelectedRow = lerp(accent, Color.White, 0.6f),
            quiet = hsl(gh, tint, 0.155f), quietOn = lerp(hsl(gh, tint, 0.2f), accent, 0.2f), onQuiet = lerp(accent, Color.White, 0.65f),
            line = hsl(gh, tint, 0.19f), field = hsl(gh, tint, 0.155f), round = hsl(gh, tint, 0.185f),
            text = hsl(gh, 0.2f, 0.94f), text2 = hsl(gh, 0.1f, 0.69f),
        )
    } else {
        var l = ml
        var accent = hsl(mh, (ms * 1.2f).coerceAtMost(0.85f), l)
        while (contrast(Color.White, accent) < 4.8 && l > 0.1f) { l -= 0.02f; accent = hsl(mh, (ms * 1.2f).coerceAtMost(0.85f), l) }
        val s = (tint * 0.9f).coerceIn(0.05f, 0.3f)
        BRASS_LIGHT.copy(
            accent = accent, onAccent = Color.White,
            top = hsl(gh, s, 0.99f), middle = hsl(gh, s, 0.935f), bottom = hsl(gh, s, 0.88f), card = hsl(gh, s, 0.905f), sheet = hsl(gh, s, 0.95f),
            selectedRow = hsl(gh, s, 0.82f), onSelectedRow = lerp(accent, Color.Black, 0.45f),
            quiet = hsl(gh, s, 0.85f), quietOn = lerp(hsl(gh, s, 0.78f), accent, 0.28f), onQuiet = lerp(accent, Color.Black, 0.65f),
            line = hsl(gh, s, 0.81f), field = hsl(gh, s, 0.855f), round = hsl(gh, s, 0.845f),
            text = hsl(gh, 0.18f, 0.1f), text2 = hsl(gh, 0.09f, 0.33f),
        )
    }
}

fun paletteOf(id: String, dark: Boolean): Palette = when (id) {
    "brass" -> if (dark) BRASS_DARK else BRASS_LIGHT
    "nord" -> if (dark) Nord.dark else Nord.light
    else -> palette(finish(id), dark)
}

/** Android's own wallpaper colours instead of a finish. */
val wallpaperColours: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
private fun wallpaper(context: Context, dark: Boolean): Palette {
    val s = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    return (if (dark) BRASS_DARK else BRASS_LIGHT).copy(
        accent = s.primary, onAccent = s.onPrimary, top = s.surfaceContainerHigh, middle = s.surface, bottom = s.surface, card = s.surfaceContainer, sheet = s.surfaceContainerLow,
        selectedRow = s.secondaryContainer, onSelectedRow = s.onSecondaryContainer, quiet = s.surfaceContainerHigh, quietOn = s.secondaryContainer, onQuiet = s.onSecondaryContainer,
        line = s.outlineVariant, field = s.surfaceContainerHigh, round = s.surfaceContainerHighest, text = s.onSurface, text2 = s.onSurfaceVariant,
    )
}

val LocalPalette = staticCompositionLocalOf { BRASS_DARK }
val pal: Palette @Composable get() = LocalPalette.current

@Composable
fun isDark(): Boolean = when (Prefs.theme.now()) {
    "light" -> false
    "dark" -> true
    else -> isSystemInDarkTheme()
}

object T {
    val page = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium, lineHeight = 28.sp)
    /** Every heading on a page. */
    val section = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp)
    /** A word over a control or a figure. */
    val label = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
    /** The serif is for the titles and the words of books, and for nothing else. */
    val bookTitle = TextStyle(fontSize = 25.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, lineHeight = 34.sp)
    val figure = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
    val row = TextStyle(fontSize = 17.sp, lineHeight = 23.sp)
    val rowBold = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val tiny = TextStyle(fontSize = 11.sp, lineHeight = 15.sp)
    val button = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)
}

/** Whether the clock and the battery stand on something dark. Android's own theme does not say: the app and the page of a book have colours of their own. */
object Bars {
    private var app: Boolean? = null
    private var page: Boolean? = null
    val dark: Boolean? get() = page ?: app
    fun app(dark: Boolean, w: Window) { app = dark; paint(w) }
    /** Null when the book is closed. */
    fun page(dark: Boolean?, w: Window) { page = dark; paint(w) }
    private fun paint(w: Window) { val light = !(dark ?: return); WindowCompat.getInsetsController(w, w.decorView).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light } }
}

@Composable
fun PerigeeTheme(dark: Boolean = isDark(), palette: Palette? = null, bars: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val id = Prefs.finish.now()
    val wall = Prefs.wallpaper.now() && wallpaperColours
    val p = palette ?: remember(id, wall, dark) { if (wall) wallpaper(context, dark) else paletteOf(id, dark) }
    val view = LocalView.current
    if (bars && !view.isInEditMode) SideEffect { (view.context as? Activity)?.window?.let { Bars.app(p.dark, it) } }
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = p.accent, onPrimary = p.onAccent, surface = p.sheet, onSurface = p.text, onSurfaceVariant = p.text2, background = p.middle, onBackground = p.text,
            surfaceContainer = p.card, surfaceContainerLow = p.sheet, surfaceContainerHigh = p.card, outline = p.line, outlineVariant = p.line, error = p.danger, secondaryContainer = p.quietOn, onSecondaryContainer = p.onQuiet,
        ),
    ) {
        CompositionLocalProvider(LocalPalette provides p, LocalContentColor provides p.text, LocalTextStyle provides T.body, content = content)
    }
}

/** A dark or pale version of a cover's colour that still leaves text readable. */
fun Color.wash(dark: Boolean): Color = hsl().let { (h, s, _) -> if (dark) hsl(h, s.coerceIn(0.05f, 0.6f), 0.17f) else hsl(h, s.coerceIn(0.05f, 0.6f), 0.72f) }
fun Color.deep(dark: Boolean): Color = hsl().let { (h, s, _) -> if (dark) hsl(h, s.coerceIn(0.05f, 0.58f), 0.26f) else hsl(h, s.coerceIn(0.05f, 0.6f), 0.84f) }
/** Home's sky over the book in front, and the button on it: the same colour, darker, so that it stands out. */
fun Color.sky(dark: Boolean): Color = hsl().let { (h, s, _) -> if (dark) hsl(h, s.coerceIn(0.06f, 0.55f), 0.235f) else hsl(h, s.coerceIn(0.06f, 0.6f), 0.80f) }
fun Color.onSky(dark: Boolean): Color = hsl().let { (h, s, _) -> if (dark) hsl(h, s.coerceIn(0.08f, 0.62f), 0.125f) else hsl(h, s.coerceIn(0.08f, 0.62f), 0.60f) }
/** An accent taken from a cover: bright on dark, as in the player. */
fun Color.lively(): Color = hsl().let { (h, s, _) -> hsl(h, if (s < 0.12f) s else (s * 1.3f).coerceIn(0.45f, 1f), 0.83f) }
val Color.isLight: Boolean get() = luminance() > 0.4f
