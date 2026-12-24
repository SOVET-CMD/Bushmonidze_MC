package com.circuitlab.domain.engine

import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType

/** Сопротивление провода, Ом (крайне малое, чтобы ток в проводе был считаем). */
internal const val WIRE_RESISTANCE = 1e-6

/** Сопротивление замкнутого выключателя, Ом. */
internal const val SWITCH_RESISTANCE = 1e-6

/**
 * Элемент топологии схемы, построенный из [Circuit].
 *
 * Все узлы — это пины «активных» компонентов (имеющих хотя бы один провод
 * либо являющихся землёй). Провода не объединяются с пинами в один узел:
 * они моделируются крайне малым сопротивлением [WIRE_RESISTANCE], поэтому
 * по проводам считается реальный ток для подсветки в UI.
 */
internal sealed class Element {
    abstract val nodeA: Int
    abstract val nodeB: Int

    /** Сопротивление элемента, если он резистивный (Ом), иначе null. */
    open val resistance: Double? get() = null

    data class Resistor(override val nodeA: Int, override val nodeB: Int, override val resistance: Double) : Element()
    data class Wire(override val nodeA: Int, override val nodeB: Int) : Element() {
        override val resistance: Double get() = WIRE_RESISTANCE
    }

    data class SwitchClosed(override val nodeA: Int, override val nodeB: Int) : Element() {
        override val resistance: Double get() = SWITCH_RESISTANCE
    }

    /** Источник напряжения: A = «−» (pin0), B = «+» (pin1), [voltage] В. */
    data class VoltageSource(override val nodeA: Int, override val nodeB: Int, val voltage: Double) : Element()

    /** Источник тока: ток [current] А течёт из A (pin0) в B (pin1) внутри источника. */
    data class CurrentSource(override val nodeA: Int, override val nodeB: Int, val current: Double) : Element()

    /** Конденсатор: в DC — разомкнут, в транзиенте — companion-модель. */
    data class Capacitor(override val nodeA: Int, override val nodeB: Int, val capacitance: Double) : Element()

    /** Катушка: в DC — короткое замыкание (ветвь с нулевым падением). */
    data class Inductor(override val nodeA: Int, override val nodeB: Int, val inductance: Double) : Element()

    /** Диод/LED: A = анод (pin0), K = катод (pin1). */
    data class Diode(
        override val nodeA: Int,
        override val nodeB: Int,
        val forwardVoltage: Double,
        val onResistance: Double,
        val componentId: Int,
    ) : Element()

    /** Вольтметр: бесконечное сопротивление, измеряет V(B) − V(A). */
    data class Voltmeter(override val nodeA: Int, override val nodeB: Int, val componentId: Int) : Element()

    /** Амперметр: идеальный шунт, ток A → B. */
    data class Ammeter(override val nodeA: Int, override val nodeB: Int, val componentId: Int) : Element()
}

/** Результат построения топологии: успех либо понятная ошибка. */
internal sealed class NetlistBuildResult {
    data class Success(val netlist: Netlist) : NetlistBuildResult()
    data class Failure(val error: CircuitError) : NetlistBuildResult()
}

