package com.circuitlab.ui

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
    // Полноэкранный режим: системные панели скрыты, жест «свайп от края»
    // показывает их временно. Состояние переживает пересоздание Activity.
    var fullscreen by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    DisposableEffect(fullscreen) {
        val window = (context as? Activity)?.window
        if (window != null) {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            if (fullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    val toggleFullscreen = { fullscreen = !fullscreen }
    when (val current = screen) {
        is Screen.Projects -> ProjectsScreen(
            onOpenProject = { name -> screen = Screen.Editor(name, isNew = false) },
            onCreateProject = { name -> screen = Screen.Editor(name, isNew = true) },
            fullscreen = fullscreen,
            onToggleFullscreen = toggleFullscreen,
        )
        is Screen.Editor -> EditorScreen(
            projectName = current.projectName,
            isNew = current.isNew,
            onBack = { screen = Screen.Projects },
            fullscreen = fullscreen,
            onToggleFullscreen = toggleFullscreen,
        )
    }
}
