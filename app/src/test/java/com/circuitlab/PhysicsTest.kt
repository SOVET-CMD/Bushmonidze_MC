package com.circuitlab

import com.circuitlab.data.Examples
import com.circuitlab.domain.engine.CircuitError
import com.circuitlab.domain.engine.SimulationEngine
import com.circuitlab.domain.engine.SimulationOutcome
import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.domain.model.Wire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Физические тесты MVP (из спецификации):
 * делитель напряжения, LED + резистор, зарядка RC, а также
 * обработка ошибок: нет земли, разомкнутая цепь, КЗ, некорректный номинал.
 */
class PhysicsTest {

    private fun requireSuccess(outcome: SimulationOutcome) : com.circuitlab.domain.engine.SimulationResult {
        assertTrue(
            "Ожидался успешный расчёт, получено: $outcome",
            outcome is SimulationOutcome.Success,
        )
        return (outcome as SimulationOutcome.Success).result
    }

    // ------------------------------------------------------------------
    // 1. Делитель напряжения: 10 В, R1 = R2 = 1 кОм → 5 В ± 0.01
    // ------------------------------------------------------------------

    @Test
    fun dividerGivesFiveVolts() {
        val result = requireSuccess(SimulationEngine.runDc(Examples.divider()))
        // Напряжение в средней точке (пин 1 резистора R1, id = 2).
        val mid = result.pinVoltages[2 to 1]!!
        assertClose("Средняя точка", expected = 5.0, actual = mid, tolerance = 0.01)
        // Правый край R2 — на земле.
        val bottom = result.pinVoltages[3 to 1]!!
        assertClose("Нижняя точка", expected = 0.0, actual = bottom, tolerance = 0.01)
        // Источник: 10 В на положительном выходе.
        val source = result.pinVoltages[1 to 1]!!
        assertClose("Источник", expected = 10.0, actual = source, tolerance = 0.01)
        // Ток через R1: 10 В / 2 кОм = 5 мА.
        val current = result.componentCurrents[2]!!
        assertClose("Ток R1", expected = 0.005, actual = current, tolerance = 0.0001)
    }

    // ------------------------------------------------------------------
    // 2. LED + резистор: 5 В, 1 кОм → 3.2 мА ± 0.01, LED горит
    // ------------------------------------------------------------------

    @Test
    fun ledCurrentIsThreePointTwoMilliamps() {
        val result = requireSuccess(SimulationEngine.runDc(Examples.ledWithResistor()))
        val ledCurrent = result.componentCurrents[3]!!
        val inMilliamps = ledCurrent * 1000.0
        assertClose("Ток LED, мА", expected = 3.2, actual = inMilliamps, tolerance = 0.01)
        assertEquals("LED должен гореть", true, result.ledStates[3])
        // Обратная сторона: LED в цепи действительно «включён» решателем.
        assertTrue("Диод должен пройти итерацию сходимости", ledCurrent > 0.001)
    }

    // ------------------------------------------------------------------
    // 3. Зарядка RC: 5 В, 1 кОм, 100 мкФ, t = 0.1 с → 3.16 В ± 0.01
    // ------------------------------------------------------------------

    @Test
    fun rcChargingAtTenthSecond() {
        val result = requireSuccess(
            SimulationEngine.runTransient(Examples.rcCharging(), dt = 1e-3, tEnd = 0.1),
        )
        val voltageA = result.pinVoltages[4 to 0]!!   // C1, контакт к резистору
        val voltageB = result.pinVoltages[4 to 1]!!   // C1, контакт к земле
        val capacitorVoltage = voltageA - voltageB
        assertClose("Напряжение на конденсаторе", expected = 3.16, actual = capacitorVoltage, tolerance = 0.01)
    }

    // ------------------------------------------------------------------
    // 4. Нет земли → понятная ошибка
    // ------------------------------------------------------------------

