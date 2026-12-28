package com.controlxia.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Íconos de línea fina para el panel lateral, dibujados por código (sin archivos), como los de eterDesk. */
@Composable
internal fun SectionIcon(section: Section, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(16.dp)) {
        val line = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val u = size.width
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        fun path(vararg pts: Pair<Float, Float>, close: Boolean = false) = Path().apply {
            pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * u, y * u) else lineTo(x * u, y * u) }
            if (close) close()
        }
        fun DrawScope.round(x: Float, y: Float, w: Float, h: Float, r: Float) =
            drawRoundRect(color, p(x, y), Size(w * u, h * u), CornerRadius(r * u), style = line)
        when (section) {
            Section.ASSISTANT -> {
                // Destello de cuatro puntas y uno chico.
                drawPath(Path().apply {
                    moveTo(0.42f * u, 0.12f * u)
                    quadraticTo(0.48f * u, 0.50f * u, 0.80f * u, 0.56f * u)
                    quadraticTo(0.48f * u, 0.62f * u, 0.42f * u, 0.98f * u)
                    quadraticTo(0.36f * u, 0.62f * u, 0.04f * u, 0.56f * u)
                    quadraticTo(0.36f * u, 0.50f * u, 0.42f * u, 0.12f * u)
                    close()
                }, color, style = line)
                drawLine(color, p(0.82f, 0.06f), p(0.82f, 0.30f), line.width, StrokeCap.Round)
                drawLine(color, p(0.70f, 0.18f), p(0.94f, 0.18f), line.width, StrokeCap.Round)
            }
            Section.LLM -> {
                round(0.22f, 0.22f, 0.56f, 0.56f, 0.10f)
                round(0.38f, 0.38f, 0.24f, 0.24f, 0.03f)
                for (k in listOf(0.38f, 0.62f)) {
                    drawLine(color, p(k, 0.06f), p(k, 0.22f), line.width, StrokeCap.Round)
                    drawLine(color, p(k, 0.78f), p(k, 0.94f), line.width, StrokeCap.Round)
                    drawLine(color, p(0.06f, k), p(0.22f, k), line.width, StrokeCap.Round)
                    drawLine(color, p(0.78f, k), p(0.94f, k), line.width, StrokeCap.Round)
                }
            }
            Section.VOICE -> {
                round(0.36f, 0.06f, 0.28f, 0.52f, 0.14f)
                drawArc(color, 0f, 180f, false, p(0.20f, 0.26f), Size(0.60f * u, 0.50f * u), style = line)
                drawLine(color, p(0.5f, 0.76f), p(0.5f, 0.94f), line.width, StrokeCap.Round)
            }
            Section.LIVE -> listOf(0.10f to 0.35f, 0.30f to 0.18f, 0.50f to 0.05f, 0.70f to 0.18f, 0.90f to 0.35f).forEach { (x, top) ->
                drawLine(color, p(x, top), p(x, 1f - top), line.width, StrokeCap.Round)
            }
            Section.PROGRAMS -> {
                round(0.08f, 0.08f, 0.36f, 0.36f, 0.08f); round(0.56f, 0.08f, 0.36f, 0.36f, 0.08f)
                round(0.08f, 0.56f, 0.36f, 0.36f, 0.08f); round(0.56f, 0.56f, 0.36f, 0.36f, 0.08f)
            }
            Section.PERMISSIONS -> {
                drawPath(Path().apply {
                    moveTo(0.5f * u, 0.05f * u); lineTo(0.88f * u, 0.20f * u)
                    quadraticTo(0.88f * u, 0.78f * u, 0.5f * u, 0.96f * u)
                    quadraticTo(0.12f * u, 0.78f * u, 0.12f * u, 0.20f * u); close()
                }, color, style = line)
                drawPath(path(0.34f to 0.52f, 0.46f to 0.64f, 0.68f to 0.40f), color, style = line)
            }
            Section.PHONE -> {
                round(0.24f, 0.04f, 0.52f, 0.92f, 0.12f)
                drawLine(color, p(0.43f, 0.82f), p(0.57f, 0.82f), line.width, StrokeCap.Round)
            }
            Section.HISTORY -> {
                drawCircle(color, 0.43f * u, p(0.5f, 0.5f), style = line)
                drawPath(path(0.5f to 0.24f, 0.5f to 0.5f, 0.68f to 0.62f), color, style = line)
            }
            Section.PRIVACY -> {
                round(0.16f, 0.44f, 0.68f, 0.50f, 0.10f)
                drawArc(color, 180f, 180f, false, p(0.30f, 0.08f), Size(0.40f * u, 0.56f * u), style = line)
                drawLine(color, p(0.30f, 0.36f), p(0.30f, 0.44f), line.width, StrokeCap.Round)
                drawLine(color, p(0.70f, 0.36f), p(0.70f, 0.44f), line.width, StrokeCap.Round)
            }
            Section.DIAGNOSTICS -> drawPath(
                path(0.04f to 0.55f, 0.28f to 0.55f, 0.40f to 0.20f, 0.58f to 0.85f, 0.70f to 0.55f, 0.96f to 0.55f), color, style = line,
            )
        }
    }
}
