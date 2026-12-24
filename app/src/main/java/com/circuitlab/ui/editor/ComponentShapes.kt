package com.circuitlab.ui.editor

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import com.circuitlab.domain.engine.DiodeModel
import com.circuitlab.domain.engine.SimulationResult
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.domain.model.Pin
import com.circuitlab.ui.theme.ComponentStroke
import com.circuitlab.ui.theme.LedOff
import com.circuitlab.ui.theme.LedOn
import com.circuitlab.ui.theme.MeterColor
import com.circuitlab.ui.theme.SelectionColor
import com.circuitlab.ui.theme.WireColor
import com.circuitlab.ui.theme.WireGlow
import kotlin.math.abs

/**
 * Геометрия и отрисовка компонентов схемы.
 * Мировые координаты: 1 клетка сетки = [CELL] px. Положения пинов
 * задаются в модели ([Component.localPin]) — здесь только перевод
 * в пиксели и вращение.
 */
object ComponentShapes {
    const val CELL = 40f
    const val PIN_DISTANCE = 1.5f * CELL
    const val PIN_HIT_RADIUS = 0.45f * CELL

    /** Мировая позиция пина с учётом поворота компонента. */
    fun pinPosition(component: Component, pinIndex: Int): Offset {
        val (gx, gy) = component.pinPosition(Pin(pinIndex))
        return Offset((gx * CELL).toFloat(), (gy * CELL).toFloat())
    }

    /** Центр компонента в мировых координатах. */
    fun center(component: Component): Offset = Offset(component.x * CELL, component.y * CELL)

    /** Форматирование номинала для подписи на схеме (русские единицы). */
    fun formatValue(type: ComponentType, value: Double): String {
        if (!type.hasValue) return ""
        val unit = when (type) {
            ComponentType.RESISTOR, ComponentType.POTENTIOMETER -> "Ом"
            ComponentType.CAPACITOR -> "Ф"
            ComponentType.INDUCTOR -> "Гн"
            ComponentType.DC_VOLTAGE_SOURCE, ComponentType.SINUSOIDAL_SOURCE -> "В"
            ComponentType.DC_CURRENT_SOURCE -> "А"
            ComponentType.TRANSISTOR_NPN, ComponentType.TRANSISTOR_PNP -> ""
            ComponentType.MOSFET_N -> "В"
            else -> ""
        }
        val scaled: Pair<Double, String> = when (type) {
            ComponentType.TRANSISTOR_NPN, ComponentType.TRANSISTOR_PNP ->
                value to "" // β без размерности
            else -> when {
                value >= 1e6 -> (value / 1e6) to "М"
                value >= 1e3 -> (value / 1e3) to "к"
                value >= 1.0 -> value to ""
                value >= 1e-3 -> (value * 1e3) to "м"
                value * 1e6 >= 1.0 -> (value * 1e6) to "мк"
                else -> (value * 1e9) to "н"
            }
        }
        val number = trimNumber(scaled.first)
        return "$number ${scaled.second}$unit".trim()
    }

    /** Номинал для текстового поля: обычный десятичный вид. */
    fun formatEditable(value: Double): String {
        val plain = java.math.BigDecimal(value).toPlainString()
        return if (plain.contains('.')) {
            plain.trimEnd('0').trimEnd('.').ifEmpty { "0" }
        } else {
            plain
        }
    }

    private fun trimNumber(v: Double): String {
        val rounded = Math.round(v * 1000.0) / 1000.0
        val text = rounded.toString()
        return if (text.endsWith(".0")) text.dropLast(2) else text
    }

    // ------------------------------------------------------------------
    // Отрисовка
    // ------------------------------------------------------------------

    fun drawCircuitComponent(
        scope: DrawScope,
        component: Component,
        selected: Boolean,
        simulation: SimulationResult?,
        textMeasurer: TextMeasurer,
    ) {
        val center = center(component)
        scope.rotate(degrees = component.rotation.toFloat(), pivot = center) {
            drawComponentShape(this, component, simulation, textMeasurer)
        }
        if (selected) {
            drawSelection(scope, component)
        }
        drawLabel(scope, component, simulation, textMeasurer)
    }

