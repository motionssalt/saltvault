package com.motionssalt.saltvault.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motionssalt.saltvault.core.transfer.FileTypes
import com.motionssalt.saltvault.core.transfer.TransferDirection
import com.motionssalt.saltvault.core.transfer.TransferState
import com.motionssalt.saltvault.core.transfer.TransferTask
import com.motionssalt.saltvault.ui.components.EmptyState
import com.motionssalt.saltvault.ui.components.StatusBadge
import com.motionssalt.saltvault.ui.components.VaultCard
import com.motionssalt.saltvault.ui.theme.SaltSpacing

private enum class TransferFilter { ALL, ACTIVE, COMPLETED, FAILED }

/**
 * Adapted from EverBrowse DownloadsScreen.kt (vjumbo264/forgebuild).
 * Unified uploads + downloads queue with live progress, speed/ETA, pause/resume/cancel/retry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransfersScreen(
    tasks: List<TransferTask>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearCompleted: () -> Unit,
) {
    var filter by remember { mutableStateOf(TransferFilter.ALL) }
    val filtered = remember(tasks, filter) {
        when (filter) {
            TransferFilter.ALL -> tasks
            TransferFilter.ACTIVE -> tasks.filter { it.isActive || it.state == TransferState.PAUSED }
            TransferFilter.COMPLETED -> tasks.filter { it.state == TransferState.COMPLETED }
            TransferFilter.FAILED -> tasks.filter { it.state == TransferState.FAILED || it.state == TransferState.CANCELLED }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = { Text("Transfers", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    if (tasks.any { it.state == TransferState.COMPLETED || it.state == TransferState.CANCELLED }) {
                        IconButton(onClick = onClearCompleted) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear finished")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
            ) {
                listOf(
                    TransferFilter.ALL to "All",
                    TransferFilter.ACTIVE to "Active",
                    TransferFilter.COMPLETED to "Done",
                    TransferFilter.FAILED to "Failed",
                ).forEach { (f, lbl) ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(lbl) })
                }
            }

            if (filtered.isEmpty()) {
                EmptyState(
                    icon = Icons.Rounded.SwapVert,
                    title = "No transfers",
                    subtitle = "Uploads and downloads run in the background with live notifications and survive screen-off.",
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(SaltSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                ) {
                    items(filtered, key = { it.id }) { task ->
                        TransferCard(
                            task = task,
                            onPause = { onPause(task.id) },
                            onResume = { onResume(task.id) },
                            onCancel = { onCancel(task.id) },
                            onRemove = { onRemove(task.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferCard(
    task: TransferTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dirIcon = if (task.direction == TransferDirection.UPLOAD) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward
    val dirTint = if (task.direction == TransferDirection.UPLOAD) cs.secondary else cs.primary
    val (stateTint, stateBg) = when (task.state) {
        TransferState.COMPLETED -> cs.primary to cs.primaryContainer
        TransferState.RUNNING, TransferState.QUEUED -> cs.secondary to cs.secondaryContainer
        TransferState.PAUSED -> cs.tertiary to cs.tertiaryContainer
        TransferState.FAILED -> cs.error to cs.errorContainer
        TransferState.CANCELLED -> cs.onSurfaceVariant to cs.surfaceContainerHigh
    }

    VaultCard(containerColor = if (task.state == TransferState.RUNNING) cs.surfaceContainer else cs.surfaceContainerLow) {
        Column(modifier = Modifier.padding(SaltSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(dirIcon, contentDescription = task.direction.name, tint = dirTint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(SaltSpacing.xs))
                Text(
                    task.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(SaltSpacing.xs))
                StatusBadge(task.state.name, tint = stateTint, container = stateBg)
            }

            Spacer(Modifier.height(SaltSpacing.xs))

            if (task.state == TransferState.RUNNING || task.state == TransferState.PAUSED || task.state == TransferState.QUEUED) {
                LinearProgressIndicator(
                    progress = { task.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = dirTint,
                    trackColor = cs.surfaceContainerHighest,
                )
                Spacer(Modifier.height(6.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                val pct = (task.progressFraction * 100).toInt()
                val detail = buildString {
                    append("${FileTypes.formatBytes(task.transferredBytes)} / ${FileTypes.formatBytes(task.totalBytes)}")
                    if (task.state == TransferState.RUNNING) {
                        append("  ·  $pct%")
                        if (task.speedBps > 0) {
                            append("  ·  ${FileTypes.formatBytes(task.speedBps)}/s")
                            val eta = FileTypes.formatEta(task.totalBytes - task.transferredBytes, task.speedBps)
                            if (eta.isNotEmpty()) append("  ·  $eta")
                        }
                    } else if (task.state == TransferState.COMPLETED && !task.savedDisplayPath.isNullOrBlank()) {
                        append("  ·  Saved as ${task.savedDisplayPath}")
                    }
                }
                Text(
                    task.retryReason ?: task.error ?: detail,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = when {
                        task.state == TransferState.FAILED -> cs.error
                        !task.retryReason.isNullOrBlank() -> cs.tertiary
                        else -> cs.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                when (task.state) {
                    TransferState.RUNNING, TransferState.QUEUED -> {
                        IconButton(onClick = onPause, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Pause", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel", modifier = Modifier.size(20.dp))
                        }
                    }
                    TransferState.PAUSED -> {
                        IconButton(onClick = onResume, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel", modifier = Modifier.size(20.dp))
                        }
                    }
                    TransferState.FAILED -> {
                        IconButton(onClick = onResume, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Retry", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(20.dp))
                        }
                    }
                    else -> {
                        IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
