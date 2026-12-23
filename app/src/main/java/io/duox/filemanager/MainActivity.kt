package io.duox.filemanager

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.duox.filemanager.ui.DuoXRoot
import io.duox.filemanager.ui.theme.DuoXTheme
import io.duox.filemanager.viewmodel.SettingsViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DuoXApplication).container
        container.onOauthCallback(intent?.data)
        setContent {
            val settingsViewModel: SettingsViewModel = viewModel(
                factory = SettingsViewModel.factory(container.settingsRepository),
            )
            val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
            DuoXTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
            ) {
                DuoXRoot(
                    container = container,
                    settingsViewModel = settingsViewModel,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        (application as DuoXApplication).container.onOauthCallback(intent.data)
    }
}
