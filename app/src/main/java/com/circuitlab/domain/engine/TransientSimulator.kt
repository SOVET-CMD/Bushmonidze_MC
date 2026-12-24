package com.circuitlab.domain.engine

import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.ComponentType
import kotlin.math.abs

/**
 * Движок симуляции: DC-анализ MNA с кусочно-линейной моделью нелинейных
 * элементов (диоды, биполярные транзисторы, MOSFET) и транзиентный анализ
 * методом обратного Эйлера.
 *
 * Публичная точка входа UI и unit-тестов. Все ошибки возвращаются как
 * [CircuitError] — исключений на пользовательских сценариях нет.
 */
object SimulationEngine {

    /** Шаг транзиентного анализа по умолчанию: 1 мс. */
    const val DEFAULT_DT = 1e-3

    /** Длительность транзиентного прогона по умолчанию, с. */
    const val DEFAULT_T_END = 2.0

    /** Максимум итераций кусочно-линейных моделей за один шаг. */
    private const val MAX_ITERATIONS = 64

    /** Число периодов синусоиды в АЧХ/осциллограмме. */
    private const val AC_PERIODS = 20

    /** Отсчётов на период синусоиды. */
    private const val AC_STEPS_PER_PERIOD = 100

    /**
     * Запуск: если в схеме есть конденсаторы, катушки или синусоидальные
     * источники — транзиентный анализ, иначе чистый DC.
     *
     * Для синусоидальных источников шаг подбирается автоматически
     * (1/100 периода), длительность — 20 периодов.
     */
    fun run(circuit: Circuit): SimulationOutcome {
        val hasReactive = circuit.components.any { c ->
            (c.type == ComponentType.CAPACITOR || c.type == ComponentType.INDUCTOR ||
                c.type == ComponentType.SINUSOIDAL_SOURCE) &&
                circuit.wires.any { w -> w.fromComponent == c.id || w.toComponent == c.id }
        }
        if (!hasReactive) return runDc(circuit)

        val maxFrequency = circuit.components
            .filter { it.type == ComponentType.SINUSOIDAL_SOURCE }
            .maxOfOrNull { it.frequency }
        return if (maxFrequency != null && maxFrequency > 0.0) {
            val dt = 1.0 / (maxFrequency * AC_STEPS_PER_PERIOD)
            val tEnd = AC_PERIODS / maxFrequency
            runTransient(circuit, dt, tEnd)
        } else {
            runTransient(circuit, DEFAULT_DT, DEFAULT_T_END)
        }
    }

    /** Чистый DC-анализ (MNA + Гаусс + итерации по нелинейности). */
    fun runDc(circuit: Circuit): SimulationOutcome {
        val netlist = when (val built = Netlist.build(circuit)) {
            is NetlistBuildResult.Failure -> return SimulationOutcome.Failure(built.error)
            is NetlistBuildResult.Success -> built.netlist
        }

        var states = initialStates(netlist)
        var frozen = emptyMap<Int, Double>()
        var solution: MnaSolution? = null
        var converged = false
        for (iteration in 0 until MAX_ITERATIONS) {
            solution = MnaSolver.solve(
                netlist,
                SolverState(states = states, frozen = frozen, time = 0.0),
            ) ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
            val updated = updateNonlinear(netlist, solution!!, states, frozen)
            if (updated.first == states) {
                // Последний шаг: уточняем зафиксированные напряжения MOSFET.
                states = updated.first
                frozen = updated.second
                solution = MnaSolver.solve(
                    netlist,
                    SolverState(states = states, frozen = frozen, time = 0.0),
                ) ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
                converged = true
                break
            }
            states = updated.first
            frozen = updated.second
        }
        if (!converged) return SimulationOutcome.Failure(CircuitError.ConvergenceFailed)
        val sol = solution ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)

