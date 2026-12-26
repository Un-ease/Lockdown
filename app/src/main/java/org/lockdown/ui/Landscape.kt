package org.lockdown.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

internal val FrontRidge = Color(0xFF102632)

// A static panorama. Only the small progress arc needs to change during a session.
@Composable
internal fun Horizon(night: Boolean, progress: Float?) {
    val height = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val artHeight = (height - 560).coerceIn(72, 118).dp
    val sun = if (night) Color(0xFFFFF1CC) else Color(0xFFFFAA57)
    Box(Modifier.fillMaxWidth().height(artHeight)) {
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val w = size.width
            val h = size.height
            val center = Offset(w * .74f, h * .37f)
            val radius = 21.dp.toPx()
            drawCircle(sun.copy(.10f), radius * 2.2f, center)
            drawCircle(sun.copy(.19f), radius * 1.55f, center)
            drawCircle(sun, radius, center)
            if (night) {
                for (i in 1..24) {
                    val point = Offset(w * ((i * 37) % 100) / 100f, h * ((i * i * 17 + 3) % 53) / 100f)
                    if ((point - center).getDistance() > radius * 1.8f) drawCircle(Color.White.copy(.7f), (i % 3 + 1) * .36.dp.toPx(), point)
                }
            } else {
                repeat(3) { i ->
                    val x = w * (.22f + i * .07f)
                    val y = h * listOf(.28f, .17f, .23f)[i]
                    val stroke = Color(0xFF526660)
                    drawLine(stroke, Offset(x - 5.dp.toPx(), y), Offset(x, y + 3.dp.toPx()), 1.4.dp.toPx(), StrokeCap.Round)
                    drawLine(stroke, Offset(x, y + 3.dp.toPx()), Offset(x + 5.dp.toPx(), y), 1.4.dp.toPx(), StrokeCap.Round)
                }
            }
            val back = if (night) Color(0xFF51638A) else Color(0xFFF3B784)
            val mid = if (night) Color(0xFF34516B) else Color(0xFF91B5A4)
            val near = if (night) Color(0xFF1B3949) else Color(0xFF487F74)
            val front = if (night) FrontRidge else Color(0xFF204F4B)
            ridge(back) {
                moveTo(0f, .45f * h)
                cubicTo(w * .26f, h * .88f, w * .44f, h * .12f, w * .64f, h * .51f)
                cubicTo(w * .79f, h * .76f, w * .91f, h * .35f, w, h * .35f)
            }
            ridge(mid) {
                moveTo(0f, h * .37f)
                cubicTo(w * .24f, h * .2f, w * .38f, h * .94f, w * .7f, h * .67f)
                cubicTo(w * .9f, h * .49f, w * .9f, h * .58f, w, h * .49f)
            }
            ridge(near) {
                moveTo(0f, .77f * h)
                cubicTo(w * .32f, h * .46f, w * .47f, h * 1.2f, w, h * .48f)
            }
            ridge(front) {
                moveTo(0f, h * .56f)
                cubicTo(w * .27f, h * .66f, w * .42f, h * 1.25f, w, h * .72f)
            }
            for (i in 0..12) {
                val x = i * .021f
                pine(w * x, h * (.62f + x * .9f), h * (.13f + ((i * 7) % 11) * .024f), front)
            }
            for (i in 0..8) {
                pine(w * (1f - i * .019f), h * (.77f + i * .018f), h * (.18f + i * 5 % 9 * .023f), front)
            }
        }
        if (progress != null) {
            CircularProgressIndicator(
                { progress.coerceIn(0f, 1f) },
                Modifier.align(BiasAlignment(.48f, -.26f)).offset(x = 13.dp, y = (-7).dp).size(54.dp),
                color = if (night) Color.White else Color(0xFF833F20),
                strokeWidth = 3.dp,
                trackColor = Color.White.copy(.38f)
            )
        }
    }
}

private fun DrawScope.ridge(color: Color, crest: Path.() -> Unit) {
    drawPath(
        Path().apply {
            crest()
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        },
        color
    )
}

private fun DrawScope.pine(x: Float, base: Float, height: Float, color: Color) {
    val tree = Path()
    repeat(3) { tier ->
        val width = height * (.09f + tier * .04f)
        val top = base - height + tier * .24f * height
        tree.moveTo(x, top)
        tree.lineTo(x + width, top + .55f * height)
        tree.lineTo(x - width, top + .55f * height)
        tree.close()
    }
    drawPath(tree, color)
}
