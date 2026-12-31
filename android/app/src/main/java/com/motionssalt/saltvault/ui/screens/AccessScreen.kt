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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motionssalt.saltvault.core.ApiKeyInfo
import com.motionssalt.saltvault.core.ConnectJobStatus
import com.motionssalt.saltvault.core.CreatedApiKey
import com.motionssalt.saltvault.core.SlotInfo
import com.motionssalt.saltvault.core.telegram.TgAccountSummary
import com.motionssalt.saltvault.ui.components.ConfirmDialog
import com.motionssalt.saltvault.ui.components.EmptyState
import com.motionssalt.saltvault.ui.components.ErrorBanner
import com.motionssalt.saltvault.ui.components.StatusBadge
import com.motionssalt.saltvault.ui.components.VaultCard
import com.motionssalt.saltvault.ui.theme.SaltSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessScreen(
    slots: List<SlotInfo>,
    apiKeys: List<ApiKeyInfo>,
    localAccount: TgAccountSummary?,
    createdKey: CreatedApiKey?,
    revealedKey: Pair<ApiKeyInfo, String>? = null,
    loading: Boolean,
    error: String?,
    slotLoginJob: ConnectJobStatus?,
    slotLoginTarget: SlotInfo?,
    onRefresh: () -> Unit,
    onConnectLocalTelegram: () -> Unit,
    onAddSlot: (String) -> Unit,
    onStartSlotLogin: (SlotInfo, String) -> Unit,
    onSubmitSlotCode: (String, String) -> Unit,
    onSubmitSlot2fa: (String, String) -> Unit,
    onCancelSlotLogin: () -> Unit,
    onLogoutSlot: (SlotInfo) -> Unit,
    onCreateApiKey: (label: String, toolSlug: String) -> Unit,
    onDismissCreatedKey: () -> Unit,
    onCopyText: (String) -> Unit,
    onRevokeApiKey: (ApiKeyInfo) -> Unit,
    onRevealApiKey: (ApiKeyInfo) -> Unit = {},
    onDismissRevealedKey: () -> Unit = {},
    onRotateApiKey: (ApiKeyInfo) -> Unit = {},
    onDeleteApiKey: (ApiKeyInfo) -> Unit = {},
    onOpenAgentGuide: () -> Unit = {},
) {
    var tab by remember { mutableIntStateOf(0) }
    var showAddSlot by remember { mutableStateOf(false) }
    var showCreateKey by remember { mutableStateOf(false) }
    var loginSlotPrompt by remember { mutableStateOf<SlotInfo?>(null) }
    var logoutTarget by remember { mutableStateOf<SlotInfo?>(null) }
    var revokeTarget by remember { mutableStateOf<ApiKeyInfo?>(null) }
    var rotateTarget by remember { mutableStateOf<ApiKeyInfo?>(null) }
    var deleteTarget by remember { mutableStateOf<ApiKeyInfo?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = { Text("Access", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    IconButton(onClick = onOpenAgentGuide) {
                        Icon(Icons.Rounded.MenuBook, contentDescription = "Agent guide")
                    }
                    IconButton(onClick = { if (tab == 0) showAddSlot = true else showCreateKey = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = if (tab == 0) "Add slot" else "Create API key")
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xs),
            ) {
                SegmentedButton(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text("Tool Slots (${slots.size})") }
                SegmentedButton(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text("API Keys (${apiKeys.size})") }
            }

            if (!error.isNullOrBlank()) {
                ErrorBanner(error, onRetry = onRefresh, modifier = Modifier.padding(horizontal = SaltSpacing.md, vertical = SaltSpacing.xs))
            }

            if (loading && slots.isEmpty() && apiKeys.isEmpty()) {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                }
            } else if (tab == 0) {
                LazyColumn(
                    contentPadding = PaddingValues(SaltSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                ) {
                    item {
                        VaultCard(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                            Row(
                                modifier = Modifier.padding(SaltSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(SaltSpacing.sm))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("This Phone (Local Slot)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        if (localAccount != null) "${localAccount.firstName}  ·  ${localAccount.phoneMasked ?: localAccount.userId}"
                                        else "Not signed in to Telegram on this device",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (localAccount == null) {
                                    TextButton(onClick = onConnectLocalTelegram) { Text("Sign in") }
                                } else {
                                    StatusBadge("READY", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                                }
                            }
                        }
                    }

                    items(slots, key = { it.id }) { slot ->
                        val isConnected = slot.status == "connected"
                        val cs = MaterialTheme.colorScheme
                        VaultCard {
                            Column(modifier = Modifier.padding(SaltSpacing.sm)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = if (isConnected) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(SaltSpacing.xs))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(slot.label, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            buildString {
                                                append(slot.id)
                                                slot.tgPhoneMasked?.let { append("  ·  $it") }
                                                slot.tgUserId?.let { append("  ·  uid:$it") }
                                            },
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    StatusBadge(
                                        label = if (isConnected) slot.leaseState else slot.status,
                                        tint = if (isConnected) cs.primary else cs.onSurfaceVariant,
                                        container = if (isConnected) cs.primaryContainer else cs.surfaceContainerHigh,
                                    )
                                }
                                Spacer(Modifier.height(SaltSpacing.xs))
                                Row(horizontalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                                    OutlinedButton(onClick = { loginSlotPrompt = slot }) {
                                        Text(if (isConnected) "Re-login" else "Connect")
                                    }
                                    if (isConnected) {
                                        TextButton(onClick = { logoutTarget = slot }) {
                                            Icon(Icons.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp), tint = cs.error)
                                            Spacer(Modifier.width(4.dp))
                                            Text("Logout", color = cs.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (apiKeys.isEmpty()) {
                    EmptyState(
                        icon = Icons.Rounded.Key,
                        title = "No API keys yet",
                        subtitle = "Each tool gets its own API key scoped to its own private Telegram channel.",
                        actionLabel = "Create API key",
                        onAction = { showCreateKey = true },
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(SaltSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                    ) {
                        items(apiKeys, key = { it.id }) { key ->
                            val revoked = key.revokedAt != null
                            val cs = MaterialTheme.colorScheme
                            VaultCard {
                                Column(modifier = Modifier.padding(SaltSpacing.sm)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.Key,
                                            contentDescription = null,
                                            tint = if (revoked) cs.onSurfaceVariant else cs.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(SaltSpacing.sm))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                key.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "${key.keyPrefix}...  ·  channel: ${key.allowedSpaces.joinToString(", ").ifBlank { "default" }}",
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Spacer(Modifier.width(SaltSpacing.xs))
                                        if (revoked) {
                                            StatusBadge("REVOKED", cs.error, cs.errorContainer)
                                        } else {
                                            StatusBadge("ACTIVE", cs.primary, cs.primaryContainer)
                                        }
                                    }

                                    if (!key.hasSecret) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "Created before key viewing was added. Rotate to get a viewable key.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }

                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            TextButton(
                                                onClick = { onRevealApiKey(key) },
                                                enabled = key.hasSecret,
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("View")
                                            }
                                            TextButton(
                                                onClick = { rotateTarget = key },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Icon(Icons.Rounded.Autorenew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Rotate")
                                            }
                                            if (!revoked) {
                                                TextButton(
                                                    onClick = { revokeTarget = key },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                ) {
                                                    Text("Revoke", color = cs.error)
                                                }
                                            }
                                        }
                                        IconButton(onClick = { deleteTarget = key }) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete API key",
                                                tint = cs.error,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSlot) {
        var label by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSlot = false },
            title = { Text("Add tool slot") },
            text = {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Slot label (e.g. Slot 4)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = { onAddSlot(label.trim()); showAddSlot = false }, enabled = label.isNotBlank()) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddSlot = false }) { Text("Cancel") } },
        )
    }

    if (showCreateKey) {
        var label by remember { mutableStateOf("") }
        var toolSlug by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateKey = false },
            title = { Text("Create tool API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Tool label (e.g. Video Editor)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = toolSlug,
                        onValueChange = { toolSlug = it },
                        label = { Text("Channel slug (optional)") },
                        placeholder = { Text("auto from label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "One channel per tool: this key can only access its assigned private channel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { onCreateApiKey(label.trim(), toolSlug.trim()); showCreateKey = false },
                    enabled = label.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateKey = false }) { Text("Cancel") } },
        )
    }

    createdKey?.let { ck ->
        AlertDialog(
            onDismissRequest = onDismissCreatedKey,
            title = { Text("Copy API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                    Text(
                        "Channel: ${ck.info.allowedSpaces.joinToString(", ").ifBlank { "default" }}. Saved encrypted so you can view or copy it again anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    VaultCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Row(
                            modifier = Modifier.padding(SaltSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                ck.rawKey,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onCopyText(ck.rawKey) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = onDismissCreatedKey) { Text("Done") } },
        )
    }

    revealedKey?.let { (info, rawKey) ->
        AlertDialog(
            onDismissRequest = onDismissRevealedKey,
            title = { Text("API key: ${info.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                    Text(
                        buildString {
                            append("Channel: ${info.allowedSpaces.joinToString(", ").ifBlank { "default" }}")
                            if (info.revokedAt != null) append("  ·  REVOKED")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (info.revokedAt != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    VaultCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Row(
                            modifier = Modifier.padding(SaltSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                rawKey,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onCopyText(rawKey) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = onDismissRevealedKey) { Text("Close") } },
        )
    }

    loginSlotPrompt?.let { slot ->
        var phone by remember { mutableStateOf("+234") }
        AlertDialog(
            onDismissRequest = { loginSlotPrompt = null },
            title = { Text("Connect ${slot.label}") },
            text = {
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Telegram phone number") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = { onStartSlotLogin(slot, phone.trim()); loginSlotPrompt = null }, enabled = phone.length >= 8) {
                    Text("Send code")
                }
            },
            dismissButton = { TextButton(onClick = { loginSlotPrompt = null }) { Text("Cancel") } },
        )
    }

    if (slotLoginJob != null && slotLoginTarget != null) {
        var code by remember { mutableStateOf("") }
        var twoFa by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onCancelSlotLogin,
            title = { Text("Login: ${slotLoginTarget.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                    Text("Status: ${slotLoginJob.status}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    when (slotLoginJob.status) {
                        "awaiting_code" -> {
                            OutlinedTextField(
                                value = code,
                                onValueChange = { code = it },
                                label = { Text("Verification code") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        "awaiting_2fa" -> {
                            OutlinedTextField(
                                value = twoFa,
                                onValueChange = { twoFa = it },
                                label = { Text("2FA password") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        "completed" -> Text("Slot connected successfully.", color = MaterialTheme.colorScheme.primary)
                        "failed", "expired", "cancelled" -> ErrorBanner(slotLoginJob.errorMessage ?: "Login ${slotLoginJob.status}")
                        else -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("Waiting for Telegram login worker...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                when (slotLoginJob.status) {
                    "awaiting_code" -> Button(onClick = { onSubmitSlotCode(slotLoginJob.jobId, code) }, enabled = code.length >= 4) { Text("Submit code") }
                    "awaiting_2fa" -> Button(onClick = { onSubmitSlot2fa(slotLoginJob.jobId, twoFa) }, enabled = twoFa.isNotBlank()) { Text("Submit 2FA") }
                    "completed", "failed", "expired", "cancelled" -> Button(onClick = onCancelSlotLogin) { Text("Close") }
                    else -> Unit
                }
            },
            dismissButton = {
                if (slotLoginJob.status !in listOf("completed", "failed", "expired", "cancelled")) {
                    TextButton(onClick = onCancelSlotLogin) { Text("Cancel") }
                }
            },
        )
    }

    logoutTarget?.let { slot ->
        ConfirmDialog(
            title = "Disconnect ${slot.label}?",
            message = "Clears the encrypted session stored in D1 for this slot. You can sign back in later.",
            confirmLabel = "Logout",
            destructive = true,
            onConfirm = { onLogoutSlot(slot); logoutTarget = null },
            onDismiss = { logoutTarget = null },
        )
    }

    revokeTarget?.let { key ->
        ConfirmDialog(
            title = "Revoke '${key.label}'?",
            message = "Tools using this key immediately lose access to their channel. You can rotate or delete it later.",
            confirmLabel = "Revoke",
            destructive = true,
            onConfirm = { onRevokeApiKey(key); revokeTarget = null },
            onDismiss = { revokeTarget = null },
        )
    }

    rotateTarget?.let { key ->
        val ch = key.allowedSpaces.joinToString(", ").ifBlank { "default" }
        val msg = if (key.revokedAt == null) {
            "Revokes this key and creates a brand-new active key for channel '$ch'."
        } else {
            "Creates a brand-new active key for channel '$ch' with the same settings."
        }
        ConfirmDialog(
            title = "Rotate '${key.label}'?",
            message = msg,
            confirmLabel = "Rotate",
            destructive = false,
            onConfirm = { onRotateApiKey(key); rotateTarget = null },
            onDismiss = { rotateTarget = null },
        )
    }

    deleteTarget?.let { key ->
        val suffix = if (key.revokedAt == null) " Tools using it immediately lose access." else ""
        ConfirmDialog(
            title = "Delete '${key.label}'?",
            message = "Permanently removes this API key from SaltVault.$suffix",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = { onDeleteApiKey(key); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
}
