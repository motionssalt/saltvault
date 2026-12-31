package com.motionssalt.saltvault.core.telegram

import android.content.Context
import android.os.Build
import com.motionssalt.saltvault.BuildConfig
import com.motionssalt.saltvault.core.AtomicFiles
import com.motionssalt.saltvault.core.SecureStore
import com.motionssalt.saltvault.core.index.ChannelIndex
import com.motionssalt.saltvault.core.index.IndexFileEntry
import com.motionssalt.saltvault.core.index.IndexPart
import com.motionssalt.saltvault.core.index.SaltVaultIndex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class TgAuthState {
    NOT_STARTED,
    INITIALIZING,
    WAIT_PHONE,
    WAIT_CODE,
    WAIT_PASSWORD,
    READY,
    LOGGED_OUT,
    ERROR,
}

data class TgAccountSummary(
    val userId: Long,
    val firstName: String,
    val username: String?,
    val phoneMasked: String?,
    val isPremium: Boolean,
)

class TdLibException(val code: Int, override val message: String) : RuntimeException(message)

/**
 * Direct MTProto client powered by TDLib (Boost Software License 1.0).
 * Transfers 1 GB - 2 GB files directly between the Android phone and Telegram
 * using streaming disk I/O — never holds a full file in RAM.
 */
