package com.circuitlab.domain.engine

import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.ComponentType

/**
 * Движок симуляции: DC-анализ MNA с кусочно-линейной моделью диода
 * и транзиентный анализ методом обратного Эйлера (dt = 1 мс).
 *
 * Публичная точка входа UI и unit-тестов. Все ошибки возвращаются как
 * [CircuitError] — исключений на пользовательских сценариях нет.
 */
object SimulationEngine {

    /** Шаг транзиентного анализа по спецификации MVP: 1 мс. */
    const val DEFAULT_DT = 1e-3

    /** Длительность транзиентного прогона по умолчанию, с. */
    const val DEFAULT_T_END = 2.0

    /** Максимум итераций кусочно-линейной модели диода за один шаг. */
    private const val MAX_DIODE_ITERATIONS = 64

    /**
     * Запуск: если в схеме есть конденсаторы или катушки — транзиентный
     * анализ, иначе чистый DC.
     */
    fun run(circuit: Circuit, tEnd: Double = DEFAULT_T_END): SimulationOutcome {
        val hasReactive = circuit.components.any {
            (it.type == ComponentType.CAPACITOR || it.type == ComponentType.INDUCTOR) &&
                circuit.wires.any { w -> w.fromComponent == it.id || w.toComponent == it.id }
        }
        return if (hasReactive) runTransient(circuit, DEFAULT_DT, tEnd) else runDc(circuit)
    }

    /** Чистый DC-анализ (MNA + Гаусс + итерации по диодам). */
    fun runDc(circuit: Circuit): SimulationOutcome {
        val netlist = when (val built = Netlist.build(circuit)) {
            is NetlistBuildResult.Failure -> return SimulationOutcome.Failure(built.error)
            is NetlistBuildResult.Success -> built.netlist
        }

        var diodeOn = initialDiodeStates(netlist, off = true)
        var solution: MnaSolution? = null
        var converged = false
        for (iteration in 0 until MAX_DIODE_ITERATIONS) {
            solution = MnaSolver.solve(netlist, SolverState(diodeOn = diodeOn))
                ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
            val updated = updateDiodeStates(netlist, solution!!, diodeOn)
            if (updated == diodeOn) {
                converged = true
                break
            }
            diodeOn = updated
        }
        if (!converged) return SimulationOutcome.Failure(CircuitError.ConvergenceFailed)
        val sol = solution ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)

