package io.duox.filemanager.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.duox.filemanager.domain.model.FileItem
import io.duox.filemanager.engine.FileEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class SearchUiState(
    val root: String = "",
    val query: String = "",
    val running: Boolean = false,
    val results: List<FileItem> = emptyList(),
)

class SearchViewModel(
    private val engine: FileEngine,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state
    private var job: Job? = null
    @Volatile private var cancelled = false

    fun setRoot(path: String) {
        _state.update { it.copy(root = path) }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun start(showHidden: Boolean) {
        val snapshot = _state.value
        if (snapshot.query.isBlank() || snapshot.root.isBlank()) return
        stop()
        cancelled = false
        _state.update { it.copy(running = true, results = emptyList()) }
        job = viewModelScope.launch {
            runCatching {
                engine.search(
                    root = File(snapshot.root),
                    query = snapshot.query,
                    showHidden = showHidden,
                    cancelled = { cancelled },
                ) { item ->
                    _state.update { current -> current.copy(results = current.results + item) }
                }
            }
            _state.update { it.copy(running = false) }
        }
    }

    fun stop() {
        cancelled = true
        job?.cancel()
        job = null
        _state.update { it.copy(running = false) }
    }

    companion object {
        fun factory(engine: FileEngine) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchViewModel(engine) as T
        }
    }
}
