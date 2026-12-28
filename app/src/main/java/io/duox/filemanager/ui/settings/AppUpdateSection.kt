package io.duox.filemanager.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.duox.filemanager.R
import io.duox.filemanager.data.update.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateSection() {
    val context = LocalContext.current
    val updater = remember(context) { GitHubUpdater(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var candidate by remember { mutableStateOf<ReleaseAsset?>(null) }

    fun problem(e: Exception): String = context.getString(
        when ((e as? UpdateException)?.problem) {
            UpdateProblem.NO_RELEASE -> R.string.settings_update_no_release
            UpdateProblem.INVALID_RELEASE -> R.string.settings_update_invalid_release
            UpdateProblem.INVALID_APK -> R.string.settings_update_invalid_apk
            UpdateProblem.DIFFERENT_SIGNER -> R.string.settings_update_signer
            UpdateProblem.NOT_RELEASE -> R.string.settings_update_debug
            UpdateProblem.STORAGE -> R.string.settings_update_storage
            else -> R.string.settings_update_network
        }
    )

    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            stringResource(if (updater.supportsInPlaceUpdate) R.string.settings_update_hint else R.string.settings_update_debug),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (updater.supportsInPlaceUpdate) {
            Button(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = !busy,
                onClick = {
                    busy = true
                    message = context.getString(R.string.settings_update_checking)
                    scope.launch {
                        try {
                            candidate = updater.check()
                            message = if (candidate == null) context.getString(R.string.settings_update_current) else ""
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { message = problem(e) }
                        finally { busy = false }
                    }
                }
            ) { Text(stringResource(R.string.settings_update_check)) }
        }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            enabled = !busy,
            onClick = {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))) }
                catch (_: Exception) { message = context.getString(R.string.settings_update_browser_error) }
            }
        ) { Text(stringResource(R.string.settings_update_releases)) }
        if (message.isNotBlank()) Text(message, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
    candidate?.let { asset ->
        AlertDialog(
            onDismissRequest = { if (!busy) candidate = null },
            title = { Text(stringResource(R.string.settings_update_available, asset.version.toString())) },
            text = { Text(stringResource(R.string.settings_update_confirm)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    if (!context.packageManager.canRequestPackageInstalls()) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + context.packageName)))
                            message = context.getString(R.string.settings_update_permission)
                        } catch (_: Exception) { message = context.getString(R.string.settings_update_install_error) }
                        candidate = null
                    } else {
                        candidate = null
                        busy = true
                        message = context.getString(R.string.settings_update_downloading)
                        scope.launch {
                            try {
                                val file = updater.download(asset)
                                val intent = updater.installer(file, asset)
                                try {
                                    context.startActivity(intent)
                                    message = context.getString(R.string.settings_update_install_ready)
                                } catch (_: Exception) {
                                    message = context.getString(R.string.settings_update_install_error)
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { message = problem(e) }
                            finally { busy = false }
                        }
                    }
                }) { Text(stringResource(R.string.settings_update_install)) }
            },
            dismissButton = { TextButton(onClick = { candidate = null }, enabled = !busy) {
                Text(stringResource(R.string.settings_update_cancel))
            } }
        )
    }
}
