package com.grocery.pricetracker.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.grocery.pricetracker.R

/** Prompt shown over any screen when an update is found (by the launch check or the Settings button). */
@Composable
fun UpdateDialog() {
    val ctx = LocalContext.current
    val s by Updater.state.collectAsState()
    val rel = when (val v = s) {
        is UpdateState.Available -> v.release
        is UpdateState.Downloading -> v.release
        is UpdateState.Ready -> v.release
        else -> return
    }
    AlertDialog(
        onDismissRequest = { Updater.dismiss() },
        title = { Text(stringResource(R.string.update_found, rel.version)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.update_current_version, Updater.currentVersion(ctx)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (rel.notes.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        rel.notes,
                        Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(12.dp))
                when (val v = s) {
                    is UpdateState.Available -> Text(
                        "%.1f MB".format(rel.size / 1_048_576.0),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is UpdateState.Downloading -> {
                        LinearProgressIndicator(progress = { v.progress }, modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.update_downloading_pct, (v.progress * 100).toInt()),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    is UpdateState.Ready -> Text(
                        stringResource(if (Updater.awaitingPermission) R.string.update_need_permission else R.string.update_installing),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> {}
                }
            }
        },
        confirmButton = {
            when (s) {
                is UpdateState.Available -> TextButton(onClick = { Updater.download(ctx, rel) }) { Text(stringResource(R.string.update_now)) }
                is UpdateState.Ready -> TextButton(onClick = { Updater.install(ctx) }) { Text(stringResource(R.string.update_install)) }
                else -> {}
            }
        },
        dismissButton = {
            if (s is UpdateState.Available) {
                TextButton(onClick = { Updater.dismiss() }) { Text(stringResource(R.string.update_later)) }
            }
        },
    )
}

/** Status line under "Check for updates" in Settings, or null when there is nothing to say. */
@Composable
fun updateStatusText(s: UpdateState): String? = when (s) {
    is UpdateState.Checking -> stringResource(R.string.update_checking)
    is UpdateState.UpToDate -> stringResource(R.string.update_latest)
    is UpdateState.Failed -> stringResource(R.string.update_failed, s.message)
    is UpdateState.Downloading -> stringResource(R.string.update_downloading_pct, (s.progress * 100).toInt())
    is UpdateState.Ready -> stringResource(if (Updater.awaitingPermission) R.string.update_need_permission else R.string.update_installing)
    else -> null
}
