package com.motionssalt.saltvault.ui.screens

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motionssalt.saltvault.core.AgentGuidePayload
import com.motionssalt.saltvault.ui.components.ErrorBanner
import com.motionssalt.saltvault.ui.components.StatusBadge
import com.motionssalt.saltvault.ui.components.VaultCard
import com.motionssalt.saltvault.ui.theme.SaltSpacing

private sealed class GuideBlock {
    data class Heading(val level: Int, val text: String) : GuideBlock()
    data class Bullet(val text: String) : GuideBlock()
    data class Code(val lang: String, val text: String) : GuideBlock()
    data class Paragraph(val text: String) : GuideBlock()
}

private fun parseGuideMarkdown(md: String): List<GuideBlock> {
    val out = mutableListOf<GuideBlock>()
    val lines = md.replace("\r\n", "\n").lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val buf = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                buf.add(lines[i])
                i++
            }
            out.add(GuideBlock.Code(lang, buf.joinToString("\n")))
            i++
            continue
        }
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        when {
            trimmed.startsWith("### ") -> out.add(GuideBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            trimmed.startsWith("## ") -> out.add(GuideBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            trimmed.startsWith("# ") -> out.add(GuideBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> out.add(GuideBlock.Bullet(trimmed.drop(2).trim()))
            trimmed.matches(Regex("^\\d+\\.\\s+.*")) -> out.add(GuideBlock.Bullet(trimmed))
            else -> {
                val para = mutableListOf(trimmed)
                i++
                while (i < lines.size) {
                    val nxt = lines[i].trim()
                    if (nxt.isEmpty() || nxt.startsWith("#") || nxt.startsWith("```") || nxt.startsWith("- ") || nxt.startsWith("* ")) {
                        break
                    }
                    para.add(nxt)
                    i++
                }
                out.add(GuideBlock.Paragraph(para.joinToString(" ")))
                continue
            }
        }
        i++
    }
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentGuideScreen(
    guide: AgentGuidePayload?,
    loading: Boolean,
    downloadingClient: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onCopyGuide: () -> Unit,
    onDownloadGuide: () -> Unit,
    onShareGuide: () -> Unit,
    onDownloadClient: () -> Unit,
    onCopySnippet: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val blocks = remember(guide?.markdown) {
        guide?.markdown?.let(::parseGuideMarkdown).orEmpty()
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Agent guide", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        if (loading && guide == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(SaltSpacing.xs))
                Text("Fetching latest guide from Worker...", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(SaltSpacing.md),
            verticalArrangement = Arrangement.spacedBy(SaltSpacing.sm),
        ) {
            if (!error.isNullOrBlank()) {
                item { ErrorBanner(error, onRetry = onRefresh) }
            }

            if (guide != null) {
                // Header & Copy / Download / Share actions
                item {
                    VaultCard(containerColor = cs.surfaceContainer) {
                        Column(
                            modifier = Modifier.padding(SaltSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Live from Worker", style = MaterialTheme.typography.titleSmall)
                                StatusBadge(guide.guideVersion, cs.primary, cs.primaryContainer)
                            }
                            Text(
                                guide.baseUrl,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "Exact same version as repo docs/USING_SALTVAULT.md with your live URL filled in. Contains zero API keys or secrets.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                            ) {
                                FilledTonalButton(
                                    onClick = onCopyGuide,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = onDownloadGuide,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Download", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = onShareGuide,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Share", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }

                // Python Client Bundle Download Card
                item {
                    val kb = "%.1f KB".format(guide.client.sizeBytes / 1024.0)
                    VaultCard {
                        Column(
                            modifier = Modifier.padding(SaltSpacing.md),
                            verticalArrangement = Arrangement.spacedBy(SaltSpacing.xs),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Archive, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(SaltSpacing.xs))
                                Text("Python client archive", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                "${guide.client.filename}  ·  $kb  ·  sha256:${guide.client.sha256.take(12)}...",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "Save directly to a folder you pick, or let an agent fetch it from ${guide.client.downloadPath} using its API key.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Button(
                                onClick = onDownloadClient,
                                enabled = !downloadingClient,
                            ) {
                                if (downloadingClient) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = cs.onPrimary,
                                    )
                                } else {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(if (downloadingClient) "Downloading..." else "Download client")
                            }
                        }
                    }
                }

                // Rendered Guide Content
                items(blocks) { block ->
                    when (block) {
                        is GuideBlock.Heading -> {
                            val style = when (block.level) {
                                1 -> MaterialTheme.typography.titleLarge
                                2 -> MaterialTheme.typography.titleMedium
                                else -> MaterialTheme.typography.titleSmall
                            }
                            Text(
                                block.text,
                                style = style,
                                color = if (block.level == 1) cs.onSurface else cs.primary,
                                modifier = Modifier.padding(top = if (block.level == 2) SaltSpacing.xs else 0.dp),
                            )
                        }
                        is GuideBlock.Bullet -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text("•", style = MaterialTheme.typography.bodyMedium, color = cs.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    block.text.replace("`", "").replace("**", ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        is GuideBlock.Paragraph -> {
                            Text(
                                block.text.replace("`", "").replace("**", ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        is GuideBlock.Code -> {
                            VaultCard(containerColor = cs.surfaceContainerLowest) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = SaltSpacing.sm, end = 4.dp, top = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            block.lang.ifBlank { "text" }.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                        IconButton(
                                            onClick = { onCopySnippet(block.text) },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy snippet",
                                                modifier = Modifier.size(16.dp),
                                                tint = cs.primary,
                                            )
                                        }
                                    }
                                    Text(
                                        block.text,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = cs.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(start = SaltSpacing.sm, end = SaltSpacing.sm, bottom = SaltSpacing.sm),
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
