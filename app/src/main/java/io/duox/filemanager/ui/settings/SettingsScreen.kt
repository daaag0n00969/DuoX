package io.duox.filemanager.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.duox.filemanager.BuildConfig
import io.duox.filemanager.R
import io.duox.filemanager.domain.model.ListDensity
import io.duox.filemanager.domain.model.SortDirection
import io.duox.filemanager.domain.model.SortField
import io.duox.filemanager.domain.model.ThemeMode
import io.duox.filemanager.viewmodel.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.nav_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.titleMedium)
            ThemeMode.entries.forEach { mode ->
                RadioRow(
                    selected = settings.themeMode == mode,
                    label = stringResource(
                        when (mode) {
                            ThemeMode.SYSTEM -> R.string.settings_theme_system
                            ThemeMode.LIGHT -> R.string.settings_theme_light
                            ThemeMode.DARK -> R.string.settings_theme_dark
                        },
                    ),
                    onClick = { viewModel.setTheme(mode) },
                )
            }
            SwitchRow(
                label = stringResource(R.string.settings_dynamic_color),
                summary = stringResource(R.string.settings_dynamic_color_summary),
                checked = settings.dynamicColor,
                onChecked = viewModel::setDynamicColor,
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            SwitchRow(
                label = stringResource(R.string.settings_show_hidden),
                checked = settings.showHidden,
                onChecked = viewModel::setShowHidden,
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(stringResource(R.string.settings_default_sort), style = MaterialTheme.typography.titleMedium)
            SortField.entries.forEach { field ->
                RadioRow(
                    selected = settings.defaultSort.field == field,
                    label = stringResource(
                        when (field) {
                            SortField.NAME -> R.string.sort_name
                            SortField.SIZE -> R.string.sort_size
                            SortField.MODIFIED -> R.string.sort_modified
                            SortField.EXTENSION -> R.string.sort_extension
                        },
                    ),
                    onClick = { viewModel.setDefaultSort(settings.defaultSort.copy(field = field)) },
                )
            }
            RadioRow(
                selected = settings.defaultSort.direction == SortDirection.ASC,
                label = stringResource(R.string.sort_ascending),
                onClick = { viewModel.setDefaultSort(settings.defaultSort.copy(direction = SortDirection.ASC)) },
            )
            RadioRow(
                selected = settings.defaultSort.direction == SortDirection.DESC,
                label = stringResource(R.string.sort_descending),
                onClick = { viewModel.setDefaultSort(settings.defaultSort.copy(direction = SortDirection.DESC)) },
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(stringResource(R.string.settings_density), style = MaterialTheme.typography.titleMedium)
            RadioRow(
                selected = settings.density == ListDensity.COMPACT,
                label = stringResource(R.string.settings_density_compact),
                onClick = { viewModel.setDensity(ListDensity.COMPACT) },
            )
            RadioRow(
                selected = settings.density == ListDensity.COMFORTABLE,
                label = stringResource(R.string.settings_density_comfortable),
                onClick = { viewModel.setDensity(ListDensity.COMFORTABLE) },
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            SwitchRow(
                label = stringResource(R.string.settings_confirm_delete),
                checked = settings.confirmDelete,
                onChecked = viewModel::setConfirmDelete,
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(stringResource(R.string.settings_about_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.settings_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AppUpdateSection()
        }
    }
}

@Composable
private fun RadioRow(selected: Boolean, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    summary: String? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (summary != null) {
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}
