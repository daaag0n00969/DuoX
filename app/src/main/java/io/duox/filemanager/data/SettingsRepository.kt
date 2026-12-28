package io.duox.filemanager.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.duox.filemanager.domain.model.AppSettings
import io.duox.filemanager.domain.model.ListDensity
import io.duox.filemanager.domain.model.SortDirection
import io.duox.filemanager.domain.model.SortField
import io.duox.filemanager.domain.model.SortSpec
import io.duox.filemanager.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "duox_settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val hidden = booleanPreferencesKey("show_hidden")
        val sortField = stringPreferencesKey("sort_field")
        val sortDir = stringPreferencesKey("sort_dir")
        val foldersFirst = booleanPreferencesKey("folders_first")
        val density = stringPreferencesKey("density")
        val confirmDelete = booleanPreferencesKey("confirm_delete")
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map { prefs ->
        AppSettings(
            themeMode = prefs[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            dynamicColor = prefs[Keys.dynamic] ?: true,
            showHidden = prefs[Keys.hidden] ?: false,
            defaultSort = SortSpec(
                field = prefs[Keys.sortField]?.let { runCatching { SortField.valueOf(it) }.getOrNull() } ?: SortField.NAME,
                direction = prefs[Keys.sortDir]?.let { runCatching { SortDirection.valueOf(it) }.getOrNull() } ?: SortDirection.ASC,
                foldersFirst = prefs[Keys.foldersFirst] ?: true,
            ),
            density = prefs[Keys.density]?.let { runCatching { ListDensity.valueOf(it) }.getOrNull() } ?: ListDensity.COMFORTABLE,
            confirmDelete = prefs[Keys.confirmDelete] ?: true,
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsStore.edit { prefs ->
            val current = AppSettings(
                themeMode = prefs[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
                dynamicColor = prefs[Keys.dynamic] ?: true,
                showHidden = prefs[Keys.hidden] ?: false,
                defaultSort = SortSpec(
                    field = prefs[Keys.sortField]?.let { runCatching { SortField.valueOf(it) }.getOrNull() } ?: SortField.NAME,
                    direction = prefs[Keys.sortDir]?.let { runCatching { SortDirection.valueOf(it) }.getOrNull() } ?: SortDirection.ASC,
                    foldersFirst = prefs[Keys.foldersFirst] ?: true,
                ),
                density = prefs[Keys.density]?.let { runCatching { ListDensity.valueOf(it) }.getOrNull() } ?: ListDensity.COMFORTABLE,
                confirmDelete = prefs[Keys.confirmDelete] ?: true,
            )
            val next = transform(current)
            prefs[Keys.theme] = next.themeMode.name
            prefs[Keys.dynamic] = next.dynamicColor
            prefs[Keys.hidden] = next.showHidden
            prefs[Keys.sortField] = next.defaultSort.field.name
            prefs[Keys.sortDir] = next.defaultSort.direction.name
            prefs[Keys.foldersFirst] = next.defaultSort.foldersFirst
            prefs[Keys.density] = next.density.name
            prefs[Keys.confirmDelete] = next.confirmDelete
        }
    }
}