        return finishOutcome(netlist, sol, states, time = 0.0, times = null, series = null)
    }

    /**
     * Транзиентный анализ: обратный Эйлер с шагом [dt], до времени [tEnd].
     * Начальные условия: разряженные конденсаторы, обесточенные катушки.
     * В результате — временные ряды напряжений узлов для графика (щуп).
     */
    fun runTransient(circuit: Circuit, dt: Double = DEFAULT_DT, tEnd: Double = DEFAULT_T_END): SimulationOutcome {
        require(dt > 0.0 && tEnd >= 0.0) { "Некорректный шаг времени" }
        val netlist = when (val built = Netlist.build(circuit)) {
            is NetlistBuildResult.Failure -> return SimulationOutcome.Failure(built.error)
            is NetlistBuildResult.Success -> built.netlist
        }

        val capacitorVoltages = HashMap<Int, Double>()
        val inductorCurrents = HashMap<Int, Double>()
        var states = initialStates(netlist)
        var frozen = emptyMap<Int, Double>()
        var lastSolution: MnaSolution? = null

        val steps = maxOf(1, Math.round(tEnd / dt).toInt())
        val times = DoubleArray(steps)
        val series = ArrayList<DoubleArray>(steps)

        for (step in 0 until steps) {
            val time = (step + 1) * dt
            var solution: MnaSolution? = null
            var converged = false
            for (iteration in 0 until MAX_ITERATIONS) {
                solution = MnaSolver.solve(
                    netlist,
                    SolverState(
                        states = states,
                        frozen = frozen,
                        capacitorVoltages = capacitorVoltages,
                        inductorCurrents = inductorCurrents,
                        dt = dt,
                        time = time,
                    ),
                ) ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
                val updated = updateNonlinear(netlist, solution!!, states, frozen)
                if (updated.first == states) {
                    states = updated.first
                    frozen = updated.second
                    solution = MnaSolver.solve(
                        netlist,
                        SolverState(
                            states = states,
                            frozen = frozen,
                            capacitorVoltages = capacitorVoltages,
                            inductorCurrents = inductorCurrents,
                            dt = dt,
                            time = time,
                        ),
                    ) ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
                    converged = true
                    break
                }
                states = updated.first
                frozen = updated.second
            }
            if (!converged) return SimulationOutcome.Failure(CircuitError.ConvergenceFailed)
            val sol = solution ?: return SimulationOutcome.Failure(CircuitError.ConvergenceFailed)
            lastSolution = sol

            // Обновление состояния энергетических элементов.
            for ((idx, e) in netlist.elements.withIndex()) {
                when (e) {
                    is Element.Capacitor -> {
                        // Соглашение решателя: V(A) − V(B).
                        capacitorVoltages[idx] = sol.nodeVoltages[e.nodeA] - sol.nodeVoltages[e.nodeB]
                    }
                    is Element.Inductor -> {
                        inductorCurrents[idx] = sol.branchCurrents[
                            netlist.branches.indexOfFirst { it.elementIndex == idx },
                        ]
                    }
                    else -> Unit
                }
            }

            times[step] = time
            series.add(sol.nodeVoltages.copyOf())
        }

        val sol = lastSolution ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
        return finishOutcome(
            netlist, sol, states,
            time = steps * dt,
            times = times,
            series = series,
        )
    }

    /** Начальные состояния: все нелинейные элементы закрыты/в отсечении. */
    private fun initialStates(netlist: Netlist): Map<Int, Int> {
        val states = HashMap<Int, Int>()
        for (e in netlist.elements) {
            when (e) {
                is Element.Diode -> states[e.componentId] = 0
                is Element.Bipolar -> states[e.componentId] = 0
                is Element.Mosfet -> states[e.componentId] = 0
                else -> Unit
            }
        }
        return states
    }

    /**
     * Кусочно-линейная коррекция состояний по решению:
     * диоды — по прямому напряжению/току; транзисторы — по переходам BE/BC;
     * MOSFET — по региону (отсечение/триод/насыщение) с фиксацией VGS.
     */
    private fun updateNonlinear(
        netlist: Netlist,
        solution: MnaSolution,
        states: Map<Int, Int>,
        frozen: Map<Int, Double>,
    ): Pair<Map<Int, Int>, Map<Int, Double>> {
        val newStates = HashMap(states)
        val newFrozen = HashMap(frozen)

        for ((idx, e) in netlist.elements.withIndex()) {
            when (e) {
                is Element.Diode -> {
                    val on = states[e.componentId] == 1
                    val forwardVoltage = solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]
                    val branchCurrent = solution.branchCurrents[
                        netlist.branches.indexOfFirst { it.elementIndex == idx },
                    ]
                    if (!on && forwardVoltage > e.forwardVoltage) {
                        newStates[e.componentId] = 1
                    } else if (on && branchCurrent < 0.0) {
                        newStates[e.componentId] = 0
                    }
                }

                is Element.Bipolar -> {
                    val mask = states[e.componentId] ?: 0
                    var newMask = mask

                    // Переход BE.
                    val vBe = if (e.npn) {
                        solution.nodeVoltages[e.nodeBase] - solution.nodeVoltages[e.nodeEmitter]
                    } else {
                        solution.nodeVoltages[e.nodeEmitter] - solution.nodeVoltages[e.nodeBase]
                    }
                    val beOn = mask and 1 != 0
                    if (!beOn && vBe > TransistorModel.VBE) {
                        newMask = newMask or 1
                    } else if (beOn && vBe < TransistorModel.VBE_OFF) {
                        // Гистерезис: в насыщении падение на 1 Ом смещает VBE чуть
                        // ниже 0.7 — правило лишь по току или по порогу открытия
                        // вызывает периодическое «мигание» состояний.
                        newMask = newMask and 1.inv()
                    }

                    // Переход BC.
                    val vBc = if (e.npn) {
                        solution.nodeVoltages[e.nodeBase] - solution.nodeVoltages[e.nodeCollector]
                    } else {
                        solution.nodeVoltages[e.nodeCollector] - solution.nodeVoltages[e.nodeBase]
                    }
                    val bcOn = mask and 2 != 0
                    if (!bcOn && vBc > TransistorModel.VBC) {
                        newMask = newMask or 2
                    } else if (bcOn && vBc < TransistorModel.VBC_OFF) {
                        newMask = newMask and 2.inv()
                    }
                    newStates[e.componentId] = newMask
                }

                is Element.Mosfet -> {
                    val vGs = solution.nodeVoltages[e.nodeGate] - solution.nodeVoltages[e.nodeSource]
                    val vDs = solution.nodeVoltages[e.nodeDrain] - solution.nodeVoltages[e.nodeSource]
                    newFrozen[e.componentId] = vGs
                    val code = when {
                        vGs < e.threshold -> 0
                        vDs < vGs - e.threshold -> 1 // триод
                        else -> 2 // насыщение
                    }
                    // Вырожденные случаи: нулевая проводимость — считаем отсечением.
                    newStates[e.componentId] = if (code == 1 && e.kFactor * (vGs - e.threshold) <= 0.0) 0 else code
                }

                else -> Unit
            }
        }
        return newStates to newFrozen
    }

    /** Собирает публичный результат из решения MNA. */
    private fun finishOutcome(
        netlist: Netlist,
        solution: MnaSolution,
        states: Map<Int, Int>,
        time: Double,
        times: DoubleArray?,
        series: List<DoubleArray>?,
    ): SimulationOutcome {
        fun branchIndexOfElement(elementIndex: Int): Int =
            netlist.branches.indexOfFirst { it.elementIndex == elementIndex }

        // Токи через элементы (направление A → B / по физическому смыслу).
        val elementCurrents = HashMap<Element, Double>()
        for ((idx, e) in netlist.elements.withIndex()) {
            val current = when (e) {
                is Element.Resistor -> (solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]) / e.resistance!!
                is Element.Wire -> (solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]) / e.resistance
                is Element.SwitchClosed -> (solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]) / e.resistance
                is Element.VoltageSource -> solution.branchCurrents[branchIndexOfElement(idx)]
                is Element.CurrentSource -> e.current
                is Element.Inductor -> solution.branchCurrents[branchIndexOfElement(idx)]
                is Element.Diode -> solution.branchCurrents[branchIndexOfElement(idx)]
                is Element.Ammeter -> solution.branchCurrents[branchIndexOfElement(idx)]
                is Element.OpAmp -> solution.branchCurrents[branchIndexOfElement(idx)]
                is Element.Bipolar -> {
                    // Ток коллектора: β·iB (суммарный ток базы).
                    val branches = netlist.branches.withIndex()
                        .filter { it.value.elementIndex == idx }
                        .map { it.index }
                    val iB = branches.sumOf { solution.branchCurrents[it] }
                    e.beta * iB
                }
                is Element.Mosfet -> {
                    val maskState = states[e.componentId] ?: 0
                    val vGs = solution.nodeVoltages[e.nodeGate] - solution.nodeVoltages[e.nodeSource]
                    when (maskState) {
                        1 -> e.kFactor * (vGs - e.threshold) *
                            (solution.nodeVoltages[e.nodeDrain] - solution.nodeVoltages[e.nodeSource])
                        2 -> 0.5 * e.kFactor * (vGs - e.threshold) * (vGs - e.threshold)
                        else -> 0.0
                    }
                }
                is Element.Capacitor -> 0.0
                is Element.Voltmeter -> 0.0
            }
            elementCurrents[e] = current
        }

        // Короткое замыкание: ток на порядки выше любого реального.
        for (current in elementCurrents.values) {
            if (abs(current) > Netlist.SHORT_CIRCUIT_CURRENT) {
                return SimulationOutcome.Failure(CircuitError.ShortCircuit)
            }
        }

        val pinVoltages = HashMap<Pair<Int, Int>, Double>()
        for ((key, node) in netlist.pinNode) {
            pinVoltages[key] = solution.nodeVoltages[node]
        }

        val wireCurrents = HashMap<Int, Double>()
        for ((wireId, element) in netlist.wireElements) {
            wireCurrents[wireId] = elementCurrents[element] ?: 0.0
        }

        val componentCurrents = HashMap<Int, Double>()
        val meterReadings = HashMap<Int, Double>()
        val ledStates = HashMap<Int, Boolean>()
        for (component in netlist.activeComponents) {
            val pinA = netlist.pinNode[component.id to 0]
            val pinB = netlist.pinNode[component.id to 1]
            val element = netlist.elements.firstOrNull { e ->
                when (e) {
                    is Element.Diode -> e.componentId == component.id
                    is Element.Voltmeter -> e.componentId == component.id
                    is Element.Ammeter -> e.componentId == component.id
                    is Element.OpAmp -> component.type == ComponentType.OPAMP &&
                        e.nodeOut == netlist.pinNode[component.id to 2]
                    is Element.Bipolar -> e.componentId == component.id
                    is Element.Mosfet -> e.componentId == component.id
                    else -> false
                }
            }
            val passiveCurrent = if (pinA != null && pinB != null) {
                val diff = solution.nodeVoltages[pinA] - solution.nodeVoltages[pinB]
                when (component.type) {
                    ComponentType.RESISTOR -> diff / component.value
                    ComponentType.CAPACITOR -> 0.0
                    ComponentType.SWITCH ->
                        if (component.closed) diff / SWITCH_RESISTANCE else 0.0
                    ComponentType.DC_CURRENT_SOURCE -> component.value
                    ComponentType.VOLTMETER -> 0.0
                    else -> null
                }
            } else null
            val current = when {
                element != null -> elementCurrents[element] ?: 0.0
                passiveCurrent != null -> passiveCurrent
                else -> 0.0
            }
            componentCurrents[component.id] = current

            when (component.type) {
                ComponentType.VOLTMETER -> {
                    if (pinA != null && pinB != null) {
                        meterReadings[component.id] =
                            solution.nodeVoltages[pinB] - solution.nodeVoltages[pinA]
                    }
                }
                ComponentType.AMMETER -> meterReadings[component.id] = current
                ComponentType.LED -> ledStates[component.id] = current > DiodeModel.LED_ON_CURRENT
                else -> Unit
            }
        }

        return SimulationOutcome.Success(
            SimulationResult(
                nodeVoltages = solution.nodeVoltages.withIndex().associate { (i, v) -> i to v },
                pinVoltages = pinVoltages,
                wireCurrents = wireCurrents,
                componentCurrents = componentCurrents,
                ledStates = ledStates,
                meterReadings = meterReadings,
                time = time,
                pinNodes = netlist.pinNode.toMap(),
                times = times,
                nodeSeries = series,
            )
        )
    }
}