class TdLibClient(
    private val context: Context,
    private val store: SecureStore,
) {
    private val _authState = MutableStateFlow(TgAuthState.NOT_STARTED)
    val authState: StateFlow<TgAuthState> = _authState.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _account = MutableStateFlow<TgAccountSummary?>(null)
    val account: StateFlow<TgAccountSummary?> = _account.asStateFlow()

    @Volatile
    private var client: Client? = null
    private val dbDir = File(context.filesDir, "tdlib_db")
    private val filesDir = File(context.filesDir, "tdlib_files")
    private val indexCacheDir = File(context.cacheDir, "saltvault_index_cache")

    // Live file progress listeners keyed by TDLib integer fileId
    private val fileProgressListeners = ConcurrentHashMap<Int, (TdApi.File) -> Unit>()
    // Pending message send completion map (oldMessageId -> deferred real Message)
    private val messageSendWaiters = ConcurrentHashMap<Long, CompletableDeferred<TdApi.Message>>()
    // Channel bare ID -> resolved TDLib chatId (typically -100<id>)
    private val resolvedChats = ConcurrentHashMap<String, Long>()

    @Synchronized
    fun ensureStarted() {
        if (client != null) return
        val apiId = store.telegramApiId
        val apiHash = store.telegramApiHash
        if (apiId <= 0 || apiHash.isNullOrBlank()) {
            _authState.value = TgAuthState.ERROR
            _authError.value = "Telegram API credentials not configured. Sign in as admin first or set them in Settings."
            return
        }
        _authState.value = TgAuthState.INITIALIZING
        _authError.value = null
        dbDir.mkdirs()
        filesDir.mkdirs()
        indexCacheDir.mkdirs()

        runCatching {
            Client.execute(TdApi.SetLogVerbosityLevel(1))
        }
        client = Client.create(
            { obj -> handleUpdate(obj) },
            { err -> _authError.value = err?.message },
            { err -> _authError.value = err?.message },
        )
    }

    private fun handleUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> onAuthStateChanged(obj.authorizationState)
            is TdApi.UpdateFile -> {
                fileProgressListeners[obj.file.id]?.invoke(obj.file)
            }
            is TdApi.UpdateMessageSendSucceeded -> {
                messageSendWaiters.remove(obj.oldMessageId)?.complete(obj.message)
            }
            is TdApi.UpdateMessageSendFailed -> {
                messageSendWaiters.remove(obj.oldMessageId)?.completeExceptionally(
                    TdLibException(obj.error.code, obj.error.message),
                )
            }
        }
    }

    private fun onAuthStateChanged(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> sendParameters()
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _authState.value = TgAuthState.WAIT_PHONE
                _authError.value = null
            }
            is TdApi.AuthorizationStateWaitCode -> {
                _authState.value = TgAuthState.WAIT_CODE
                _authError.value = null
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                _authState.value = TgAuthState.WAIT_PASSWORD
                _authError.value = null
            }
            is TdApi.AuthorizationStateReady -> {
                _authState.value = TgAuthState.READY
                _authError.value = null
                refreshMe()
            }
            is TdApi.AuthorizationStateLoggingOut -> {
                _authState.value = TgAuthState.LOGGED_OUT
                _account.value = null
            }
            is TdApi.AuthorizationStateClosed -> {
                client = null
                _account.value = null
                _authState.value = TgAuthState.LOGGED_OUT
            }
            else -> Unit
        }
    }

    private fun sendParameters() {
        val c = client ?: return
        val apiId = store.telegramApiId
        val apiHash = store.telegramApiHash.orEmpty()
        val dbKey = store.getOrCreateTdLibDbKey()
        val params = TdApi.SetTdlibParameters(
            /* useTestDc = */ false,
            /* databaseDirectory = */ dbDir.absolutePath,
            /* filesDirectory = */ filesDir.absolutePath,
            /* databaseEncryptionKey = */ dbKey,
            /* useFileDatabase = */ true,
            /* useChatInfoDatabase = */ true,
            /* useMessageDatabase = */ true,
            /* useSecretChats = */ false,
            /* apiId = */ apiId,
            /* apiHash = */ apiHash,
            /* systemLanguageCode = */ "en",
            /* deviceModel = */ "${Build.MANUFACTURER} ${Build.MODEL}",
            /* systemVersion = */ "Android ${Build.VERSION.RELEASE}",
            /* applicationVersion = */ BuildConfig.VERSION_NAME,
        )
        c.send(params) { res ->
            if (res is TdApi.Error) {
                _authState.value = TgAuthState.ERROR
                _authError.value = res.message
            }
        }
    }

    private suspend fun <T : TdApi.Object> sendSuspend(query: TdApi.Function<T>): T {
        val c = client ?: throw TdLibException(0, "TDLib client is not started")
        val deferred = CompletableDeferred<T>()
        c.send(query) { res ->
            when (res) {
                is TdApi.Error -> deferred.completeExceptionally(TdLibException(res.code, res.message))
                else -> @Suppress("UNCHECKED_CAST") deferred.complete(res as T)
            }
        }
        return deferred.await()
    }

    private fun refreshMe() {
        client?.send(TdApi.GetMe()) { res ->
            if (res is TdApi.User) {
                val phone = res.phoneNumber.orEmpty()
                val masked = if (phone.length > 6) "+${phone.take(3)}***${phone.takeLast(4)}" else null
                val username = res.usernames?.activeUsernames?.firstOrNull()
                _account.value = TgAccountSummary(
                    userId = res.id,
                    firstName = res.firstName.orEmpty().ifBlank { "SaltVault" },
                    username = username,
                    phoneMasked = masked,
                    isPremium = res.isPremium,
                )
            }
        }
    }

    suspend fun submitPhone(phone: String) {
        ensureStarted()
        _authError.value = null
        try {
            sendSuspend(TdApi.SetAuthenticationPhoneNumber(phone.trim(), null))
        } catch (e: TdLibException) {
            _authError.value = e.message
            throw e
        }
    }

    suspend fun submitCode(code: String) {
        _authError.value = null
        try {
            sendSuspend(TdApi.CheckAuthenticationCode(code.trim()))
        } catch (e: TdLibException) {
            _authError.value = e.message
            throw e
        }
    }

    suspend fun submitPassword(password: String) {
        _authError.value = null
        try {
            sendSuspend(TdApi.CheckAuthenticationPassword(password))
        } catch (e: TdLibException) {
            _authError.value = e.message
            throw e
        }
    }

    suspend fun logout() {
        runCatching { sendSuspend(TdApi.LogOut()) }
        _account.value = null
        _authState.value = TgAuthState.LOGGED_OUT
    }

    /** Convert bare positive internal channel ID to TDLib chatId (typically -100<id>). */
    suspend fun resolveChatId(bareChannelId: String): Long {
        val clean = bareChannelId.removePrefix("-100").trim()
        resolvedChats[clean]?.let { return it }
        val num = clean.toLongOrNull() ?: throw TdLibException(400, "Invalid channel ID: $bareChannelId")
        val chatId = try {
            val chat = sendSuspend(TdApi.CreateSupergroupChat(num, false))
            chat.id
        } catch (_: Exception) {
            -1000000000000L - num
        }
        resolvedChats[clean] = chatId
        return chatId
    }

    private fun indexCacheFile(channelId: String): File {
        val safe = channelId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return File(indexCacheDir, "index_$safe.json")
    }

    fun loadCachedIndex(channelId: String): ChannelIndex? {
        val f = indexCacheFile(channelId)
        if (!f.exists()) return null
        return runCatching { SaltVaultIndex.parseBytes(f.readBytes(), channelId) }.getOrNull()
    }

    private fun saveCachedIndex(channelId: String, index: ChannelIndex) {
        runCatching { AtomicFiles.write(indexCacheFile(channelId), SaltVaultIndex.toBytes(index)) }
    }

    suspend fun loadChannelIndex(
        bareChannelId: String,
        toolSlug: String,
        useCache: Boolean = true,
    ): Pair<ChannelIndex, Long?> = withContext(Dispatchers.IO) {
        if (useCache) {
            loadCachedIndex(bareChannelId)?.let { return@withContext it to null }
        }
        val chatId = resolveChatId(bareChannelId)
        val pinned = runCatching { sendSuspend(TdApi.GetChatPinnedMessage(chatId)) }.getOrNull()
        val indexMsg = if (pinned != null && isIndexMessage(pinned)) {
            pinned
        } else {
            // Fallback scan recent 50 messages for highest-rev SVIDX1| index
            val hist = runCatching { sendSuspend(TdApi.GetChatHistory(chatId, 0L, 0, 50, false)) }.getOrNull()
            hist?.messages
                ?.filter { isIndexMessage(it) }
                ?.maxByOrNull { msg ->
                    val cap = (msg.content as? TdApi.MessageDocument)?.caption?.text
                    SaltVaultIndex.decodeIndexCaptionRev(cap) ?: 0
                }
        }
        if (indexMsg == null) {
            return@withContext SaltVaultIndex.empty(bareChannelId, toolSlug) to null
        }
        val doc = (indexMsg.content as TdApi.MessageDocument).document
        val localPath = downloadTdFileToLocal(doc.document.id) { _, _ -> }
        val bytes = File(localPath).readBytes()
        val parsed = SaltVaultIndex.parseBytes(bytes, bareChannelId)
        val finalIdx = if (parsed.tool.isBlank()) parsed.copy(tool = toolSlug) else parsed
        saveCachedIndex(bareChannelId, finalIdx)
        finalIdx to indexMsg.id
    }

    private fun isIndexMessage(msg: TdApi.Message): Boolean {
        val doc = msg.content as? TdApi.MessageDocument ?: return false
        val cap = doc.caption?.text
        return SaltVaultIndex.decodeIndexCaptionRev(cap) != null || doc.document.fileName == SaltVaultIndex.INDEX_FILE_NAME
    }

    suspend fun commitChannelIndex(
        bareChannelId: String,
        toolSlug: String,
        extraOldMsgIds: List<Long> = emptyList(),
        mutate: (ChannelIndex) -> ChannelIndex,
    ): ChannelIndex = withContext(Dispatchers.IO) {
        val chatId = resolveChatId(bareChannelId)
        val (base, pinnedMsgId) = loadChannelIndex(bareChannelId, toolSlug, useCache = false)
        val now = System.currentTimeMillis() / 1000L
        val nextRev = base.rev + 1
        val updated = mutate(base).copy(
            v = SaltVaultIndex.INDEX_VERSION,
            rev = nextRev,
            channelId = bareChannelId,
            tool = toolSlug,
            updatedAt = now,
        )

        val tmpIdx = File(indexCacheDir, "upload_index_${bareChannelId}_$nextRev.json")
        AtomicFiles.write(tmpIdx, SaltVaultIndex.toBytes(updated))
        val cap = SaltVaultIndex.encodeIndexCaption(nextRev, bareChannelId, toolSlug, now)

        val sentMsg = sendDocumentMessage(
            chatId = chatId,
            localPath = tmpIdx.absolutePath,
            fileName = SaltVaultIndex.INDEX_FILE_NAME,
            caption = cap,
            onProgress = { _, _, _ -> },
        )
        tmpIdx.delete()

        // Pin new index BEFORE deleting old index message(s)
        runCatching { sendSuspend(TdApi.PinChatMessage(chatId, sentMsg.id, true, false)) }

        val toDelete = (extraOldMsgIds + listOfNotNull(pinnedMsgId)).filter { it != 0L && it != sentMsg.id }.distinct()
        if (toDelete.isNotEmpty()) {
            runCatching { sendSuspend(TdApi.DeleteMessages(chatId, toDelete.toLongArray(), true)) }
        }

        saveCachedIndex(bareChannelId, updated)
        updated
    }

    suspend fun renameOrMoveFile(
        bareChannelId: String,
        toolSlug: String,
        entry: IndexFileEntry,
        newName: String?,
        newFolder: String?,
    ): ChannelIndex {
        val updatedIdx = commitChannelIndex(bareChannelId, toolSlug) { base ->
            SaltVaultIndex.moveOrRename(base, entry.id, newName = newName, newPath = newFolder)
        }
        val updatedEntry = updatedIdx.files[entry.id] ?: return updatedIdx
        val chatId = resolveChatId(bareChannelId)
        for (p in updatedEntry.parts) {
            val partInfo = if (updatedEntry.partCount > 1) {
                com.motionssalt.saltvault.core.index.DecodedPartInfo(p.idx, updatedEntry.partCount, p.off, p.size, p.sha256)
            } else null
            val newCap = SaltVaultIndex.encodeFileCaption(
                fileId = updatedEntry.id,
                name = updatedEntry.name,
                path = updatedEntry.path,
                size = updatedEntry.size,
                sha256 = updatedEntry.sha256,
                tags = updatedEntry.tags,
                updatedAt = updatedEntry.updatedAt,
                mime = updatedEntry.mime,
                note = updatedEntry.note,
                part = partInfo,
            )
            runCatching {
                sendSuspend(
                    TdApi.EditMessageCaption(
                        chatId,
                        p.msgId,
                        null,
                        TdApi.FormattedText(newCap, emptyArray()),
                        false,
                    ),
                )
            }
        }
        return updatedIdx
    }

    suspend fun deleteFile(
        bareChannelId: String,
        toolSlug: String,
        entry: IndexFileEntry,
    ): ChannelIndex {
        val chatId = resolveChatId(bareChannelId)
        val msgIds = entry.parts.map { it.msgId }.filter { it > 0L }.toLongArray()
        if (msgIds.isNotEmpty()) {
            sendSuspend(TdApi.DeleteMessages(chatId, msgIds, true))
        }
        return commitChannelIndex(bareChannelId, toolSlug) { base ->
            SaltVaultIndex.deleteFile(base, entry.id)
        }
    }

    suspend fun rebuildChannelIndex(bareChannelId: String, toolSlug: String): Pair<ChannelIndex, Int> =
        withContext(Dispatchers.IO) {
            val chatId = resolveChatId(bareChannelId)
            val collected = mutableListOf<Triple<Long, String, String>>()
            var fromMsgId = 0L
            while (true) {
                val hist = sendSuspend(TdApi.GetChatHistory(chatId, fromMsgId, 0, 100, false))
                val msgs = hist.messages
                if (msgs.isNullOrEmpty()) break
                for (m in msgs) {
                    val doc = m.content as? TdApi.MessageDocument ?: continue
                    val cap = doc.caption?.text.orEmpty()
                    val fname = doc.document.fileName.orEmpty()
                    collected.add(Triple(m.id, cap, fname))
                }
                fromMsgId = msgs.last().id
                if (msgs.size < 100) break
            }
            val (rebuilt, oldIdxIds) = SaltVaultIndex.rebuildFromMessages(collected, bareChannelId, toolSlug)
            val committed = commitChannelIndex(
                bareChannelId = bareChannelId,
                toolSlug = toolSlug,
                mutate = { rebuilt },
                extraOldMsgIds = oldIdxIds,
            )
            committed to committed.fileCount
        }

    suspend fun sendDocumentMessage(
        chatId: Long,
        localPath: String,
        fileName: String,
        caption: String,
        onProgress: (tdFileId: Int, uploadedBytes: Long, totalBytes: Long) -> Unit,
    ): TdApi.Message {
        val inputContent = TdApi.InputMessageDocument(
            /* document = */ TdApi.InputFileLocal(localPath),
            /* thumbnail = */ null,
            /* disableContentTypeDetection = */ true,
            /* caption = */ TdApi.FormattedText(caption, emptyArray()),
        )
        val tempMsg = sendSuspend(
            TdApi.SendMessage(chatId, null, null, null, null, inputContent),
        )
        val waiter = CompletableDeferred<TdApi.Message>()
        val tempTdFileId = (tempMsg.content as? TdApi.MessageDocument)?.document?.document?.id ?: 0
        if (tempTdFileId != 0) {
            fileProgressListeners[tempTdFileId] = { f ->
                onProgress(f.id, f.remote.uploadedSize, f.size.takeIf { it > 0 } ?: f.expectedSize)
            }
        }
        messageSendWaiters[tempMsg.id] = waiter
        try {
            return waiter.await()
        } finally {
            messageSendWaiters.remove(tempMsg.id)
            if (tempTdFileId != 0) fileProgressListeners.remove(tempTdFileId)
        }
    }

    suspend fun getMessageDocumentFileId(bareChannelId: String, messageId: Long): Int {
        val chatId = resolveChatId(bareChannelId)
        val msg = sendSuspend(TdApi.GetMessage(chatId, messageId))
        val doc = msg.content as? TdApi.MessageDocument
            ?: throw TdLibException(404, "Message $messageId has no document attachment")
        return doc.document.document.id
    }

    /** Downloads a TDLib file straight to disk with live progress updates (zero full-file RAM buffering). */
    suspend fun downloadTdFileToLocal(
        tdFileId: Int,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): String {
        val existing = sendSuspend(TdApi.GetFile(tdFileId))
        if (existing.local.isDownloadingCompleted && existing.local.path.isNotBlank() && File(existing.local.path).exists()) {
            onProgress(existing.size, existing.size)
            return existing.local.path
        }

        val done = CompletableDeferred<String>()
        fileProgressListeners[tdFileId] = { f ->
            val total = f.size.takeIf { it > 0 } ?: f.expectedSize
            onProgress(f.local.downloadedSize, total)
            if (f.local.isDownloadingCompleted && f.local.path.isNotBlank()) {
                done.complete(f.local.path)
            }
        }
        try {
            val started = sendSuspend(TdApi.DownloadFile(tdFileId, 32, 0L, 0L, false))
            if (started.local.isDownloadingCompleted && started.local.path.isNotBlank()) {
                done.complete(started.local.path)
            }
            return done.await()
        } finally {
            fileProgressListeners.remove(tdFileId)
        }
    }

    fun cancelTdFile(tdFileId: Int) {
        if (tdFileId == 0) return
        client?.send(TdApi.CancelDownloadFile(tdFileId, false)) {}
    }

    fun cancelUploadMessage(bareChannelId: String, messageId: Long) {
        if (messageId == 0L) return
        val chatId = resolvedChats[bareChannelId.removePrefix("-100")] ?: return
        client?.send(TdApi.DeleteMessages(chatId, longArrayOf(messageId), true)) {}
    }
}