    private fun drawComponentShape(
        scope: DrawScope,
        component: Component,
        simulation: SimulationResult?,
        textMeasurer: TextMeasurer,
    ) {
        val stroke = Stroke(width = 3f, cap = StrokeCap.Round)
        val c = center(component)
        val lit = simulation?.ledStates?.get(component.id) == true

        when (component.type) {
            ComponentType.RESISTOR -> drawResistorShape(scope, c, stroke)

            ComponentType.POTENTIOMETER -> {
                drawResistorShape(scope, c, stroke)
                // Стрелка ползунка: от пина W (0, −1.5) к точке position.
                val wiperX = c.x - CELL + 2 * CELL * component.position.toFloat().coerceIn(0f, 1f)
                scope.drawLine(
                    color = MeterColor,
                    start = Offset(c.x, c.y - PIN_DISTANCE),
                    end = Offset(wiperX, c.y - 16f),
                    strokeWidth = 2.5f,
                    cap = StrokeCap.Round,
                )
                val arrow = Path().apply {
                    moveTo(wiperX, c.y - 10f)
                    lineTo(wiperX - 6f, c.y - 20f)
                    lineTo(wiperX + 6f, c.y - 20f)
                    close()
                }
                scope.drawPath(arrow, MeterColor)
            }

            ComponentType.DC_VOLTAGE_SOURCE -> {
                scope.drawLead(c, -PIN_DISTANCE, -26f)
                scope.drawLead(c, 26f, PIN_DISTANCE)
                scope.drawCircleCentered(c, 26f, ComponentStroke, stroke)
                scope.drawLineLocal(c, 8f, -8f, 8f, 8f, ComponentStroke, 2.5f)
                scope.drawLineLocal(c, 0f, 0f, 16f, 0f, ComponentStroke, 2.5f)
                scope.drawLineLocal(c, -16f, 0f, -8f, 0f, ComponentStroke, 2.5f)
            }

            ComponentType.SINUSOIDAL_SOURCE -> {
                scope.drawLead(c, -PIN_DISTANCE, -26f)
                scope.drawLead(c, 26f, PIN_DISTANCE)
                scope.drawCircleCentered(c, 26f, ComponentStroke, stroke)
                // Синусоида внутри окружности.
                val wave = Path().apply {
                    moveTo(c.x - 15f, c.y)
                    cubicTo(c.x - 8f, c.y - 14f, c.x - 2f, c.y - 14f, c.x + 5f, c.y)
                    cubicTo(c.x + 12f, c.y + 14f, c.x + 15f, c.y + 8f, c.x + 17f, c.y + 4f)
                }
                scope.drawPath(wave, ComponentStroke, style = Stroke(width = 2.5f, cap = StrokeCap.Round))
            }

            ComponentType.DC_CURRENT_SOURCE -> {
                scope.drawLead(c, -PIN_DISTANCE, -26f)
                scope.drawLead(c, 26f, PIN_DISTANCE)
                scope.drawCircleCentered(c, 26f, ComponentStroke, stroke)
                scope.drawLineLocal(c, -12f, 0f, 12f, 0f, ComponentStroke, 2.5f)
                scope.drawLineLocal(c, 4f, -7f, 12f, 0f, ComponentStroke, 2.5f)
                scope.drawLineLocal(c, 4f, 7f, 12f, 0f, ComponentStroke, 2.5f)
            }

            ComponentType.GROUND -> {
                scope.drawLead(c, -PIN_DISTANCE, 0f)
                scope.drawLineLocal(c, 0f, 0f, 0f, 14f, ComponentStroke, 3f)
                scope.drawLineLocal(c, -16f, 14f, 16f, 14f, ComponentStroke, 3f)
                scope.drawLineLocal(c, -10f, 22f, 10f, 22f, ComponentStroke, 3f)
                scope.drawLineLocal(c, -5f, 30f, 5f, 30f, ComponentStroke, 3f)
            }

            ComponentType.CAPACITOR -> {
                scope.drawLead(c, -PIN_DISTANCE, -14f)
                scope.drawLead(c, 14f, PIN_DISTANCE)
                scope.drawLineLocal(c, -14f, -22f, -14f, 22f, ComponentStroke, 3.5f)
                scope.drawLineLocal(c, 14f, -22f, 14f, 22f, ComponentStroke, 3.5f)
            }

            ComponentType.INDUCTOR -> {
                scope.drawLead(c, -PIN_DISTANCE, -CELL)
                val path = Path()
                path.moveTo(c.x - CELL, c.y)
                var x = c.x - CELL
                for (i in 0 until 4) {
                    appendSemicircleUp(path, x, c.y, CELL / 4)
                    x += CELL / 2
                }
                scope.drawPath(path, ComponentStroke, style = stroke)
                scope.drawLead(c, CELL, PIN_DISTANCE)
            }

            ComponentType.DIODE, ComponentType.LED -> {
                scope.drawLead(c, -PIN_DISTANCE, -14f)
                scope.drawLead(c, 14f, PIN_DISTANCE)
                val triangle = Path().apply {
                    moveTo(c.x - 14f, c.y - 18f)
                    lineTo(c.x - 14f, c.y + 18f)
                    lineTo(c.x + 12f, c.y)
                    close()
                }
                if (component.type == ComponentType.LED) {
                    val glowColor = if (lit) LedOn else LedOff.copy(alpha = 0.35f)
                    if (lit) {
                        scope.drawCircle(color = LedOn.copy(alpha = 0.18f), radius = 34f, center = c)
                    }
                    scope.drawPath(triangle, glowColor)
                    scope.drawLineLocal(c, 12f, -20f, 12f, 20f, glowColor, 3.5f)
                    if (lit) {
                        scope.drawLineLocal(c, 16f, -26f, 26f, -34f, LedOn, 2.5f)
                        scope.drawLineLocal(c, 22f, -20f, 32f, -28f, LedOn, 2.5f)
                    }
                } else {
                    scope.drawPath(triangle, ComponentStroke)
                    scope.drawLineLocal(c, 12f, -20f, 12f, 20f, ComponentStroke, 3.5f)
                }
            }

            ComponentType.TRANSISTOR_NPN, ComponentType.TRANSISTOR_PNP ->
                drawTransistorShape(scope, c, component.type == ComponentType.TRANSISTOR_NPN)

            ComponentType.MOSFET_N -> drawMosfetShape(scope, c)

            ComponentType.OPAMP -> drawOpAmpShape(scope, c)

            ComponentType.SWITCH -> {
                val color = ComponentStroke
                scope.drawCircle(color = color, radius = 4f, center = Offset(c.x - PIN_DISTANCE, c.y))
                scope.drawCircle(color = color, radius = 4f, center = Offset(c.x + PIN_DISTANCE, c.y))
                if (component.closed) {
                    scope.drawLineLocal(c, -PIN_DISTANCE, 0f, PIN_DISTANCE, 0f, color, 3f)
                } else {
                    scope.drawLineLocal(c, -PIN_DISTANCE, 0f, PIN_DISTANCE - 10f, -30f, color, 3f)
                }
            }

            ComponentType.VOLTMETER, ComponentType.AMMETER -> {
                scope.drawLead(c, -PIN_DISTANCE, -30f)
                scope.drawLead(c, 30f, PIN_DISTANCE)
                scope.drawCircleCentered(c, 30f, MeterColor, stroke)
                val symbol = if (component.type == ComponentType.VOLTMETER) "V" else "A"
                // Размер в мировых пикселях (11…24 px ≈ dp при масштабе = плотность).
                val style = with(scope) {
                    TextStyle(color = MeterColor, fontSize = 24f.toSp(), fontWeight = FontWeight.Bold)
                }
                val measured = measure(textMeasurer, symbol, style)
                scope.drawText(
                    textMeasurer = textMeasurer,
                    text = symbol,
                    topLeft = Offset(c.x - measured.width / 2, c.y - measured.height / 2),
                    style = style,
                )
            }
        }
    }

