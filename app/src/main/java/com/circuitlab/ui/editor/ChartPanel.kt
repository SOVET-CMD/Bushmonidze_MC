package com.circuitlab.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.circuitlab.ui.theme.MeterColor
import com.circuitlab.ui.theme.WireGlow

/**
 * График напряжения во времени (осциллограф для щупа):
 * оси, подписи мин/макс и время, линия сигнала.
 */
@Composable
fun ChartPanel(
    title: String,
    times: DoubleArray,
    values: DoubleArray,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MeterColor,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClose) {
                    Text("Скрыть щуп", fontSize = 12.sp)
                }
            }
            val minValue = values.minOrNull() ?: 0.0
            val maxValue = values.maxOrNull() ?: 0.0
            val tEnd = times.lastOrNull() ?: 0.0
            Text(
                "min ${formatAxis(minValue)} В · max ${formatAxis(maxValue)} В · t = ${formatAxis(tEnd)} с",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(6.dp))
            ChartCanvas(
                times = times,
                values = values,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
            )
        }
    }
}

@Composable
private fun ChartCanvas(times: DoubleArray, values: DoubleArray, modifier: Modifier = Modifier) {
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(modifier = modifier) {
        // Отступы и линии — в пикселях с поправкой на плотность: подписи (sp)
        // масштабируются сами, поэтому поля должны расти вместе с ними.
        val d = density
        val padLeft = 52f * d
        val padRight = 10f * d
        val padTop = 10f * d
        val padBottom = 24f * d
        val chartW = size.width - padLeft - padRight
        val chartH = size.height - padTop - padBottom
        if (chartW <= 0f || chartH <= 0f || times.isEmpty() || values.isEmpty()) return@Canvas

        var minV = values.minOrNull()!!
        var maxV = values.maxOrNull()!!
        if (maxV - minV < 1e-9) {
            // Постоянное значение — расширяем диапазон для читаемости.
            val pad = if (absD(maxV) > 1e-9) absD(maxV) * 0.1 else 1.0
            minV -= pad
            maxV += pad
        }
        val tMax = maxOf(times.last(), 1e-12)

        val labelStyle = TextStyle(color = Color(0xFF9E9E9E), fontSize = 10.sp)

        fun toScreen(t: Double, v: Double): Offset {
            val x = padLeft + (t / tMax).toFloat() * chartW
            val y = padTop + (1.0 - (v - minV) / (maxV - minV)).toFloat() * chartH
            return Offset(x, y)
        }

        // Оси.
        drawLine(
            color = Color(0xFF4A4A55),
            start = Offset(padLeft, padTop),
            end = Offset(padLeft, padTop + chartH),
            strokeWidth = 1.5f * d,
        )
        drawLine(
            color = Color(0xFF4A4A55),
            start = Offset(padLeft, padTop + chartH),
            end = Offset(padLeft + chartW, padTop + chartH),
            strokeWidth = 1.5f * d,
        )

        // Нулевая линия (если попадает в диапазон).
        if (minV < 0.0 && maxV > 0.0) {
            val zeroY = toScreen(0.0, 0.0).y
            drawLine(
                color = Color(0xFF3A3A45),
                start = Offset(padLeft, zeroY),
                end = Offset(padLeft + chartW, zeroY),
                strokeWidth = 1f * d,
            )
        }

        // Сигнал.
        val path = Path()
        val step = maxOf(1, values.size / 512)
        var index = 0
        for (i in values.indices step step) {
            val p = toScreen(times[i], values[i])
            if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            index++
        }
        // Последняя точка — обязательно.
        val last = toScreen(times.last(), values.last())
        if (index == 0) path.moveTo(last.x, last.y) else path.lineTo(last.x, last.y)
        drawPath(path, WireGlow, style = Stroke(width = 2.2f * d, cap = StrokeCap.Round))

        // Подписи осей.
        val topLabel = textMeasurer.measure(formatAxis(maxV), labelStyle)
        drawText(topLabel, topLeft = Offset(4f * d, padTop - 2f * d))
        val bottomLabel = textMeasurer.measure(formatAxis(minV), labelStyle)
        drawText(bottomLabel, topLeft = Offset(4f * d, padTop + chartH - bottomLabel.size.height))
        val tLabel = textMeasurer.measure("${formatAxis(tMax)} с", labelStyle)
        drawText(
            tLabel,
            topLeft = Offset(padLeft + chartW - tLabel.size.width, padTop + chartH + 6f * d),
        )
        val tZero = textMeasurer.measure("0", labelStyle)
        drawText(tZero, topLeft = Offset(padLeft - 4f * d, padTop + chartH + 6f * d))
    }
}

private fun absD(v: Double): Double = if (v < 0) -v else v

private fun formatAxis(v: Double): String {
    val abs = absD(v)
    val scaled = when {
        abs >= 1e3 -> v / 1e3
        abs >= 1e-3 -> v
        else -> v * 1e3
    }
    val unit = when {
        abs >= 1e3 -> "к"
        abs >= 1e-3 -> ""
        else -> "м"
    }
    val rounded = Math.round(scaled * 1000.0) / 1000.0
    val text = rounded.toString().let { if (it.endsWith(".0")) it.dropLast(2) else it }
    return "$text$unit"
}
