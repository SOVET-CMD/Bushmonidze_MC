package com.circuitlab.ui.editor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.circuitlab.data.ProjectRepository
import com.circuitlab.domain.engine.CircuitError
import com.circuitlab.domain.engine.SimulationEngine
import com.circuitlab.domain.engine.SimulationOutcome
import com.circuitlab.domain.engine.SimulationResult
import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.domain.model.Project
import com.circuitlab.domain.model.Wire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Состояние редактора: схема, выделение, инструменты и результат симуляции. */
data class EditorState(
    val projectName: String = "Проект",
    val circuit: Circuit = Circuit(),
    val selectedComponentId: Int? = null,
    val wireToolActive: Boolean = false,
    /** Пин, выбранный как первая точка провода: (id компонента, индекс пина). */
    val pendingWirePin: Pair<Int, Int>? = null,
    /** Режим щупа (осциллограф): показывает график напряжения на пине. */
    val probeMode: Boolean = false,
    /** Пин, на котором висит щуп. */
    val probedPin: Pair<Int, Int>? = null,
    val simulation: SimulationResult? = null,
    val simulationError: String? = null,
    val isRunning: Boolean = false,
    /** Временное сообщение (ошибки валидации, «сохранено»…). */
    val statusMessage: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val nextComponentId: Int = 1,
    val nextWireId: Int = 1,
)

/**
 * ViewModel редактора: единственная точка изменения схемы.
 * Все действия UI (добавление, провода, номиналы, запуск) проходят отсюда —
 * цепочка UI → ViewModel → состояние → отрисовка замкнута.
 */
