package app.perigee.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sin

val PLACEHOLDERS = listOf(
    "bauhaus" to "Bauhaus", "constructivist" to "Constructivist", "memphis" to "Memphis", "clothbound" to "Clothbound", "poster" to "Poster",
    "aurora" to "Aurora", "vista" to "Vista", "marbled" to "Marbled", "paperback" to "Paperback",
)

private fun x(hex: Long) = Color(0xFF000000 or hex)
private val SETS = listOf(
    listOf(x(0x12202F), x(0xE0B13C), x(0x1D7FE5), x(0xD9482B)), listOf(x(0x2A1A2E), x(0xF2A33A), x(0xD63E5B), x(0x4FB0AE)), listOf(x(0x0F2F2A), x(0xF1C453), x(0x3FA37B), x(0xE5633B)),
    listOf(x(0x1C2340), x(0xF4D35E), x(0x5E7CE2), x(0xEE964B)), listOf(x(0x301B14), x(0xE9C46A), x(0x2A9D8F), x(0xE76F51)), listOf(x(0x20262E), x(0xD8DEE9), x(0x88C0D0), x(0xBF616A)),
)

/** A cover drawn from the title, author and series, for a book without art. The same book always looks the same. */
@Composable
fun Placeholder(style: String, title: String, author: String?, series: String?, modifier: Modifier = Modifier) {
    val seed = abs((title + author).hashCode())
    val c = SETS[seed % SETS.size]
    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = maxWidth
        val density = LocalDensity.current
        fun size(f: Float): TextUnit = with(density) { (w * f).toSp() }
        val fit = when { title.length > 44 -> .078f; title.length > 26 -> .095f; title.length > 14 -> .115f; else -> .135f }
        @Composable fun Words(ink: Color, sub: Color = ink, align: TextAlign = TextAlign.Start, serif: Boolean = false, weight: FontWeight = FontWeight.Black, scale: Float = 1f, modifier: Modifier = Modifier) = Column(modifier, horizontalAlignment = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
            val family = if (serif) FontFamily.Serif else FontFamily.SansSerif
            Text(title, style = TextStyle(color = ink, fontSize = size(fit * scale), lineHeight = size(fit * scale * 1.12f), fontWeight = weight, fontFamily = family, textAlign = align), maxLines = 6, overflow = TextOverflow.Ellipsis)
            if (author != null) Text(author, style = TextStyle(color = sub, fontSize = size(.062f), lineHeight = size(.075f), fontFamily = family, textAlign = align, fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = w * .03f))
            if (series != null) Text(series.uppercase(), style = TextStyle(color = sub.copy(alpha = .8f), fontSize = size(.045f), lineHeight = size(.055f), letterSpacing = size(.004f), textAlign = align), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = w * .015f))
        }
        when (style) {
            "constructivist" -> { val paper = x(0xEFE8DA)
                Paint(paper) { rotate(-24f, Offset(size.width * .5f, size.height * .4f)) { drawRect(c[0], Offset(-size.width * .3f, size.height * .3f), Size(size.width * 1.7f, size.height * .3f)); drawRect(c[2], Offset(size.width * .5f, -size.height * .2f), Size(size.width * .4f, size.height * .48f)) }; drawRect(c[3], Offset(size.width * .82f, size.height * .86f), Size(size.width * .09f, size.width * .09f)) }
                Box(Modifier.fillMaxSize().padding(w * .06f), Alignment.Center) { Text(title, Modifier.rotate(-24f).padding(bottom = w * .1f), style = TextStyle(color = paper, fontSize = size(fit * .95f), lineHeight = size(fit), fontWeight = FontWeight.Black, textAlign = TextAlign.Center), maxLines = 4, overflow = TextOverflow.Ellipsis) }
                Column(Modifier.align(Alignment.BottomStart).padding(w * .07f)) { if (series != null) Text(series.uppercase(), style = TextStyle(color = c[2], fontSize = size(.048f), fontWeight = FontWeight.Bold), maxLines = 1); if (author != null) Text(author.uppercase(), style = TextStyle(color = c[0], fontSize = size(.058f), lineHeight = size(.07f), fontWeight = FontWeight.Black), maxLines = 2) } }
            "memphis" -> { val pinks = listOf(x(0xF7C9CF), x(0xCDE7E0), x(0xF6E3A6), x(0xD3D6F5))
                Paint(pinks[seed % 4]) { val r = java.util.Random(seed.toLong()); repeat(15) { i -> val o = Offset(r.nextFloat() * size.width, r.nextFloat() * size.height); val s = size.width * .06f; when (i % 4) { 0 -> drawCircle(c[1 + i % 3], s * .8f, o); 1 -> drawLine(c[1 + i % 3], o, o + Offset(s * 1.6f, s), 6f); 2 -> drawRect(c[1 + i % 3], o, Size(s, s), style = Stroke(5f)); else -> drawPath(Path().apply { moveTo(o.x, o.y); lineTo(o.x + s * 1.4f, o.y + s * .4f); lineTo(o.x + s * .3f, o.y + s * 1.3f); close() }, c[1 + i % 3]) } } }
                Box(Modifier.fillMaxSize().padding(w * .1f), Alignment.Center) { Box(Modifier.background(Color.White).border(w * .012f, Color.Black).padding(w * .05f)) { Words(Color.Black, align = TextAlign.Center, scale = .85f) } } }
            "clothbound" -> { val cloth = listOf(x(0x1F5A3C), x(0x6B1F2A), x(0x1F3A5F), x(0x4A3560), x(0x7A5520))[seed % 5]
                Paint(cloth) { var i = 0f; while (i < size.width) { drawLine(Color.White.copy(alpha = .035f), Offset(i, 0f), Offset(i, size.height), 1f); i += 5f }; drawRect(x(0xD9B45B), Offset(size.width * .05f, size.width * .05f), Size(size.width * .9f, size.height - size.width * .1f), style = Stroke(size.width * .008f)) }
                Column(Modifier.fillMaxSize().padding(w * .12f), Arrangement.SpaceBetween, Alignment.CenterHorizontally) { Box(Modifier.fillMaxWidth().background(x(0xF3EAD3)).border(w * .008f, x(0xD9B45B)).padding(w * .05f), Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally) { if (series != null) Text(series.uppercase(), style = TextStyle(color = cloth, fontSize = size(.042f), textAlign = TextAlign.Center), maxLines = 1); Text(title, style = TextStyle(color = x(0x2A2118), fontSize = size(fit * .8f), lineHeight = size(fit * .92f), fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center), maxLines = 5, overflow = TextOverflow.Ellipsis) } }; if (author != null) Text(author.uppercase(), style = TextStyle(color = x(0xD9B45B), fontSize = size(.05f), lineHeight = size(.064f), fontFamily = FontFamily.Serif, textAlign = TextAlign.Center), maxLines = 2) } }
            "poster" -> { Paint(c[1]) { drawRect(c[0], size = Size(size.width, size.height * .55f)) }
                Box(Modifier.fillMaxSize().padding(w * .07f)) { Text(title.uppercase(), Modifier.align(Alignment.CenterStart).padding(bottom = w * .28f), style = TextStyle(color = c[1], fontSize = size(fit * 1.02f), lineHeight = size(fit * 1.08f), fontWeight = FontWeight.Black), maxLines = 4, overflow = TextOverflow.Ellipsis); Column(Modifier.align(Alignment.BottomStart)) { if (author != null) Text(author, style = TextStyle(color = c[0], fontSize = size(.066f), lineHeight = size(.08f), fontWeight = FontWeight.Bold), maxLines = 2); if (series != null) Text(series.uppercase(), style = TextStyle(color = c[0], fontSize = size(.044f)), maxLines = 1) } } }
            "aurora" -> { val a = lerpColor(c[3], Color.White, .35f); val b = lerpColor(c[2], Color.White, .4f)
                Paint(a) { drawRect(Brush.radialGradient(listOf(b, Color.Transparent), Offset(size.width * .85f, size.height * .1f), size.width)); drawRect(Brush.radialGradient(listOf(lerpColor(c[1], Color.White, .4f), Color.Transparent), Offset(size.width * .1f, size.height * .75f), size.width * .9f)); drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .5f), Color.Transparent), Offset(size.width * .4f, size.height * .3f), size.width * .6f)) }
                Words(x(0x1E1B2E), modifier = Modifier.align(Alignment.BottomStart).padding(w * .07f), scale = .92f) }
            "vista" -> { Paint(lerpColor(c[3], x(0x3A1E48), .35f)) { drawRect(Brush.verticalGradient(listOf(lerpColor(c[2], x(0x2B1840), .5f), lerpColor(c[3], x(0xFFD9A0), .45f)))); drawCircle(x(0xFFF0D0), size.width * .13f, Offset(size.width * .7f, size.height * .48f)); for (i in 0..3) { val p = Path().apply { moveTo(0f, size.height); var px = 0f; while (px <= size.width) { lineTo(px, size.height * (.62f + i * .09f) + sin(px / size.width * (5 + i) + i + seed % 7) * size.height * .045f); px += size.width / 24 }; lineTo(size.width, size.height); close() }; drawPath(p, lerpColor(lerpColor(c[2], x(0x55306A), .5f), x(0x160C24), .25f + i * .24f)) } }
                Words(Color.White, align = TextAlign.Center, serif = true, weight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopCenter).padding(w * .08f), scale = .92f) }
            "marbled" -> { Paint(lerpColor(c[2], Color.White, .15f)) { for (i in 0..26) { val p = Path(); val base = size.height * (i / 26f) * 1.15f - size.height * .08f; p.moveTo(-20f, base); var px = 0f; while (px <= size.width + 20) { p.lineTo(px, base + sin(px / size.width * 7 + i * .55f + seed % 9) * size.height * .05f + sin(px / size.width * 15 + i) * size.height * .012f); px += size.width / 40 }; drawPath(p, listOf(c[0], c[1], x(0xF4EEE0), c[3])[i % 4], style = Stroke(size.height * .017f)) } }
                Box(Modifier.fillMaxSize().padding(w * .08f), Alignment.Center) { Box(Modifier.fillMaxWidth().background(x(0xF6F0E2)).padding(w * .05f), Alignment.Center) { Words(x(0x1B1B1F), align = TextAlign.Center, serif = true, weight = FontWeight.Bold, scale = .88f) } } }
            "paperback" -> { val band = listOf(x(0x23964A), x(0xE2702B), x(0x2C6FB5), x(0x8A3FA0), x(0xB3262E))[seed % 5]
                Paint(band) { drawRect(x(0xF7F1E3), Offset(0f, size.height * .3f), Size(size.width, size.height * .34f)); drawCircle(Color.White.copy(alpha = .9f), size.width * .06f, Offset(size.width / 2, size.height * .87f), style = Stroke(3f)) }
                Text((series ?: "Fiction").uppercase(), Modifier.align(Alignment.TopCenter).padding(top = w * .17f, start = w * .05f, end = w * .05f), style = TextStyle(color = Color.White, fontSize = size(.05f), fontWeight = FontWeight.Bold), maxLines = 1)
                Box(Modifier.fillMaxSize().padding(horizontal = w * .06f, vertical = w * .04f), Alignment.Center) { Words(x(0x17171A), align = TextAlign.Center, scale = .8f, weight = FontWeight.Bold, modifier = Modifier.padding(bottom = w * .1f)) } }
            else -> { Paint(c[0]) { drawCircle(c[1], size.width * .33f, Offset(size.width * .3f, size.height * .73f)); drawArc(c[2], 90f, 180f, true, Offset(size.width * .42f, size.height * .52f), Size(size.width * .8f, size.width * .8f)); drawRect(c[3], Offset(size.width * .7f, size.height * .87f), Size(size.width * .3f, size.height * .13f)) }
                Words(Color.White, sub = x(0xE9E4D8), modifier = Modifier.padding(start = w * .08f, end = w * .08f, top = w * .2f)) }
        }
    }
}

@Composable
private fun Paint(ground: Color, draw: DrawScope.() -> Unit) = Canvas(Modifier.fillMaxSize()) { drawRect(ground); draw() }
