package com.circuitlab.domain.engine

import com.circuitlab.domain.model.ComponentType
import kotlin.math.abs

/**
 * Решение линейной системы методом Гаусса с выбором ведущего элемента
 * (partial pivoting). Отдельный класс, чтобы численная часть была
 * тестируемой и не зависела от модели схемы.
 */
internal object GaussianSolver {

    /** Решает A·x = b. A — массив строк, модифицируется. Возвращает null при вырождении. */
    fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val x = DoubleArray(n)
        for (col in 0 until n) {
            // Выбор ведущего элемента.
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
            x[row] = sum / a[row][row]
            if (!x[row].isFinite()) return null
        }
        return x
    }
}

/**
 * Состояние нелинейных/энергетических элементов на момент решения.
 *
 * @param diodeOn состояние диодов: id компонента → включён ли (модель ВАХ).
 * @param capacitorVoltages напряжение на конденсаторах прошлого шага (компаньон-модель Эйлера).
 * @param inductorCurrents токи через катушки прошлого шага.
 * @param dt шаг транзиентного анализа, с; null — чистый DC-анализ.
 */
internal data class SolverState(
    val diodeOn: Map<Int, Boolean> = emptyMap(),
    val capacitorVoltages: Map<Int, Double> = emptyMap(),
    val inductorCurrents: Map<Int, Double> = emptyMap(),
    val dt: Double? = null,
)

/** Решение MNA-системы: напряжения узлов и токи ветвей. */
internal data class MnaSolution(
    val nodeVoltages: DoubleArray,
    val branchCurrents: Map<Int, Double>,
)

/**
 * Ядро симуляции: построение матрицы MNA (Modified Nodal Analysis)
 * и решение её методом Гаусса. Без какой-либо привязки к UI.
 */
internal object MnaSolver {

