package io.duox.filemanager.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.duox.filemanager.R
import io.duox.filemanager.viewmodel.SearchViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    root: String,
    showHidden: Boolean,
    viewModel: SearchViewModel,
    onBack: () -> Unit,
    onJump: (path: String, isDirectory: Boolean) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(root) { viewModel.setRoot(root) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.search_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.stop()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.nav_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text(stringResource(R.string.search_from, root), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint)) },
            )
            Row {
                Button(onClick = { viewModel.start(showHidden) }, enabled = !state.running) {
                    Text(stringResource(R.string.search_start))
                }
                OutlinedButton(
                    onClick = viewModel::stop,
                    enabled = state.running,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(stringResource(R.string.search_stop))
                }
            }
            Text(
                text = if (state.running) stringResource(R.string.search_running)
                else stringResource(R.string.search_results, state.results.size),
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (!state.running && state.results.isEmpty() && state.query.isNotBlank()) {
                Text(stringResource(R.string.search_empty))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.results, key = { it.path }) { item ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                val parent = File(item.path).parent ?: item.path
                                onJump(if (item.isDirectory) item.path else parent, item.isDirectory)
                            }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.bodyLarge)
                        Text(item.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
