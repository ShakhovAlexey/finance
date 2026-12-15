package com.shakhov.familysteps.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Кольцо прогресса к цели. */
@Composable
fun Ring(progress: Float, size: Dp, content: @Composable () -> Unit) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = 10.dp.toPx()
            val inset = w / 2
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(track, -90f, 360f, false, Offset(inset, inset), s, style = Stroke(w, cap = StrokeCap.Round))
            val sweep = 360f * progress.coerceIn(0f, 1f)
            if (sweep > 0) drawArc(color, -90f, sweep, false, Offset(inset, inset), s, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

/** Почасовые столбики. Рабочие часы — другим цветом. */
@Composable
fun HourBars(values: IntArray, work: BooleanArray? = null, modifier: Modifier = Modifier, watch: BooleanArray? = null) {
    val base = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(80.dp).clipToBounds()) {
            // максимум считаем в момент рисования: массив обновляется на лету
            val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
            val n = 24
            val gap = 3.dp.toPx()
            val bw = (size.width - gap * (n - 1)) / n
            for (i in 0 until n) {
                val h = ((values[i].toFloat() / max) * size.height).coerceAtMost(size.height)
                val x = i * (bw + gap)
                drawRoundRect(empty, Offset(x, size.height - 2.dp.toPx()), Size(bw, 2.dp.toPx()), CornerRadius(2f))
                if (h > 0) {
                    val c = if (work != null && work[i]) WorkColor else base
                    drawRoundRect(c, Offset(x, size.height - h), Size(bw, h), CornerRadius(3.dp.toPx()))
                }
            }
        }
        if (watch != null && watch.any { it }) {
            val dot = MaterialTheme.colorScheme.tertiary
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val n = 24
                val gap = 3.dp.toPx()
                val bw = (size.width - gap * (n - 1)) / n
                for (i in 0 until n) if (watch[i]) {
                    drawCircle(dot, 2.5.dp.toPx(), Offset(i * (bw + gap) + bw / 2, size.height / 2))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "24").forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Столбики по дням (слева старые). */
@Composable
fun DayBars(values: List<Int>, labels: List<String>, goal: Int, modifier: Modifier = Modifier) {
    val base = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val line = MaterialTheme.colorScheme.outline
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(120.dp).clipToBounds()) {
            val max = maxOf(values.maxOrNull() ?: 0, goal).coerceAtLeast(1)
            val n = values.size.coerceAtLeast(1)
            val gap = 6.dp.toPx()
            val bw = (size.width - gap * (n - 1)) / n
            val gy = size.height - goal.toFloat() / max * size.height
            drawLine(line, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx())
            values.forEachIndexed { i, v ->
                val h = v.toFloat() / max * size.height
                val c: Color = if (v >= goal) base else dim
                if (h > 0) drawRoundRect(c, Offset(i * (bw + gap), size.height - h), Size(bw, h), CornerRadius(4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEach {
                Text(
                    it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}