    private fun drawResistorShape(scope: DrawScope, c: Offset, stroke: Stroke) {
        scope.drawLead(c, -PIN_DISTANCE, -CELL)
        scope.drawLead(c, CELL, PIN_DISTANCE)
        val path = Path()
        path.moveTo(c.x - CELL, c.y)
        val segments = 6
        val width = 2 * CELL / segments
        var x = c.x - CELL
        for (i in 0 until segments) {
            val dir = if (i % 2 == 0) -1 else 1
            path.lineTo(x + width / 2, c.y + dir * 12f)
            x += width / 2
            path.lineTo(x + width / 2, c.y - dir * 12f)
            x += width / 2
        }
        path.lineTo(c.x + CELL, c.y)
        scope.drawPath(path, ComponentStroke, style = stroke)
    }

    /** Биполярный транзистор: база слева, коллектор сверху, эмиттер снизу. */
    private fun drawTransistorShape(scope: DrawScope, c: Offset, npn: Boolean) {
        val stroke = Stroke(width = 3f, cap = StrokeCap.Round)
        // Корпус.
        scope.drawCircle(color = ComponentStroke.copy(alpha = 0.35f), radius = 46f, center = c, style = Stroke(width = 1.5f))
        // База: пин слева → вертикальная перемычка.
        scope.drawLineLocal(c, -PIN_DISTANCE, 0f, -16f, 0f, ComponentStroke, 3f)
        scope.drawLineLocal(c, -16f, -26f, -16f, 26f, ComponentStroke, 3.5f)
        // Коллектор: из перемычки вверх к пину (0, −1.5).
        scope.drawLineLocal(c, -16f, -10f, 0f, -44f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 0f, -44f, 0f, -PIN_DISTANCE, ComponentStroke, 3f)
        // Эмиттер: вниз к пину (0, +1.5) со стрелкой.
        val emitStart = Offset(c.x - 16f, c.y + 10f)
        val emitEnd = Offset(c.x, c.y + 44f)
        scope.drawLine(
            color = ComponentStroke,
            start = emitStart,
            end = emitEnd,
            strokeWidth = 3f,
            cap = StrokeCap.Round,
        )
        scope.drawLineLocal(c, 0f, 44f, 0f, PIN_DISTANCE, ComponentStroke, 3f)
        // Стрелка на эмиттере: NPN — наружу (к эмиттеру), PNP — к базе.
        val dx = emitEnd.x - emitStart.x
        val dy = emitEnd.y - emitStart.y
        val len = kotlin.math.sqrt(dx * dx + dy * dy)
        if (len > 1f) {
            val ux = dx / len
            val uy = dy / len
            val px = -uy
            val py = ux
            // Точка на 60% длины ветви.
            val t = 0.62f
            val tip = Offset(emitStart.x + dx * t, emitStart.y + dy * t)
            val backDist = if (npn) 12f else -12f
            val back = Offset(tip.x - ux * backDist, tip.y - uy * backDist)
            val half = 5f
            scope.drawLine(
                ComponentStroke, Offset(back.x + px * half, back.y + py * half), tip, 2.5f, StrokeCap.Round,
            )
            scope.drawLine(
                ComponentStroke, Offset(back.x - px * half, back.y - py * half), tip, 2.5f, StrokeCap.Round,
            )
        }
    }

