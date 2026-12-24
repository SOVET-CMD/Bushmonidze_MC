package com.circuitlab.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import com.circuitlab.domain.engine.SimulationResult
import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.ui.theme.GridLine
import kotlin.math.abs
import kotlin.math.roundToInt

/** Колбэки взаимодействия с канвой — всё меняется через ViewModel. */
data class CanvasCallbacks(
    val onComponentTap: (Int) -> Unit,
    val onPinTap: (Int, Int) -> Unit,
    val onCanvasTap: () -> Unit,
    val onBeginMove: (Int) -> Unit,
    val onComponentMoved: (Int, Int, Int) -> Unit,
)

/**
 * Холст схемы: сетка, провода, компоненты, жесты.
 * Тап — выбор компонента или пин (в режиме провода); перетаскивание по
 * компоненту — перемещение с привязкой к сетке; свайп по пустому месту —
 * панорама; щипок — масштаб. Источник истины — ViewModel, канва только
 * читает состояние и шлёт события.
 */
@Composable
fun CircuitCanvas(
    circuit: Circuit,
    selectedComponentId: Int?,
    wireToolActive: Boolean,
    probeMode: Boolean,
    pendingWirePin: Pair<Int, Int>?,
    simulation: SimulationResult?,
    callbacks: CanvasCallbacks,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    // Базовый масштаб = плотность экрана: 1 мировая единица (клетка 40 px)
    // выглядит как 40 dp на любом смартфоне — пины и провода крупные,
    // подпись (11 px в мировых координатах) — 11 dp на экране.
    val density = LocalDensity.current.density
    var scale by remember { mutableFloatStateOf(density) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var initialized by remember { mutableStateOf(false) }

    // Свежие значения внутри долгоживущего pointerInput-жеста.
    val currentCircuit by rememberUpdatedState(circuit)
    val currentWireTool by rememberUpdatedState(wireToolActive)
    val currentProbe by rememberUpdatedState(probeMode)
    val currentCallbacks by rememberUpdatedState(callbacks)
    val currentSelected by rememberUpdatedState(selectedComponentId)
    val currentPending by rememberUpdatedState(pendingWirePin)

    Box(modifier = modifier.fillMaxSize().background(Color(0xFF0D0D12))) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    fun screenToWorld(screen: Offset): Offset =
                        Offset((screen.x - offset.x) / scale, (screen.y - offset.y) / scale)

                    fun componentAt(world: Offset): Component? {
                        val halfW = ComponentShapes.PIN_DISTANCE + 24f
                        return currentCircuit.components.asReversed().firstOrNull { c ->
                            val halfH = if (c.type.pinCount >= 3) 76f else 54f
                            val center = ComponentShapes.center(c)
                            abs(world.x - center.x) <= halfW && abs(world.y - center.y) <= halfH
                        }
                    }

                    fun pinAt(world: Offset): Pair<Int, Int>? {
                        var best: Pair<Int, Int>? = null
                        var bestDistance = ComponentShapes.PIN_HIT_RADIUS
                        for (c in currentCircuit.components) {
                            for (p in 0 until c.type.pinCount) {
                                val pin = ComponentShapes.pinPosition(c, p)
                                val distance = (pin - world).getDistance()
                                if (distance <= bestDistance) {
                                    bestDistance = distance
                                    best = c.id to p
                                }
                            }
                        }
                        return best
                    }

                    // В Compose 1.11 события указателя ждутся внутри
                    // awaitPointerEventScope, а не напрямую в pointerInput.
                    awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startWorld = screenToWorld(down.position)

                        val hitPin = if (currentWireTool || currentProbe) pinAt(startWorld) else null
                        val hitComponent = if (hitPin == null) componentAt(startWorld) else null
                        var movedComponent = false

                        var lastPosition = down.position
                        var lastTwoFingerDistance = 0f
                        var moved = false
                        var totalPan = Offset.Zero
                        var dragWorld = startWorld
                        val slop = viewConfiguration.touchSlop

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break

                            if (pressed.size >= 2) {
                                // Щипок: масштаб.
                                val distance = (pressed[0].position - pressed[1].position).getDistance()
                                if (lastTwoFingerDistance > 0f && distance > 0f) {
                                    val ratio = distance / lastTwoFingerDistance
                                    scale = (scale * ratio)
                                        .coerceIn(0.35f * density, 4f * density)
                                    moved = true
                                }
                                lastTwoFingerDistance = distance
                                pressed.forEach { it.consume() }
                                continue
                            }

                            val change = pressed.first()
                            val delta = change.position - lastPosition
                            lastPosition = change.position
                            totalPan += delta
                            if (!moved && totalPan.getDistance() > slop) {
                                moved = true
                                if (hitComponent != null && !currentWireTool) {
                                    currentCallbacks.onBeginMove(hitComponent.id)
                                    movedComponent = true
                                }
                            }
                            if (!moved) continue

                            change.consume()
                            if (movedComponent && hitComponent != null) {
                                val worldDelta = Offset(delta.x / scale, delta.y / scale)
                                dragWorld += worldDelta
                                val gx = (dragWorld.x / ComponentShapes.CELL).roundToInt()
                                val gy = (dragWorld.y / ComponentShapes.CELL).roundToInt()
                                currentCallbacks.onComponentMoved(hitComponent.id, gx, gy)
                            } else {
                                offset += delta
                            }
                        }

                        if (!moved) {
                            // Тап обрабатывается по позиции начала жеста.
                            when {
                                hitPin != null ->
                                    currentCallbacks.onPinTap(hitPin.first, hitPin.second)
                                currentWireTool || currentProbe -> Unit
                                hitComponent != null ->
                                    currentCallbacks.onComponentTap(hitComponent.id)
                                else -> currentCallbacks.onCanvasTap()
                            }
                        }
                    }
                    }
                },
        ) {
            if (!initialized && size.width > 0 && size.height > 0) {
                // Центр обзора: компактные схемы примеров помещаются целиком
                // даже на узком экране в портретной ориентации.
                val worldCenter = Offset(7f * ComponentShapes.CELL, 5.5f * ComponentShapes.CELL)
                offset = Offset(size.width / 2f - worldCenter.x * scale, size.height / 2f - worldCenter.y * scale)
                initialized = true
            }

            val worldLeft = -offset.x / scale
            val worldTop = -offset.y / scale
            val worldRight = (size.width - offset.x) / scale
            val worldBottom = (size.height - offset.y) / scale

            withTransform(
                transformBlock = {
                    translate(offset.x, offset.y)
                    scale(scale, scale, Offset.Zero)
                },
            ) {
                drawGrid(worldLeft, worldTop, worldRight, worldBottom)

                // Провода (ток из активной симуляции подсвечивает их).
                for (wire in currentCircuit.wires) {
                    val fromComponent = currentCircuit.components.find { it.id == wire.fromComponent } ?: continue
                    val toComponent = currentCircuit.components.find { it.id == wire.toComponent } ?: continue
                    val from = ComponentShapes.pinPosition(fromComponent, wire.fromPin)
                    val to = ComponentShapes.pinPosition(toComponent, wire.toPin)
                    val current = simulation?.wireCurrents?.get(wire.id)
                    ComponentShapes.drawWire(this, from, to, current)
                }

                // Пины.
                for (component in currentCircuit.components) {
                    for (p in 0 until component.type.pinCount) {
                        val position = ComponentShapes.pinPosition(component, p)
                        val isPending = currentPending == (component.id to p)
                        ComponentShapes.drawPin(
                            this,
                            position,
                            highlighted = currentWireTool || currentProbe,
                            pending = isPending,
                        )
                    }
                }

                // Компоненты (выделение и подписи — сверху).
                for (component in currentCircuit.components) {
                    ComponentShapes.drawCircuitComponent(
                        scope = this,
                        component = component,
                        selected = component.id == currentSelected,
                        simulation = simulation,
                        textMeasurer = textMeasurer,
                    )
                }
            }
        }
    }
}

/** Сетка в мировых координатах, заполняющая видимую область. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGrid(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
) {
    val step = ComponentShapes.CELL
    val startX = (kotlin.math.floor(left / step) * step)
    val startY = (kotlin.math.floor(top / step) * step)
    var x = startX
    while (x <= right) {
        drawLine(GridLine, Offset(x, top), Offset(x, bottom), strokeWidth = 1f)
        x += step
    }
    var y = startY
    while (y <= bottom) {
        drawLine(GridLine, Offset(left, y), Offset(right, y), strokeWidth = 1f)
        y += step
    }
}
