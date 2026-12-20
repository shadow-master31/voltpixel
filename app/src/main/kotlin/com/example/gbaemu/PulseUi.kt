@file:OptIn(ExperimentalTextApi::class)

package com.example.gbaemu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Design tokens from the "GBA Pulse" reference (neon cyan / violet pixel look). */
object Pulse {
    val Bg = Color(0xFF11131B)
    val Lowest = Color(0xFF0C0E16)
    val Low = Color(0xFF191B24)
    val Container = Color(0xFF1D1F28)
    val High = Color(0xFF282A32)
    val Cyan = Color(0xFF00E5FF)
    val Violet = Color(0xFF8B5CF6)
    val Primary = Color(0xFFC3F5FF)
    val PrimaryContainer = Color(0xFF00E5FF)
    val OnPrimaryContainer = Color(0xFF00363D)
    val Secondary = Color(0xFFD0BCFF)
    val SecondaryContainer = Color(0xFF571BC1)
    val OnSecondaryContainer = Color(0xFFE9DDFF)
    val OutlineVariant = Color(0xFF3B494C)
    val OnSurface = Color(0xFFE2E1ED)
    val OnSurfaceVariant = Color(0xFFBAC9CC)
}

val PixelFont = FontFamily(
    Font(R.font.pixelify_sans, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.pixelify_sans, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.pixelify_sans, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

val MonoFont = FontFamily(
    Font(R.font.silkscreen_regular, FontWeight.Normal),
    Font(R.font.silkscreen_bold, FontWeight.Bold),
)

@Composable
fun PixelText(
    text: String,
    color: Color,
    size: TextUnit = 16.sp,
    weight: FontWeight = FontWeight.SemiBold,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    minLines: Int = 1,
) {
    Text(
        text, modifier, color = color, fontFamily = PixelFont, fontSize = size, fontWeight = weight,
        lineHeight = size * 1.3f, maxLines = maxLines, minLines = minLines, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun MonoLabel(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, modifier, color = color, fontFamily = MonoFont, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** Square-cornered box with a 2dp border and an optional hard (un-blurred) offset shadow; shifts 2dp when pressed. */
@Composable
fun PixelBox(
    modifier: Modifier = Modifier,
    fill: Color,
    border: Color,
    shadow: Color? = null,
    shadowOffset: Dp = 3.dp,
    borderWidth: Dp = 2.dp,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shift = if (pressed && onClick != null) 2.dp else 0.dp
    var m = modifier
        .offset(shift, shift)
        .drawBehind {
            if (shadow != null) {
                val o = shadowOffset.toPx()
                drawRect(shadow, Offset(o, o), size)
            }
        }
        .background(fill)
        .border(borderWidth, border)
    if (onClick != null) m = m.clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
    Box(m, contentAlignment = contentAlignment, content = content)
}

@Composable
fun PixelButton(
    label: String,
    icon: PixelIconKind?,
    fill: Color,
    border: Color,
    textColor: Color,
    shadow: Color?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    PixelBox(modifier, fill, border, shadow, 3.dp, onClick = onClick, contentAlignment = Alignment.Center) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) PixelIcon(icon, textColor, 18.dp)
            PixelText(label, textColor, 14.sp, FontWeight.SemiBold)
        }
    }
}

fun Modifier.edge(color: Color, top: Boolean, width: Dp = 2.dp): Modifier = drawBehind {
    val w = width.toPx()
    drawRect(color, Offset(0f, if (top) 0f else size.height - w), Size(size.width, w))
}

/** The faint 8dp dot grid behind the whole screen. */
fun Modifier.pixelGrid(): Modifier = drawBehind {
    val step = 8.dp.toPx()
    val dot = Size(1.dp.toPx(), 1.dp.toPx())
    val c = Color(0x24849396)
    var y = 0f
    while (y < size.height) {
        var x = 0f
        while (x < size.width) { drawRect(c, Offset(x, y), dot); x += step }
        y += step
    }
}

enum class PixelIconKind { GRID, GAMEPAD, TUNE, PLAY, BOLT }

@Composable
fun PixelIcon(kind: PixelIconKind, color: Color, iconSize: Dp = 24.dp) {
    Canvas(Modifier.size(iconSize)) {
        val s = size.width / 24f
        when (kind) {
            PixelIconKind.GRID -> for (x in listOf(3f, 13f)) for (y in listOf(3f, 13f)) {
                drawRect(color, Offset(x * s, y * s), Size(8 * s, 8 * s))
            }
            PixelIconKind.GAMEPAD -> {
                drawRect(color, Offset(2 * s, 5 * s), Size(20 * s, 14 * s), style = Stroke(2 * s))
                drawRect(color, Offset(6 * s, 11 * s), Size(6 * s, 2 * s))
                drawRect(color, Offset(8 * s, 9 * s), Size(2 * s, 6 * s))
                drawRect(color, Offset(15 * s, 10 * s), Size(2 * s, 2 * s))
                drawRect(color, Offset(17 * s, 12 * s), Size(2 * s, 2 * s))
            }
            PixelIconKind.TUNE -> {
                val knobs = listOf(14f, 6f, 12f)
                listOf(6f, 12f, 18f).forEachIndexed { i, y ->
                    drawRect(color, Offset(3 * s, (y - 1) * s), Size(18 * s, 2 * s))
                    drawRect(color, Offset((knobs[i] - 2.5f) * s, (y - 3f) * s), Size(5 * s, 6 * s))
                }
            }
            PixelIconKind.PLAY -> {
                val p = Path().apply {
                    moveTo(6 * s, 3 * s); lineTo(20 * s, 12 * s); lineTo(6 * s, 21 * s); close()
                }
                drawPath(p, color)
            }
            PixelIconKind.BOLT -> {
                val p = Path().apply {
                    moveTo(13 * s, 2 * s); lineTo(4 * s, 14 * s); lineTo(11 * s, 14 * s)
                    lineTo(10 * s, 22 * s); lineTo(20 * s, 9 * s); lineTo(13 * s, 9 * s); close()
                }
                drawPath(p, color)
            }
        }
    }
}

/** No box art on disk, so each game gets a deterministic pixel-art cover generated from its name. */
@Composable
fun PixelCover(seed: String, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val rnd = java.util.Random(seed.hashCode().toLong() * 31 + 7)
        val hue = rnd.nextInt(360).toFloat()
        val hue2 = (hue + 120f + rnd.nextInt(120)) % 360f
        drawRect(Brush.verticalGradient(listOf(Color.hsv(hue, 0.55f, 0.22f), Color.hsv((hue + 30f) % 360f, 0.6f, 0.10f))))
        val cell = size.width / 12f
        repeat(14) {
            val x = rnd.nextInt(12); val y = rnd.nextInt(12)
            drawRect(Color.White.copy(alpha = 0.35f), Offset(x * cell + cell * 0.35f, y * cell + cell * 0.35f), Size(cell * 0.3f, cell * 0.3f))
        }
        drawRect(Color.hsv(hue, 0.6f, 0.35f), Offset(0f, size.height - cell), Size(size.width, cell))
        val sprite = Array(7) { BooleanArray(7) }
        for (y in 0 until 7) for (x in 0..3) {
            val on = rnd.nextFloat() < 0.55f
            sprite[y][x] = on; sprite[y][6 - x] = on
        }
        val main = Color.hsv(hue2, 0.75f, 1f)
        val accent = Color.hsv((hue2 + 180f) % 360f, 0.6f, 1f)
        val ox = (size.width - 7 * cell) / 2f
        val oy = (size.height - 7 * cell) / 2f
        for (y in 0 until 7) for (x in 0 until 7) if (sprite[y][x]) {
            drawRect(if (y == 2 && (x == 2 || x == 4)) accent else main, Offset(ox + x * cell, oy + y * cell), Size(cell, cell))
        }
    }
}
