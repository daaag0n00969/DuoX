package io.duox.filemanager.ui.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.duox.filemanager.domain.model.PaneId

data class PaneDragSession(
    val sourcePane: PaneId,
    val path: String,
    val label: String,
    val pointer: Offset,
    val hoverPane: PaneId? = null,
)

class PaneDragController {
    var session by mutableStateOf<PaneDragSession?>(null)
        private set
    private val bounds = mutableMapOf<PaneId, Rect>()

    fun updateBounds(paneId: PaneId, rect: Rect) {
        bounds[paneId] = rect
    }

    fun start(sourcePane: PaneId, path: String, label: String, pointer: Offset) {
        session = PaneDragSession(sourcePane, path, label, pointer, hoverPane = paneAt(pointer))
    }

    fun move(pointer: Offset) {
        val current = session ?: return
        session = current.copy(pointer = pointer, hoverPane = paneAt(pointer))
    }

    fun end(): PaneDragSession? {
        val current = session
        session = null
        return current
    }

    fun cancel() {
        session = null
    }

    private fun paneAt(pointer: Offset): PaneId? =
        bounds.entries.firstOrNull { it.value.contains(pointer) }?.key
}
