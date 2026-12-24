package com.circuitlab.domain.model

/**
 * Типы компонентов, доступных в редакторе.
 *
 * Набор покрывает темы лекций по аналоговым электронным устройствам:
 * делители, RC/LC, диоды/светодиоды, биполярные и полевые транзисторы,
 * операционные усилители, потенциометры (реостатные каскады),
 * синусоидальные источники (АЧХ/переходные процессы).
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
    SINUSOIDAL_SOURCE("V", true, "Источник синусоиды"),
    GROUND("GND", false, "Земля"),
    RESISTOR("R", true, "Резистор"),
    POTENTIOMETER("RP", true, "Потенциометр"),
    CAPACITOR("C", true, "Конденсатор"),
    INDUCTOR("L", true, "Катушка индуктивности"),
    LED("LED", false, "Светодиод"),
    DIODE("D", false, "Диод"),
    TRANSISTOR_NPN("VT", true, "Транзистор NPN"),
    TRANSISTOR_PNP("VT", true, "Транзистор PNP"),
    MOSFET_N("F", true, "Полевой транзистор (N-MOSFET)"),
    OPAMP("DA", false, "Операционный усилитель"),
    SWITCH("S", false, "Выключатель"),
    VOLTMETER("VM", false, "Вольтметр"),
    AMMETER("AM", false, "Амперметр");

    /** Число пинов компонента. */
    val pinCount: Int
        get() = when (this) {
            GROUND -> 1
            TRANSISTOR_NPN, TRANSISTOR_PNP, MOSFET_N, OPAMP, POTENTIOMETER -> 3
            else -> 2
        }

    /** Участвует ли в расчёте значением [Component.value]. */
    val usesFrequency: Boolean get() = this == SINUSOIDAL_SOURCE
    val usesPosition: Boolean get() = this == POTENTIOMETER

    companion object {
        /**
         * Локальные координаты пинов (до поворота), в единицах сетки.
         * Индекс пина соответствует порядку обхода в [pinOffsets].
         */
        fun pinOffsets(type: ComponentType): Array<Pair<Double, Double>> = when (type) {
            GROUND -> arrayOf(-PIN_OFFSET to 0.0)
            // Транзисторы: 0 — база/затвор, 1 — коллектор/сток, 2 — эмиттер/исток.
            TRANSISTOR_NPN, TRANSISTOR_PNP, MOSFET_N -> arrayOf(
                -PIN_OFFSET to 0.0,
                0.0 to -PIN_OFFSET,
                0.0 to PIN_OFFSET,
            )
            // ОУ: 0 — неинвертирующий вход, 1 — инвертирующий, 2 — выход.
            OPAMP -> arrayOf(
                -PIN_OFFSET to -0.6,
                -PIN_OFFSET to 0.6,
                PIN_OFFSET to 0.0,
            )
            // Потенциометр: 0 — начало, 1 — конец, 2 — ползунок.
            POTENTIOMETER -> arrayOf(
                -PIN_OFFSET to 0.0,
                PIN_OFFSET to 0.0,
                0.0 to -PIN_OFFSET,
            )
            else -> arrayOf(-PIN_OFFSET to 0.0, PIN_OFFSET to 0.0)
        }

        /** Расстояние от центра компонента до пина, в единицах сетки. */
        const val PIN_OFFSET = 1.5
    }
}

/** Пин компонента (индекс от 0 до [ComponentType.pinCount] − 1). */
data class Pin(val index: Int)

/**
 * Электронный компонент на холсте.
 *
 * [x], [y] — координаты в единицах сетки (snap-to-grid).
 * [rotation] — поворот вокруг центра, градусы (0/90/180/270).
 * [value] — номинал: Ом, В, А, Ф, Гн, β транзистора или Vth MOSFET.
 * [closed] — состояние переключателя.
 * [frequency] — частота синусоидального источника, Гц.
 * [position] — положение ползунка потенциометра 0..1
 *   (доля сопротивления между пином A и ползунком).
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
    val frequency: Double = 50.0,
    val position: Double = 0.5,
) {
    init {
        require(rotation % 90 == 0) { "Поворот должен быть кратен 90°" }
    }

    /** Локальные координаты пина (до поворота), в единицах сетки. */
    fun localPin(pin: Pin): Pair<Double, Double> {
        val offsets = ComponentType.pinOffsets(type)
        return offsets.getOrElse(pin.index) { offsets.last() }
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
        const val PIN_OFFSET = ComponentType.PIN_OFFSET
    }
}

/** Провод, соединяющий два пина компонентов. */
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
