package com.motionssalt.saltvault.core.transfer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.motionssalt.saltvault.MainActivity
import com.motionssalt.saltvault.R
import com.motionssalt.saltvault.core.AtomicFiles
import com.motionssalt.saltvault.core.SecureStore
import com.motionssalt.saltvault.core.index.IndexFileEntry
import com.motionssalt.saltvault.core.index.IndexPart
import com.motionssalt.saltvault.core.index.SaltVaultIndex
import com.motionssalt.saltvault.core.telegram.TdLibClient
import com.motionssalt.saltvault.service.TransferActionReceiver
import com.motionssalt.saltvault.service.TransferService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Adapted from EverBrowse DownloadCoordinator.kt (vjumbo264/forgebuild).
 * Keeps EverBrowse's persisted queue, foreground service lifecycle, live notifications,
 * pause/resume/cancel/retry backoff, duplicate handling, and connectivity watching —
 * replacing HTTP transport with direct TDLib MTProto + SAF file saving + SHA-256 verification.
 */
class TransferCoordinator(
    private val context: Context,
    private val store: SecureStore,
    private val tdLib: TdLibClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueFile = File(context.filesDir, "transfers_queue.json")
    private val uploadStagingDir = File(context.cacheDir, "upload_staging").apply { mkdirs() }
    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val lastNotifUpdate = ConcurrentHashMap<String, Long>()
    private val lastSpeedSample = ConcurrentHashMap<String, Pair<Long, Long>>()

    private val _tasks = MutableStateFlow<List<TransferTask>>(emptyList())
    val tasks: StateFlow<List<TransferTask>> = _tasks.asStateFlow()

    var onIndexUpdated: ((channelId: String) -> Unit)? = null

    init {
        ensureNotificationChannel()
        loadQueue()
        watchNetwork()
    }

    private fun ensureNotificationChannel() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SaltVault Transfers", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Background uploads and downloads"
            },
        )
    }

    private fun watchNetwork() {
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    resumePendingQueue()
                }
            })
        }
    }

    private fun loadQueue() {
        if (!queueFile.exists()) return
        runCatching {
            val arr = JSONArray(queueFile.readText(Charsets.UTF_8))
            val list = (0 until arr.length()).map { TransferTask.fromJson(arr.getJSONObject(it)) }
            _tasks.value = list.sortedByDescending { it.createdAt }
        }
    }

    private fun persistQueue() {
        val arr = JSONArray()
        _tasks.value.forEach { arr.put(it.toJson()) }
        runCatching { AtomicFiles.writeText(queueFile, arr.toString()) }
    }

    private fun updateTask(id: String, persist: Boolean = true, transform: (TransferTask) -> TransferTask) {
        val next = _tasks.value.map { if (it.id == id) transform(it) else it }
        _tasks.value = next
        if (persist) persistQueue()
        val activeCount = next.count { it.isActive }
        TransferService.update(context, activeCount)
    }

    fun enqueueUpload(
        sourceUri: Uri,
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
        channelId: String,
        toolSlug: String,
        folderPath: String,
    ): TransferTask {
        val id = "tx_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val cleanName = FileNames.sanitize(displayName)
        val task = TransferTask(
            id = id,
            direction = TransferDirection.UPLOAD,
            fileName = cleanName,
            channelId = channelId,
            toolSlug = toolSlug,
            folderPath = SaltVaultIndex.normalizeFolderPath(folderPath),
            totalBytes = sizeBytes,
            mimeType = mimeType.ifBlank { FileTypes.mimeFor(cleanName) },
            state = TransferState.QUEUED,
        )
        _tasks.value = listOf(task) + _tasks.value
        persistQueue()
        TransferService.update(context, _tasks.value.count { it.isActive })

        val job = scope.launch {
            runUpload(id, sourceUri)
        }
        runningJobs[id] = job
        return task
    }

    fun enqueueDownload(
        entry: IndexFileEntry,
        channelId: String,
        toolSlug: String,
        safTreeUri: String,
    ): TransferTask {
        val id = "tx_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val task = TransferTask(
            id = id,
            direction = TransferDirection.DOWNLOAD,
            fileName = FileNames.sanitize(entry.name),
            channelId = channelId,
            toolSlug = toolSlug,
            folderPath = entry.path,
            totalBytes = entry.size,
            mimeType = entry.mime,
            fileId = entry.id,
            messageId = entry.primaryMessageId,
            sha256 = entry.sha256,
            safTreeUri = safTreeUri,
            state = TransferState.QUEUED,
        )
        _tasks.value = listOf(task) + _tasks.value
        persistQueue()
        TransferService.update(context, _tasks.value.count { it.isActive })
        launchDownload(id)
        return task
    }

    fun resumePendingQueue() {
        val queued = _tasks.value.filter { it.state == TransferState.QUEUED && !runningJobs.containsKey(it.id) }
        for (t in queued) {
            when (t.direction) {
                TransferDirection.DOWNLOAD -> launchDownload(t.id)
                TransferDirection.UPLOAD -> if (!t.localSourcePath.isNullOrBlank()) {
                    launchStagedUpload(t.id, File(t.localSourcePath))
                }
            }
        }
    }

    fun pause(id: String) {
        val t = _tasks.value.find { it.id == id } ?: return
        runningJobs.remove(id)?.cancel()
        if (t.direction == TransferDirection.DOWNLOAD && t.tdFileId != 0) {
            tdLib.cancelTdFile(t.tdFileId)
        }
        updateTask(id) { it.copy(state = TransferState.PAUSED, speedBps = 0L, retryReason = null) }
        notifyTask(id)
    }

    fun pauseAll() {
        _tasks.value.filter { it.isActive }.forEach { pause(it.id) }
    }

    fun resume(id: String) {
        val t = _tasks.value.find { it.id == id } ?: return
        if (t.state != TransferState.PAUSED && t.state != TransferState.FAILED) return
        updateTask(id) { it.copy(state = TransferState.QUEUED, error = null, retryReason = null) }
        when (t.direction) {
            TransferDirection.DOWNLOAD -> launchDownload(id)
            TransferDirection.UPLOAD -> {
                val staged = t.localSourcePath?.let(::File)
                if (staged != null && staged.exists()) launchStagedUpload(id, staged)
                else updateTask(id) { it.copy(state = TransferState.FAILED, error = "Local upload copy unavailable; pick file again.") }
            }
        }
    }

    fun cancel(id: String) {
        val t = _tasks.value.find { it.id == id } ?: return
        runningJobs.remove(id)?.cancel()
        if (t.direction == TransferDirection.DOWNLOAD && t.tdFileId != 0) {
            tdLib.cancelTdFile(t.tdFileId)
        }
        t.localSourcePath?.let { runCatching { File(it).delete() } }
        updateTask(id) { it.copy(state = TransferState.CANCELLED, speedBps = 0L) }
        cancelNotification(id)
    }

    fun remove(id: String) {
        runningJobs.remove(id)?.cancel()
        val t = _tasks.value.find { it.id == id }
        t?.localSourcePath?.let { runCatching { File(it).delete() } }
        _tasks.value = _tasks.value.filterNot { it.id == id }
        persistQueue()
        cancelNotification(id)
        TransferService.update(context, _tasks.value.count { it.isActive })
    }

    fun clearCompleted() {
        val keep = _tasks.value.filterNot {
            it.state == TransferState.COMPLETED || it.state == TransferState.CANCELLED
        }
        _tasks.value = keep
        persistQueue()
    }

    private fun launchDownload(id: String) {
        val job = scope.launch { runDownload(id) }
        runningJobs[id] = job
    }

    private fun launchStagedUpload(id: String, stagedFile: File) {
        val job = scope.launch { sendStagedUpload(id, stagedFile) }
        runningJobs[id] = job
    }

    private suspend fun runUpload(id: String, sourceUri: Uri) {
        val t = _tasks.value.find { it.id == id } ?: return
        updateTask(id) { it.copy(state = TransferState.RUNNING, error = null) }
        val fileId = SaltVaultIndex.generateFileId()
        val tgName = SaltVaultIndex.makeTgCodeName(fileId, t.fileName)
        val stagedFile = File(uploadStagingDir, "${id}_$tgName")
        try {
            // Stream-copy from content:// picker URI to local staging file while hashing SHA-256 (1 MB buffer)
            val digest = MessageDigest.getInstance("SHA-256")
            var totalCopied = 0L
            val buf = ByteArray(1024 * 1024)
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(stagedFile).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        totalCopied += n
                    }
                }
            } ?: error("Cannot read selected file from system picker.")

            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            updateTask(id) {
                it.copy(
                    fileId = fileId,
                    sha256 = sha256,
                    totalBytes = totalCopied,
                    localSourcePath = stagedFile.absolutePath,
                )
            }
            sendStagedUpload(id, stagedFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            updateTask(id) { it.copy(state = TransferState.FAILED, error = e.message ?: "Upload failed", speedBps = 0L) }
            notifyTask(id)
        } finally {
            runningJobs.remove(id)
        }
    }

    private suspend fun sendStagedUpload(id: String, stagedFile: File) {
        val t = _tasks.value.find { it.id == id } ?: return
        val fileId = t.fileId ?: SaltVaultIndex.generateFileId()
        val sha = t.sha256 ?: computeSha256(stagedFile)
        val tgName = SaltVaultIndex.makeTgCodeName(fileId, t.fileName)
        val now = System.currentTimeMillis() / 1000L
        val caption = SaltVaultIndex.encodeFileCaption(
            fileId = fileId,
            name = t.fileName,
            path = t.folderPath,
            size = stagedFile.length(),
            sha256 = sha,
            updatedAt = now,
            mime = t.mimeType,
        )
        try {
            updateTask(id) { it.copy(state = TransferState.RUNNING, error = null) }
            val chatId = tdLib.resolveChatId(t.channelId)
            val sentMsg = tdLib.sendDocumentMessage(
                chatId = chatId,
                localPath = stagedFile.absolutePath,
                fileName = tgName,
                caption = caption,
            ) { tdFileId, uploaded, total ->
                onProgressSample(id, tdFileId, uploaded, total)
            }

            // Commit to pinned index.json atomically-enough (upload -> pin -> delete old)
            val entry = IndexFileEntry(
                id = fileId,
                name = t.fileName,
                path = t.folderPath,
                tgName = tgName,
                size = stagedFile.length(),
                sha256 = sha,
                mime = t.mimeType,
                partCount = 1,
                parts = listOf(IndexPart(0, sentMsg.id, 0L, stagedFile.length(), sha)),
                createdAt = now,
                updatedAt = now,
            )
            tdLib.commitChannelIndex(t.channelId, t.toolSlug) { base ->
                SaltVaultIndex.addFile(base, entry)
            }

            stagedFile.delete()
            updateTask(id) {
                it.copy(
                    state = TransferState.COMPLETED,
                    transferredBytes = stagedFile.length().takeIf { l -> l > 0 } ?: it.totalBytes,
                    messageId = sentMsg.id,
                    localSourcePath = null,
                    speedBps = 0L,
                )
            }
            onIndexUpdated?.invoke(t.channelId)
            notifyTask(id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val attempt = t.attempt + 1
            if (attempt <= 3 && isTransient(e)) {
                val backoff = (2000L * attempt).coerceAtMost(15_000L)
                updateTask(id) {
                    it.copy(
                        attempt = attempt,
                        retryReason = "Network hiccup — retrying (${attempt}/3)",
                        retryAtMillis = System.currentTimeMillis() + backoff,
                        speedBps = 0L,
                    )
                }
                delay(backoff)
                sendStagedUpload(id, stagedFile)
            } else {
                updateTask(id) { it.copy(state = TransferState.FAILED, error = e.message ?: "Upload failed", speedBps = 0L) }
                notifyTask(id)
            }
        } finally {
            runningJobs.remove(id)
        }
    }

    private suspend fun runDownload(id: String) {
        val t = _tasks.value.find { it.id == id } ?: return
        val treeUriStr = t.safTreeUri
        if (treeUriStr.isNullOrBlank()) {
            updateTask(id) { it.copy(state = TransferState.FAILED, error = "No download folder selected. Pick one in Settings.") }
            return
        }
        updateTask(id) { it.copy(state = TransferState.RUNNING, error = null, retryReason = null) }
        try {
            val tdFileId = t.tdFileId.takeIf { it > 0 }
                ?: tdLib.getMessageDocumentFileId(t.channelId, t.messageId)
            updateTask(id, persist = true) { it.copy(tdFileId = tdFileId) }

            val localPath = tdLib.downloadTdFileToLocal(tdFileId) { downloaded, total ->
                onProgressSample(id, tdFileId, downloaded, total)
            }
            val localFile = File(localPath)

            // Verify SHA-256 streaming from disk (1 MB buffer)
            val expectedSha = t.sha256
            if (!expectedSha.isNullOrBlank() && expectedSha.length == 64) {
                val actualSha = computeSha256(localFile)
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    localFile.delete()
                    error("SHA-256 mismatch (expected ${expectedSha.take(10)}, got ${actualSha.take(10)})")
                }
            }

            // Write to user-chosen SAF folder with duplicate "(1)" handling
            val treeUri = Uri.parse(treeUriStr)
            val dirDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("Download folder permission was revoked. Re-select folder in Settings.")
            val existingNames = dirDoc.listFiles().mapNotNull { it.name }.toSet()
            val finalName = FileNames.uniqueName(existingNames, t.fileName)
            val outDoc = dirDoc.createFile(t.mimeType.ifBlank { "application/octet-stream" }, finalName)
                ?: error("Could not create '$finalName' in the chosen folder.")

            val buf = ByteArray(1024 * 1024)
            FileInputStream(localFile).use { input ->
                context.contentResolver.openOutputStream(outDoc.uri)?.use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                } ?: error("Could not open SAF output stream.")
            }

            updateTask(id) {
                it.copy(
                    state = TransferState.COMPLETED,
                    transferredBytes = localFile.length(),
                    totalBytes = localFile.length(),
                    savedDisplayPath = finalName,
                    speedBps = 0L,
                )
            }
            notifyTask(id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val attempt = t.attempt + 1
            if (attempt <= 3 && isTransient(e)) {
                val backoff = (2000L * attempt).coerceAtMost(15_000L)
                updateTask(id) {
                    it.copy(
                        attempt = attempt,
                        retryReason = "Connection lost — retrying (${attempt}/3)",
                        retryAtMillis = System.currentTimeMillis() + backoff,
                        speedBps = 0L,
                    )
                }
                delay(backoff)
                runDownload(id)
            } else {
                updateTask(id) { it.copy(state = TransferState.FAILED, error = e.message ?: "Download failed", speedBps = 0L) }
                notifyTask(id)
            }
        } finally {
            runningJobs.remove(id)
        }
    }

    private fun onProgressSample(id: String, tdFileId: Int, done: Long, total: Long) {
        val now = System.currentTimeMillis()
        val prev = lastSpeedSample[id]
        val speed = if (prev != null && now - prev.first >= 400L) {
            val dt = (now - prev.first) / 1000.0
            val db = (done - prev.second).coerceAtLeast(0L)
            lastSpeedSample[id] = now to done
            (db / dt).toLong()
        } else if (prev == null) {
            lastSpeedSample[id] = now to done
            0L
        } else {
            _tasks.value.find { it.id == id }?.speedBps ?: 0L
        }

        val lastN = lastNotifUpdate[id] ?: 0L
        val shouldRefresh = (now - lastN) >= 500L || (total > 0 && done >= total)
        if (!shouldRefresh) return
        lastNotifUpdate[id] = now

        updateTask(id, persist = false) {
            it.copy(
                tdFileId = if (tdFileId != 0) tdFileId else it.tdFileId,
                transferredBytes = done,
                totalBytes = if (total > 0) total else it.totalBytes,
                speedBps = speed,
                state = if (it.state == TransferState.QUEUED) TransferState.RUNNING else it.state,
            )
        }
        notifyTask(id)
    }

    private fun isTransient(e: Exception): Boolean {
        val msg = e.message.orEmpty().lowercase()
        return msg.contains("network") || msg.contains("timeout") || msg.contains("connection") || msg.contains("flood")
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1024 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun actionIntent(id: String, action: String): PendingIntent {
        val intent = Intent(context, TransferActionReceiver::class.java).apply {
            this.action = action
            putExtra(TransferActionReceiver.EXTRA_TRANSFER_ID, id)
        }
        return PendingIntent.getBroadcast(
            context,
            (id + action).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notifyTask(id: String) {
        if (!canNotify()) return
        val t = _tasks.value.find { it.id == id } ?: return
        val nm = context.getSystemService(NotificationManager::class.java)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val verb = if (t.direction == TransferDirection.UPLOAD) "Uploading" else "Downloading"
        val pct = (t.progressFraction * 100).toInt()
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_saltvault)
            .setContentTitle(t.fileName)
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)

        when (t.state) {
            TransferState.RUNNING, TransferState.QUEUED -> {
                builder.setContentText("$verb — $pct% (${FileTypes.formatBytes(t.transferredBytes)} / ${FileTypes.formatBytes(t.totalBytes)})")
                    .setProgress(100, pct, t.totalBytes <= 0L)
                    .setOngoing(true)
                    .addAction(0, "Pause", actionIntent(id, TransferActionReceiver.ACTION_PAUSE))
                    .addAction(0, "Cancel", actionIntent(id, TransferActionReceiver.ACTION_CANCEL))
            }
            TransferState.PAUSED -> {
                builder.setContentText("Paused at $pct%")
                    .setProgress(100, pct, false)
                    .addAction(0, "Resume", actionIntent(id, TransferActionReceiver.ACTION_RESUME))
                    .addAction(0, "Cancel", actionIntent(id, TransferActionReceiver.ACTION_CANCEL))
            }
            TransferState.COMPLETED -> {
                builder.setContentText(if (t.direction == TransferDirection.UPLOAD) "Upload complete" else "Saved ${t.savedDisplayPath ?: t.fileName}")
                    .setAutoCancel(true)
            }
            TransferState.FAILED -> {
                builder.setContentText("Failed: ${t.error ?: "Unknown error"}")
                    .addAction(0, "Retry", actionIntent(id, TransferActionReceiver.ACTION_RESUME))
                    .setAutoCancel(true)
            }
            TransferState.CANCELLED -> {
                nm.cancel(id.hashCode())
                return
            }
        }
        nm.notify(id.hashCode(), builder.build())
    }

    private fun cancelNotification(id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
    }

    companion object {
        const val CHANNEL_ID = "saltvault_transfers"
    }
}