    @Test
    fun missingGroundIsReported() {
        val circuit = Circuit(
            components = listOf(
                Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 5.0),
                Component(id = 2, type = ComponentType.RESISTOR, x = 8, y = 6, label = "R1", value = 1000.0),
            ),
            wires = listOf(
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
                Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 1, toPin = 0),
            ),
        )
        val outcome = SimulationEngine.runDc(circuit)
        assertTrue("Ожидалась ошибка NoGround: $outcome", outcome is SimulationOutcome.Failure)
        assertEquals(CircuitError.NoGround, (outcome as SimulationOutcome.Failure).error)
    }

    // ------------------------------------------------------------------
    // 5. Разомкнутая цепь → понятная ошибка
    // ------------------------------------------------------------------

    @Test
    fun openCircuitIsReported() {
        val circuit = Circuit(
            components = listOf(
                Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 5.0),
                Component(id = 2, type = ComponentType.RESISTOR, x = 8, y = 6, label = "R1", value = 1000.0),
                Component(id = 3, type = ComponentType.GROUND, x = 1, y = 9, label = "GND1"),
            ),
            wires = listOf(
                // Источник замкнут на землю, резистор подключён только одним концом.
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
                Wire(id = 2, fromComponent = 3, fromPin = 0, toComponent = 1, toPin = 0),
            ),
        )
        val outcome = SimulationEngine.runDc(circuit)
        assertTrue("Ожидалась ошибка OpenCircuit: $outcome", outcome is SimulationOutcome.Failure)
        assertEquals(CircuitError.OpenCircuit, (outcome as SimulationOutcome.Failure).error)
    }

    // ------------------------------------------------------------------
    // 6. Короткое замыкание → понятная ошибка
    // ------------------------------------------------------------------

    @Test
    fun shortCircuitIsReported() {
        val circuit = Circuit(
            components = listOf(
                Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 10.0),
                Component(id = 2, type = ComponentType.GROUND, x = 1, y = 9, label = "GND1"),
            ),
            wires = listOf(
                // Полюса источника соединены напрямую проводом.
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 1, toPin = 0),
                Wire(id = 2, fromComponent = 2, fromPin = 0, toComponent = 1, toPin = 0),
            ),
        )
        val outcome = SimulationEngine.runDc(circuit)
        assertTrue("Ожидалась ошибка ShortCircuit: $outcome", outcome is SimulationOutcome.Failure)
        assertEquals(CircuitError.ShortCircuit, (outcome as SimulationOutcome.Failure).error)
    }

    // ------------------------------------------------------------------
    // 7. Некорректный номинал → понятная ошибка
    // ------------------------------------------------------------------

    @Test
    fun invalidNominalIsReported() {
        val circuit = Circuit(
            components = listOf(
                Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 5.0),
                Component(id = 2, type = ComponentType.RESISTOR, x = 8, y = 6, label = "R1", value = 0.0),
                Component(id = 3, type = ComponentType.GROUND, x = 1, y = 9, label = "GND1"),
            ),
            wires = listOf(
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
                Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
                Wire(id = 3, fromComponent = 3, fromPin = 0, toComponent = 1, toPin = 0),
            ),
        )
        val outcome = SimulationEngine.runDc(circuit)
        assertTrue("Ожидалась ошибка InvalidValue: $outcome", outcome is SimulationOutcome.Failure)
        assertEquals(CircuitError.InvalidValue("R1"), (outcome as SimulationOutcome.Failure).error)
    }

    // ------------------------------------------------------------------
    // 8. Пустая схема → понятная ошибка
    // ------------------------------------------------------------------

    @Test
    fun emptyCircuitIsReported() {
        val outcome = SimulationEngine.runDc(Circuit())
        assertTrue("Ожидалась ошибка EmptyCircuit: $outcome", outcome is SimulationOutcome.Failure)
        assertEquals(CircuitError.EmptyCircuit, (outcome as SimulationOutcome.Failure).error)
    }

    // ------------------------------------------------------------------
    // 9. Операционный усилитель: инвертирующий усилитель K = −10
    // ------------------------------------------------------------------

    @Test
    fun invertingOpAmpGainIsMinusTen() {
        val outcome = SimulationEngine.run(Examples.invertingOpAmp())
        val result = requireSuccess(outcome)
        val times = result.times ?: assertFail("Ожидался транзиентный анализ (AC-источник)")
        val series = result.nodeSeries ?: assertFail("Ожидался временной ряд")
        val outNode = result.pinNodes[4 to 2] ?: assertFail("Нет узла выхода DA1")
        // t = 0.25 мс — первая вершина синуса (1 кГц): Vin = 1 В → Vout = −10 В.
        val index = times.indexOfFirst { kotlin.math.abs(it - 0.00025) < 1e-9 }
        assertTrue("Нет сэмпла t = 0.25 мс (times.size=${times.size})", index >= 0)
        val vOut = series[index][outNode]
        assertClose("Выход ОУ при sin-вершине", expected = -10.0, actual = vOut, tolerance = 0.1)
        assertTrue("Должно быть больше 1000 сэмплов", times.size >= 1000)
    }

    // ------------------------------------------------------------------
    // 10. Биполярный транзистор: ключ в насыщении, VCE ≈ 0.2 В
    // ------------------------------------------------------------------

    @Test
    fun bjtSwitchIsSaturated() {
        val result = requireSuccess(SimulationEngine.runDc(Examples.bjtSwitch()))
        val vCollector = result.pinVoltages[4 to 1]!!  // коллектор VT1
        val vEmitter = result.pinVoltages[4 to 2]!!    // эмиттер VT1
        val vce = vCollector - vEmitter
        assertClose("VCE в насыщении", expected = 0.2, actual = vce, tolerance = 0.05)
        // Ток коллектора: (5 − 0.2) В / 1 кОм ≈ 4.8 мА.
        val iCollector = (5.0 - vCollector) / 1000.0
        assertClose("Ток коллектора, А", expected = 0.0048, actual = iCollector, tolerance = 0.0005)
    }

    // ------------------------------------------------------------------
    // 11. MOSFET: рабочая точка в насыщении, VDS ≈ 4 В
    // ------------------------------------------------------------------

    @Test
    fun mosfetOperatingPointInSaturation() {
        val circuit = Circuit(
            components = listOf(
                Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 3, y = 3, label = "V1", value = 3.0),
                Component(id = 2, type = ComponentType.DC_VOLTAGE_SOURCE, x = 3, y = 9, label = "V2", value = 5.0),
                Component(id = 3, type = ComponentType.RESISTOR, x = 8, y = 9, label = "R1", value = 100.0),
                Component(id = 4, type = ComponentType.MOSFET_N, x = 12, y = 6, label = "F1", value = 2.0),
                Component(id = 5, type = ComponentType.GROUND, x = 16, y = 11, label = "GND1"),
            ),
            wires = listOf(
                // V1 управляет затвором: VGS = 3 В > Vth = 2 В.
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 4, toPin = 0),
                // V2 через R1 на сток.
                Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
                Wire(id = 3, fromComponent = 3, fromPin = 1, toComponent = 4, toPin = 1),
                // Исток и оба «минуса» — на землю.
                Wire(id = 4, fromComponent = 4, fromPin = 2, toComponent = 5, toPin = 0),
                Wire(id = 5, fromComponent = 5, fromPin = 0, toComponent = 1, toPin = 0),
                Wire(id = 6, fromComponent = 5, fromPin = 0, toComponent = 2, toPin = 0),
            ),
        )
        val result = requireSuccess(SimulationEngine.runDc(circuit))
        val vDrain = result.pinVoltages[4 to 1]!!
        // I = K/2·(VGS − Vth)² = 0.02/2·1 = 10 мА; падение на R1 = 1 В → VDS = 4 В.
        assertClose("VDS в насыщении", expected = 4.0, actual = vDrain, tolerance = 0.05)
    }

    // ------------------------------------------------------------------
    // 12. Синусоидальный источник: временной ряд для графика
    // ------------------------------------------------------------------

    @Test
    fun sineSourceProducesTimeSeries() {
        val circuit = Circuit(
            components = listOf(
                Component(
                    id = 1, type = ComponentType.SINUSOIDAL_SOURCE,
                    x = 4, y = 6, label = "V1", value = 1.0, frequency = 1000.0,
                ),
                Component(id = 2, type = ComponentType.RESISTOR, x = 9, y = 6, label = "R1", value = 1_000.0),
                Component(id = 3, type = ComponentType.GROUND, x = 13, y = 9, label = "GND1"),
            ),
            wires = listOf(
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
                Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
                Wire(id = 3, fromComponent = 3, fromPin = 0, toComponent = 1, toPin = 0),
            ),
        )
        val result = requireSuccess(SimulationEngine.run(circuit))
        val times = result.times ?: assertFail("Ожидался временной ряд")
        val series = result.nodeSeries ?: assertFail("Ожидался временной ряд")
        val node = result.pinNodes[1 to 1] ?: assertFail("Нет узла выхода V1")
        val peak = times.indices.maxOf { kotlin.math.abs(series[it][node]) }
        assertClose("Пик синуса, В", expected = 1.0, actual = peak, tolerance = 0.02)
        // 20 периодов при 1 кГц с шагом 1/100 периода.
        assertTrue("Сэмплов должно быть ~2000, получено ${times.size}", times.size in 1900..2100)
    }

    // ------------------------------------------------------------------
    // 13. Потенциометр: делитель с ползунком 25 % → 7.5 В
    // ------------------------------------------------------------------

    @Test
    fun potentiometerDividerGivesSevenPointFiveVolts() {
        val circuit = Circuit(
            components = listOf(
                Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 10.0),
                Component(
                    id = 2, type = ComponentType.POTENTIOMETER,
                    x = 9, y = 6, label = "RP1", value = 10_000.0, position = 0.25,
                ),
                Component(id = 3, type = ComponentType.GROUND, x = 14, y = 9, label = "GND1"),
            ),
            wires = listOf(
                Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
                Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
                Wire(id = 3, fromComponent = 3, fromPin = 0, toComponent = 1, toPin = 0),
            ),
        )
        val result = requireSuccess(SimulationEngine.runDc(circuit))
        val wiper = result.pinVoltages[2 to 2]!!  // ползунок
        // A—W = 2.5 кОм, W—B = 7.5 кОм → Vw = 10 · 7.5/10 = 7.5 В.
        assertClose("Напряжение на ползунке", expected = 7.5, actual = wiper, tolerance = 0.01)
    }

    private fun assertFail(message: String): Nothing {
        org.junit.Assert.fail(message)
        throw IllegalStateException(message)
    }

    private fun assertClose(label: String, expected: Double, actual: Double, tolerance: Double) {
        val diff = kotlin.math.abs(expected - actual)
        assertTrue(
            "$label: ожидалось $expected ± $tolerance, получено $actual (Δ=$diff)",
            diff <= tolerance,
        )
    }
}
