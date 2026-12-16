package com.jarrecky.mediaagent.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * The one loud element of the design: marks a photo editor makes on a contact sheet with a
 * grease pencil. A red cross means "this goes", a yellow loop means "keep this one". Strokes are
 * deliberately imperfect (bowed, overshooting, slightly different per photo — seeded by the item's
 * id so a mark doesn't wobble on recomposition) and draw themselves in when the user makes them,
 * which is the only motion that isn't a loading indicator.
 */

private const val DRAW_MS = 260

/** Red grease-pencil cross over a photo marked for removal; also knocks the print back a little. */
@Composable
fun StrikeMark(visible: Boolean, seed: Long, modifier: Modifier = Modifier, color: Color = LocalPencils.current.remove) {
    val progress by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) DRAW_MS else 120), label = "strike")
    if (progress == 0f) return
    val jitter = remember(seed) { Jitter(seed) }
    Canvas(modifier.fillMaxSize()) {
        drawRect(Color.White, alpha = 0.32f * progress)
        val w = size.minDimension
        val stroke = w * 0.075f
        // Two strokes, the second starts once the first is half done, like a quick hand.
        val first = (progress * 1.6f).coerceAtMost(1f)
        val second = ((progress - 0.35f) * 1.6f).coerceIn(0f, 1f)
        drawPencilLine(jitter.line(size.width, size.height, flip = false), first, color, stroke)
        if (second > 0f) drawPencilLine(jitter.line(size.width, size.height, flip = true), second, color, stroke)
    }
}

/** Yellow grease-pencil loop around a photo that stays (e.g. the best shot of a burst). */
@Composable
fun KeepMark(visible: Boolean, seed: Long, modifier: Modifier = Modifier, color: Color = LocalPencils.current.keep) {
    val progress by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) DRAW_MS + 120 else 120), label = "keep")
    if (progress == 0f) return
    val jitter = remember(seed) { Jitter(seed) }
    Canvas(modifier.fillMaxSize()) {
        drawPencilLine(jitter.loop(size.width, size.height), progress, color, size.minDimension * 0.06f)
    }
}

/** Greyscale filter for prints left out of the album: still visible, clearly set aside. */
val SetAsideFilter: ColorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private fun DrawScope.drawPencilLine(path: Path, fraction: Float, color: Color, width: Float) {
    val measure = PathMeasure().apply { setPath(path, false) }
    val part = Path()
    measure.getSegment(0f, measure.length * fraction, part, true)
    // Wax body plus a thinner, lighter core offset a hair: reads as a crayon, not a vector line.
    drawPath(part, color.copy(alpha = 0.88f), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    translate(width * 0.12f, -width * 0.10f) {
        drawPath(part, Color.White.copy(alpha = 0.18f), style = Stroke(width * 0.28f, cap = StrokeCap.Round))
    }
}

private class Jitter(seed: Long) {
    private val r = Random(seed)
    private val a = FloatArray(10) { r.nextFloat() }

    /** A slightly bowed diagonal that overshoots the inset corners unevenly. */
    fun line(w: Float, h: Float, flip: Boolean): Path {
        val o = if (flip) 5 else 0
        val inset = 0.16f + a[o] * 0.06f
        val start = Offset(w * (inset + a[o + 1] * 0.04f), h * (inset - 0.02f + a[o + 2] * 0.05f))
        val end = Offset(w * (1 - inset + 0.04f - a[o + 3] * 0.05f), h * (1 - inset + a[o + 4] * 0.04f))
        val s = if (flip) Offset(w - start.x, start.y) else start
        val e = if (flip) Offset(w - end.x, end.y) else end
        val bow = (a[o + 2] - 0.5f) * 0.12f * w
        val mid = Offset((s.x + e.x) / 2 + bow, (s.y + e.y) / 2 - bow)
        return Path().apply { moveTo(s.x, s.y); quadraticTo(mid.x, mid.y, e.x, e.y) }
    }

    /** A hand-drawn ellipse that starts top-left and overshoots its own start by ~15%. */
    fun loop(w: Float, h: Float): Path {
        val cx = w / 2 + (a[0] - 0.5f) * w * 0.04f
        val cy = h / 2 + (a[1] - 0.5f) * h * 0.04f
        val rx = w * (0.33f + a[2] * 0.03f)
        val ry = h * (0.31f + a[3] * 0.03f)
        val start = (200 + a[4] * 40) * (Math.PI / 180)
        val sweep = 2 * Math.PI * (1.12 + a[5] * 0.06)
        val steps = 48
        return Path().apply {
            for (i in 0..steps) {
                val t = start + sweep * i / steps
                // Radius drifts outward as the hand goes round, so the ends don't meet.
                val drift = 1f + 0.07f * i / steps
                val x = cx + (rx * drift * cos(t)).toFloat()
                val y = cy + (ry * drift * sin(t)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
    }
}