/** Топология схемы, построенная и провалидированная перед решением. */
internal class Netlist private constructor(
    /** Узел эталона (земля). */
    val groundNode: Int,
    /** Число узлов (включая землю). */
    val nodeCount: Int,
    val elements: List<Element>,
    /** Индексы ветвей с неизвестным током (источники напряжения, амперметр, катушка, диод). */
    val branchElementIndexes: List<Int>,
    /** (id компонента, индекс пина) → узел. */
    val pinNode: Map<Pair<Int, Int>, Int>,
    /** id провода → элемент. */
    val wireElements: Map<Int, Element>,
    /** id компонента → элемент измерительного прибора. */
    val meterElements: Map<Int, Element>,
    /** Компоненты, участвующие в расчёте. */
    val activeComponents: List<Component>,
) {
    companion object {
        /**
         * Строит топологию. Возвращает ошибку, если схема пуста, в ней нет
         * земли, есть висячие узлы или номиналы некорректны.
         */
        fun build(circuit: Circuit): NetlistBuildResult {
            if (circuit.components.isEmpty()) {
                return NetlistBuildResult.Failure(CircuitError.EmptyCircuit)
            }
            val ground = circuit.components.filter { it.type == ComponentType.GROUND }
            if (ground.isEmpty()) {
                return NetlistBuildResult.Failure(CircuitError.NoGround)
            }

            // Номиналы должны быть положительными числами.
            for (c in circuit.components) {
                if (c.type.hasValue) {
                    val ok = c.value.isFinite() && c.value > 0.0
                    if (!ok) return NetlistBuildResult.Failure(CircuitError.InvalidValue(c.label))
                }
            }

            // Активные компоненты: земля либо имеющие хотя бы один провод.
            val wiredIds = buildSet {
                circuit.wires.forEach {
                    add(it.fromComponent); add(it.toComponent)
                }
            }
            val active = circuit.components.filter {
                it.type == ComponentType.GROUND || it.id in wiredIds
            }
            val activeIds = active.map { it.id }.toSet()

            // Узлы: для каждого активного компонента — его пины.
            val pinNode = HashMap<Pair<Int, Int>, Int>()
            var nextNode = 0
            for (c in active) {
                val pinCount = if (c.type == ComponentType.GROUND) 1 else 2
                for (p in 0 until pinCount) {
                    pinNode[c.id to p] = nextNode++
                }
            }
            val groundNode = pinNode.getValue(ground.first().id to 0)

            val elements = ArrayList<Element>()
            val wireElements = HashMap<Int, Element>()
            val meterElements = HashMap<Int, Element>()
            val branchElementIndexes = ArrayList<Int>()

            // Провода.
            for (w in circuit.wires) {
                if (w.fromComponent !in activeIds || w.toComponent !in activeIds) continue
                val a = pinNode[w.fromComponent to w.fromPin] ?: continue
                val b = pinNode[w.toComponent to w.toPin] ?: continue
                if (a == b) continue
                val el = Element.Wire(a, b)
                elements.add(el)
                wireElements[w.id] = el
            }

            // Компоненты.
            for (c in active) {
                if (c.type == ComponentType.GROUND) continue
                val a = pinNode.getValue(c.id to 0)
                val b = pinNode.getValue(c.id to 1)
                when (c.type) {
                    ComponentType.RESISTOR -> elements.add(Element.Resistor(a, b, c.value))
                    ComponentType.DC_VOLTAGE_SOURCE -> {
                        branchElementIndexes.add(elements.size)
                        elements.add(Element.VoltageSource(a, b, c.value))
                    }
                    ComponentType.DC_CURRENT_SOURCE -> elements.add(Element.CurrentSource(a, b, c.value))
                    ComponentType.CAPACITOR -> elements.add(Element.Capacitor(a, b, c.value))
                    ComponentType.INDUCTOR -> {
                        branchElementIndexes.add(elements.size)
                        elements.add(Element.Inductor(a, b, c.value))
                    }
                    ComponentType.SWITCH -> if (c.closed) elements.add(Element.SwitchClosed(a, b))
                    ComponentType.DIODE -> {
                        branchElementIndexes.add(elements.size)
                        elements.add(
                            Element.Diode(
                                nodeA = a, nodeB = b,
                                forwardVoltage = DIODE_FORWARD_VOLTAGE,
                                onResistance = DIODE_ON_RESISTANCE,
                                componentId = c.id,
                            )
                        )
                    }
                    ComponentType.LED -> {
                        branchElementIndexes.add(elements.size)
                        elements.add(
                            Element.Diode(
                                nodeA = a, nodeB = b,
                                forwardVoltage = LED_FORWARD_VOLTAGE,
                                onResistance = DIODE_ON_RESISTANCE,
                                componentId = c.id,
                            )
                        )
                    }
                    ComponentType.VOLTMETER -> {
                        val el = Element.Voltmeter(a, b, c.id)
                        elements.add(el)
                        meterElements[c.id] = el
                    }
                    ComponentType.AMMETER -> {
                        branchElementIndexes.add(elements.size)
                        val el = Element.Ammeter(a, b, c.id)
                        elements.add(el)
                        meterElements[c.id] = el
                    }
                    ComponentType.GROUND -> Unit
                }
            }

            // Проверка связности: каждый узел должен достигаться от земли
            // по проводимым путям, а компонент земли обязан содержать контур
            // (иначе замкнутого цепи тока нет — это «разомкнутая цепь»).
            val connectivityError = checkConnectivity(elements, pinNode, groundNode, active)
                ?: checkClosedLoop(elements, groundNode)
            if (connectivityError != null) return NetlistBuildResult.Failure(connectivityError)

            val activeComponents = active
            return NetlistBuildResult.Success(
                Netlist(
                    groundNode = groundNode,
                    nodeCount = pinNode.values.maxOrNull()?.plus(1) ?: 0,
                    elements = elements,
                    branchElementIndexes = branchElementIndexes,
                    pinNode = pinNode,
                    wireElements = wireElements,
                    meterElements = meterElements,
                    activeComponents = activeComponents,
                )
            )
        }

        private fun checkConnectivity(
            elements: List<Element>,
            pinNode: Map<Pair<Int, Int>, Int>,
            groundNode: Int,
            active: List<Component>,
        ): CircuitError? {
            val n = pinNode.values.maxOrNull()?.plus(1) ?: return CircuitError.OpenCircuit
            val adj = Array(n) { ArrayList<Int>() }
            // Резистивные и источниковные связи образуют «проводимый» граф.
            for (e in elements) {
                when (e) {
                    is Element.Voltmeter -> Unit // идеальный вольтметр связи не создаёт
                    else -> {
                        adj[e.nodeA].add(e.nodeB)
                        adj[e.nodeB].add(e.nodeA)
                    }
                }
            }
            // Земля — единственный «настоящий» источник отсчёта.
            val seen = BooleanArray(n)
            val queue = ArrayDeque<Int>()
            queue.add(groundNode)
            seen[groundNode] = true
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                for (nb in adj[cur]) {
                    if (!seen[nb]) {
                        seen[nb] = true
                        queue.add(nb)
                    }
                }
            }
            // Все узлы активных компонентов должны быть достижимы.
            for (idx in 0 until n) {
                if (!seen[idx]) return CircuitError.OpenCircuit
            }
            // Земля обязана лежать на каком-нибудь контуре: иначе источники
            // не могут гонять ток — классическая разомкнутая цепь.
            return null
        }

        /** Проверяет, что подграф земли содержит хотя бы один цикл. */
        private fun checkClosedLoop(elements: List<Element>, groundNode: Int): CircuitError? {
            val n = (elements.maxOfOrNull { maxOf(it.nodeA, it.nodeB) } ?: -1) + 1
            if (n == 0) return CircuitError.OpenCircuit
            val adj = Array(n) { ArrayList<Int>() }
            var edgeCount = 0
            val nodeSet = HashSet<Int>()
            for (e in elements) {
                if (e is Element.Voltmeter) continue
                adj[e.nodeA].add(e.nodeB)
                adj[e.nodeB].add(e.nodeA)
                edgeCount++
                nodeSet.add(e.nodeA)
                nodeSet.add(e.nodeB)
            }
            if (groundNode !in nodeSet) return CircuitError.OpenCircuit
            val seen = BooleanArray(n)
            val queue = ArrayDeque<Int>()
            queue.add(groundNode)
            seen[groundNode] = true
            var reached = 0
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                reached++
                for (nb in adj[cur]) {
                    if (!seen[nb]) {
                        seen[nb] = true
                        queue.add(nb)
                    }
                }
            }
            // Считаем рёбра, попавшие в компонент земли.
            var edgesInComponent = 0
            for (e in elements) {
                if (e is Element.Voltmeter) continue
                if (seen[e.nodeA] && seen[e.nodeB]) edgesInComponent++
            }
            // Для дерева (без циклов) вершины = рёбра + 1 в компоненте.
            if (edgesInComponent < reached) return CircuitError.OpenCircuit
            return null
        }
    }
}

/** Пороговые параметры моделей. */
object DiodeModel {
    const val LED_FORWARD_VOLTAGE = 1.8
    const val DIODE_FORWARD_VOLTAGE = 0.7
    const val DIODE_ON_RESISTANCE = 1.0

    /** Ток, начиная с которого светодиод считается горящим, А. */
    const val LED_ON_CURRENT = 1e-4
}

private const val LED_FORWARD_VOLTAGE = DiodeModel.LED_FORWARD_VOLTAGE
private const val DIODE_FORWARD_VOLTAGE = DiodeModel.DIODE_FORWARD_VOLTAGE
private const val DIODE_ON_RESISTANCE = DiodeModel.DIODE_ON_RESISTANCE

/** Максимальный ток, допустимый без ошибки «короткое замыкание», А. */
internal const val SHORT_CIRCUIT_CURRENT = 1e5
