package com.circuitlab.domain.engine

import kotlin.math.abs
import kotlin.math.sin

/**
 * Решение линейной системы методом Гаусса с выбором ведущего элемента
 * (partial pivoting). Численная часть, не зависящая от модели схемы.
 */
internal object GaussianSolver {

    /** Решает A·x = b. A — массив строк, модифицируется. Возвращает null при вырождении. */
    fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val x = DoubleArray(n)
        for (col in 0 until n) {
            var pivotRow = col
            var pivotValue = a[col][col]
            for (row in col + 1 until n) {
                if (abs(a[row][col]) > abs(pivotValue)) {
                    pivotValue = a[row][col]
                    pivotRow = row
                }
            }
            if (abs(pivotValue) < 1e-12) return null
            if (pivotRow != col) {
                val tmp = a[col]; a[col] = a[pivotRow]; a[pivotRow] = tmp
                val tb = b[col]; b[col] = b[pivotRow]; b[pivotRow] = tb
            }
            val pivot = a[col][col]
            for (row in col + 1 until n) {
                val factor = a[row][col] / pivot
                if (factor == 0.0) continue
                for (j in col until n) {
                    a[row][j] -= factor * a[col][j]
                }
                b[row] -= factor * b[col]
            }
        }
        for (row in n - 1 downTo 0) {
            var sum = b[row]
            for (j in row + 1 until n) {
                sum -= a[row][j] * x[j]
            }
            val v = sum / a[row][row]
            if (!v.isFinite()) return null
            x[row] = v
        }
        return x
    }
}

/**
 * Состояние нелинейных и энергетических элементов на момент решения.
 *
 * @param states id компонента → битовая маска/код состояния:
 *   диоды: 0 — закрыт, 1 — открыт;
 *   транзисторы: бит 0 — переход BE, бит 1 — переход BC;
 *   MOSFET: 0 — отсечение, 1 — триод, 2 — насыщение.
 * @param frozen id MOSFET → зафиксированное на итерации напряжение VGS, В.
 * @param capacitorVoltages напряжения конденсаторов прошлого шага (Эйлер).
 * @param inductorCurrents токи катушек прошлого шага.
 * @param dt шаг транзиентного анализа, с; null — чистый DC.
 * @param time текущее время, с (для синусоидальных источников).
 */
internal data class SolverState(
    val states: Map<Int, Int> = emptyMap(),
    val frozen: Map<Int, Double> = emptyMap(),
    val capacitorVoltages: Map<Int, Double> = emptyMap(),
    val inductorCurrents: Map<Int, Double> = emptyMap(),
    val dt: Double? = null,
    val time: Double = 0.0,
)

/** Решение MNA-системы: напряжения узлов и токи ветвей (по индексу ветви). */
internal data class MnaSolution(
    val nodeVoltages: DoubleArray,
    val branchCurrents: DoubleArray,
)

/**
 * Ядро симуляции: построение матрицы MNA (Modified Nodal Analysis)
 * и решение её методом Гаусса.
 */
internal object MnaSolver {

