// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

package ro.aitdigital.medtrack.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* Graficele din aplicația inițială (MedGraphics.tsx), redesenate cu Canvas */

private fun svg(d: String): Path = PathParser().parsePathString(d).toPath()

/** Gradient pe „bounding box” ca în SVG (x1,y1 → x2,y2 relative) */
private fun Path.bboxGradient(x2: Float, y2: Float, vararg stops: Pair<Float, Color>): Brush {
    val b = getBounds()
    return Brush.linearGradient(
        *stops, start = Offset(b.left, b.top),
        end = Offset(b.left + b.width * x2, b.top + b.height * y2),
    )
}

private val PILL_BOTTOM = svg("M11.6 17.5h12.8v6.2a6.4 6.4 0 0 1-12.8 0v-6.2Z")
private val PILL_TOP = svg("M10.8 11.2a7.2 7.2 0 0 1 14.4 0v6.6a1.1 1.1 0 0 1-1.1 1.1H11.9a1.1 1.1 0 0 1-1.1-1.1v-6.6Z")
private val PILL_SHINE = svg("M13.6 9.5c-.5 1.1-.6 2.6-.6 6.2v7.6")

/** Capsulă 3D: plină (teal + alb perlat) = luată, goală (sticlă mată) = de luat */
@Composable
fun PillIcon(filled: Boolean, size: Dp = 34.dp) {
    val p = P
    Canvas(Modifier.size(size)) {
        withTransform({ scale(this@Canvas.size.width / 36f, this@Canvas.size.height / 36f, Offset.Zero); rotate(-40f, Offset(18f, 18f)) }) {
            if (filled) {
                drawPath(PILL_BOTTOM, PILL_BOTTOM.bboxGradient(1f, 0.2f, 0f to Color.White, 0.55f to Color(0xFFE2E8F0), 1f to Color(0xFF94A3B8)))
                drawRect(Color(0xFF0F172A).copy(alpha = 0.14f), Offset(11.6f, 17.5f), Size(12.8f, 2f))
                drawPath(PILL_TOP, PILL_TOP.bboxGradient(1f, 0.2f,
                    0f to Color(0xFFCCFBF1), 0.35f to Color(0xFF2DD4BF), 0.75f to Color(0xFF0D9488), 1f to Color(0xFF115E59)))
                drawPath(PILL_SHINE, Color.White.copy(alpha = 0.78f), style = Stroke(2.1f, cap = StrokeCap.Round))
                drawCircle(Color.White.copy(alpha = 0.92f), 1.2f, Offset(14.2f, 7.6f))
            } else {
                val glass = Brush.linearGradient(
                    listOf(
                        (if (p.dark) Color(0xFF52525B) else Color(0xFFCBD5E1)).copy(alpha = 0.45f),
                        (if (p.dark) Color(0xFF27272A) else Color(0xFF94A3B8)).copy(alpha = 0.12f),
                    ),
                    start = Offset(11f, 4.5f), end = Offset(25f, 31.5f),
                )
                val r = CornerRadius(7f)
                drawRoundRect(glass, Offset(11f, 4.5f), Size(14f, 27f), r, alpha = 0.72f)
                drawRoundRect(p.textSecondary, Offset(11f, 4.5f), Size(14f, 27f), r, alpha = 0.72f, style = Stroke(1.5f))
                listOf(Triple(15.2f, 21.5f, 1.4f) to 0.45f, Triple(19.6f, 23.2f, 1.6f) to 0.38f,
                    Triple(17.2f, 26.4f, 1.3f) to 0.48f, Triple(20.6f, 19.8f, 1.1f) to 0.32f)
                    .forEach { (c, a) -> drawCircle(p.textSecondary.copy(alpha = a), c.third, Offset(c.first, c.second)) }
                drawLine(p.textSecondary.copy(alpha = 0.38f), Offset(11.2f, 17.8f), Offset(24.8f, 17.8f), 1.2f)
                drawLine(Color.White.copy(alpha = if (p.dark) 0.3f else 0.7f), Offset(14f, 9.2f), Offset(14f, 16f), 1.6f, StrokeCap.Round)
            }
        }
    }
}

