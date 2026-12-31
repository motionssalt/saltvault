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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motionssalt.saltvault.BuildConfig
import com.motionssalt.saltvault.core.ThemeMode
import com.motionssalt.saltvault.core.telegram.TgAccountSummary
import com.motionssalt.saltvault.ui.components.StatusBadge
import com.motionssalt.saltvault.ui.components.VaultCard
import com.motionssalt.saltvault.ui.theme.SaltSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    themeMode: ThemeMode,
    workerUrl: String,
    safFolderDisplay: String?,
    localAccount: TgAccountSummary?,
    notificationsGranted: Boolean,
    batteryOptimized: Boolean,
    onThemeChange: (ThemeMode) -> Unit,
    onPickDownloadFolder: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onConnectTelegram: () -> Unit,
    onLogoutTelegram: () -> Unit,
    onSignOutAdmin: () -> Unit,
    onOpenAgentGuide: () -> Unit = {},
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                title = { Text("Settings", style = MaterialTheme.typography.titleLarge) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(SaltSpacing.md),
            verticalArrangement = Arrangement.spacedBy(SaltSpacing.sm),
        ) {
            // Agent Guide & Client Download
            item {
                VaultCard(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.MenuBook, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("Agent guide & client", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "Copy, save, or share the self-contained setup guide (synced from repo) and download the Python client archive.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenAgentGuide) {
                            Text("Open Agent guide")
                        }
                    }
                }
            }

            // Appearance
            item {
                VaultCard {
                    Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("Appearance", style = MaterialTheme.typography.titleMedium)
                        }
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            listOf(ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light", ThemeMode.SYSTEM to "System").forEachIndexed { idx, (mode, lbl) ->
                                SegmentedButton(
                                    selected = themeMode == mode,
                                    onClick = { onThemeChange(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                ) { Text(lbl) }
                            }
                        }
                    }
                }
            }

            // Storage (SAF folder)
            item {
                VaultCard {
                    Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("Download folder", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            safFolderDisplay ?: "Not chosen yet. Uses Android Storage Access Framework — no broad storage permission.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        OutlinedButton(onClick = onPickDownloadFolder) {
                            Text(if (safFolderDisplay == null) "Choose folder" else "Change folder")
                        }
                    }
                }
            }

            // Permissions & Background Reliability
            item {
                VaultCard {
                    Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(SaltSpacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("Background reliability", style = MaterialTheme.typography.titleMedium)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Transfer notifications", style = MaterialTheme.typography.titleSmall)
                                Text("Shows progress & Pause/Cancel controls", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (notificationsGranted) {
                                StatusBadge("ON", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                TextButton(onClick = onRequestNotifications) { Text("Allow") }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Battery exemption (optional)", style = MaterialTheme.typography.titleSmall)
                                Text("Prevents OS from pausing 1 GB transfers on screen-off", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!batteryOptimized) {
                                StatusBadge("UNRESTRICTED", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                TextButton(onClick = onRequestBatteryExemption) { Text("Allow") }
                            }
                        }
                        TextButton(onClick = onOpenAppSettings) { Text("Open Android app settings") }
                    }
                }
            }

            // Security & Accounts
            item {
                VaultCard {
                    Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("Security & sessions", style = MaterialTheme.typography.titleMedium)
                        }
                        Text("Control plane: $workerUrl", style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            if (localAccount != null) "Telegram slot: ${localAccount.firstName} (${localAccount.phoneMasked ?: localAccount.userId})"
                            else "Telegram slot: disconnected",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(SaltSpacing.xxs))
                        Row(horizontalArrangement = Arrangement.spacedBy(SaltSpacing.xs)) {
                            if (localAccount == null) {
                                Button(onClick = onConnectTelegram) { Text("Connect Telegram") }
                            } else {
                                OutlinedButton(onClick = onLogoutTelegram) { Text("Disconnect Telegram") }
                            }
                            TextButton(onClick = onSignOutAdmin) {
                                Icon(Icons.Rounded.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(4.dp))
                                Text("Sign out", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            // About & Licenses
            item {
                VaultCard {
                    Column(modifier = Modifier.padding(SaltSpacing.md), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(SaltSpacing.xs))
                            Text("About SaltVault", style = MaterialTheme.typography.titleMedium)
                        }
                        Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace))
                        Text("Package: ${BuildConfig.APPLICATION_ID}  ·  minSdk 26  ·  targetSdk 35", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "MTProto transport powered by TDLib (Boost Software License 1.0, Android wrapper Apache-2.0). Background transfer queue & service adapted from EverBrowse (MOTIONSALT).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