class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ProjectRepository(application)

    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private val undoStack = ArrayDeque<Circuit>()
    private val redoStack = ArrayDeque<Circuit>()

    init {
        repository.ensureExamples()
    }

    // ------------------------------------------------------------------
    // Проекты
    // ------------------------------------------------------------------

    fun openProject(name: String, isNew: Boolean) {
        val project = if (isNew) Project(name = name, circuit = Circuit()) else repository.load(name)
        undoStack.clear()
        redoStack.clear()
        _state.value = EditorState(
            projectName = name,
            circuit = project?.circuit ?: Circuit(),
            nextComponentId = (project?.circuit?.components?.maxOfOrNull { it.id } ?: 0) + 1,
            nextWireId = (project?.circuit?.wires?.maxOfOrNull { it.id } ?: 0) + 1,
        )
    }

    fun saveProject() {
        val s = _state.value
        repository.save(Project(name = s.projectName, circuit = s.circuit))
        _state.update { it.copy(statusMessage = "Проект сохранён") }
    }

    // ------------------------------------------------------------------
    // Undo / Redo
    // ------------------------------------------------------------------

    /** Делает снимок текущей схемы перед изменением. */
    private fun pushHistory() {
        val current = _state.value.circuit
        undoStack.addLast(current)
        if (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val previous = undoStack.removeLast()
        redoStack.addLast(_state.value.circuit)
        _state.update {
            it.copy(circuit = previous, simulation = null, isRunning = false)
        }
        refreshHistoryFlags()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(_state.value.circuit)
        _state.update {
            it.copy(circuit = next, simulation = null, isRunning = false)
        }
        refreshHistoryFlags()
    }

    private fun refreshHistoryFlags() {
        _state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    // ------------------------------------------------------------------
    // Компоненты
    // ------------------------------------------------------------------

    fun addComponent(type: ComponentType) {
        pushHistory()
        val s = _state.value
        val id = s.nextComponentId
        val label = nextLabel(s.circuit, type, id)
        val spot = findFreeSpot(s.circuit)
        val component = Component(
            id = id,
            type = type,
            x = spot.first,
            y = spot.second,
            label = label,
            value = defaultValue(type),
            closed = true,
        )
        _state.update {
            it.copy(
                circuit = it.circuit.copy(components = it.circuit.components + component),
                nextComponentId = id + 1,
                selectedComponentId = id,
                simulation = null,
                isRunning = false,
                statusMessage = null,
            )
        }
        refreshHistoryFlags()
    }

    fun selectComponent(id: Int?) {
        _state.update {
            it.copy(
                selectedComponentId = id,
                pendingWirePin = if (id == null) null else it.pendingWirePin,
                statusMessage = null,
            )
        }
    }

    fun deleteSelected() {
        val id = _state.value.selectedComponentId ?: return
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(
                    components = s.circuit.components.filterNot { it.id == id },
                    wires = s.circuit.wires.filterNot { it.fromComponent == id || it.toComponent == id },
                ),
                selectedComponentId = null,
                simulation = null,
                isRunning = false,
            )
        }
        refreshHistoryFlags()
    }

    fun deleteWire(wireId: Int) {
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(wires = s.circuit.wires.filterNot { it.id == wireId }),
                simulation = null,
                isRunning = false,
            )
        }
        refreshHistoryFlags()
    }

    fun rotateSelected() {
        val id = _state.value.selectedComponentId ?: return
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(
                    components = s.circuit.components.map {
                        if (it.id == id) it.copy(rotation = (it.rotation + 90) % 360) else it
                    },
                ),
                simulation = null,
                isRunning = false,
            )
        }
        refreshHistoryFlags()
    }

    /**
     * Установка номинала. Возвращает true, если значение применилось;
     * при некорректном значении (≤ 0, NaN) ставит сообщение об ошибке
     * и ничего не меняет.
     */
    fun setSelectedValue(raw: String): Boolean {
        val id = _state.value.selectedComponentId ?: return false
        val component = _state.value.circuit.components.find { it.id == id } ?: return false
        if (!component.type.hasValue) return false
        val parsed = raw.replace(',', '.').toDoubleOrNull()
        if (parsed == null || !parsed.isFinite() || parsed <= 0.0) {
            _state.update { it.copy(statusMessage = "Номинал ${component.label} должен быть числом больше нуля") }
            return false
        }
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(
                    components = s.circuit.components.map {
                        if (it.id == id) it.copy(value = parsed) else it
                    },
                ),
                simulation = null,
                isRunning = false,
                statusMessage = null,
            )
        }
        refreshHistoryFlags()
        return true
    }

    /**
     * Частота синусоидального источника, Гц (> 0).
     * Возвращает true, если значение применилось.
     */
    fun setFrequencySelected(raw: String): Boolean {
        val id = _state.value.selectedComponentId ?: return false
        val component = _state.value.circuit.components.find { it.id == id } ?: return false
        if (component.type != ComponentType.SINUSOIDAL_SOURCE) return false
        val parsed = raw.replace(',', '.').replace("к", "e3").toDoubleOrNull()
        if (parsed == null || !parsed.isFinite() || parsed <= 0.0) {
            _state.update { it.copy(statusMessage = "Частота ${component.label} должна быть больше нуля") }
            return false
        }
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(
                    components = s.circuit.components.map {
                        if (it.id == id) it.copy(frequency = parsed) else it
                    },
                ),
                simulation = null,
                isRunning = false,
                statusMessage = null,
            )
        }
        refreshHistoryFlags()
        return true
    }

    /**
     * Положение ползунка потенциометра, % от 0 до 100.
     * Возвращает true, если значение применилось.
     */
    fun setPositionSelected(raw: String): Boolean {
        val id = _state.value.selectedComponentId ?: return false
        val component = _state.value.circuit.components.find { it.id == id } ?: return false
        if (component.type != ComponentType.POTENTIOMETER) return false
        val percent = raw.replace(',', '.').toDoubleOrNull()
        if (percent == null || !percent.isFinite() || percent < 0.0 || percent > 100.0) {
            _state.update { it.copy(statusMessage = "Положение ${component.label}: от 0 до 100 %") }
            return false
        }
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(
                    components = s.circuit.components.map {
                        if (it.id == id) it.copy(position = percent / 100.0) else it
                    },
                ),
                simulation = null,
                isRunning = false,
                statusMessage = null,
            )
        }
        refreshHistoryFlags()
        return true
    }

    fun toggleSwitchSelected() {
        val id = _state.value.selectedComponentId ?: return
        pushHistory()
        _state.update { s ->
            s.copy(
                circuit = s.circuit.copy(
                    components = s.circuit.components.map {
                        if (it.id == id && it.type == ComponentType.SWITCH) it.copy(closed = !it.closed) else it
                    },
                ),
                simulation = null,
                isRunning = false,
            )
        }
        refreshHistoryFlags()
    }

    /**
     * Перемещение компонента во время перетаскивания (без записи в историю).
     * Снимок для undo делается один раз в [beginMove].
     */
    fun moveComponent(id: Int, gridX: Int, gridY: Int) {
        val s = _state.value
        val current = s.circuit.components.find { it.id == id } ?: return
        if (current.x == gridX && current.y == gridY) return
        _state.update { st ->
            st.copy(
                circuit = st.circuit.copy(
                    components = st.circuit.components.map {
                        if (it.id == id) it.copy(x = gridX, y = gridY) else it
                    },
                ),
                simulation = null,
                isRunning = false,
            )
        }
    }

    /** Начало перетаскивания: один снимок истории + выделение. */
    fun beginMove(id: Int) {
        pushHistory()
        refreshHistoryFlags()
        selectComponent(id)
    }

    // ------------------------------------------------------------------
    // Провода
    // ------------------------------------------------------------------

    fun toggleWireTool() {
        _state.update {
            it.copy(
                wireToolActive = !it.wireToolActive,
                pendingWirePin = null,
                probeMode = false,
                statusMessage = null,
            )
        }
    }

    fun toggleProbeMode() {
        _state.update {
            it.copy(
                probeMode = !it.probeMode,
                wireToolActive = false,
                pendingWirePin = null,
                statusMessage = if (!it.probeMode) "Щуп: коснитесь пина" else null,
            )
        }
    }

    fun clearProbe() {
        _state.update { it.copy(probedPin = null, probeMode = false, statusMessage = null) }
    }

    /**
     * Клик по пину: в режиме щупа — подключает щуп к пину; в режиме
     * провода — первый пин запоминается, второй создаёт соединение.
     */
    fun onPinTapped(componentId: Int, pinIndex: Int): String {
        if (_state.value.probeMode) {
            _state.update { it.copy(probedPin = componentId to pinIndex, statusMessage = null) }
            val label = _state.value.circuit.components.find { it.id == componentId }?.label ?: "?"
            return "Щуп: $label, пин ${pinIndex + 1}"
        }
        val s = _state.value
        val pending = s.pendingWirePin
        if (pending == null) {
            _state.update { it.copy(pendingWirePin = componentId to pinIndex, statusMessage = null) }
            return "Теперь выберите второй пин"
        }
        if (pending.first == componentId && pending.second == pinIndex) {
            _state.update { it.copy(statusMessage = "Нельзя соединить пин сам с собой") }
            return "Нельзя соединить пин сам с собой"
        }
        val duplicate = s.circuit.wires.any { w ->
            (w.fromComponent == pending.first && w.fromPin == pending.second &&
                w.toComponent == componentId && w.toPin == pinIndex) ||
                (w.toComponent == pending.first && w.toPin == pending.second &&
                    w.fromComponent == componentId && w.fromPin == pinIndex)
        }
        if (duplicate) {
            _state.update { it.copy(statusMessage = "Такое соединение уже существует", pendingWirePin = null) }
            return "Такое соединение уже существует"
        }
        pushHistory()
        val wire = Wire(
            id = s.nextWireId,
            fromComponent = pending.first,
            fromPin = pending.second,
            toComponent = componentId,
            toPin = pinIndex,
        )
        _state.update {
            it.copy(
                circuit = it.circuit.copy(wires = it.circuit.wires + wire),
                nextWireId = it.nextWireId + 1,
                pendingWirePin = null,
                simulation = null,
                isRunning = false,
                statusMessage = null,
            )
        }
        refreshHistoryFlags()
        return "Провод подключён"
    }

    fun cancelWire() {
        _state.update { it.copy(pendingWirePin = null, statusMessage = null) }
    }

    fun clearStatus() {
        _state.update { it.copy(statusMessage = null, simulationError = null) }
    }

    // ------------------------------------------------------------------
    // Симуляция
    // ------------------------------------------------------------------

    fun startSimulation() {
        val circuit = _state.value.circuit
        if (_state.value.isRunning) return
        _state.update { it.copy(isRunning = true, simulationError = null, statusMessage = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                SimulationEngine.run(circuit)
            }
            when (outcome) {
                is SimulationOutcome.Success -> _state.update {
                    it.copy(
                        simulation = outcome.result,
                        isRunning = true,
                        simulationError = null,
                    )
                }
                is SimulationOutcome.Failure -> _state.update {
                    it.copy(
                        simulation = null,
                        isRunning = false,
                        simulationError = outcome.error.message,
                    )
                }
            }
        }
    }

    fun stopSimulation() {
        _state.update {
            it.copy(isRunning = false, simulation = null, simulationError = null, statusMessage = null)
        }
    }

    // ------------------------------------------------------------------
    // Вспомогательное
    // ------------------------------------------------------------------

    private fun nextLabel(circuit: Circuit, type: ComponentType, id: Int): String {
        val used = circuit.components.filter { it.type == type }
        val maxNumber = used
            .mapNotNull { it.label.removePrefix(type.prefix).toIntOrNull() }
            .maxOrNull() ?: 0
        return type.prefix + (maxNumber + 1)
    }

    private fun defaultValue(type: ComponentType): Double = when (type) {
        ComponentType.DC_VOLTAGE_SOURCE -> 5.0
        ComponentType.DC_CURRENT_SOURCE -> 0.001
        ComponentType.SINUSOIDAL_SOURCE -> 1.0
        ComponentType.RESISTOR -> 1_000.0
        ComponentType.POTENTIOMETER -> 10_000.0
        ComponentType.CAPACITOR -> 100e-6
        ComponentType.INDUCTOR -> 0.01
        ComponentType.TRANSISTOR_NPN, ComponentType.TRANSISTOR_PNP -> 100.0
        ComponentType.MOSFET_N -> 2.0
        else -> 0.0
    }

    /** Ищет свободное место для нового компонента (по спирали от точки). */
    private fun findFreeSpot(circuit: Circuit): Pair<Int, Int> {
        val occupied = circuit.components.map { it.x to it.y }.toSet()
        val candidates = sequence {
            var ring = 0
            while (ring < 100) {
                for (dx in -ring..ring) {
                    for (dy in -ring..ring) {
                        if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != ring) continue
                        yield(10 + dx to 8 + dy)
                    }
                }
                ring++
            }
        }
        return candidates.first { it !in occupied }
    }

    companion object {
        private const val MAX_HISTORY = 100
    }
}