    /**
     * Решает схему один раз для состояния [state].
     * Возвращает null, если матрица вырождена.
     */
    fun solve(netlist: Netlist, state: SolverState): MnaSolution? {
        val n = netlist.nodeCount
        val branchCount = netlist.branchElementIndexes.size
        val size = n + branchCount
        if (size == 0) return null

        val a = Array(size) { DoubleArray(size) }
        val rhs = DoubleArray(size)

        // Индекс ветви для элемента (или -1).
        val branchIndexOf = IntArray(netlist.elements.size) { -1 }
        netlist.branchElementIndexes.forEachIndexed { branchIdx, elemIdx ->
            branchIndexOf[elemIdx] = branchIdx
        }

        fun addBranchKcl(node: Int, branch: Int, sign: Double) {
            if (node == netlist.groundNode) return
            a[node][n + branch] += sign
            a[n + branch][node] += 0.0 // нижняя часть заполняется отдельно
        }

        for ((idx, e) in netlist.elements.withIndex()) {
            when (e) {
                is Element.Resistor -> stampConductance(a, e.nodeA, e.nodeB, 1.0 / e.resistance!!)
                is Element.Wire -> stampConductance(a, e.nodeA, e.nodeB, 1.0 / e.resistance!!)
                is Element.SwitchClosed -> stampConductance(a, e.nodeA, e.nodeB, 1.0 / e.resistance!!)

                is Element.CurrentSource -> {
                    // Ток течёт из A в B внутри источника: A теряет ток, B получает.
                    if (e.nodeA != netlist.groundNode) rhs[e.nodeA] -= e.current
                    if (e.nodeB != netlist.groundNode) rhs[e.nodeB] += e.current
                }

                is Element.VoltageSource -> {
                    val branch = branchIndexOf[idx]
                    // KCL: ток ветви вытекает из A и втекает в B.
                    addBranchKcl(e.nodeA, branch, +1.0)
                    addBranchKcl(e.nodeB, branch, -1.0)
                    // Уравнение ветви: V(B) − V(A) = источник.
                    if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                    if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                    a[n + branch][n + branch] = 0.0
                    rhs[n + branch] = e.voltage
                }

                is Element.Capacitor -> {
                    val dt = state.dt
                    if (dt != null && dt > 0.0) {
                        // Companion-модель обратного Эйлера:
                        // G = C/dt параллельно источнику тока G·V_prev (из B в A).
                        val g = e.capacitance / dt
                        stampConductance(a, e.nodeA, e.nodeB, g)
                        val vPrev = state.capacitorVoltages[idx] ?: 0.0
                        val iSource = g * vPrev
                        if (e.nodeA != netlist.groundNode) rhs[e.nodeA] += iSource
                        if (e.nodeB != netlist.groundNode) rhs[e.nodeB] -= iSource
                    }
                    // В DC конденсатор — разомкнут, штампов нет.
                }

                is Element.Inductor -> {
                    val branch = branchIndexOf[idx]
                    addBranchKcl(e.nodeA, branch, +1.0)
                    addBranchKcl(e.nodeB, branch, -1.0)
                    val dt = state.dt
                    if (dt != null && dt > 0.0) {
                        // V(B) − V(A) = L/dt · (i − i_prev)
                        val lOverDt = e.inductance / dt
                        if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                        if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                        a[n + branch][n + branch] = -lOverDt
                        rhs[n + branch] = -lOverDt * (state.inductorCurrents[idx] ?: 0.0)
                    } else {
                        // DC: катушка — короткое замыкание, V(B) − V(A) = 0.
                        if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                        if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                        a[n + branch][n + branch] = 0.0
                        rhs[n + branch] = 0.0
                    }
                }

                is Element.Diode -> {
                    val branch = branchIndexOf[idx]
                    val on = state.diodeOn[e.componentId] == true
                    if (on) {
                        addBranchKcl(e.nodeA, branch, +1.0)
                        addBranchKcl(e.nodeB, branch, -1.0)
                        // V(A) − V(K) = Vth + Ron·i
                        if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = +1.0
                        if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = -1.0
                        a[n + branch][n + branch] = -e.onResistance
                        rhs[n + branch] = e.forwardVoltage
                    }
                    // Выключенный диод — разомкнут (ветви нет).
                }

                is Element.Voltmeter -> Unit // идеальный вольтметр: разомкнут

                is Element.Ammeter -> {
                    val branch = branchIndexOf[idx]
                    addBranchKcl(e.nodeA, branch, +1.0)
                    addBranchKcl(e.nodeB, branch, -1.0)
                    // Идеальный шунт: V(B) − V(A) = 0.
                    if (e.nodeA != netlist.groundNode) a[n + branch][e.nodeA] = -1.0
                    if (e.nodeB != netlist.groundNode) a[n + branch][e.nodeB] = +1.0
                    a[n + branch][n + branch] = 0.0
                    rhs[n + branch] = 0.0
                }
            }
        }

        // Для выключенных диодов ветвь объявлена в branchElementIndexes, но не
        // используется — её строка/столбец остаются нулевыми и делают систему
        // вырожденной. Зануляем такие ветви явно: i = 0.
        for ((branch, elemIdx) in netlist.branchElementIndexes.withIndex()) {
            val e = netlist.elements[elemIdx]
            val used = when (e) {
                is Element.Diode -> state.diodeOn[e.componentId] == true
                else -> true
            }
            if (!used) {
                val row = n + branch
                for (j in 0 until size) {
                    a[row][j] = 0.0
                    a[j][row] = 0.0
                }
                a[row][row] = 1.0
                rhs[row] = 0.0
            }
        }

        // Земля: после всех штампов строка узла заменяется на уравнение V = 0.
        // Столбец земли остаётся: он умножается на V = 0 и не влияет на результат.
        val g = netlist.groundNode
        for (j in 0 until size) {
            a[g][j] = 0.0
        }
        a[g][g] = 1.0
        rhs[g] = 0.0

        // Незанятые строки (узлы без штампов) не должны быть нулевыми:
        // если узел в схеме присутствует, но к нему не присоединён ни один
        // элемент, система вырождается — это «разомкнутая цепь».
        for (node in 0 until n) {
            if (node == netlist.groundNode) continue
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

        val branchCurrents = HashMap<Int, Double>()
        netlist.branchElementIndexes.forEachIndexed { branch, elemIdx ->
            branchCurrents[elemIdx] = x[n + branch]
        }
        return MnaSolution(x.copyOfRange(0, n), branchCurrents)
    }

    private fun stampConductance(a: Array<DoubleArray>, nodeA: Int, nodeB: Int, g: Double) {
        if (nodeA != -1) {
            a[nodeA][nodeA] += g
            a[nodeA][nodeB] -= g
        }
        if (nodeB != -1) {
            a[nodeB][nodeB] += g
            a[nodeB][nodeA] -= g
        }
    }
}
