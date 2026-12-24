package com.circuitlab.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.ui.theme.MeterColor
import kotlinx.coroutines.launch

/**
 * Экран редактора: канва, палитра, свойства выделенного компонента,
 * управление симуляцией. UI шлёт события во ViewModel и читает состояние.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    projectName: String,
    isNew: Boolean,
    onBack: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    viewModel: EditorViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    LaunchedEffect(projectName) {
        viewModel.openProject(projectName, isNew)
    }

    val message = state.simulationError ?: state.statusMessage
    LaunchedEffect(message) {
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearStatus()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            state.projectName,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.isRunning) {
                            Text(
                                "Симуляция: t = ${"%.1f".format(state.simulation?.time ?: 0.0)} с",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.saveProject()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    GlyphIconButton(
                        "⛶",
                        if (fullscreen) "Обычный режим" else "Полноэкранный режим",
                        tint = if (fullscreen) MaterialTheme.colorScheme.secondary else Color.Unspecified,
                        onClick = onToggleFullscreen,
                    )
                    GlyphIconButton("↶", "Отменить", enabled = state.canUndo, onClick = viewModel::undo)
                    GlyphIconButton("↷", "Вернуть", enabled = state.canRedo, onClick = viewModel::redo)
                    GlyphIconButton("💾", "Сохранить", onClick = viewModel::saveProject)
                    if (state.isRunning) {
                        GlyphIconButton(
                            "⏸",
                            "Остановить",
                            tint = MaterialTheme.colorScheme.secondary,
                            onClick = viewModel::stopSimulation,
                        )
                    } else {
                        IconButton(onClick = viewModel::startSimulation) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = "Запустить",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            // Нижняя панель (палитра/щуп) не должна уезжать под системную
            // навигацию и вырез экрана; в полноэкранном режиме инсеты = 0.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    ),
            ) {
            val probe = state.probedPin
            val sim = state.simulation
            val probeNode = probe?.let { sim?.pinNodes?.get(it) }
            if (probe != null && sim != null && probeNode != null) {
                val probeLabel = state.circuit.components.find { it.id == probe.first }?.label ?: "?"
                val times = sim.times
                val series = sim.nodeSeries
                if (times != null && series != null) {
                    val values = DoubleArray(times.size) { series[it][probeNode] }
                    ChartPanel(
                        title = "Щуп: $probeLabel, пин ${probe.second + 1} — U(t)",
                        times = times,
                        values = values,
                        onClose = viewModel::clearProbe,
                    )
                } else {
                    // DC: показываем одно значение.
                    val dcValue = sim.pinVoltages[probe]
                    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Щуп: $probeLabel, пин ${probe.second + 1} — " +
                                    if (dcValue != null) "U = ${"%.3f".format(dcValue)} В (DC)" else "нет данных",
                                fontSize = 13.sp,
                                color = MeterColor,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = viewModel::clearProbe) {
                                Text("Скрыть", fontSize = 12.sp)
                            }
                        }
                    }
                }
            } else {
                PaletteBar(state.wireToolActive, state.probeMode, viewModel)
            }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            CircuitCanvas(
                circuit = state.circuit,
                selectedComponentId = state.selectedComponentId,
                wireToolActive = state.wireToolActive,
                probeMode = state.probeMode,
                pendingWirePin = state.pendingWirePin,
                simulation = state.simulation,
                callbacks = CanvasCallbacks(
                    onComponentTap = { id -> viewModel.selectComponent(id) },
                    onPinTap = { id, pin -> viewModel.onPinTapped(id, pin) },
                    onCanvasTap = { viewModel.selectComponent(null) },
                    onBeginMove = { id -> viewModel.beginMove(id) },
                    onComponentMoved = { id, x, y -> viewModel.moveComponent(id, x, y) },
                ),
            )

            // Подсказка режима провода.
            if (state.wireToolActive) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    shape = MaterialTheme.shapes.small,
                ) {
                    val hint = if (state.pendingWirePin == null) {
                        "Провод: выберите первый пин"
                    } else {
                        "Провод: выберите второй пин"
                    }
                    Text(
                        hint,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            // Панель свойств выделенного компонента.
            val selected = state.circuit.components.find { it.id == state.selectedComponentId }
            if (selected != null && !state.wireToolActive) {
                PropertiesPanel(
                    component = selected,
                    onValueChange = { text -> viewModel.setSelectedValue(text) },
                    onFrequency = { text -> viewModel.setFrequencySelected(text) },
                    onPosition = { text -> viewModel.setPositionSelected(text) },
                    onRotate = viewModel::rotateSelected,
                    onDelete = viewModel::deleteSelected,
                    onToggleSwitch = viewModel::toggleSwitchSelected,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .heightIn(max = 300.dp)
                        .padding(bottom = 12.dp)
                        .padding(horizontal = 12.dp)
                        // Клавиатура не должна перекрывать поля ввода.
                        .imePadding(),
                )
            }
        }
    }
}

@Composable
private fun PaletteBar(wireToolActive: Boolean, probeMode: Boolean, viewModel: EditorViewModel) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            HorizontalDivider(color = Color(0xFF2C2A33))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = wireToolActive,
                    onClick = viewModel::toggleWireTool,
                    label = { Text("Провод") },
                )
                FilterChip(
                    selected = probeMode,
                    onClick = viewModel::toggleProbeMode,
                    label = { Text("Щуп") },
                )
                PaletteEntry("R", "Резистор") { viewModel.addComponent(ComponentType.RESISTOR) }
                PaletteEntry("RP", "Потенциометр") { viewModel.addComponent(ComponentType.POTENTIOMETER) }
                PaletteEntry("V", "Источник U") { viewModel.addComponent(ComponentType.DC_VOLTAGE_SOURCE) }
                PaletteEntry("V∼", "Синусоида") { viewModel.addComponent(ComponentType.SINUSOIDAL_SOURCE) }
                PaletteEntry("I", "Источник I") { viewModel.addComponent(ComponentType.DC_CURRENT_SOURCE) }
                PaletteEntry("C", "Конденсатор") { viewModel.addComponent(ComponentType.CAPACITOR) }
                PaletteEntry("L", "Катушка") { viewModel.addComponent(ComponentType.INDUCTOR) }
                PaletteEntry("D", "Диод") { viewModel.addComponent(ComponentType.DIODE) }
                PaletteEntry("LED", "Светодиод") { viewModel.addComponent(ComponentType.LED) }
                PaletteEntry("VT", "Транзистор NPN") { viewModel.addComponent(ComponentType.TRANSISTOR_NPN) }
                PaletteEntry("VT", "Транзистор PNP") { viewModel.addComponent(ComponentType.TRANSISTOR_PNP) }
                PaletteEntry("F", "MOSFET") { viewModel.addComponent(ComponentType.MOSFET_N) }
                PaletteEntry("DA", "Операционный усилитель") { viewModel.addComponent(ComponentType.OPAMP) }
                PaletteEntry("S", "Выключатель") { viewModel.addComponent(ComponentType.SWITCH) }
                PaletteEntry("V", "Вольтметр") { viewModel.addComponent(ComponentType.VOLTMETER) }
                PaletteEntry("A", "Амперметр") { viewModel.addComponent(ComponentType.AMMETER) }
                PaletteEntry("⏚", "Земля") { viewModel.addComponent(ComponentType.GROUND) }
            }
        }
    }
}

@Composable
private fun PaletteEntry(short: String, description: String, onClick: () -> Unit) {    AssistChip(
        onClick = onClick,
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(short, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(4.dp))
                Text(description, fontSize = 12.sp)
            }
        },
    )
}

@Composable
private fun PropertiesPanel(
    component: Component,
    onValueChange: (String) -> Boolean,
    onFrequency: (String) -> Boolean,
    onPosition: (String) -> Boolean,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
    onToggleSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 4.dp,
    ) {
        // Прокрутка: на узких экранах с клавиатурой панель не обрезается.
        Column(
            modifier = Modifier
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${component.label} · ${component.type.title}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
                Row {
                    if (component.type == ComponentType.SWITCH) {
                        TextButton(onClick = onToggleSwitch) {
                            Text(if (component.closed) "Разомкнуть" else "Замкнуть", fontSize = 12.sp)
                        }
                    }
                    GlyphIconButton("↻", "Повернуть", onClick = onRotate)
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Удалить",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (component.type.hasValue) {
                ValueField(
                    label = valueLabel(component),
                    initialValue = ComponentShapes.formatEditable(component.value),
                    onCommit = onValueChange,
                )
            } else if (component.type == ComponentType.GROUND) {
                Text(
                    "Эталонный узел (0 В) — обязателен для расчёта",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            } else {
                Text(
                    "Прибор: показания видны после запуска симуляции",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            if (component.type == ComponentType.SINUSOIDAL_SOURCE) {
                ValueField(
                    label = "Частота, Гц",
                    initialValue = ComponentShapes.formatEditable(component.frequency),
                    onCommit = onFrequency,
                )
            }
            if (component.type == ComponentType.POTENTIOMETER) {
                ValueField(
                    label = "Ползунок, % (0…100)",
                    initialValue = ComponentShapes.formatEditable(component.position * 100.0),
                    onCommit = onPosition,
                )
            }
        }
    }
}

private fun valueLabel(component: Component): String = when (component.type) {
    ComponentType.RESISTOR, ComponentType.POTENTIOMETER -> "Сопротивление, Ом"
    ComponentType.CAPACITOR -> "Ёмкость, Ф"
    ComponentType.INDUCTOR -> "Индуктивность, Гн"
    ComponentType.DC_VOLTAGE_SOURCE -> "Напряжение, В"
    ComponentType.SINUSOIDAL_SOURCE -> "Амплитуда, В"
    ComponentType.DC_CURRENT_SOURCE -> "Ток, А"
    ComponentType.TRANSISTOR_NPN, ComponentType.TRANSISTOR_PNP -> "Коэффициент β (hFE)"
    ComponentType.MOSFET_N -> "Порог Vth, В"
    else -> "Номинал"
}

/** Кнопка с текстовым глифом вместо векторной иконки. */
@Composable
private fun GlyphIconButton(
    glyph: String,
    description: String,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Text(
            glyph,
            fontSize = 18.sp,
            color = if (tint != Color.Unspecified) {
                tint
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
            },
        )
    }
}

@Composable
private fun ValueField(label: String, initialValue: String, onCommit: (String) -> Boolean) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    var error by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            error = false
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        label = { Text(label) },
        isError = error,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            val applied = onCommit(text)
            error = !applied
            if (applied) focusManager.clearFocus()
        }),
        textStyle = TextStyle(fontSize = 14.sp),
    )
}