    /** N-MOSFET: затвор слева, сток сверху, исток снизу, разрытый канал. */
    private fun drawMosfetShape(scope: DrawScope, c: Offset) {
        // Затвор.
        scope.drawLineLocal(c, -PIN_DISTANCE, 0f, -20f, 0f, ComponentStroke, 3f)
        scope.drawLineLocal(c, -20f, -26f, -20f, 26f, ComponentStroke, 3.5f)
        // Канал (три сегмента — обогащенный MOSFET).
        scope.drawLineLocal(c, -8f, -30f, -8f, -12f, ComponentStroke, 3.5f)
        scope.drawLineLocal(c, -8f, -4f, -8f, 4f, ComponentStroke, 3.5f)
        scope.drawLineLocal(c, -8f, 12f, -8f, 30f, ComponentStroke, 3.5f)
        // Сток: канал → пин (0, −1.5).
        scope.drawLineLocal(c, -8f, -22f, 16f, -22f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 16f, -22f, 16f, -44f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 16f, -44f, 0f, -44f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 0f, -44f, 0f, -PIN_DISTANCE, ComponentStroke, 3f)
        // Исток: канал → пин (0, +1.5) + стрелка наружу.
        scope.drawLineLocal(c, -8f, 22f, 16f, 22f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 16f, 22f, 16f, 44f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 16f, 44f, 0f, 44f, ComponentStroke, 3f)
        scope.drawLineLocal(c, 0f, 44f, 0f, PIN_DISTANCE, ComponentStroke, 3f)
        // Стрелка истока (наружу — N-канал).
        val tip = Offset(c.x + 8f, c.y + 36f)
        scope.drawLine(
            color = ComponentStroke,
            start = Offset(c.x + 2f, c.y + 30f),
            end = tip,
            strokeWidth = 2.5f,
            cap = StrokeCap.Round,
        )
        scope.drawLine(
            color = ComponentStroke,
            start = Offset(c.x + 14f, c.y + 30f),
            end = tip,
            strokeWidth = 2.5f,
            cap = StrokeCap.Round,
        )
    }

