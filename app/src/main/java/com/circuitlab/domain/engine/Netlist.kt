package com.circuitlab.domain.engine

import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType

/** Сопротивление провода, Ом (крайне малое, чтобы ток в проводе был считаем). */
internal const val WIRE_RESISTANCE = 1e-6

/** Сопротивление замкнутого выключателя, Ом. */
internal const val SWITCH_RESISTANCE = 1e-6

/**
 * Элемент топологии схемы.
 *
 * Все узлы — это пины «активных» компонентов (имеющих хотя бы один провод
 * либо являющихся землёй). Провода не объединяются с пинами в один узел:
 * они моделируются крайне малым сопротивлением [WIRE_RESISTANCE], поэтому
 * по проводам считается реальный ток для подсветки в UI.
 */
internal sealed class Element {
    /** Резистивные элементы: узлы и сопротивление. */
    open val resistance: Double? get() = null
    open val nodeA: Int get() = -1
    open val nodeB: Int get() = -1

    data class Resistor(override val nodeA: Int, override val nodeB: Int, override val resistance: Double) : Element()

    data class Wire(override val nodeA: Int, override val nodeB: Int) : Element() {
        override val resistance: Double get() = WIRE_RESISTANCE
    }

    data class SwitchClosed(override val nodeA: Int, override val nodeB: Int) : Element() {
        override val resistance: Double get() = SWITCH_RESISTANCE
    }

    /**
     * Источник напряжения: A = «−» (pin0), B = «+» (pin1).
     * [dc] — постоянная составляющая, [acAmplitude]/[acFrequency] — синусоида.
     */
    data class VoltageSource(
        override val nodeA: Int,
        override val nodeB: Int,
        val dc: Double,
        val acAmplitude: Double = 0.0,
        val acFrequency: Double = 0.0,
    ) : Element()

    /** Источник тока: ток [current] А течёт из A (pin0) в B (pin1) внутри. */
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

    /**
     * Операционный усилитель (идеальная модель с конечным усилением):
     * 0 — неинвертирующий вход (+), 1 — инвертирующий (−), 2 — выход.
     * Входы ток не потребляют; выход — ветвь MNA.
     */
    data class OpAmp(
        val nodeInP: Int,
        val nodeInN: Int,
        val nodeOut: Int,
        val gain: Double,
    ) : Element()

    /**
     * Биполярный транзистор (PWL-модель Эберса—Молла):
     * переходы BE/BC как диоды + токовый источник β·iB.
     * [npn]: true — NPN (ток C→E), false — PNP.
     */
    data class Bipolar(
        val nodeBase: Int,
        val nodeCollector: Int,
        val nodeEmitter: Int,
        val beta: Double,
        val npn: Boolean,
        val componentId: Int,
    ) : Element()

    /**
     * N-канальный MOSFET (PWL-модель): отсечение / триод / насыщение.
     * Управление — напряжением VGS (ток затвора нулевой).
     */
    data class Mosfet(
        val nodeGate: Int,
        val nodeDrain: Int,
        val nodeSource: Int,
        val threshold: Double,
        val kFactor: Double,
        val componentId: Int,
    ) : Element()
}

/** Роль ветви MNA: безусловная либо условная (состояние нелинейности). */
internal enum class BranchRole {
    ALWAYS,
    DIODE,
    TRANSISTOR_BE,
    TRANSISTOR_BC,
}

/** Ссылка на ветвь с неизвестным током. */
internal data class BranchRef(val elementIndex: Int, val role: BranchRole)

/** Результат построения топологии: успех либо понятная ошибка. */
internal sealed class NetlistBuildResult {
    data class Success(val netlist: Netlist) : NetlistBuildResult()
    data class Failure(val error: CircuitError) : NetlistBuildResult()
}