/** Inel de progres (stil Apple Health) cu „luate/total azi” în centru */
@Composable
fun ProgressRing(percent: Int, taken: Int, total: Int) {
    val p = P
    Box(Modifier.size(82.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 82f
            val r = 34f * k
            val tl = Offset(41f * k - r, 41f * k - r)
            val st = Stroke(7f * k, cap = StrokeCap.Round)
            drawCircle(p.surfaceAlt, r, center, style = Stroke(7f * k))
            drawArc(p.primary, -90f, 360f * percent.coerceIn(0, 100) / 100f, false, tl, Size(2 * r, 2 * r), style = st)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$taken/$total", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("azi", color = p.textSecondary, fontSize = 10.sp)
        }
    }
}

/** Grafic cu bare verticale pe 7 zile + linie punctată pentru medie */
@Composable
fun WeekChart(values: List<Int>, labels: List<String>) {
    val p = P
    val tm = rememberTextMeasurer()
    val vals = if (values.size == 7) values else List(7) { 0 }
    Canvas(Modifier.fillMaxWidth().height(122.dp)) {
        val d = density
        val padL = 8 * d; val padR = 32 * d; val padT = 10 * d; val padB = 24 * d
        val w = size.width; val h = size.height
        val plotW = maxOf(w - padL - padR, 120 * d); val plotH = h - padT - padB
        val barW = 14 * d; val step = plotW / 7
        val avg = vals.sum() / 7
        listOf(0f to 0.55f, 0.5f to 0.35f, 1f to 0.7f).forEach { (f, a) ->
            drawLine(p.border.copy(alpha = a), Offset(padL, padT + plotH * f), Offset(padL + plotW, padT + plotH * f), d)
        }
        listOf("100%" to 0f, "50%" to 0.5f, "0%" to 1f).forEach { (t, f) ->
            val r = tm.measure(t, TextStyle(fontSize = 9.sp, color = p.textSecondary.copy(alpha = 0.7f)))
            drawText(r, topLeft = Offset(w - r.size.width - 2 * d, padT + plotH * f - r.size.height / 2))
        }
        vals.forEachIndexed { i, raw ->
            val v = raw.coerceIn(0, 100)
            val cx = padL + step * i + step / 2
            val x = cx - barW / 2
            val today = i == 6
            drawRoundRect(p.surfaceAlt.copy(alpha = if (p.dark) 0.65f else 0.85f), Offset(x, padT), Size(barW, plotH), CornerRadius(5 * d))
            val barH = if (v > 0) maxOf(6 * d, v / 100f * plotH) else 0f
            if (barH > 0) {
                val fill = when {
                    today || v >= 100 -> p.primary
                    p.dark -> Color(0xFF3F3F46)
                    else -> Color(0xFFCBD5E1)
                }
                drawRoundRect(fill.copy(alpha = if (today) 1f else if (v >= 100) 0.55f else 0.9f),
                    Offset(x, padT + plotH - barH), Size(barW, barH), CornerRadius(5 * d))
            }
            val r = tm.measure(labels.getOrElse(i) { "" }, TextStyle(fontSize = 11.sp,
                fontWeight = if (today) FontWeight.Bold else FontWeight.Medium, color = if (today) p.text else p.textSecondary))
            drawText(r, topLeft = Offset(cx - r.size.width / 2, h - r.size.height - 2 * d))
        }
        if (avg in 1..99) {
            val y = padT + plotH * (1 - avg / 100f)
            drawLine(p.textSecondary.copy(alpha = 0.55f), Offset(padL, y), Offset(padL + plotW, y), d,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * d, 3 * d)))
        }
    }
}

private fun drawerPath(y: Float) = svg(
    "M 11 ${y + 3} Q 11 $y 14 $y L 26 $y Q 28 $y 28.5 ${y + 2} Q 29.5 ${y + 4.2f} 32 ${y + 4.2f} L 42 ${y + 4.2f} " +
        "Q 44.5 ${y + 4.2f} 45.5 ${y + 2} Q 46 $y 48 $y L 60 $y Q 63 $y 63 ${y + 3} L 63 ${y + 13} Q 63 ${y + 16} 60 ${y + 16} " +
        "L 14 ${y + 16} Q 11 ${y + 16} 11 ${y + 13} Z"
)
private val DRAWERS = listOf(34f, 52f, 70f).map { drawerPath(it) }

