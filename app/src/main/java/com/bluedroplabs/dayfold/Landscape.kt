package com.bluedroplabs.dayfold

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.random.Random

/** The same sunset palette is used for the launcher and the sign-in illustration. */
@Composable
fun Landscape(modifier: Modifier) {
    Canvas(modifier) {
        val factor = maxOf(size.width / 420f, size.height / 200f)
        translate((size.width - 420 * factor) / 2, (size.height - 200 * factor) / 2) {
            scale(factor, Offset.Zero) {
                drawRect(Brush.verticalGradient(listOf(Color(0xffec8f79), Color(0xffffcc8f),
                    Color(0xffffe4b6)), endY = 135f), size = androidx.compose.ui.geometry.Size(420f, 200f))
                drawCircle(Color(0xfffff0c4), 33f, Offset(263f, 69f))
                fun land(color: Long, vararg points: Int) {
                    val p = Path().apply {
                        moveTo(0f, 200f)
                        for (i in points.indices step 2) lineTo(points[i].toFloat(), points[i + 1].toFloat())
                        lineTo(420f, 200f)
                        close()
                    }
                    drawPath(p, Color(color))
                }
                land(0xffea9471, 0,72, 80,87, 136,54, 157,71, 169,69, 225,107, 267,87, 281,93,
                    337,48, 368,70, 394,55, 420,50)
                land(0xffce695b, 0,75, 60,54, 103,84, 119,80, 189,110, 221,116, 276,99, 289,105,
                    310,93, 316,95, 374,63, 420,80)
                land(0xff995165, 0,67, 21,65, 84,103, 101,100, 145,117, 230,127, 294,115, 343,93, 361,96, 420,60)
                drawRect(Brush.verticalGradient(listOf(Color(0xfff9b185), Color(0xff995165)), startY = 127f, endY = 184f),
                    Offset(0f, 127f), androidx.compose.ui.geometry.Size(420f, 73f))
                val random = Random(15)
                repeat(52) {
                    val y = 128f + random.nextFloat() * 42f
                    val x = 255f + (random.nextFloat() - .5f) * (y - 101f)
                    drawLine(Color(0xaaffd696), Offset(x, y), Offset(x + random.nextFloat() * 20, y), 1.2f)
                }
                land(0xff673e5a, 0,92, 65,109, 120,135, 175,140, 208,150, 128,156, 0,176, 0,200, 420,200)
                land(0xff513450, 0,200, 150,200, 322,151, 267,146, 331,127, 382,104, 420,92)
                land(0xff29283e, 0,125, 58,151, 91,155, 158,183, 205,195, 334,165, 398,120, 420,117)
                repeat(78) {
                    val left = it % 2 == 0
                    val d = random.nextFloat() * 135
                    val x = if (left) d else 420 - d
                    val y = if (left) 133 + d * .39f else 117 + d * .53f
                    val h = (1 - d / 160) * (13 + random.nextFloat() * 38)
                    for (j in 0..3) {
                        val tip = y - h + j * h * .19f
                        val spread = h * (.065f + j * .03f)
                        drawPath(Path().apply {
                            moveTo(x, tip); lineTo(x - spread, tip + h * .53f)
                            lineTo(x + spread, tip + h * .53f); close()
                        }, Color(0xff29283e))
                    }
                }
                for ((x,y) in listOf(156f to 35f, 179f to 43f, 193f to 26f)) {
                    drawPath(Path().apply {
                        moveTo(x-7, y-3); quadraticTo(x-2, y-3, x, y+1)
                        quadraticTo(x+3, y-4, x+8, y-4)
                    }, Color(0xff673e5a), style = Stroke(1.6f, cap = StrokeCap.Round))
                }
            }
        }
    }
}