/** Топология схемы, построенная и провалидированная перед решением. */
internal class Netlist(
    /** Узел эталона (земля). */
    val groundNode: Int,
    /** Число узлов (включая землю). */
    val nodeCount: Int,
    val elements: List<Element>,
    /** Ветви с неизвестным током. */
    val branches: List<BranchRef>,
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
        /** Максимальный ток, допустимый без ошибки «короткое замыкание», А. */
        const val SHORT_CIRCUIT_CURRENT = 1e5

        /**
         * Строит топологию. Возвращает понятную ошибку, если схема пуста,
         * в ней нет земли, есть висячие узлы или номиналы некорректны.
         */
        fun build(circuit: Circuit): NetlistBuildResult {
            if (circuit.components.isEmpty()) {
                return NetlistBuildResult.Failure(CircuitError.EmptyCircuit)
            }
            val ground = circuit.components.filter { it.type == ComponentType.GROUND }
            if (ground.isEmpty()) {
                return NetlistBuildResult.Failure(CircuitError.NoGround)
            }

            // Номиналы и параметры должны быть положительными числами.
            for (c in circuit.components) {
                if (c.type.hasValue) {
                    if (!c.value.isFinite() || c.value <= 0.0) {
                        return NetlistBuildResult.Failure(CircuitError.InvalidValue(c.label))
                    }
                }
                if (c.type.usesFrequency) {
                    if (!c.frequency.isFinite() || c.frequency <= 0.0) {
                        return NetlistBuildResult.Failure(CircuitError.InvalidValue(c.label))
                    }
                }
                if (c.type.usesPosition) {
                    if (!c.position.isFinite() || c.position < 0.0 || c.position > 1.0) {
                        return NetlistBuildResult.Failure(CircuitError.InvalidValue(c.label))
                    }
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
                for (p in 0 until c.type.pinCount) {
                    pinNode[c.id to p] = nextNode++
                }
            }
            val groundNode = pinNode.getValue(ground.first().id to 0)

            val elements = ArrayList<Element>()
            val wireElements = HashMap<Int, Element>()
            val meterElements = HashMap<Int, Element>()
            val branches = ArrayList<BranchRef>()

            fun addBranch(elementIndex: Int, role: BranchRole) {
                branches.add(BranchRef(elementIndex, role))
            }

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
                val pins = (0 until c.type.pinCount).map { pinNode.getValue(c.id to it) }
                val a = pins[0]
                val b = pins.getOrElse(1) { -1 }
                when (c.type) {
                    ComponentType.RESISTOR -> elements.add(Element.Resistor(a, b, c.value))
                    ComponentType.POTENTIOMETER -> {
                        // Два последовательных резистора: A—W и W—B.
                        val w = pins[2]
                        val rAw = c.value * c.position
                        val rWb = c.value * (1.0 - c.position)
                        // Нулевое сопротивление сегмента — заменяем на микроом,
                        // чтобы матрица не вырождалась.
                        elements.add(Element.Resistor(a, w, maxOf(rAw, WIRE_RESISTANCE)))
                        elements.add(Element.Resistor(w, b, maxOf(rWb, WIRE_RESISTANCE)))
                    }
                    ComponentType.DC_VOLTAGE_SOURCE -> {
                        addBranch(elements.size, BranchRole.ALWAYS)
                        elements.add(Element.VoltageSource(a, b, dc = c.value))
                    }
                    ComponentType.SINUSOIDAL_SOURCE -> {
                        addBranch(elements.size, BranchRole.ALWAYS)
                        elements.add(
                            Element.VoltageSource(
                                nodeA = a, nodeB = b,
                                dc = 0.0,
                                acAmplitude = c.value,
                                acFrequency = c.frequency,
                            )
                        )
                    }
                    ComponentType.DC_CURRENT_SOURCE -> elements.add(Element.CurrentSource(a, b, c.value))
                    ComponentType.CAPACITOR -> elements.add(Element.Capacitor(a, b, c.value))
                    ComponentType.INDUCTOR -> {
                        addBranch(elements.size, BranchRole.ALWAYS)
                        elements.add(Element.Inductor(a, b, c.value))
                    }
                    ComponentType.SWITCH -> if (c.closed) elements.add(Element.SwitchClosed(a, b))
                    ComponentType.DIODE -> {
                        addBranch(elements.size, BranchRole.DIODE)
                        elements.add(
                            Element.Diode(
                                nodeA = a, nodeB = b,
                                forwardVoltage = DiodeModel.DIODE_FORWARD_VOLTAGE,
                                onResistance = DiodeModel.DIODE_ON_RESISTANCE,
                                componentId = c.id,
                            )
                        )
                    }
                    ComponentType.LED -> {
                        addBranch(elements.size, BranchRole.DIODE)
                        elements.add(
                            Element.Diode(
                                nodeA = a, nodeB = b,
                                forwardVoltage = DiodeModel.LED_FORWARD_VOLTAGE,
                                onResistance = DiodeModel.DIODE_ON_RESISTANCE,
                                componentId = c.id,
                            )
                        )
                    }
                    ComponentType.TRANSISTOR_NPN, ComponentType.TRANSISTOR_PNP -> {
                        val base = pins[0]
                        val collector = pins[1]
                        val emitter = pins[2]
                        addBranch(elements.size, BranchRole.TRANSISTOR_BE)
                        addBranch(elements.size, BranchRole.TRANSISTOR_BC)
                        elements.add(
                            Element.Bipolar(
                                nodeBase = base,
                                nodeCollector = collector,
                                nodeEmitter = emitter,
                                beta = c.value,
                                npn = c.type == ComponentType.TRANSISTOR_NPN,
                                componentId = c.id,
                            )
                        )
                    }
                    ComponentType.MOSFET_N -> {
                        elements.add(
                            Element.Mosfet(
                                nodeGate = pins[0],
                                nodeDrain = pins[1],
                                nodeSource = pins[2],
                                threshold = c.value,
                                // Коэффициент передачи канала, A/В²
                                // (типичное значение для маломощного MOSFET).
                                kFactor = MOSFET_K_FACTOR,
                                componentId = c.id,
                            )
                        )
                    }
                    ComponentType.OPAMP -> {
                        addBranch(elements.size, BranchRole.ALWAYS)
                        elements.add(
                            Element.OpAmp(
                                nodeInP = pins[0],
                                nodeInN = pins[1],
                                nodeOut = pins[2],
                                gain = OPAMP_GAIN,
                            )
                        )
                    }
                    ComponentType.VOLTMETER -> {
                        val el = Element.Voltmeter(a, b, c.id)
                        elements.add(el)
                        meterElements[c.id] = el
                    }
                    ComponentType.AMMETER -> {
                        addBranch(elements.size, BranchRole.ALWAYS)
                        val el = Element.Ammeter(a, b, c.id)
                        elements.add(el)
                        meterElements[c.id] = el
                    }
                    ComponentType.GROUND -> Unit
                }
            }

            // Проверка связности: каждый узел активных компонентов должен
            // достигаться от земли, а её компонент обязан содержать контур.
            val connectivityError = checkConnectivity(elements, pinNode, groundNode)
                ?: checkClosedLoop(elements, groundNode)
            if (connectivityError != null) return NetlistBuildResult.Failure(connectivityError)

            return NetlistBuildResult.Success(
                Netlist(
                    groundNode = groundNode,
                    nodeCount = pinNode.values.maxOrNull()?.plus(1) ?: 0,
                    elements = elements,
                    branches = branches,
                    pinNode = pinNode,
                    wireElements = wireElements,
                    meterElements = meterElements,
                    activeComponents = active,
                )
            )
        }

        /**
         * Проводимые рёбра графа для проверок связности.
         * Вольтметр рёбер не даёт; выход ОУ связан с землёй через
         * «внутреннее питание» (ток выходит из ОУ в нагрузку и возвращается
         * по земле) — иначе корректная схема без нагрузки выглядела бы
         * разомкнутой.
         */
        private fun conductiveEdges(elements: List<Element>, groundNode: Int): List<Pair<Int, Int>> {
            val edges = ArrayList<Pair<Int, Int>>()
            for (e in elements) {
                when (e) {
                    is Element.Voltmeter -> Unit
                    is Element.OpAmp -> edges.add(e.nodeOut to groundNode)
                    is Element.Bipolar -> {
                        edges.add(e.nodeBase to e.nodeEmitter)
                        edges.add(e.nodeCollector to e.nodeEmitter)
                    }
                    is Element.Mosfet -> edges.add(e.nodeDrain to e.nodeSource)
                    else -> if (e.nodeA >= 0 && e.nodeB >= 0) edges.add(e.nodeA to e.nodeB)
                }
            }
            return edges
        }

        private fun checkConnectivity(
            elements: List<Element>,
            pinNode: Map<Pair<Int, Int>, Int>,
            groundNode: Int,
        ): CircuitError? {
            val n = pinNode.values.maxOrNull()?.plus(1) ?: return CircuitError.OpenCircuit
            val adj = Array(n) { ArrayList<Int>() }
            for ((from, to) in conductiveEdges(elements, groundNode)) {
                adj[from].add(to)
                adj[to].add(from)
            }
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
            for (idx in 0 until n) {
                if (!seen[idx]) return CircuitError.OpenCircuit
            }
            return null
        }

        /** Проверяет, что подграф земли содержит хотя бы один цикл. */
        private fun checkClosedLoop(elements: List<Element>, groundNode: Int): CircuitError? {
            val edges = conductiveEdges(elements, groundNode)
            val maxNode = (edges.maxOfOrNull { maxOf(it.first, it.second) } ?: -1)
                .coerceAtLeast(groundNode)
            if (maxNode < 0) return CircuitError.OpenCircuit
            val nodeSet = HashSet<Int>()
            val adj = Array(maxNode + 1) { ArrayList<Int>() }
            for ((from, to) in edges) {
                adj[from].add(to)
                adj[to].add(from)
                nodeSet.add(from)
                nodeSet.add(to)
            }
            if (groundNode !in nodeSet) return CircuitError.OpenCircuit
            val seen = BooleanArray(adj.size)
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
            var edgesInComponent = 0
            for ((from, to) in edges) {
                if (seen[from] && seen[to]) edgesInComponent++
            }
            // В дереве (без циклов) рёбра строго меньше числа вершин.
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

/** Модель биполярного транзистора. */
object TransistorModel {
    /** Падение на открытом переходе BE, В. */
    const val VBE = 0.7

    /** Падение на открытом переходе BC, В (насыщение: VCE ≈ 0.2 В). */
    const val VBC = 0.5

    /**
     * Порог закрытия перехода с гистерезисом, В: переход держится открытым,
     * пока прямое смещение выше этого значения. Защита от «мигания» в насыщении,
     * где падение на 1 Ом переводит VBE чуть ниже порога открытия.
     */
    const val VBE_OFF = 0.4
    const val VBC_OFF = 0.3

    /** Динамическое сопротивление открытого перехода, Ом. */
    const val JUNCTION_RON = 1.0
}

/** Модель MOSFET: порог задаётся номиналом, коэффициент — константа. */
object MosfetModel {
    /** Коэффициент передачи канала K, А/В². */
    const val K_FACTOR = 0.02
}

/** Усилительное усиление идеального ОУ (конечное, чтобы матрица была корректной). */
const val OPAMP_GAIN = 1e6

private const val MOSFET_K_FACTOR = MosfetModel.K_FACTOR