/** Vedere din față a cutiei Smart Pillbox: ecran OLED cu ora, 4 butoane, 3 sertare cu LED-uri */
@Composable
fun PillboxIllustration(online: Boolean, virtualMode: Boolean, ringingSlot: Int?, takenSlots: List<Boolean>, timeText: String) {
    val p = P
    val tm = rememberTextMeasurer()
    val active = online && !virtualMode
    val bodyTop = if (p.dark) Color(0xFF333339) else Color(0xFFEFECE8)
    val bodyBot = if (p.dark) Color(0xFF222227) else Color(0xFFDCD8D2)
    val drawerFill = if (p.dark) Color(0xFF2C2C33) else Color(0xFFF7F5F2)
    val drawerStroke = if (p.dark) Color(0xFF18181B) else Color(0xFFC7C2BA)
    val bodyStroke = when { virtualMode -> p.textSecondary; active -> p.primary; p.dark -> Color(0xFF44444C); else -> Color(0xFFBDB8B0) }
    val screenText = if (virtualMode) "VIRTUAL" else if (online) timeText else "--:--"

    Canvas(Modifier.size(84.dp, 96.dp)) {
        val k = size.width / 84f
        withTransform({ scale(k, k, Offset.Zero) }) {
            drawRoundRect(if (p.dark) Color(0xFF09090B) else Color(0xFF52525B), Offset(11f, 89f), Size(62f, 4f), CornerRadius(2f), alpha = if (virtualMode) 0.3f else 0.7f)
            val bodyAlpha = if (virtualMode) 0.72f else 1f
            drawRoundRect(Brush.verticalGradient(listOf(bodyTop, bodyBot), 4f, 91f), Offset(4f, 4f), Size(76f, 87f), CornerRadius(13f), alpha = bodyAlpha)
            drawRoundRect(bodyStroke, Offset(4f, 4f), Size(76f, 87f), CornerRadius(13f), alpha = bodyAlpha,
                style = Stroke(if (active) 1.4f else 1.1f, pathEffect = if (virtualMode) PathEffect.dashPathEffect(floatArrayOf(4f, 3f)) else null))
            drawRoundRect(Color(0xFF09090B), Offset(11f, 12f), Size(40f, 17f), CornerRadius(4.5f))
            drawRoundRect(drawerStroke, Offset(11f, 12f), Size(40f, 17f), CornerRadius(4.5f), style = Stroke(0.8f))
            listOf(58f to 16.5f, 68f to 16.5f, 58f to 24.5f, 68f to 24.5f).forEach { (x, y) ->
                drawCircle(if (p.dark) Color(0xFF141418) else Color(0xFF27272A), 2.5f, Offset(x, y))
            }
            DRAWERS.forEachIndexed { idx, path ->
                val y = 34f + idx * 18f
                val ringing = active && ringingSlot == idx + 1
                val taken = takenSlots.getOrElse(idx) { false }
                val led = when {
                    !active -> if (p.dark) Color(0xFF52525B) else Color(0xFFA1A1AA)
                    ringing -> Color(0xFFF59E0B)
                    taken -> Color(0xFF10B981)
                    else -> p.primary
                }
                drawPath(path, drawerFill)
                drawPath(path, if (ringing) Color(0xFFF59E0B) else drawerStroke, style = Stroke(if (ringing) 1.3f else 0.85f))
                drawRoundRect(led, Offset(68.5f, y + 1.5f), Size(4.2f, 13f), CornerRadius(2.1f), alpha = if (!active) 0.45f else if (taken) 0.85f else 1f)
            }
        }
        // textul ecranului OLED (desenat în pixeli reali ca să fie clar)
        val r = tm.measure(screenText, TextStyle(fontSize = if (virtualMode) 7.5.sp else 9.5.sp, fontWeight = FontWeight.Bold,
            color = if (active) Color(0xFF2DD4BF) else Color(0xFF71717A)))
        drawText(r, topLeft = Offset(31f * k - r.size.width / 2, 20.5f * k - r.size.height / 2))
    }
}
