package com.circuitlab.data

import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.domain.model.Wire

/**
 * Три демонстрационные схемы из спецификации MVP:
 * делитель напряжения, LED с резистором и зарядка RC-цепи.
 */
object Examples {

    fun divider(): Circuit = Circuit(
        components = listOf(
            Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 10.0),
            Component(id = 2, type = ComponentType.RESISTOR, x = 8, y = 6, label = "R1", value = 1_000.0),
            Component(id = 3, type = ComponentType.RESISTOR, x = 12, y = 6, label = "R2", value = 1_000.0),
            Component(id = 4, type = ComponentType.GROUND, x = 15, y = 9, label = "GND1"),
        ),
        wires = listOf(
            Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
            Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
            Wire(id = 3, fromComponent = 3, fromPin = 1, toComponent = 4, toPin = 0),
            Wire(id = 4, fromComponent = 4, fromPin = 0, toComponent = 1, toPin = 0),
        ),
    )

    fun ledWithResistor(): Circuit = Circuit(
        components = listOf(
            Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 4, y = 6, label = "V1", value = 5.0),
            Component(id = 2, type = ComponentType.RESISTOR, x = 8, y = 6, label = "R1", value = 1_000.0),
            Component(id = 3, type = ComponentType.LED, x = 12, y = 6, label = "LED1"),
            Component(id = 4, type = ComponentType.GROUND, x = 15, y = 9, label = "GND1"),
        ),
        wires = listOf(
            Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
            Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
            Wire(id = 3, fromComponent = 3, fromPin = 1, toComponent = 4, toPin = 0),
            Wire(id = 4, fromComponent = 4, fromPin = 0, toComponent = 1, toPin = 0),
        ),
    )

    fun rcCharging(): Circuit = Circuit(
        components = listOf(
            Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 3, y = 6, label = "V1", value = 5.0),
            Component(id = 2, type = ComponentType.SWITCH, x = 7, y = 6, label = "S1", closed = true),
            Component(id = 3, type = ComponentType.RESISTOR, x = 11, y = 6, label = "R1", value = 1_000.0),
            Component(id = 4, type = ComponentType.CAPACITOR, x = 15, y = 6, label = "C1", value = 100e-6),
            Component(id = 5, type = ComponentType.GROUND, x = 18, y = 9, label = "GND1"),
        ),
        wires = listOf(
            Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
            Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 3, toPin = 0),
            Wire(id = 3, fromComponent = 3, fromPin = 1, toComponent = 4, toPin = 0),
            Wire(id = 4, fromComponent = 4, fromPin = 1, toComponent = 5, toPin = 0),
            Wire(id = 5, fromComponent = 5, fromPin = 0, toComponent = 1, toPin = 0),
        ),
    )

    /**
     * Инвертирующий усилитель на ОУ (лекции по АЭУ, тема «усилительные
     * устройства»): Rin = 1 кОм, Rf = 10 кОм, Vin = 1 В / 1 кГц.
     * Коэффициент передачи K = −Rf/Rin = −10.
     */
    fun invertingOpAmp(): Circuit = Circuit(
        components = listOf(
            Component(
                id = 1, type = ComponentType.SINUSOIDAL_SOURCE,
                x = 3, y = 4, label = "V1", value = 1.0, frequency = 1000.0,
            ),
            Component(id = 2, type = ComponentType.RESISTOR, x = 7, y = 4, label = "R1", value = 1_000.0),
            Component(id = 3, type = ComponentType.RESISTOR, x = 11, y = 8, label = "R2", value = 10_000.0),
            Component(id = 4, type = ComponentType.OPAMP, x = 12, y = 4, label = "DA1"),
            Component(id = 5, type = ComponentType.GROUND, x = 16, y = 9, label = "GND1"),
        ),
        wires = listOf(
            // V1(+) → R1 → инвертирующий вход DA1.
            Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
            Wire(id = 2, fromComponent = 2, fromPin = 1, toComponent = 4, toPin = 1),
            // Обратная связь R2: инвертирующий вход ↔ выход.
            Wire(id = 3, fromComponent = 4, fromPin = 1, toComponent = 3, toPin = 0),
            Wire(id = 4, fromComponent = 3, fromPin = 1, toComponent = 4, toPin = 2),
            // Неинвертирующий вход и минус источника — на землю.
            Wire(id = 5, fromComponent = 4, fromPin = 0, toComponent = 5, toPin = 0),
            Wire(id = 6, fromComponent = 5, fromPin = 0, toComponent = 1, toPin = 0),
        ),
    )

    /**
     * Ключ на NPN-транзисторе (лекции: «стабилизация режима биполярных
     * транзисторов», переключение): Vcc = 5 В, Rc = 1 кОм, Rb = 47 кОм,
     * β = 100 → транзистор в насыщении, VCE ≈ 0.2 В.
     */
    fun bjtSwitch(): Circuit = Circuit(
        components = listOf(
            Component(id = 1, type = ComponentType.DC_VOLTAGE_SOURCE, x = 3, y = 6, label = "V1", value = 5.0),
            Component(id = 2, type = ComponentType.RESISTOR, x = 8, y = 3, label = "R1", value = 47_000.0),
            Component(id = 3, type = ComponentType.RESISTOR, x = 8, y = 8, label = "R2", value = 1_000.0),
            Component(
                id = 4, type = ComponentType.TRANSISTOR_NPN,
                x = 12, y = 6, label = "VT1", value = 100.0,
            ),
            Component(id = 5, type = ComponentType.GROUND, x = 16, y = 9, label = "GND1"),
        ),
        wires = listOf(
            // Питание: V1(+) → коллекторный резистор R2 → коллектор.
            Wire(id = 1, fromComponent = 1, fromPin = 1, toComponent = 3, toPin = 0),
            Wire(id = 2, fromComponent = 3, fromPin = 1, toComponent = 4, toPin = 1),
            // База через R1 от того же питания.
            Wire(id = 3, fromComponent = 1, fromPin = 1, toComponent = 2, toPin = 0),
            Wire(id = 4, fromComponent = 2, fromPin = 1, toComponent = 4, toPin = 0),
            // Эмиттер и минус источника — на землю.
            Wire(id = 5, fromComponent = 4, fromPin = 2, toComponent = 5, toPin = 0),
            Wire(id = 6, fromComponent = 5, fromPin = 0, toComponent = 1, toPin = 0),
        ),
    )

    /** Набор примеров: имя файла → схема. */
    fun all(): List<Pair<String, Circuit>> = listOf(
        "Делитель напряжения" to divider(),
        "LED + резистор" to ledWithResistor(),
        "Зарядка RC" to rcCharging(),
        "Усилитель на ОУ (K = −10)" to invertingOpAmp(),
        "Ключ на NPN-транзисторе" to bjtSwitch(),
    )
}
