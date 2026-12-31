package com.motionssalt.saltvault.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.motionssalt.saltvault.SaltVaultApp
import com.motionssalt.saltvault.core.AgentGuidePayload
import com.motionssalt.saltvault.core.ApiKeyInfo
import com.motionssalt.saltvault.core.ChannelInfo
import com.motionssalt.saltvault.core.ConnectJobStatus
import com.motionssalt.saltvault.core.CreatedApiKey
import com.motionssalt.saltvault.core.SlotInfo
import com.motionssalt.saltvault.core.ThemeMode
import com.motionssalt.saltvault.core.index.ChannelIndex
import com.motionssalt.saltvault.core.index.IndexFileEntry
import com.motionssalt.saltvault.core.telegram.TgAuthState
import com.motionssalt.saltvault.ui.screens.AccessScreen
import com.motionssalt.saltvault.ui.screens.AgentGuideScreen
import com.motionssalt.saltvault.ui.screens.AdminSignInScreen
import com.motionssalt.saltvault.ui.screens.SettingsScreen
import com.motionssalt.saltvault.ui.screens.TelegramAuthDialogContent
import com.motionssalt.saltvault.ui.screens.TransfersScreen
import com.motionssalt.saltvault.ui.screens.VaultScreen
import com.motionssalt.saltvault.ui.theme.SaltVaultTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SaltVaultRoot(app: SaltVaultApp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var themeMode by remember { mutableStateOf(app.store.themeMode) }
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    var adminAuthed by remember { mutableStateOf(!app.store.adminToken.isNullOrBlank()) }
    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    var tab by remember { mutableIntStateOf(0) }
    var channels by remember { mutableStateOf<List<ChannelInfo>>(emptyList()) }
    var channelStats by remember { mutableStateOf<Map<String, Pair<Int, Long>>>(emptyMap()) }
    var selectedChannel by remember { mutableStateOf<ChannelInfo?>(null) }
    var currentFolder by remember { mutableStateOf("/") }
    var activeIndex by remember { mutableStateOf<ChannelIndex?>(null) }
    var vaultLoading by remember { mutableStateOf(false) }
    var vaultError by remember { mutableStateOf<String?>(null) }

    var slots by remember { mutableStateOf<List<SlotInfo>>(emptyList()) }
    var apiKeys by remember { mutableStateOf<List<ApiKeyInfo>>(emptyList()) }
    var accessLoading by remember { mutableStateOf(false) }
    var accessError by remember { mutableStateOf<String?>(null) }
    var createdKey by remember { mutableStateOf<CreatedApiKey?>(null) }
    var revealedKey by remember { mutableStateOf<Pair<ApiKeyInfo, String>?>(null) }
    var showAgentGuide by remember { mutableStateOf(false) }
    var agentGuide by remember { mutableStateOf<AgentGuidePayload?>(null) }
    var agentGuideLoading by remember { mutableStateOf(false) }
    var agentGuideError by remember { mutableStateOf<String?>(null) }
    var clientDownloading by remember { mutableStateOf(false) }

    var slotLoginTarget by remember { mutableStateOf<SlotInfo?>(null) }
    var slotLoginJob by remember { mutableStateOf<ConnectJobStatus?>(null) }

    var showTgDialog by remember { mutableStateOf(false) }
    var showNotifRationale by remember { mutableStateOf(false) }
    var pendingDownloadAfterSaf by remember { mutableStateOf<IndexFileEntry?>(null) }
    var safUriStr by remember { mutableStateOf(app.store.safDownloadTreeUri) }

    val tgState by app.tdLib.authState.collectAsState()
    val tgError by app.tdLib.authError.collectAsState()
    val localAccount by app.tdLib.account.collectAsState()
    val tasks by app.transfers.tasks.collectAsState()

    val tgReady = tgState == TgAuthState.READY
    val activeTransferCount = tasks.count { it.isActive }

    fun notificationsGranted(): Boolean = if (Build.VERSION.SDK_INT < 33) true
    else ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun isBatteryOptimized(): Boolean {
        val pm = ctx.getSystemService(PowerManager::class.java)
        return !pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch {
            snackbar.showSnackbar(
                if (granted) "Transfer notifications enabled." else "Notifications denied. Transfers still run; enable in Settings anytime.",
            )
        }
    }

    fun askNotifIfFirstTransfer() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted() && !app.store.notificationRationaleShown) {
            app.store.notificationRationaleShown = true
            showNotifRationale = true
        }
    }

    fun openAppSettings() {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")),
        )
    }

    fun requestBatteryExemption() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
            ctx.startActivity(intent)
        }.onFailure { openAppSettings() }
    }

    fun refreshAgentGuide() {
        scope.launch {
            agentGuideLoading = true
            agentGuideError = null
            runCatching { app.workerApi.fetchAgentGuide() }
                .onSuccess { agentGuide = it }
                .onFailure { agentGuideError = it.message ?: "Failed to load Agent guide" }
            agentGuideLoading = false
        }
    }

    fun openAgentGuide() {
        showAgentGuide = true
        refreshAgentGuide()
    }

    val guideSaveFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val g = agentGuide
        if (treeUri != null && g != null) {
            scope.launch {
                runCatching {
                    val dir = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, treeUri)
                        ?: error("Could not open selected folder")
                    dir.findFile(g.filename)?.delete()
                    val doc = dir.createFile("text/markdown", g.filename)
                        ?: error("Could not create ${g.filename} in folder")
                    ctx.contentResolver.openOutputStream(doc.uri, "wt")?.use { out ->
                        out.write(g.markdown.toByteArray(Charsets.UTF_8))
                    } ?: error("Could not write ${g.filename}")
                }.onSuccess {
                    snackbar.showSnackbar("Saved ${g.filename} to chosen folder.")
                }.onFailure {
                    snackbar.showSnackbar("Save failed: ${it.message}")
                }
            }
        }
    }

    val clientSaveFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val g = agentGuide
        if (treeUri != null && g != null) {
            scope.launch {
                clientDownloading = true
                runCatching {
                    val (bytes, sha) = app.workerApi.downloadClientArchive(g.client.sha256)
                    val dir = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, treeUri)
                        ?: error("Could not open selected folder")
                    dir.findFile(g.client.filename)?.delete()
                    val doc = dir.createFile("application/gzip", g.client.filename)
                        ?: error("Could not create ${g.client.filename} in folder")
                    ctx.contentResolver.openOutputStream(doc.uri, "w")?.use { out ->
                        out.write(bytes)
                    } ?: error("Could not write ${g.client.filename}")
                    sha
                }.onSuccess { sha ->
                    snackbar.showSnackbar("Saved ${g.client.filename} (SHA-256 verified: ${sha.take(10)}...).")
                }.onFailure {
                    snackbar.showSnackbar("Client download failed: ${it.message}")
                }
                clientDownloading = false
            }
        }
    }

    val safTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, flags) }
            app.store.safDownloadTreeUri = uri.toString()
            safUriStr = uri.toString()
            pendingDownloadAfterSaf?.let { entry ->
                val ch = selectedChannel
                if (ch?.tgChannelId != null) {
                    askNotifIfFirstTransfer()
                    app.transfers.enqueueDownload(entry, ch.tgChannelId, ch.slug, uri.toString())
                    tab = 1
                }
                pendingDownloadAfterSaf = null
            }
        } else {
            pendingDownloadAfterSaf = null
        }
    }

    val uploadPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val ch = selectedChannel
        if (uri != null && ch?.tgChannelId != null) {
            val meta = queryPickerMeta(ctx, uri)
            askNotifIfFirstTransfer()
            app.transfers.enqueueUpload(
                sourceUri = uri,
                displayName = meta.first,
                mimeType = meta.second,
                sizeBytes = meta.third,
                channelId = ch.tgChannelId,
                toolSlug = ch.slug,
                folderPath = currentFolder,
            )
            tab = 1
        }
    }

    fun refreshChannels() {
        scope.launch {
            vaultLoading = true
            vaultError = null
            runCatching {
                val list = app.workerApi.listChannels()
                channels = list
                val cachedStats = mutableMapOf<String, Pair<Int, Long>>()
                for (c in list) {
                    c.tgChannelId?.let { id ->
                        app.tdLib.loadCachedIndex(id)?.let { idx ->
                            cachedStats[id] = idx.fileCount to idx.totalBytes
                        }
                    }
                }
                channelStats = cachedStats
            }.onFailure { vaultError = it.message }
            vaultLoading = false
        }
    }

    fun refreshIndex(channel: ChannelInfo, forceRemote: Boolean) {
        val chId = channel.tgChannelId ?: return
        scope.launch {
            vaultLoading = true
            vaultError = null
            runCatching {
                val (idx, _) = app.tdLib.loadChannelIndex(chId, channel.slug, useCache = !forceRemote)
                activeIndex = idx
                channelStats = channelStats + (chId to (idx.fileCount to idx.totalBytes))
            }.onFailure { vaultError = it.message }
            vaultLoading = false
        }
    }

    fun refreshAccess() {
        scope.launch {
            accessLoading = true
            accessError = null
            runCatching {
                slots = app.workerApi.listSlots()
                apiKeys = app.workerApi.listApiKeys()
            }.onFailure { accessError = it.message }
            accessLoading = false
        }
    }

    LaunchedEffect(adminAuthed) {
        if (adminAuthed) {
            runCatching { app.workerApi.fetchTelegramConfig() }
            if (app.store.telegramApiId > 0 && !app.store.telegramApiHash.isNullOrBlank()) {
                app.tdLib.ensureStarted()
            }
            app.transfers.onIndexUpdated = { chId ->
                val cur = selectedChannel
                if (cur?.tgChannelId == chId) refreshIndex(cur, forceRemote = true)
            }
            refreshChannels()
            refreshAccess()
        }
    }

    // Poll active Worker slot login job
    LaunchedEffect(slotLoginJob?.jobId) {
        val jobId = slotLoginJob?.jobId ?: return@LaunchedEffect
        while (true) {
            delay(2000)
            val status = runCatching { app.workerApi.pollSlotLogin(jobId) }.getOrNull() ?: continue
            slotLoginJob = status
            if (status.status in listOf("completed", "failed", "expired", "cancelled")) {
                if (status.status == "completed") refreshAccess()
                break
            }
        }
    }

    SaltVaultTheme(darkTheme = darkTheme) {
        if (!adminAuthed) {
            AdminSignInScreen(
                defaultWorkerUrl = app.store.workerUrl,
                busy = authBusy,
                error = authError,
                onSignIn = { url, pw ->
                    scope.launch {
                        authBusy = true
                        authError = null
                        app.store.workerUrl = url
                        runCatching {
                            app.workerApi.adminLogin(pw)
                            runCatching { app.workerApi.fetchTelegramConfig() }
                            adminAuthed = true
                        }.onFailure { authError = it.message ?: "Sign in failed" }
                        authBusy = false
                    }
                },
            )
            return@SaltVaultTheme
        }

        if (showAgentGuide) {
            BackHandler { showAgentGuide = false }
            Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { _ ->
                AgentGuideScreen(
                    guide = agentGuide,
                    loading = agentGuideLoading,
                    downloadingClient = clientDownloading,
                    error = agentGuideError,
                    onBack = { showAgentGuide = false },
                    onRefresh = ::refreshAgentGuide,
                    onCopyGuide = {
                        val md = agentGuide?.markdown ?: return@AgentGuideScreen
                        val cm = ctx.getSystemService(ClipboardManager::class.java)
                        cm.setPrimaryClip(ClipData.newPlainText("SaltVault Agent Guide", md))
                        scope.launch { snackbar.showSnackbar("Agent guide copied to clipboard.") }
                    },
                    onDownloadGuide = { guideSaveFolderLauncher.launch(null) },
                    onShareGuide = {
                        val md = agentGuide?.markdown ?: return@AgentGuideScreen
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "SaltVault Agent Guide (USING_SALTVAULT.md)")
                            putExtra(Intent.EXTRA_TEXT, md)
                        }
                        ctx.startActivity(Intent.createChooser(send, "Share SaltVault Agent guide"))
                    },
                    onDownloadClient = { clientSaveFolderLauncher.launch(null) },
                    onCopySnippet = { snippet ->
                        val cm = ctx.getSystemService(ClipboardManager::class.java)
                        cm.setPrimaryClip(ClipData.newPlainText("SaltVault Command", snippet))
                        scope.launch { snackbar.showSnackbar("Snippet copied.") }
                    },
                )
            }
            return@SaltVaultTheme
        }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = { Icon(Icons.Rounded.Cloud, contentDescription = "Vault") },
                        label = { Text("Vault") },
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = {
                            BadgedBox(badge = { if (activeTransferCount > 0) Badge { Text("$activeTransferCount") } }) {
                                Icon(Icons.Rounded.SwapVert, contentDescription = "Transfers")
                            }
                        },
                        label = { Text("Transfers") },
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        icon = { Icon(Icons.Rounded.AdminPanelSettings, contentDescription = "Access") },
                        label = { Text("Access") },
                    )
                    NavigationBarItem(
                        selected = tab == 3,
                        onClick = { tab = 3 },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") },
                    )
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize().padding(bottom = innerPadding.calculateBottomPadding())) {
                Crossfade(targetState = tab, label = "rootTab") { current ->
                    when (current) {
                        0 -> VaultScreen(
                            channels = channels,
                            channelStats = channelStats,
                            selectedChannel = selectedChannel,
                            currentFolder = currentFolder,
                            activeIndex = activeIndex,
                            loading = vaultLoading,
                            error = vaultError,
                            tgReady = tgReady,
                            onConnectTelegramClick = { showTgDialog = true },
                            onRefreshChannels = ::refreshChannels,
                            onOpenChannel = { ch ->
                                selectedChannel = ch
                                currentFolder = "/"
                                activeIndex = ch.tgChannelId?.let { app.tdLib.loadCachedIndex(it) }
                                if (tgReady) refreshIndex(ch, forceRemote = true)
                            },
                            onNavigateFolder = { target ->
                                if (target == "__CHANNELS__") {
                                    selectedChannel = null
                                    currentFolder = "/"
                                    activeIndex = null
                                } else {
                                    currentFolder = target
                                }
                            },
                            onRefreshIndex = { force -> selectedChannel?.let { refreshIndex(it, force) } },
                            onRebuildIndex = {
                                val ch = selectedChannel ?: return@VaultScreen
                                val chId = ch.tgChannelId ?: return@VaultScreen
                                scope.launch {
                                    vaultLoading = true
                                    runCatching {
                                        val (idx, count) = app.tdLib.rebuildChannelIndex(chId, ch.slug)
                                        activeIndex = idx
                                        channelStats = channelStats + (chId to (idx.fileCount to idx.totalBytes))
                                        snackbar.showSnackbar("Rebuilt index ($count files).")
                                    }.onFailure { vaultError = it.message }
                                    vaultLoading = false
                                }
                            },
                            onUploadClick = { uploadPickerLauncher.launch(arrayOf("*/*")) },
                            onCreateFolder = { path ->
                                val ch = selectedChannel ?: return@VaultScreen
                                val chId = ch.tgChannelId ?: return@VaultScreen
                                scope.launch {
                                    runCatching {
                                        val idx = app.tdLib.commitChannelIndex(chId, ch.slug) { base ->
                                            com.motionssalt.saltvault.core.index.SaltVaultIndex.mkdir(base, path)
                                        }
                                        activeIndex = idx
                                    }.onFailure { vaultError = it.message }
                                }
                            },
                            onDownloadFile = { file ->
                                val ch = selectedChannel ?: return@VaultScreen
                                val chId = ch.tgChannelId ?: return@VaultScreen
                                val tree = safUriStr
                                if (tree.isNullOrBlank()) {
                                    pendingDownloadAfterSaf = file
                                    safTreeLauncher.launch(null)
                                } else {
                                    askNotifIfFirstTransfer()
                                    app.transfers.enqueueDownload(file, chId, ch.slug, tree)
                                    tab = 1
                                }
                            },
                            onRenameFile = { file, newName ->
                                val ch = selectedChannel ?: return@VaultScreen
                                val chId = ch.tgChannelId ?: return@VaultScreen
                                scope.launch {
                                    runCatching {
                                        activeIndex = app.tdLib.renameOrMoveFile(chId, ch.slug, file, newName, null)
                                        snackbar.showSnackbar("Renamed to $newName")
                                    }.onFailure { vaultError = it.message }
                                }
                            },
                            onMoveFile = { file, newFolder ->
                                val ch = selectedChannel ?: return@VaultScreen
                                val chId = ch.tgChannelId ?: return@VaultScreen
                                scope.launch {
                                    runCatching {
                                        activeIndex = app.tdLib.renameOrMoveFile(chId, ch.slug, file, null, newFolder)
                                        snackbar.showSnackbar("Moved to $newFolder")
                                    }.onFailure { vaultError = it.message }
                                }
                            },
                            onDeleteFile = { file ->
                                val ch = selectedChannel ?: return@VaultScreen
                                val chId = ch.tgChannelId ?: return@VaultScreen
                                scope.launch {
                                    runCatching {
                                        val idx = app.tdLib.deleteFile(chId, ch.slug, file)
                                        activeIndex = idx
                                        channelStats = channelStats + (chId to (idx.fileCount to idx.totalBytes))
                                        snackbar.showSnackbar("Deleted ${file.name}")
                                    }.onFailure { vaultError = it.message }
                                }
                            },
                            onOpenInTelegram = { chId, msgId ->
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/c/$chId/$msgId")))
                                }
                            },
                        )
                        1 -> TransfersScreen(
                            tasks = tasks,
                            onPause = app.transfers::pause,
                            onResume = app.transfers::resume,
                            onCancel = app.transfers::cancel,
                            onRemove = app.transfers::remove,
                            onClearCompleted = app.transfers::clearCompleted,
                        )
                        2 -> AccessScreen(
                            slots = slots,
                            apiKeys = apiKeys,
                            localAccount = localAccount,
                            createdKey = createdKey,
                            revealedKey = revealedKey,
                            loading = accessLoading,
                            error = accessError,
                            slotLoginJob = slotLoginJob,
                            slotLoginTarget = slotLoginTarget,
                            onRefresh = ::refreshAccess,
                            onConnectLocalTelegram = { showTgDialog = true },
                            onAddSlot = { label ->
                                scope.launch {
                                    runCatching { app.workerApi.addSlot(label); refreshAccess() }
                                        .onFailure { accessError = it.message }
                                }
                            },
                            onStartSlotLogin = { slot, phone ->
                                scope.launch {
                                    runCatching {
                                        val jobId = app.workerApi.startSlotLogin(slot.id, phone)
                                        slotLoginTarget = slot
                                        slotLoginJob = ConnectJobStatus(jobId, "queued", null)
                                    }.onFailure { accessError = it.message }
                                }
                            },
                            onSubmitSlotCode = { jid, code ->
                                scope.launch { runCatching { app.workerApi.submitSlotCode(jid, code) }.onFailure { accessError = it.message } }
                            },
                            onSubmitSlot2fa = { jid, pw ->
                                scope.launch { runCatching { app.workerApi.submitSlot2fa(jid, pw) }.onFailure { accessError = it.message } }
                            },
                            onCancelSlotLogin = {
                                val jid = slotLoginJob?.jobId
                                slotLoginJob = null
                                slotLoginTarget = null
                                if (jid != null) scope.launch { app.workerApi.cancelSlotLogin(jid) }
                            },
                            onLogoutSlot = { slot ->
                                scope.launch { runCatching { app.workerApi.logoutSlot(slot.id); refreshAccess() }.onFailure { accessError = it.message } }
                            },
                            onCreateApiKey = { label, slug ->
                                scope.launch {
                                    runCatching {
                                        createdKey = app.workerApi.createApiKey(label, slug.ifBlank { null })
                                        refreshAccess()
                                    }.onFailure { accessError = it.message }
                                }
                            },
                            onDismissCreatedKey = { createdKey = null },
                            onCopyText = { text ->
                                val cm = ctx.getSystemService(ClipboardManager::class.java)
                                cm.setPrimaryClip(ClipData.newPlainText("SaltVault API Key", text))
                                scope.launch { snackbar.showSnackbar("Copied to clipboard.") }
                            },
                            onRevokeApiKey = { key ->
                                scope.launch { runCatching { app.workerApi.revokeApiKey(key.id); refreshAccess() }.onFailure { accessError = it.message } }
                            },
                            onRevealApiKey = { key ->
                                scope.launch {
                                    runCatching {
                                        val raw = app.workerApi.revealApiKey(key.id)
                                        revealedKey = key to raw
                                    }.onFailure { accessError = it.message }
                                }
                            },
                            onDismissRevealedKey = { revealedKey = null },
                            onRotateApiKey = { key ->
                                scope.launch {
                                    runCatching {
                                        createdKey = app.workerApi.rotateApiKey(key.id)
                                        refreshAccess()
                                    }.onFailure { accessError = it.message }
                                }
                            },
                            onOpenAgentGuide = ::openAgentGuide,
                            onDeleteApiKey = { key ->
                                scope.launch {
                                    runCatching {
                                        app.workerApi.deleteApiKey(key.id)
                                        if (revealedKey?.first?.id == key.id) revealedKey = null
                                        refreshAccess()
                                    }.onFailure { accessError = it.message }
                                }
                            },
                        )
                        else -> SettingsScreen(
                            themeMode = themeMode,
                            workerUrl = app.store.workerUrl,
                            safFolderDisplay = safUriStr?.let { Uri.parse(it).lastPathSegment ?: it },
                            localAccount = localAccount,
                            notificationsGranted = notificationsGranted(),
                            batteryOptimized = isBatteryOptimized(),
                            onThemeChange = {
                                themeMode = it
                                app.store.themeMode = it
                            },
                            onPickDownloadFolder = { safTreeLauncher.launch(null) },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                            onOpenAppSettings = ::openAppSettings,
                            onRequestBatteryExemption = ::requestBatteryExemption,
                            onConnectTelegram = { showTgDialog = true },
                            onLogoutTelegram = { scope.launch { app.tdLib.logout() } },
                            onSignOutAdmin = {
                                scope.launch {
                                    app.workerApi.adminLogout()
                                    adminAuthed = false
                                    channels = emptyList()
                                    selectedChannel = null
                                }
                            },
                            onOpenAgentGuide = ::openAgentGuide,
                        )
                    }
                }
            }
        }

        if (showTgDialog) {
            AlertDialog(
                onDismissRequest = { showTgDialog = false },
                title = { Text("Telegram MTProto sign in") },
                text = {
                    TelegramAuthDialogContent(
                        authState = tgState,
                        authError = tgError,
                        onStart = { app.tdLib.ensureStarted() },
                        onSubmitPhone = { p -> scope.launch { runCatching { app.tdLib.submitPhone(p) } } },
                        onSubmitCode = { c -> scope.launch { runCatching { app.tdLib.submitCode(c) } } },
                        onSubmitPassword = { pw -> scope.launch { runCatching { app.tdLib.submitPassword(pw) } } },
                        onDismiss = { showTgDialog = false },
                    )
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { showTgDialog = false }) { Text("Close") } },
            )
        }

        if (showNotifRationale) {
            AlertDialog(
                onDismissRequest = { showNotifRationale = false },
                title = { Text("Show transfer progress?") },
                text = { Text("SaltVault uses notifications to display live upload/download progress and keep 1 GB transfers running while your screen is off.") },
                confirmButton = {
                    Button(onClick = {
                        showNotifRationale = false
                        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) { Text("Allow") }
                },
                dismissButton = { TextButton(onClick = { showNotifRationale = false }) { Text("Not now") } },
            )
        }
    }
}

private fun queryPickerMeta(ctx: Context, uri: Uri): Triple<String, String, Long> {
    var name = "upload.bin"
    var size = 0L
    val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
            if (nIdx >= 0) c.getString(nIdx)?.let { name = it }
            if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
        }
    }
    return Triple(name, mime, size)
}
