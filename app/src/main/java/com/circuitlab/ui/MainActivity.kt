package com.circuitlab.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.circuitlab.ui.editor.EditorScreen
import com.circuitlab.ui.projects.ProjectsScreen
import com.circuitlab.ui.theme.CircuitLabTheme

/** Текущий экран приложения: список проектов либо редактор. */
private sealed interface Screen {
    data object Projects : Screen
    data class Editor(val projectName: String, val isNew: Boolean) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CircuitLabTheme(darkTheme = true) {
                CircuitLabApp()
            }
        }
    }
}

@Composable
private fun CircuitLabApp() {
    var screen by remember { mutableStateOf<Screen>(Screen.Projects) }
    when (val current = screen) {
        is Screen.Projects -> ProjectsScreen(
            onOpenProject = { name -> screen = Screen.Editor(name, isNew = false) },
            onCreateProject = { name -> screen = Screen.Editor(name, isNew = true) },
        )
        is Screen.Editor -> EditorScreen(
            projectName = current.projectName,
            isNew = current.isNew,
            onBack = { screen = Screen.Projects },
        )
    }
}
