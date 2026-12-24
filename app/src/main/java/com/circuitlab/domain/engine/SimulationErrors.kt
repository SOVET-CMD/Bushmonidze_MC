package com.circuitlab.domain.engine

/**
 * Ошибки и предупреждения, которые движок возвращает вместо исключений.
 * Любая проблемная схема даёт понятное сообщение, а не крэш.
 */
sealed class CircuitError(val message: String) {
    /** Схема вообще пуста. */
    object EmptyCircuit : CircuitError("Схема пуста. Добавьте компоненты.")

    /** Нет компонента «Земля» — эталонный узел не определён. */
    object NoGround : CircuitError("Схема не содержит земли. Добавьте компонент «Земля».")

    /** Есть узлы, не имеющие постоянного пути к земле. */
    object OpenCircuit : CircuitError(
        "Разомкнутая цепь: найдены узлы без соединения к земле."
    )

    /** Матрица вырождена при наличии связной схемы — например, КЗ источников. */
    object ShortCircuit : CircuitError(
        "Короткое замыкание: матрица схемы вырождена."
    )

    /** Некорректный номинал (≤ 0, NaN, бесконечность). */
    data class InvalidValue(val label: String) : CircuitError(
        "Номинал $label должен быть числом больше нуля."
    )

    /** Не удалось подобрать решение (не сошёлся итерационный процесс диода). */
    object ConvergenceFailed : CircuitError(
        "Не удалось сойтись решению: проверьте параметры схемы."
    )

    /** Прочая числовая ошибка. */
    object SingularMatrix : CircuitError("Не удалось решить схему: проверьте соединения.")
}

/** Результат анализа одной точки (или одного шага транзиентного анализа). */
data class SimulationResult(
    /** Напряжение на узле относительно земли: индекс узла → В. */
    val nodeVoltages: Map<Int, Double>,
    /** Напряжения на пинах компонентов: (id компонента, индекс пина) → В. */
    val pinVoltages: Map<Pair<Int, Int>, Double>,
    /** Токи через провода: id провода → А (направление from → to). */
    val wireCurrents: Map<Int, Double>,
    /** Токи через компоненты: id → А (напряжение «+» к «−»). */
    val componentCurrents: Map<Int, Double>,
    /** Светодиоды горят: id компонента → true. */
    val ledStates: Map<Int, Boolean>,
    /** Показания приборов: id компонента → В или А. */
    val meterReadings: Map<Int, Double>,
    /** Текущее время транзиентного анализа, с (0.0 для DC). */
    val time: Double,
    /** (id компонента, индекс пина) → индекс узла (для щупа/графика). */
    val pinNodes: Map<Pair<Int, Int>, Int> = emptyMap(),
    /** Времена сэмплов транзиентного анализа, с (null для DC). */
    val times: DoubleArray? = null,
    /** Напряжения узлов по времени: сэмпл → массив напряжений (null для DC). */
    val nodeSeries: List<DoubleArray>? = null,
)

/** Полный результат запуска: значение или ошибка. */
sealed class SimulationOutcome {
    data class Success(val result: SimulationResult) : SimulationOutcome()
    data class Failure(val error: CircuitError) : SimulationOutcome()
}