        return finishOutcome(netlist, sol, diodeOn, time = 0.0)
    }

    /**
     * Транзиентный анализ: обратный Эйлер с шагом [dt], до времени [tEnd].
     * Начальные условия: разряженные конденсаторы, обесточенные катушки.
     */
    fun runTransient(circuit: Circuit, dt: Double = DEFAULT_DT, tEnd: Double = DEFAULT_T_END): SimulationOutcome {
        require(dt > 0.0 && tEnd >= 0.0) { "Некорректный шаг времени" }
        val netlist = when (val built = Netlist.build(circuit)) {
            is NetlistBuildResult.Failure -> return SimulationOutcome.Failure(built.error)
            is NetlistBuildResult.Success -> built.netlist
        }

        val capacitorVoltages = HashMap<Int, Double>()
        val inductorCurrents = HashMap<Int, Double>()
        var diodeOn = initialDiodeStates(netlist, off = true)
        var lastSolution: MnaSolution? = null

        val steps = maxOf(1, Math.round(tEnd / dt).toInt())
        for (step in 0 until steps) {
            var solution: MnaSolution? = null
            var converged = false
            for (iteration in 0 until MAX_DIODE_ITERATIONS) {
                solution = MnaSolver.solve(
                    netlist,
                    SolverState(
                        diodeOn = diodeOn,
                        capacitorVoltages = capacitorVoltages,
                        inductorCurrents = inductorCurrents,
                        dt = dt,
                    ),
                ) ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
                val updated = updateDiodeStates(netlist, solution!!, diodeOn)
                if (updated == diodeOn) {
                    converged = true
                    break
                }
                diodeOn = updated
            }
            if (!converged) return SimulationOutcome.Failure(CircuitError.ConvergenceFailed)
            val sol = solution ?: return SimulationOutcome.Failure(CircuitError.ConvergenceFailed)
            lastSolution = sol

            // Обновление состояния энергетических элементов после сходимости
            // итераций по диодам.
            for ((idx, e) in netlist.elements.withIndex()) {
                when (e) {
                    is Element.Capacitor -> {
                        // Состояние хранится в соглашении решателя: V(A) − V(B).
                        capacitorVoltages[idx] = sol.nodeVoltages[e.nodeA] - sol.nodeVoltages[e.nodeB]
                    }
                    is Element.Inductor -> {
                        inductorCurrents[idx] = sol.branchCurrents[idx] ?: 0.0
                    }
                    else -> Unit
                }
            }
        }

        val sol = lastSolution ?: return SimulationOutcome.Failure(CircuitError.SingularMatrix)
        val time = steps * dt
        return finishOutcome(netlist, sol, diodeOn, time)
    }

    /** Начальные состояния диодов: для DC/старта транзиента — выключены. */
    private fun initialDiodeStates(netlist: Netlist, off: Boolean): Map<Int, Boolean> {
        val states = HashMap<Int, Boolean>()
        for (e in netlist.elements) {
            if (e is Element.Diode) states[e.componentId] = !off
        }
        return states
    }

    /**
     * Кусочно-линейная коррекция состояний диодов по решению:
     * выключенный с прямым напряжением выше порога включается,
     * включенный с обратным током — выключается.
     */
    private fun updateDiodeStates(
        netlist: Netlist,
        solution: MnaSolution,
        current: Map<Int, Boolean>,
    ): Map<Int, Boolean> {
        val updated = HashMap(current)
        for ((idx, e) in netlist.elements.withIndex()) {
            if (e !is Element.Diode) continue
            val forwardVoltage = solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]
            val branchCurrent = solution.branchCurrents[idx] ?: 0.0
            val on = current[e.componentId] == true
            if (!on && forwardVoltage > e.forwardVoltage) {
                updated[e.componentId] = true
            } else if (on && branchCurrent < 0.0) {
                updated[e.componentId] = false
            }
        }
        return updated
    }

    /** Собирает публичный результат из решения MNA. */
    private fun finishOutcome(
        netlist: Netlist,
        solution: MnaSolution,
        diodeOn: Map<Int, Boolean>,
        time: Double,
    ): SimulationOutcome {
        // Токи через элементы (направление A → B).
        val elementCurrents = HashMap<Element, Double>()
        for ((idx, e) in netlist.elements.withIndex()) {
            val current = when (e) {
                is Element.Resistor -> (solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]) / e.resistance!!
                is Element.Wire -> (solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]) / e.resistance
                is Element.SwitchClosed -> (solution.nodeVoltages[e.nodeA] - solution.nodeVoltages[e.nodeB]) / e.resistance
                is Element.VoltageSource -> solution.branchCurrents[idx] ?: 0.0
                is Element.CurrentSource -> e.current
                is Element.Inductor -> solution.branchCurrents[idx] ?: 0.0
                is Element.Diode -> solution.branchCurrents[idx] ?: 0.0
                is Element.Ammeter -> solution.branchCurrents[idx] ?: 0.0
                is Element.Capacitor -> 0.0 // мгновенный ток в UI не отображаем
                is Element.Voltmeter -> 0.0
            }
            elementCurrents[e] = current
        }

        // Короткое замыкание: ток в тысячи раз выше любого реального.
        for (current in elementCurrents.values) {
            if (abs(current) > SHORT_CIRCUIT_CURRENT) {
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
                    else -> false
                }
            }
            // Ток компонента: для пассивных — по закону Ома, для активных — ветвь.
            val passiveCurrent = if (pinA != null && pinB != null) {
                val diff = solution.nodeVoltages[pinA] - solution.nodeVoltages[pinB]
                when (component.type) {
                    ComponentType.RESISTOR -> diff / component.value
                    ComponentType.CAPACITOR -> 0.0
                    ComponentType.SWITCH -> if (component.closed) diff / SWITCH_RESISTANCE else 0.0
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
            )
        )
    }
}

private fun abs(v: Double): Double = if (v < 0) -v else v
