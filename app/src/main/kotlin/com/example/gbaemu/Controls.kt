package com.example.gbaemu

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import gba.Gba
import kotlin.math.abs
import kotlin.math.hypot

/** GBA KEYINPUT bit numbers. */
object Key {
    const val A = 0; const val B = 1; const val SELECT = 2; const val START = 3
    const val RIGHT = 4; const val LEFT = 5; const val UP = 6; const val DOWN = 7
    const val R = 8; const val L = 9
}

private val Idle = Color.White.copy(alpha = 0.20f)
private val Down = Color.White.copy(alpha = 0.55f)
private val Ink = Color.White.copy(alpha = 0.85f)

private fun has(mask: Int, key: Int) = ((mask ushr key) and 1) != 0

/**
 * One touch surface that owns a few keys. Every pointer is tracked on every event, so:
 *  - multi-touch works (several pads, or A+B on the same pad, at once)
 *  - a finger can slide from one button to another (or across the d-pad) without lifting
 *  - the pressed set is recomputed from scratch each event, so keys can never get stuck
 */
@Composable
private fun TouchPad(
    modifier: Modifier,
    gba: Gba,
    haptics: Boolean,
    hitTest: (pos: Offset, size: Size) -> Int,
    draw: DrawScope.(mask: Int) -> Unit,
) {
    var mask by remember { mutableIntStateOf(0) }
    val view = LocalView.current
    val hapticsOn by rememberUpdatedState(haptics)

    DisposableEffect(Unit) {
        onDispose { for (b in 0..9) if (has(mask, b)) gba.setKey(b, false) }
    }

    Box(
        modifier
            .drawBehind { draw(mask) }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val sz = Size(size.width.toFloat(), size.height.toFloat())
                        var m = 0
                        for (c in event.changes) if (c.pressed) m = m or hitTest(c.position, sz)
                        if (m != mask) {
                            val changed = m xor mask
                            for (b in 0..9) if (has(changed, b)) gba.setKey(b, has(m, b))
                            if ((m and changed) != 0 && hapticsOn) {
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            }
                            mask = m
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    )
}

private fun DrawScope.label(tm: TextMeasurer, text: String, center: Offset, px: Float) {
    val r = tm.measure(text, TextStyle(color = Ink, fontSize = px.toSp(), fontWeight = FontWeight.Bold))
    drawText(r, topLeft = center - Offset(r.size.width / 2f, r.size.height / 2f))
}

/** 8-way d-pad: one region, direction from where the finger is, so diagonals and sliding just work. */
@Composable
fun DPadPad(gba: Gba, haptics: Boolean, modifier: Modifier = Modifier) {
    TouchPad(
        modifier, gba, haptics,
        hitTest = { p, s ->
            val dx = p.x - s.width / 2
            val dy = p.y - s.height / 2
            val reach = s.width * 0.75f // forgiving: thumb can drift well outside the drawn pad
            if (abs(dx) > reach || abs(dy) > reach) {
                0
            } else {
                val t = s.width * 0.14f // dead zone around the centre
                var m = 0
                if (dx > t) m = m or (1 shl Key.RIGHT)
                if (dx < -t) m = m or (1 shl Key.LEFT)
                if (dy > t) m = m or (1 shl Key.DOWN)
                if (dy < -t) m = m or (1 shl Key.UP)
                m
            }
        },
        draw = { mask ->
            val w = size.width
            val t = w * 0.34f
            val c = w / 2
            val corner = CornerRadius(t * 0.28f)
            drawRoundRect(Idle, Offset(0f, c - t / 2), Size(w, t), corner)
            drawRoundRect(Idle, Offset(c - t / 2, 0f), Size(t, w), corner)
            if (has(mask, Key.RIGHT)) drawRoundRect(Down, Offset(c, c - t / 2), Size(w / 2, t), corner)
            if (has(mask, Key.LEFT)) drawRoundRect(Down, Offset(0f, c - t / 2), Size(w / 2, t), corner)
            if (has(mask, Key.UP)) drawRoundRect(Down, Offset(c - t / 2, 0f), Size(t, w / 2), corner)
            if (has(mask, Key.DOWN)) drawRoundRect(Down, Offset(c - t / 2, c), Size(t, w / 2), corner)
            drawCircle(Idle, t * 0.28f, Offset(c, c))
        },
    )
}

/** A and B on one surface: slide between them, or rest a thumb between the two to press both. */
@Composable
fun ABPad(gba: Gba, haptics: Boolean, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    fun a(s: Size) = Offset(s.width * 0.70f, s.height * 0.34f)
    fun b(s: Size) = Offset(s.width * 0.30f, s.height * 0.66f)
    TouchPad(
        modifier, gba, haptics,
        hitTest = { p, s ->
            val hit = s.width * 0.27f // larger than the drawn button, so the two zones overlap in the middle
            var m = 0
            if (hypot(p.x - a(s).x, p.y - a(s).y) < hit) m = m or (1 shl Key.A)
            if (hypot(p.x - b(s).x, p.y - b(s).y) < hit) m = m or (1 shl Key.B)
            m
        },
        draw = { mask ->
            val r = size.width * 0.165f
            drawCircle(if (has(mask, Key.A)) Down else Idle, r, a(size))
            drawCircle(if (has(mask, Key.B)) Down else Idle, r, b(size))
            label(tm, "A", a(size), r * 0.9f)
            label(tm, "B", b(size), r * 0.9f)
        },
    )
}

/** Pill-shaped single key (L, R, Select, Start) with a generous hit area. */
@Composable
fun PillPad(text: String, key: Int, gba: Gba, haptics: Boolean, width: Dp, height: Dp) {
    val tm = rememberTextMeasurer()
    TouchPad(
        Modifier.size(width, height), gba, haptics,
        hitTest = { p, s ->
            if (p.x > -s.width * 0.2f && p.x < s.width * 1.2f && p.y > -s.height * 0.6f && p.y < s.height * 1.6f) {
                1 shl key
            } else {
                0
            }
        },
        draw = { mask ->
            drawRoundRect(
                if (has(mask, key)) Down else Idle,
                Offset.Zero, size, CornerRadius(size.height / 2),
            )
            label(tm, text, Offset(size.width / 2, size.height / 2), size.height * 0.42f)
        },
    )
}