    /** Операционный усилитель: входы слева, выход справа. */
    private fun drawOpAmpShape(scope: DrawScope, c: Offset) {
        val stroke = Stroke(width = 3f, cap = StrokeCap.Round)
        val triangle = Path().apply {
            moveTo(c.x - 28f, c.y - 40f)
            lineTo(c.x - 28f, c.y + 40f)
            lineTo(c.x + 36f, c.y)
            close()
        }
        scope.drawPath(triangle, ComponentStroke, style = stroke)
        // Входы к вершинам треугольника (пины на ±0.6 клетки = ±24 px).
        scope.drawLineLocal(c, -PIN_DISTANCE, -24f, -28f, -24f, ComponentStroke, 3f)
        scope.drawLineLocal(c, -PIN_DISTANCE, 24f, -28f, 24f, ComponentStroke, 3f)
        // Выход.
        scope.drawLineLocal(c, 36f, 0f, PIN_DISTANCE, 0f, ComponentStroke, 3f)
        // Знаки входов.
        scope.drawLineLocal(c, -22f, -24f, -14f, -24f, ComponentStroke, 2f)
        scope.drawLineLocal(c, -18f, -28f, -18f, -20f, ComponentStroke, 2f)
        scope.drawLineLocal(c, -22f, 24f, -14f, 24f, ComponentStroke, 2f)
    }

    /** Подпись: обозначение сверху, номинал и показания приборов снизу. */
    private fun drawLabel(
        scope: DrawScope,
        component: Component,
        simulation: SimulationResult?,
        textMeasurer: TextMeasurer,
    ) {
        val c = center(component)
        // Подписи в мировых пикселях: при масштабе = плотность экрана
        // итоговый размер на дисплее ≈ 11 dp независимо от устройства.
        val labelStyle = with(scope) {
            TextStyle(color = Color(0xFFB0B0B0), fontSize = 11f.toSp(), fontWeight = FontWeight.Medium)
        }
        val label = component.label
        val labelSize = measure(textMeasurer, label, labelStyle)
        scope.drawText(
            textMeasurer = textMeasurer,
            text = label,
            topLeft = Offset(c.x - labelSize.width / 2, c.y - PIN_DISTANCE - 34f),
            style = labelStyle,
        )

        val valueStyle = with(scope) { TextStyle(color = Color(0xFF8F8F8F), fontSize = 10f.toSp()) }
        val valueText = when {
            component.type.hasValue -> {
                val base = formatValue(component.type, component.value)
                if (component.type == ComponentType.SINUSOIDAL_SOURCE) {
                    val f = if (component.frequency >= 1000) {
                        "${trimNumber(component.frequency / 1000.0)} кГц"
                    } else {
                        "${trimNumber(component.frequency)} Гц"
                    }
                    if (base.isEmpty()) f else "$base, $f"
                } else if (component.type == ComponentType.POTENTIOMETER) {
                    "$base · ${Math.round(component.position * 100)}%"
                } else {
                    base
                }
            }
            component.type == ComponentType.SWITCH ->
                if (component.closed) "замкнут" else "разомкнут"
            else -> ""
        }
        if (valueText.isNotEmpty()) {
            val size = measure(textMeasurer, valueText, valueStyle)
            scope.drawText(
                textMeasurer = textMeasurer,
                text = valueText,
                topLeft = Offset(c.x - size.width / 2, c.y + PIN_DISTANCE + 14f),
                style = valueStyle,
            )
        }

        if (simulation != null) {
            val reading = simulation.meterReadings[component.id]
            if (reading != null) {
                val text = when (component.type) {
                    ComponentType.VOLTMETER -> "U = ${formatMeasurement(reading, "В")}"
                    ComponentType.AMMETER -> "I = ${formatMeasurement(reading, "А")}"
                    else -> ""
                }
                if (text.isNotEmpty()) {
                    val style = with(scope) {
                        TextStyle(color = MeterColor, fontSize = 11f.toSp(), fontWeight = FontWeight.Medium)
                    }
                    val size = measure(textMeasurer, text, style)
                    scope.drawText(
                        textMeasurer = textMeasurer,
                        text = text,
                        topLeft = Offset(c.x - size.width / 2, c.y + PIN_DISTANCE + 34f),
                        style = style,
                    )
                }
            }
        }
    }