    /** Решает схему один раз для состояния [state]; null — вырожденная матрица. */
    fun solve(netlist: Netlist, state: SolverState): MnaSolution? {
        val n = netlist.nodeCount
        val branchCount = netlist.branches.size
        val size = n + branchCount
        if (size == 0) return null

        val a = Array(size) { DoubleArray(size) }
        val rhs = DoubleArray(size)

        fun branchUsed(role: BranchRole, componentIdOf: Int): Boolean = when (role) {
            BranchRole.ALWAYS -> true
            BranchRole.DIODE -> state.states[componentIdOf]?.let { it and 1 != 0 } == true
            BranchRole.TRANSISTOR_BE -> state.states[componentIdOf]?.let { it and 1 != 0 } == true
            BranchRole.TRANSISTOR_BC -> state.states[componentIdOf]?.let { it and 2 != 0 } == true
        }

        // Индекс ветви для элемента и её роль.
        val branchIndexOf = HashMap<Int, MutableList<Int>>()
        netlist.branches.forEachIndexed { bi, ref ->
            branchIndexOf.getOrPut(ref.elementIndex) { ArrayList() }.add(bi)
        }

        /** KCL-вклад тока ветви: ток i покидает nodeA и входит в nodeB. */
        fun branchKcl(nodeA: Int, nodeB: Int, branch: Int) {
            if (nodeA != netlist.groundNode) a[nodeA][n + branch] += 1.0
            if (nodeB != netlist.groundNode) a[nodeB][n + branch] -= 1.0
        }

        fun stampConductance(nodeA: Int, nodeB: Int, g: Double) {
            if (nodeA != -1 && nodeA != netlist.groundNode) {
                a[nodeA][nodeA] += g
                if (nodeB != -1 && nodeB != netlist.groundNode) a[nodeA][nodeB] -= g
            }
            if (nodeB != -1 && nodeB != netlist.groundNode) {
                a[nodeB][nodeB] += g
                if (nodeA != -1 && nodeA != netlist.groundNode) a[nodeB][nodeA] -= g
            }
        }

        fun inject(node: Int, current: Double) {
            if (node != -1 && node != netlist.groundNode) rhs[node] += current
        }

        for ((idx, e) in netlist.elements.withIndex()) {
            when (e) {
                is Element.Resistor -> stampConductance(e.nodeA, e.nodeB, 1.0 / e.resistance!!)
                is Element.Wire -> stampConductance(e.nodeA, e.nodeB, 1.0 / e.resistance)
                is Element.SwitchClosed -> stampConductance(e.nodeA, e.nodeB, 1.0 / e.resistance)

                is Element.CurrentSource -> {
                    // Ток течёт из A в B внутри источника: A теряет, B получает.
                    inject(e.nodeA, -e.current)
                    inject(e.nodeB, +e.current)
                }

                is Element.VoltageSource -> {
                    val branch = branchIndexOf[idx]!![0]
                    branchKcl(e.nodeA, e.nodeB, branch)
                    // V(B) − V(A) = источник.
                    if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                    if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                    val voltage = e.dc + if (e.acAmplitude != 0.0) {
                        e.acAmplitude * sin(2.0 * Math.PI * e.acFrequency * state.time)
                    } else 0.0
                    rhs[n + branch] = voltage
                }

                is Element.Capacitor -> {
                    val dt = state.dt
                    if (dt != null && dt > 0.0) {
                        // Companion-модель обратного Эйлера: G = C/dt,
                        // источник тока G·V_prev (соглашение V(A) − V(B)).
                        val g = e.capacitance / dt
                        stampConductance(e.nodeA, e.nodeB, g)
                        val vPrev = state.capacitorVoltages[idx] ?: 0.0
                        val iSource = g * vPrev
                        inject(e.nodeA, +iSource)
                        inject(e.nodeB, -iSource)
                    }
                    // В DC конденсатор — разомкнут.
                }

                is Element.Inductor -> {
                    val branch = branchIndexOf[idx]!![0]
                    branchKcl(e.nodeA, e.nodeB, branch)
                    val dt = state.dt
                    if (dt != null && dt > 0.0) {
                        // V(B) − V(A) = L/dt · (i − i_prev)
                        val lOverDt = e.inductance / dt
                        if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                        if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                        a[n + branch][n + branch] = -lOverDt
                        rhs[n + branch] = -lOverDt * (state.inductorCurrents[idx] ?: 0.0)
                    } else {
                        // DC: катушка — короткое замыкание.
                        if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                        if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                        a[n + branch][n + branch] = 0.0
                        rhs[n + branch] = 0.0
                    }
                }

                is Element.Diode -> {
                    val branch = branchIndexOf[idx]!![0]
                    if (branchUsed(BranchRole.DIODE, e.componentId)) {
                        branchKcl(e.nodeA, e.nodeB, branch)
                        // V(A) − V(K) = Vth + Ron·i
                        if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = +1.0
                        if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = -1.0
                        a[n + branch][n + branch] = -e.onResistance
                        rhs[n + branch] = e.forwardVoltage
                    }
                }

                is Element.OpAmp -> {
                    val branch = branchIndexOf[idx]!![0]
                    // Ток i входит в ОУ через выход (покидает узел выхода).
                    if (e.nodeOut != netlist.groundNode) a[e.nodeOut][n + branch] += 1.0
                    // V(OUT) − A·(V(+) − V(−)) = 0
                    if (e.nodeOut != netlist.groundNode) a[n + branch][e.nodeOut] = +1.0
                    if (e.nodeInP != netlist.groundNode) a[n + branch][e.nodeInP] = -e.gain
                    if (e.nodeInN != netlist.groundNode) a[n + branch][e.nodeInN] = +e.gain
                    rhs[n + branch] = 0.0
                }

                is Element.Bipolar -> {
                    val branchList = branchIndexOf[idx]!!
                    val beBranch = branchList[0]
                    val bcBranch = branchList[1]
                    val mask = state.states[e.componentId] ?: 0
                    val beOn = mask and 1 != 0
                    val bcOn = mask and 2 != 0

                    if (beOn) {
                        // V(B)−V(E) для NPN / V(E)−V(B) для PNP = 0.7 + Ron·i
                        val (anode, cathode) =
                            if (e.npn) e.nodeBase to e.nodeEmitter else e.nodeEmitter to e.nodeBase
                        branchKcl(anode, cathode, beBranch)
                        if (anode != netlist.groundNode) a[n + beBranch][anode] = +1.0
                        if (cathode != netlist.groundNode) a[n + beBranch][cathode] = -1.0
                        a[n + beBranch][n + beBranch] = -TransistorModel.JUNCTION_RON
                        rhs[n + beBranch] = TransistorModel.VBE
                    }
                    if (bcOn) {
                        val (anode, cathode) =
                            if (e.npn) e.nodeBase to e.nodeCollector else e.nodeCollector to e.nodeBase
                        branchKcl(anode, cathode, bcBranch)
                        if (anode != netlist.groundNode) a[n + bcBranch][anode] = +1.0
                        if (cathode != netlist.groundNode) a[n + bcBranch][cathode] = -1.0
                        a[n + bcBranch][n + bcBranch] = -TransistorModel.JUNCTION_RON
                        rhs[n + bcBranch] = TransistorModel.VBC
                    }
                    // Токовый источник β·iB (iB = iBE + iBC):
                    // NPN — из коллектора в эмиттер, PNP — обратно.
                    val beta = e.beta
                    fun cccs(rowNode: Int, sign: Double, branch: Int) {
                        if (rowNode == netlist.groundNode) return
                        a[rowNode][n + branch] += sign * beta
                    }
                    if (e.npn) {
                        if (beOn) {
                            cccs(e.nodeCollector, +1.0, beBranch)
                            cccs(e.nodeEmitter, -1.0, beBranch)
                        }
                        if (bcOn) {
                            cccs(e.nodeCollector, +1.0, bcBranch)
                            cccs(e.nodeEmitter, -1.0, bcBranch)
                        }
                    } else {
                        if (beOn) {
                            cccs(e.nodeEmitter, +1.0, beBranch)
                            cccs(e.nodeCollector, -1.0, beBranch)
                        }
                        if (bcOn) {
                            cccs(e.nodeEmitter, +1.0, bcBranch)
                            cccs(e.nodeCollector, -1.0, bcBranch)
                        }
                    }
                }

                is Element.Mosfet -> {
                    val code = state.states[e.componentId] ?: 0
                    val vgs = state.frozen[e.componentId] ?: 0.0
                    when (code) {
                        1 -> {
                            // Триод: D—S как проводимость G = K·(VGS − Vth).
                            val g = e.kFactor * (vgs - e.threshold)
                            if (g > 0) stampConductance(e.nodeDrain, e.nodeSource, g)
                        }
                        2 -> {
                            // Насыщение: источник тока I = K/2·(VGS − Vth)², D→S.
                            val i = 0.5 * e.kFactor * (vgs - e.threshold) * (vgs - e.threshold)
                            inject(e.nodeDrain, -i)
                            inject(e.nodeSource, +i)
                        }
                        else -> Unit // отсечение: D—S разомкнут
                    }
                }

                is Element.Voltmeter -> Unit

                is Element.Ammeter -> {
                    val branch = branchIndexOf[idx]!![0]
                    branchKcl(e.nodeA, e.nodeB, branch)
                    // Идеальный шунт: V(B) − V(A) = 0.
                    if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                    if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                    a[n + branch][n + branch] = 0.0
                    rhs[n + branch] = 0.0
                }
            }
        }

        // Условные ветви без состояния «выключены»: строка/столбец зануляются,
        // чтобы система не была вырожденной.
        netlist.branches.forEachIndexed { bi, ref ->
            val element = netlist.elements[ref.elementIndex]
            val componentId = componentIdOf(element)
            val used = branchUsed(ref.role, componentId)
            if (!used) {
                val row = n + bi
                for (j in 0 until size) {
                    a[row][j] = 0.0
                    a[j][row] = 0.0
                }
                a[row][row] = 1.0
                rhs[row] = 0.0
            }
        }

        // Земля: после всех штампов строка заменяется на уравнение V = 0.
        val gnd = netlist.groundNode
        for (j in 0 until size) {
            a[gnd][j] = 0.0
        }
        a[gnd][gnd] = 1.0
        rhs[gnd] = 0.0

        // Узлы без штампов недопустимы (висячий узел).
        for (node in 0 until n) {
            if (node == gnd) continue
            var empty = true
            for (j in 0 until size) {
                if (a[node][j] != 0.0) {
                    empty = false
                    break
                }
            }
            if (empty) return null
        }

        val x = GaussianSolver.solve(a, rhs) ?: return null
        return MnaSolution(x.copyOfRange(0, n), x.copyOfRange(n, size))
    }

    private fun componentIdOf(e: Element): Int = when (e) {
        is Element.Diode -> e.componentId
        is Element.Bipolar -> e.componentId
        is Element.Mosfet -> e.componentId
        else -> -1
    }
}

/** Напряжение синусоидального источника в момент [time]. */
internal fun sinusoidVoltage(amplitude: Double, frequency: Double, time: Double): Double =
    amplitude * sin(2.0 * Math.PI * frequency * time)
