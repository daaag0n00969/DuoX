package io.duox.filemanager.ui.browser

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.duox.filemanager.R

@Composable
fun BottomActionBar(
    selectionCount: Int,
    selectionSizeLabel: String,
    zipContext: Boolean,
    compact: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onNew: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onZip: () -> Unit,
    onMore: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().padding(bottom = if (compact) 0.dp else 4.dp)) {
            if (selectionCount > 0) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 0.dp else 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.selection_count, selectionCount) + " · " + selectionSizeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onSelectAll) { Text(stringResource(R.string.select_all)) }
                    TextButton(onClick = onInvert) { Text(stringResource(R.string.select_invert)) }
                    TextButton(onClick = onClear) { Text(stringResource(R.string.select_clear)) }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Action(Icons.Outlined.ContentCopy, stringResource(R.string.action_copy), compact, onCopy)
                Action(Icons.AutoMirrored.Outlined.DriveFileMove, stringResource(R.string.action_move), compact, onMove)
                Action(Icons.Outlined.CreateNewFolder, stringResource(R.string.action_new), compact, onNew)
                Action(Icons.Outlined.DriveFileRenameOutline, stringResource(R.string.action_rename), compact, onRename)
                Action(Icons.Outlined.Delete, stringResource(R.string.action_delete), compact, onDelete)
                Action(
                    Icons.Outlined.FolderZip,
                    stringResource(if (zipContext) R.string.action_extract else R.string.action_zip),
                    compact,
                    onZip,
                )
                Action(Icons.Outlined.MoreHoriz, stringResource(R.string.action_more), compact, onMore)
            }
        }
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, compact: Boolean, onClick: () -> Unit) {
    if (compact) {
        IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
            Icon(icon, contentDescription = label)
        }
    } else {
        TextButton(onClick = onClick) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, contentDescription = label)
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
