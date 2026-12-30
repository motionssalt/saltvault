package com.motionssalt.saltvault.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.motionssalt.saltvault.core.ChannelInfo
import com.motionssalt.saltvault.core.index.ChannelIndex
import com.motionssalt.saltvault.core.index.IndexFileEntry
import com.motionssalt.saltvault.core.index.SaltVaultIndex
import com.motionssalt.saltvault.core.transfer.FileTypes
import com.motionssalt.saltvault.ui.components.ConfirmDialog
import com.motionssalt.saltvault.ui.components.EmptyState
import com.motionssalt.saltvault.ui.components.ErrorBanner
import com.motionssalt.saltvault.ui.components.FileTypeTile
import com.motionssalt.saltvault.ui.components.FolderTile
import com.motionssalt.saltvault.ui.components.StatusBadge
import com.motionssalt.saltvault.ui.components.VaultCard
import com.motionssalt.saltvault.ui.theme.SaltSpacing

enum class VaultSort { NEWEST, NAME, SIZE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    channels: List<ChannelInfo>,
    channelStats: Map<String, Pair<Int, Long>>,
    selectedChannel: ChannelInfo?,
    currentFolder: String,
    activeIndex: ChannelIndex?,
    loading: Boolean,
    error: String?,
    tgReady: Boolean,
    onConnectTelegramClick: () -> Unit,
    onRefreshChannels: () -> Unit,
    onOpenChannel: (ChannelInfo) -> Unit,
    onNavigateFolder: (String) -> Unit,
    onRefreshIndex: (forceRemote: Boolean) -> Unit,
    onRebuildIndex: () -> Unit,
    onUploadClick: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onDownloadFile: (IndexFileEntry) -> Unit,
    onRenameFile: (IndexFileEntry, String) -> Unit,
    onMoveFile: (IndexFileEntry, String) -> Unit,
    onDeleteFile: (IndexFileEntry) -> Unit,
    onOpenInTelegram: (channelId: String, msgId: Long) -> Unit,
) {
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(VaultSort.NEWEST) }
    var showNewFolder by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<IndexFileEntry?>(null) }
    var moveTarget by remember { mutableStateOf<IndexFileEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<IndexFileEntry?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = {
                    if (selectedChannel != null) {
                        IconButton(onClick = {
                            searchQuery = ""
                            searchOpen = false
                            if (currentFolder != "/") {
                                val parent = currentFolder.substringBeforeLast('/', "").ifBlank { "/" }
                                onNavigateFolder(parent)
                            } else {
                                onNavigateFolder("__CHANNELS__")
                            }
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            selectedChannel?.name ?: "Vault",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (selectedChannel != null && activeIndex != null) {
                            Text(
                                "rev ${activeIndex.rev}  ·  ${activeIndex.fileCount} files  ·  ${FileTypes.formatBytes(activeIndex.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (selectedChannel != null) {
                        IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) searchQuery = "" }) {
                            Icon(if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search, contentDescription = "Search")
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text("Refresh index") },
                                    leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                    onClick = { menuExpanded = false; onRefreshIndex(true) },
                                )
                                DropdownMenuItem(
                                    text = { Text("New folder") },
                                    leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, contentDescription = null) },
                                    onClick = { menuExpanded = false; showNewFolder = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Rebuild index from captions") },
                                    leadingIcon = { Icon(Icons.Rounded.Sync, contentDescription = null) },
                                    onClick = { menuExpanded = false; onRebuildIndex() },
                                )
                            }
                        }
                    } else {
                        IconButton(onClick = onRefreshChannels) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh channels")
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (selectedChannel != null && tgReady) {
                FloatingActionButton(
                    onClick = onUploadClick,
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = "Upload file")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (!tgReady) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xs),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = SaltSpacing.sm, vertical = SaltSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Telegram session required", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Sign in this app to browse and transfer files directly.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f))
                        }
                        TextButton(onClick = onConnectTelegramClick) { Text("Connect") }
                    }
                }
            }

            if (!error.isNullOrBlank()) {
                ErrorBanner(
                    error,
                    onRetry = { if (selectedChannel != null) onRefreshIndex(true) else onRefreshChannels() },
                    modifier = Modifier.padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xs),
                )
            }

            if (selectedChannel == null) {
                ChannelsListView(
                    channels = channels,
                    channelStats = channelStats,
                    loading = loading,
                    onOpenChannel = onOpenChannel,
                    onRefresh = onRefreshChannels,
                )
            } else {
                // Search bar
                if (searchOpen) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search name, path, ID, tag...") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xs),
                    )
                }

                // Breadcrumbs + sort row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SaltSpacing.xxs),
                ) {
                    TextButton(onClick = { onNavigateFolder("/") }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("/", style = MaterialTheme.typography.labelSmall)
                    }
                    val crumbs = currentFolder.trim('/').split('/').filter { it.isNotBlank() }
                    var acc = ""
                    crumbs.forEach { seg ->
                        acc = "$acc/$seg"
                        val target = acc
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { onNavigateFolder(target) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                            Text(seg, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xxs),
                    horizontalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                ) {
                    listOf(VaultSort.NEWEST to "Newest", VaultSort.NAME to "Name", VaultSort.SIZE to "Size").forEach { (s, lbl) ->
                        FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(lbl, style = MaterialTheme.typography.labelMedium) })
                    }
                }

                if (loading && activeIndex == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    val listing = remember(activeIndex, currentFolder, searchQuery, sort) {
                        activeIndex?.let { idx ->
                            val raw = SaltVaultIndex.listFolder(idx, currentFolder, searchQuery)
                            val sortedFiles = when (sort) {
                                VaultSort.NEWEST -> raw.files.sortedByDescending { maxOf(it.updatedAt, it.createdAt) }
                                VaultSort.NAME -> raw.files.sortedBy { it.name.lowercase() }
                                VaultSort.SIZE -> raw.files.sortedByDescending { it.size }
                            }
                            raw.copy(files = sortedFiles)
                        }
                    }

                    if (listing == null || (listing.folders.isEmpty() && listing.files.isEmpty())) {
                        EmptyState(
                            icon = Icons.Rounded.FolderOpen,
                            title = if (searchQuery.isNotBlank()) "No matches" else "This folder is empty",
                            subtitle = if (searchQuery.isNotBlank()) "Try a different filename or tag."
                            else "Upload a file up to 2 GB directly to this private Telegram channel.",
                            actionLabel = if (tgReady && searchQuery.isBlank()) "Upload file" else null,
                            onAction = if (tgReady && searchQuery.isBlank()) onUploadClick else null,
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = SaltSpacing.md,
                                end = SaltSpacing.md,
                                top = SaltSpacing.xs,
                                bottom = 96.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                        ) {
                            items(listing.folders, key = { "dir_$it" }) { folderPath ->
                                val folderName = folderPath.substringAfterLast('/')
                                VaultCard(onClick = { onNavigateFolder(folderPath) }) {
                                    Row(
                                        modifier = Modifier.padding(SaltSpacing.sm),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        FolderTile()
                                        Spacer(Modifier.width(SaltSpacing.sm))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(folderName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(folderPath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            items(listing.files, key = { it.id }) { file ->
                                FileRowCard(
                                    file = file,
                                    onDownload = { onDownloadFile(file) },
                                    onRename = { renameTarget = file },
                                    onMove = { moveTarget = file },
                                    onDelete = { deleteTarget = file },
                                    onOpenInTelegram = {
                                        selectedChannel.tgChannelId?.let { chId ->
                                            onOpenInTelegram(chId, file.primaryMessageId)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolder) {
        TextInputDialog(
            title = "New folder",
            label = "Folder name",
            initial = "",
            confirmLabel = "Create",
            onConfirm = { name ->
                val base = if (currentFolder == "/") "" else currentFolder
                onCreateFolder("$base/${name.trim().trim('/')}")
                showNewFolder = false
            },
            onDismiss = { showNewFolder = false },
        )
    }

    renameTarget?.let { target ->
        TextInputDialog(
            title = "Rename file",
            label = "New filename",
            initial = target.name,
            confirmLabel = "Rename",
            onConfirm = { newName -> onRenameFile(target, newName); renameTarget = null },
            onDismiss = { renameTarget = null },
        )
    }

    moveTarget?.let { target ->
        TextInputDialog(
            title = "Move to folder",
            label = "Folder path",
            initial = target.path,
            confirmLabel = "Move",
            onConfirm = { newPath -> onMoveFile(target, newPath); moveTarget = null },
            onDismiss = { moveTarget = null },
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "Delete permanently?",
            message = "Removes '${target.name}' (${FileTypes.formatBytes(target.size)}) from Telegram and updates index.json.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = { onDeleteFile(target); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}

@Composable
private fun ChannelsListView(
    channels: List<ChannelInfo>,
    channelStats: Map<String, Pair<Int, Long>>,
    loading: Boolean,
    onOpenChannel: (ChannelInfo) -> Unit,
    onRefresh: () -> Unit,
) {
    if (loading && channels.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    if (channels.isEmpty()) {
        EmptyState(
            icon = Icons.Rounded.CloudDone,
            title = "No tool channels yet",
            subtitle = "Each tool automatically creates its own private Telegram channel on first upload via the SaltVault CLI.",
            actionLabel = "Refresh",
            onAction = onRefresh,
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(SaltSpacing.md),
        verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
    ) {
        item {
            Text(
                "Tool channels",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = SaltSpacing.xxs),
            )
        }
        items(channels, key = { it.id }) { ch ->
            val stats = ch.tgChannelId?.let { channelStats[it] }
            VaultCard(onClick = { onOpenChannel(ch) }) {
                Row(
                    modifier = Modifier.padding(SaltSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FolderTile()
                    Spacer(Modifier.width(SaltSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ch.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        val meta = buildString {
                            append(ch.slug)
                            ch.tgChannelId?.let { append("  ·  #$it") }
                            if (stats != null) {
                                append("  ·  ${stats.first} files (${FileTypes.formatBytes(stats.second)})")
                            }
                        }
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusBadge(
                        label = ch.status,
                        tint = if (ch.status == "ready") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        container = if (ch.status == "ready") MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FileRowCard(
    file: IndexFileEntry,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onOpenInTelegram: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val cat = remember(file.name, file.mime) { FileTypes.category(file.name, file.mime) }

    VaultCard(onClick = onDownload) {
        Row(
            modifier = Modifier.padding(SaltSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileTypeTile(cat)
            Spacer(Modifier.width(SaltSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                val meta = buildString {
                    append(FileTypes.formatBytes(file.size))
                    append("  ·  ")
                    append(file.sha256.take(8))
                    if (file.tags.isNotEmpty()) append("  ·  ${file.tags.joinToString(", ")}")
                }
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Download") }, leadingIcon = { Icon(Icons.Rounded.Download, null) }, onClick = { menuOpen = false; onDownload() })
                    DropdownMenuItem(text = { Text("Open in Telegram") }, leadingIcon = { Icon(Icons.Rounded.OpenInNew, null) }, onClick = { menuOpen = false; onOpenInTelegram() })
                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("Move") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null) }, onClick = { menuOpen = false; onMove() })
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    label: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(value) }, enabled = value.trim().isNotEmpty()) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
