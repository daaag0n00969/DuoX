package io.duox.filemanager.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.duox.filemanager.engine.FileEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import java.security.MessageDigest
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
    val saving: Boolean = false,
    val readOnly: Boolean = false,
    val originalHash: String? = null,
) {
    val dirty: Boolean get() = content != original
}

class EditorViewModel(
    private val engine: FileEngine,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state

    private var generation = 0L

    fun load(path: String, readOnly: Boolean = false) {
        val request = ++generation
        _state.value = EditorUiState(path = path, readOnly = readOnly, loading = true)
        viewModelScope.launch {
            val result = withContext(io) {
                runCatching {
                    val file = File(path)
                    if (file.length() > 1_500_000L) error("too_large")
                    val before = engine.sha256(file)
                    val content = engine.readText(file)
                    check(before == engine.sha256(file)) { "changed" }
                    content to before
                }
            }
            if (request != generation) return@launch
            _state.value = result.fold(
                onSuccess = { (text, hash) -> EditorUiState(path = path, content = text, original = text, loading = false, readOnly = readOnly, originalHash = hash) },
                onFailure = { error -> EditorUiState(path = path, loading = false, readOnly = readOnly,
                    error = if (error.message == "too_large") "too_large" else "read") },
            )
        }
    }

    fun onContentChange(value: String) {
        _state.update { if (it.readOnly || it.loading) it else it.copy(content = value, saved = false) }
    }

    fun save() {
        val current = _state.value
        if (current.readOnly || current.loading || current.saving || !current.dirty || current.originalHash == null) return
        val request = generation
        _state.update { it.copy(saving = true, saved = false, error = null) }
        viewModelScope.launch {
            val result = withContext(io) {
                runCatching {
                    val file = File(current.path)
                    check(file.isFile && engine.sha256(file) == current.originalHash) { "changed" }
                    engine.writeText(file, current.content)
                    val expected = MessageDigest.getInstance("SHA-256").digest(current.content.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    check(engine.sha256(file) == expected) { "changed" }
                    expected
                }
            }
            if (request != generation) return@launch
            _state.update { latest ->
                // Only the captured snapshot was saved. Edits entered while IO ran remain dirty.
                result.fold(
                    onSuccess = { hash -> latest.copy(original = current.content, originalHash = hash,
                        saved = latest.content == current.content, saving = false, error = null) },
                    onFailure = { error -> latest.copy(saved = false, saving = false,
                        error = if (error.message == "changed") "changed" else "save") },
                )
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
