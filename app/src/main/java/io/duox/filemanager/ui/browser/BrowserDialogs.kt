package io.duox.filemanager.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.duox.filemanager.R
import io.duox.filemanager.data.YandexAccountState
import io.duox.filemanager.domain.model.BatchRenameSpec
import io.duox.filemanager.domain.model.ConflictPolicy
import io.duox.filemanager.domain.model.FileProperties
import io.duox.filemanager.domain.model.OperationKind
import io.duox.filemanager.domain.model.OperationProgress
import io.duox.filemanager.domain.model.SortDirection
import io.duox.filemanager.domain.model.SortField
import io.duox.filemanager.domain.model.SortSpec
import io.duox.filemanager.engine.Names
import io.duox.filemanager.ui.common.formatSize
import io.duox.filemanager.ui.common.formatTime

@Composable
fun DialogScrollContent(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.52f).dp.coerceAtLeast(120.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState()),
        content = content,
    )
}

@Composable
fun NameDialog(
    title: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            DialogScrollContent {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.name_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = Names.isValid(value)) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun DeleteDialog(count: Int, sizeLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_title)) },
        text = {
            DialogScrollContent {
                Text(stringResource(R.string.delete_message, count, sizeLabel))
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ConflictDialog(
    name: String,
    onResolve: (ConflictPolicy, Boolean) -> Unit,
) {
    var applyAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onResolve(ConflictPolicy.SKIP, applyAll) },
        title = { Text(stringResource(R.string.conflict_title)) },
        text = {
            DialogScrollContent {
                Text(stringResource(R.string.conflict_message, name))
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = applyAll, onCheckedChange = { applyAll = it })
                    Text(stringResource(R.string.conflict_apply_all))
                }
                TextButton(onClick = { onResolve(ConflictPolicy.OVERWRITE, applyAll) }) {
                    Text(stringResource(R.string.conflict_overwrite))
                }
                TextButton(onClick = { onResolve(ConflictPolicy.KEEP_BOTH, applyAll) }) {
                    Text(stringResource(R.string.conflict_keep_both))
                }
                TextButton(onClick = { onResolve(ConflictPolicy.SKIP, applyAll) }) {
                    Text(stringResource(R.string.conflict_skip))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onResolve(ConflictPolicy.SKIP, applyAll) }) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
fun ProgressDialog(progress: OperationProgress, onCancel: () -> Unit) {
    val title = when (progress.kind) {
        OperationKind.COPY -> stringResource(R.string.operation_copying)
        OperationKind.MOVE -> stringResource(R.string.operation_moving)
        OperationKind.DELETE -> stringResource(R.string.operation_deleting)
        OperationKind.ZIP -> stringResource(R.string.operation_zipping)
        OperationKind.EXTRACT -> stringResource(R.string.operation_extracting)
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            DialogScrollContent {
                Text(progress.currentName.ifBlank { stringResource(R.string.loading) })
                Spacer(Modifier.height(8.dp))
                val fraction = if (progress.total == 0) 0f else progress.completed / progress.total.toFloat()
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.operation_progress, progress.completed, progress.total))
                if (progress.bytesTotal > 0L) {
                    Spacer(Modifier.height(4.dp))
                    val byteFraction = (progress.bytesDone.toFloat() / progress.bytesTotal.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { byteFraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        stringResource(
                            R.string.operation_bytes,
                            formatSize(LocalContext.current, progress.bytesDone),
                            formatSize(LocalContext.current, progress.bytesTotal),
                        ),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun SortDialog(current: SortSpec, onDismiss: () -> Unit, onApply: (SortSpec) -> Unit) {
    var spec by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sort)) },
        text = {
            DialogScrollContent {
                SortField.entries.forEach { field ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = spec.field == field, onClick = { spec = spec.copy(field = field) })
                        Text(
                            stringResource(
                                when (field) {
                                    SortField.NAME -> R.string.sort_name
                                    SortField.SIZE -> R.string.sort_size
                                    SortField.MODIFIED -> R.string.sort_modified
                                    SortField.EXTENSION -> R.string.sort_extension
                                },
                            ),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = spec.direction == SortDirection.ASC,
                        onClick = { spec = spec.copy(direction = SortDirection.ASC) },
                    )
                    Text(stringResource(R.string.sort_ascending))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = spec.direction == SortDirection.DESC,
                        onClick = { spec = spec.copy(direction = SortDirection.DESC) },
                    )
                    Text(stringResource(R.string.sort_descending))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = spec.foldersFirst, onCheckedChange = { spec = spec.copy(foldersFirst = it) })
                    Text(stringResource(R.string.sort_folders_first))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(spec) }) { Text(stringResource(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun BatchRenameDialog(
    names: List<String>,
    onDismiss: () -> Unit,
    onApply: (BatchRenameSpec) -> Unit,
) {
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    val spec = BatchRenameSpec(prefix, suffix, find, replace)
    val preview = Names.batchRename(names, spec)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_rename_title)) },
        text = {
            DialogScrollContent {
                OutlinedTextField(prefix, { prefix = it }, label = { Text(stringResource(R.string.batch_prefix)) }, singleLine = true)
                OutlinedTextField(suffix, { suffix = it }, label = { Text(stringResource(R.string.batch_suffix)) }, singleLine = true)
                OutlinedTextField(find, { find = it }, label = { Text(stringResource(R.string.batch_find)) }, singleLine = true)
                OutlinedTextField(replace, { replace = it }, label = { Text(stringResource(R.string.batch_replace)) }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.batch_preview), style = MaterialTheme.typography.labelLarge)
                preview.take(8).forEach { item ->
                    Text("${item.originalName} → ${item.newName}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(spec) }) { Text(stringResource(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun PropertiesDialog(
    properties: FileProperties,
    size: Long?,
    hash: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.properties_title)) },
        text = {
            DialogScrollContent {
                Prop(stringResource(R.string.properties_path), properties.path)
                Prop(
                    stringResource(R.string.properties_size),
                    when {
                        size != null -> formatSize(context, size)
                        properties.isDirectory -> stringResource(R.string.properties_size_calculating)
                        else -> "—"
                    },
                )
                Prop(
                    stringResource(R.string.properties_permissions),
                    buildString {
                        append(stringResource(R.string.perm_read)).append(": ")
                        append(stringResource(if (properties.canRead) R.string.yes else R.string.no))
                        append(" · ")
                        append(stringResource(R.string.perm_write)).append(": ")
                        append(stringResource(if (properties.canWrite) R.string.yes else R.string.no))
                        append(" · ")
                        append(stringResource(R.string.perm_execute)).append(": ")
                        append(stringResource(if (properties.canExecute) R.string.yes else R.string.no))
                    },
                )
                Prop(stringResource(R.string.properties_modified), formatTime(properties.lastModified))
                Prop(stringResource(R.string.properties_mime), properties.mimeType)
                Prop(
                    stringResource(R.string.properties_hash),
                    when {
                        properties.isDirectory -> stringResource(R.string.properties_hash_folder)
                        hash != null -> hash
                        else -> stringResource(R.string.properties_hash_calculating)
                    },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun Prop(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ChoiceDialog(
    title: String,
    options: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            DialogScrollContent {
                options.forEach { (label, action) ->
                    TextButton(onClick = action, modifier = Modifier.fillMaxWidth()) { Text(label) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
fun YandexConnectDialog(
    account: YandexAccountState,
    onDismiss: () -> Unit,
    onClientId: (String) -> Unit,
    onSignIn: (String) -> Unit,
    onDebugToken: (String) -> Unit,
    onSignOut: () -> Unit,
    onOpen: () -> Unit,
) {
    var clientId by remember { mutableStateOf(account.clientId) }
    var debugToken by remember { mutableStateOf("") }
    val context = LocalContext.current
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = if (landscape) {
            Modifier.fillMaxWidth(0.92f).widthIn(max = 560.dp)
        } else {
            Modifier
        },
        properties = DialogProperties(usePlatformDefaultWidth = !landscape),
        title = { Text(stringResource(R.string.yandex_disk)) },
        text = {
            DialogScrollContent {
                Text(
                    stringResource(
                        if (account.connected) R.string.yandex_connected else R.string.yandex_disconnected,
                    ),
                )
                account.quota?.let { quota ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(
                            R.string.yandex_quota,
                            formatSize(context, quota.usedSpace),
                            formatSize(context, quota.totalSpace),
                        ),
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { openBrowser(context, YANDEX_CLIENT_NEW_URL) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.yandex_create_client_id))
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { openBrowser(context, YANDEX_POLYGON_URL) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.yandex_get_polygon_token))
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        YANDEX_REDIRECT_URI,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { copyRedirectUri(context) }) {
                        Text(stringResource(R.string.action_copy))
                    }
                }
                Text(
                    stringResource(R.string.yandex_scopes_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = clientId,
                    onValueChange = {
                        clientId = it
                        onClientId(it)
                    },
                    singleLine = true,
                    label = { Text(stringResource(R.string.yandex_client_id)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = debugToken,
                    onValueChange = { debugToken = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.yandex_debug_token)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.yandex_oauth_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (account.connected) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.yandex_sign_out))
                    }
                }
            }
        },
        confirmButton = {
            Row {
                when {
                    account.connected -> {
                        TextButton(onClick = onOpen) { Text(stringResource(R.string.yandex_open)) }
                    }
                    debugToken.isNotBlank() && clientId.isBlank() -> {
                        TextButton(onClick = { onDebugToken(debugToken) }) {
                            Text(stringResource(R.string.yandex_connect))
                        }
                    }
                    else -> {
                        if (debugToken.isNotBlank()) {
                            TextButton(onClick = { onDebugToken(debugToken) }) {
                                Text(stringResource(R.string.yandex_connect))
                            }
                        }
                        TextButton(
                            onClick = { onSignIn(clientId) },
                            enabled = clientId.isNotBlank(),
                        ) {
                            Text(stringResource(R.string.yandex_sign_in_yandex))
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

private const val YANDEX_CLIENT_NEW_URL = "https://oauth.yandex.ru/client/new"
private const val YANDEX_POLYGON_URL = "https://yandex.ru/dev/disk/poligon/"
private const val YANDEX_REDIRECT_URI = "duox://oauth"

private fun openBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_SHORT).show()
    }
}

private fun copyRedirectUri(context: Context) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("redirect_uri", YANDEX_REDIRECT_URI))
    Toast.makeText(context, context.getString(R.string.yandex_redirect_copied), Toast.LENGTH_SHORT).show()
}

@Composable
fun DropActionDialog(
    count: Int,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drop_title)) },
        text = {
            DialogScrollContent {
                Text(stringResource(R.string.drop_message, count))
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onCopy) { Text(stringResource(R.string.action_copy)) }
                TextButton(onClick = onMove) { Text(stringResource(R.string.action_move)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
