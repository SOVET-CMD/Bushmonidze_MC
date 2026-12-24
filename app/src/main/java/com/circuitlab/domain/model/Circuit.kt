package com.circuitlab.domain.model

/**
 * Типы компонентов, доступных в редакторе MVP v1.0.
 */
enum class ComponentType(
    /** Начало автоматической подписи: R1, V1, C1… */
    val prefix: String,
    /** Есть ли числовой номинал (сопротивление, напряжение…). */
    val hasValue: Boolean,
    /** Название на русском для интерфейса. */
    val title: String,
) {
    DC_VOLTAGE_SOURCE("V", true, "Источник напряжения"),
    DC_CURRENT_SOURCE("I", true, "Источник тока"),
    GROUND("GND", false, "Земля"),
    RESISTOR("R", true, "Резистор"),
    CAPACITOR("C", true, "Конденсатор"),
    INDUCTOR("L", true, "Катушка индуктивности"),
    LED("LED", false, "Светодиод"),
    DIODE("D", false, "Диод"),
    SWITCH("S", false, "Выключатель"),
    VOLTMETER("VM", false, "Вольтметр"),
    AMMETER("AM", false, "Амперметр"),
}

/**
 * Пин компонента: 0 — левый («−»/«начало»), 1 — правый («+»/«конец»)
 * в локальной системе координат компонента (до поворота).
 */
data class Pin(val index: Int)

/**
 * Электронный компонент на холсте.
 *
 * [x], [y] — координаты в единицах сетки (snap-to-grid).
 * [rotation] — поворот вокруг центра, градусы (0/90/180/270).
 * [value] — номинал: Ом, В, А, Ф или Гн в зависимости от типа.
 * [closed] — состояние переключателя.
 */
data class Component(
    val id: Int,
    val type: ComponentType,
    val x: Int,
    val y: Int,
    val rotation: Int = 0,
    val label: String,
    val value: Double = 0.0,
    val closed: Boolean = true,
) {
    init {
        require(rotation % 90 == 0) { "Поворот должен быть кратен 90°" }
    }

    /** Локальные координаты пина (до поворота), в единицах сетки. */
    fun localPin(pin: Pin): Pair<Double, Double> = when (pin.index) {
        0 -> -PIN_OFFSET to 0.0
        else -> PIN_OFFSET to 0.0
    }

    /** Координаты пина в системе координат схемы (с учётом поворота). */
    fun pinPosition(pin: Pin): Pair<Double, Double> {
        val (lx, ly) = localPin(pin)
        val rad = Math.toRadians(rotation.toDouble())
        val cos = Math.cos(rad)
        val sin = Math.sin(rad)
        return (x + lx * cos - ly * sin) to (y + lx * sin + ly * cos)
    }

    companion object {
        /** Расстояние от центра компонента до пина, в единицах сетки. */
        const val PIN_OFFSET = 1.5
    }
}

/**
 * Провод: соединение пина одного компонента с пином другого.
 * Провода моделируются как крайне малое сопротивление (1 мкОм),
 * поэтому по ним считается реальный ток для подсветки.
 */
data class Wire(
    val id: Int,
    val fromComponent: Int,
    val fromPin: Int,
    val toComponent: Int,
    val toPin: Int,
)

/** Полная схема: компоненты + провода. */
data class Circuit(
    val components: List<Component> = emptyList(),
    val wires: List<Wire> = emptyList(),
)

/** Метаданные сохранённого проекта. */
data class Project(
    val name: String,
    val circuit: Circuit,
    val updatedAt: Long = System.currentTimeMillis(),
)
