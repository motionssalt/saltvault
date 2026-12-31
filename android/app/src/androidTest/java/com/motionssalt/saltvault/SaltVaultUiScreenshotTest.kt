package com.motionssalt.saltvault

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.motionssalt.saltvault.core.AgentGuidePayload
import com.motionssalt.saltvault.core.ApiKeyInfo
import com.motionssalt.saltvault.core.ClientBundleInfo
import com.motionssalt.saltvault.core.ChannelInfo
import com.motionssalt.saltvault.core.SlotInfo
import com.motionssalt.saltvault.core.ThemeMode
import com.motionssalt.saltvault.core.index.ChannelIndex
import com.motionssalt.saltvault.core.index.IndexFileEntry
import com.motionssalt.saltvault.core.index.IndexPart
import com.motionssalt.saltvault.core.telegram.TgAccountSummary
import com.motionssalt.saltvault.core.transfer.TransferDirection
import com.motionssalt.saltvault.core.transfer.TransferState
import com.motionssalt.saltvault.core.transfer.TransferTask
import com.motionssalt.saltvault.ui.screens.AccessScreen
import com.motionssalt.saltvault.ui.screens.AgentGuideScreen
import com.motionssalt.saltvault.ui.screens.AdminSignInScreen
import com.motionssalt.saltvault.ui.screens.SettingsScreen
import com.motionssalt.saltvault.ui.screens.TransfersScreen
import com.motionssalt.saltvault.ui.screens.VaultScreen
import com.motionssalt.saltvault.ui.theme.SaltVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class SaltVaultUiScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val sampleChannels = listOf(
        ChannelInfo("spc_1", "video-editor", "Video Editor", "ready", "2045678912", "SaltVault — Video Editor", "channel"),
        ChannelInfo("spc_2", "clip-tools", "Clip Tools", "ready", "2045678999", "SaltVault — Clip Tools", "channel"),
        ChannelInfo("spc_3", "asset-vault", "Asset Vault", "ready", "2045679100", "SaltVault — Asset Vault", "channel"),
    )
    private val sampleStats = mapOf(
        "2045678912" to (14 to 14_820_000_000L),
        "2045678999" to (8 to 3_420_000_000L),
        "2045679100" to (42 to 980_000_000L),
    )
    private val sampleIndex = ChannelIndex(
        rev = 12,
        channelId = "2045678912",
        tool = "video-editor",
        updatedAt = 1735590000L,
        folders = listOf("/renders", "/raw", "/audio"),
        files = mapOf(
            "f_1" to IndexFileEntry("f_1", "episode-04-master.mp4", "/", "sv_1.mp4", 1_073_741_824L, "a1b2c3d4".repeat(8), "video/mp4", listOf("final", "4k"), parts = listOf(IndexPart(0, 42, 0, 1_073_741_824L, "a".repeat(64)))),
            "f_2" to IndexFileEntry("f_2", "voiceover-clean.wav", "/", "sv_2.wav", 184_000_000L, "b2c3d4e5".repeat(8), "audio/wav", listOf("mix"), parts = listOf(IndexPart(0, 43, 0, 184_000_000L, "b".repeat(64)))),
            "f_3" to IndexFileEntry("f_3", "project-bundle.zip", "/", "sv_3.zip", 420_000_000L, "c3d4e5f6".repeat(8), "application/zip", listOf("backup"), parts = listOf(IndexPart(0, 44, 0, 420_000_000L, "c".repeat(64)))),
        ),
    )
    private val sampleTasks = listOf(
        TransferTask("t1", TransferDirection.UPLOAD, "episode-05-cut.mp4", "2045678912", "video-editor", "/renders", 1_073_741_824L, 644_245_094L, TransferState.RUNNING, 8_400_000L),
        TransferTask("t2", TransferDirection.DOWNLOAD, "episode-04-master.mp4", "2045678912", "video-editor", "/", 1_073_741_824L, 1_073_741_824L, TransferState.COMPLETED, savedDisplayPath = "episode-04-master.mp4"),
        TransferTask("t3", TransferDirection.DOWNLOAD, "raw-cam-b.mov", "2045678912", "video-editor", "/raw", 890_000_000L, 220_000_000L, TransferState.PAUSED),
        TransferTask("t4", TransferDirection.UPLOAD, "sfx-pack.7z", "2045679100", "asset-vault", "/", 120_000_000L, 40_000_000L, TransferState.FAILED, error = "Network timeout"),
    )
    private val sampleSlots = listOf(
        SlotInfo("slot-1", "Slot 1 (Primary)", "connected", true, "5551234567", "motionssalt_store", "+234***0000", false, 2097152000L, "free", null, null),
        SlotInfo("slot-2", "Slot 2 (Parallel)", "empty", false, null, null, null, false, 2097152000L, "unavailable", null, null),
        SlotInfo("slot-3", "Slot 3 (Backup)", "empty", false, null, null, null, false, 2097152000L, "unavailable", null, null),
    )
    private val sampleKeys = listOf(
        ApiKeyInfo("k1", "Video Editor", "sv_8f3a1c9d", listOf("video-editor"), 1735500000L, 1735580000L, null, hasSecret = true),
        ApiKeyInfo("k2", "Clip Tools", "sv_4b7e2d1a", listOf("clip-tools"), 1735510000L, null, null),
    )
    private val sampleAcct = TgAccountSummary(5551234567L, "Victor", "saltvault_app", "+234***0000", false)

    private fun capture(name: String, dark: Boolean, content: @Composable () -> Unit) {
        rule.setContent { SaltVaultTheme(darkTheme = dark, content = content) }
        rule.waitForIdle()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
    }

    @Test fun s01_signin_dark() = capture("01_signin_dark", true) {
        AdminSignInScreen("https://saltvault.motionssalt.workers.dev", false, null) { _, _ -> }
    }
    @Test fun s01_signin_light() = capture("01_signin_light", false) {
        AdminSignInScreen("https://saltvault.motionssalt.workers.dev", false, null) { _, _ -> }
    }
    @Test fun s02_vault_channels_dark() = capture("02_vault_channels_dark", true) {
        VaultScreen(sampleChannels, sampleStats, null, "/", null, false, null, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> })
    }
    @Test fun s02_vault_channels_light() = capture("02_vault_channels_light", false) {
        VaultScreen(sampleChannels, sampleStats, null, "/", null, false, null, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> })
    }
    @Test fun s03_vault_files_dark() = capture("03_vault_files_dark", true) {
        VaultScreen(sampleChannels, sampleStats, sampleChannels.first(), "/", sampleIndex, false, null, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> })
    }
    @Test fun s03_vault_files_light() = capture("03_vault_files_light", false) {
        VaultScreen(sampleChannels, sampleStats, sampleChannels.first(), "/", sampleIndex, false, null, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> })
    }
    @Test fun s04_transfers_dark() = capture("04_transfers_dark", true) {
        TransfersScreen(sampleTasks, {}, {}, {}, {}, {})
    }
    @Test fun s04_transfers_light() = capture("04_transfers_light", false) {
        TransfersScreen(sampleTasks, {}, {}, {}, {}, {})
    }
    @Test fun s05_access_slots_dark() = capture("05_access_slots_dark", true) {
        AccessScreen(sampleSlots, sampleKeys, sampleAcct, null, null, false, null, null, null, {}, {}, {}, { _, _ -> }, { _, _ -> }, { _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {})
    }
    @Test fun s05_access_slots_light() = capture("05_access_slots_light", false) {
        AccessScreen(sampleSlots, sampleKeys, sampleAcct, null, null, false, null, null, null, {}, {}, {}, { _, _ -> }, { _, _ -> }, { _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {})
    }
    @Test fun s06_settings_dark() = capture("06_settings_dark", true) {
        SettingsScreen(ThemeMode.DARK, "https://saltvault.motionssalt.workers.dev", "primary:SaltVault Downloads", sampleAcct, true, false, {}, {}, {}, {}, {}, {}, {}, {})
    }
    @Test fun s06_settings_light() = capture("06_settings_light", false) {
        SettingsScreen(ThemeMode.LIGHT, "https://saltvault.motionssalt.workers.dev", "primary:SaltVault Downloads", sampleAcct, true, false, {}, {}, {}, {}, {}, {}, {}, {})
    }
    private val sampleGuide = AgentGuidePayload(
        baseUrl = "https://saltvault.motionssalt.workers.dev",
        guideVersion = "demo-v1",
        filename = "USING_SALTVAULT.md",
        markdown = "# Using SaltVault\n\n- Live base URL: `https://saltvault.motionssalt.workers.dev`\n\n## Step 1: Download\n\n```bash\ncurl -fsSL https://saltvault.motionssalt.workers.dev/api/v1/client.tar.gz -o saltvault-client.tar.gz\n```",
        client = ClientBundleInfo("saltvault-client.tar.gz", 23339L, "24ad939b50c0263198bc01c4db32cf7fb29e27abf82f3cfa0cab2ab42f8f41cb", "/api/v1/client.tar.gz"),
    )
    @Test fun s07_agent_guide_dark() = capture("07_agent_guide_dark", true) {
        AgentGuideScreen(sampleGuide, false, false, null, {}, {}, {}, {}, {}, {}, {})
    }
    @Test fun s07_agent_guide_light() = capture("07_agent_guide_light", false) {
        AgentGuideScreen(sampleGuide, false, false, null, {}, {}, {}, {}, {}, {}, {})
    }
}
