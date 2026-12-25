package io.duox.filemanager.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.duox.filemanager.R
import io.duox.filemanager.ui.browser.DialogScrollContent
import io.duox.filemanager.viewmodel.EditorViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    path: String,
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    readOnly: Boolean = false,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmDiscard by remember { mutableStateOf(false) }
    LaunchedEffect(path, readOnly) { viewModel.load(path, readOnly) }

    fun requestBack() {
        if (state.saving) return
        if (state.dirty) confirmDiscard = true else onBack()
    }

    BackHandler(onBack = ::requestBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (readOnly) stringResource(R.string.editor_preview) else File(path).name.ifBlank { stringResource(R.string.editor_title) }) },
                navigationIcon = {
                    IconButton(onClick = ::requestBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.nav_back))
                    }
                },
                actions = {
                    if (!readOnly) IconButton(onClick = viewModel::save, enabled = state.dirty && !state.saving && !state.loading) {
                        Icon(Icons.Outlined.Save, stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { padding ->
        when {
            state.loading -> Text(stringResource(R.string.loading), Modifier.padding(padding).padding(16.dp))
            state.error == "too_large" -> Text(stringResource(R.string.editor_too_large), Modifier.padding(padding).padding(16.dp))
            state.error == "read" -> Text(stringResource(R.string.editor_read_error), Modifier.padding(padding).padding(16.dp))
            else -> {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    if (state.saving) Text(stringResource(R.string.editor_saving), Modifier.padding(8.dp))
                    if (state.error == "save") Text(stringResource(R.string.editor_save_error), Modifier.padding(8.dp))
                    if (state.error == "changed") Text(stringResource(R.string.editor_changed), Modifier.padding(8.dp))
                    OutlinedTextField(
                        value = state.content,
                        onValueChange = viewModel::onContentChange,
                        readOnly = readOnly,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState()),
                        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.editor_discard_title)) },
            text = {
                DialogScrollContent {
                    Text(stringResource(R.string.editor_discard_message))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    onBack()
                }) { Text(stringResource(R.string.editor_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