    /** Провод между пинами: линия + свечение при прохождении тока. */
    fun drawWire(
        scope: DrawScope,
        from: Offset,
        to: Offset,
        current: Double?,
    ) {
        val glowing = current != null && abs(current) > 1e-6
        val color = if (glowing) WireGlow else WireColor
        val width = if (glowing) 4.5f else 3f
        if (glowing) {
            scope.drawLine(
                color = WireGlow.copy(alpha = 0.25f),
                start = from,
                end = to,
                strokeWidth = width + 6f,
                cap = StrokeCap.Round,
            )
        }
        scope.drawLine(
            color = color,
            start = from,
            end = to,
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
        if (current != null && abs(current) > 1e-6) {
            val mid = Offset((from.x + to.x) / 2, (from.y + to.y) / 2)
            val dx = to.x - from.x
            val dy = to.y - from.y
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            if (len > 1f) {
                val ux = dx / len
                val uy = dy / len
                val px = -uy
                val py = ux
                val tip = mid
                val back = Offset(mid.x - ux * 8f, mid.y - uy * 8f)
                scope.drawLine(color, Offset(back.x + px * 4f, back.y + py * 4f), tip, 2.5f, StrokeCap.Round)
                scope.drawLine(color, Offset(back.x - px * 4f, back.y - py * 4f), tip, 2.5f, StrokeCap.Round)
            }
        }
    }

    fun drawSelection(scope: DrawScope, component: Component) {
        val c = center(component)
        val tall = component.type.pinCount >= 3
        val halfH = if (tall) 78f else 52f
        scope.drawRoundRect(
            color = SelectionColor,
            topLeft = Offset(c.x - PIN_DISTANCE - 16f, c.y - halfH),
            size = Size((PIN_DISTANCE + 16f) * 2, halfH * 2),
            cornerRadius = CornerRadius(10f, 10f),
            style = Stroke(width = 2f),
        )
    }

    /** Подсветка пина в режиме провода/щупа. */
    fun drawPin(scope: DrawScope, position: Offset, highlighted: Boolean, pending: Boolean) {
        val color = when {
            pending -> WireGlow
            highlighted -> SelectionColor
            else -> Color(0xFF6E6E6E)
        }
        scope.drawCircle(color = color, radius = 6f, center = position)
        if (highlighted || pending) {
            scope.drawCircle(color = color.copy(alpha = 0.35f), radius = 13f, center = position)
        }
    }

    private fun measure(textMeasurer: TextMeasurer, text: String, style: TextStyle) =
        textMeasurer.measure(text, style).size

    private fun formatMeasurement(value: Double, unit: String): String {
        val absValue = abs(value)
        val scaled: Pair<Double, String> = when {
            absValue >= 1e3 -> (value / 1e3) to "к"
            absValue >= 1.0 -> value to ""
            absValue >= 1e-3 -> (value * 1e3) to "м"
            absValue >= 1e-6 -> (value * 1e6) to "мк"
            else -> value to ""
        }
        val number = Math.round(scaled.first * 1000.0) / 1000.0
        return "$number ${scaled.second}$unit".trim()
    }

    // ------------------------------------------------------------------
    // Локальные хелперы отрисовки
    // ------------------------------------------------------------------

    private fun DrawScope.drawLead(center: Offset, from: Float, to: Float) {
        drawLine(
            color = ComponentStroke,
            start = Offset(center.x + from, center.y),
            end = Offset(center.x + to, center.y),
            strokeWidth = 3f,
            cap = StrokeCap.Round,
        )
    }

    private fun DrawScope.drawLineLocal(
        center: Offset,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Color,
        width: Float,
    ) {
        drawLine(
            color = color,
            start = Offset(center.x + x1, center.y + y1),
            end = Offset(center.x + x2, center.y + y2),
            strokeWidth = width,
            cap = StrokeCap.Round,
        )
    }

    private fun DrawScope.drawCircleCentered(center: Offset, radius: Float, color: Color, stroke: Stroke) {
        drawCircle(color = color, radius = radius, center = center, style = stroke)
    }

    /** Полукруглый виток катушки вверх от точки (x, y), радиус r. */
    private fun appendSemicircleUp(path: Path, x: Float, y: Float, r: Float) {
        val k = 0.5523f * r
        path.cubicTo(x, y - k, x + r - k, y - r, x + r, y - r)
        path.cubicTo(x + r + k, y - r, x + 2 * r, y - k, x + 2 * r, y)
    }
}
