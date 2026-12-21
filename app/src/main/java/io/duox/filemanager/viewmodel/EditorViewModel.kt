package io.duox.filemanager.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.duox.filemanager.engine.FileEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class EditorUiState(
    val path: String = "",
    val content: String = "",
    val original: String = "",
    val loading: Boolean = true,
    val error: String? = null,
    val saved: Boolean = false,
) {
    val dirty: Boolean get() = content != original
}

class EditorViewModel(
    private val engine: FileEngine,
) : ViewModel() {
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state

    fun load(path: String) {
        viewModelScope.launch {
            _state.value = EditorUiState(path = path, loading = true)
            val result = withContext(Dispatchers.IO) {
                runCatching { engine.readText(File(path)) }
            }
            _state.value = result.fold(
                onSuccess = { text -> EditorUiState(path = path, content = text, original = text, loading = false) },
                onFailure = { error ->
                    EditorUiState(
                        path = path,
                        loading = false,
                        error = if (error.message == "too_large") "too_large" else "read",
                    )
                },
            )
        }
    }

    fun onContentChange(value: String) {
        _state.update { it.copy(content = value, saved = false) }
    }

    fun save() {
        val current = _state.value
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { engine.writeText(File(current.path), current.content) }
            }
            _state.update {
                if (result.isSuccess) it.copy(original = it.content, saved = true, error = null)
                else it.copy(error = "save")
            }
        }
    }

    companion object {
        fun factory(engine: FileEngine) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = EditorViewModel(engine) as T
        }
    }
}
