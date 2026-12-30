package com.motionssalt.saltvault.core.transfer

import org.json.JSONObject

enum class TransferDirection { UPLOAD, DOWNLOAD }

enum class TransferState {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/**
 * Adapted from EverBrowse DownloadTask (vjumbo264/forgebuild).
 * Persisted as atomic JSON so interrupted transfers survive process death & restarts.
 */
data class TransferTask(
    val id: String,
    val direction: TransferDirection,
    val fileName: String,
    val channelId: String,
    val toolSlug: String,
    val folderPath: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val state: TransferState = TransferState.QUEUED,
    val speedBps: Long = 0L,
    val mimeType: String = "application/octet-stream",
    val fileId: String? = null,
    val messageId: Long = 0L,
    val sha256: String? = null,
    val localSourcePath: String? = null,
    val safTreeUri: String? = null,
    val savedDisplayPath: String? = null,
    val tdFileId: Int = 0,
    val error: String? = null,
    val retryReason: String? = null,
    val retryAtMillis: Long = 0L,
    val attempt: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val progressFraction: Float
        get() = if (totalBytes > 0) (transferredBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

    val isActive: Boolean
        get() = state == TransferState.QUEUED || state == TransferState.RUNNING

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("direction", direction.name)
        .put("fileName", fileName)
        .put("channelId", channelId)
        .put("toolSlug", toolSlug)
        .put("folderPath", folderPath)
        .put("totalBytes", totalBytes)
        .put("transferredBytes", transferredBytes)
        .put("state", state.name)
        .put("speedBps", speedBps)
        .put("mimeType", mimeType)
        .put("fileId", fileId ?: JSONObject.NULL)
        .put("messageId", messageId)
        .put("sha256", sha256 ?: JSONObject.NULL)
        .put("localSourcePath", localSourcePath ?: JSONObject.NULL)
        .put("safTreeUri", safTreeUri ?: JSONObject.NULL)
        .put("savedDisplayPath", savedDisplayPath ?: JSONObject.NULL)
        .put("tdFileId", tdFileId)
        .put("error", error ?: JSONObject.NULL)
        .put("retryReason", retryReason ?: JSONObject.NULL)
        .put("retryAtMillis", retryAtMillis)
        .put("attempt", attempt)
        .put("createdAt", createdAt)

    companion object {
        fun fromJson(obj: JSONObject): TransferTask {
            val rawState = runCatching { TransferState.valueOf(obj.optString("state")) }
                .getOrDefault(TransferState.PAUSED)
            // After process kill, running tasks come back paused/queued ready to resume.
            val restoredState = if (rawState == TransferState.RUNNING) TransferState.PAUSED else rawState
            return TransferTask(
                id = obj.getString("id"),
                direction = runCatching { TransferDirection.valueOf(obj.optString("direction")) }
                    .getOrDefault(TransferDirection.DOWNLOAD),
                fileName = obj.optString("fileName", "file"),
                channelId = obj.optString("channelId"),
                toolSlug = obj.optString("toolSlug"),
                folderPath = obj.optString("folderPath", "/"),
                totalBytes = obj.optLong("totalBytes", 0L),
                transferredBytes = obj.optLong("transferredBytes", 0L),
                state = restoredState,
                speedBps = 0L,
                mimeType = obj.optString("mimeType", "application/octet-stream"),
                fileId = obj.optString("fileId").takeIf { it.isNotBlank() && it != "null" },
                messageId = obj.optLong("messageId", 0L),
                sha256 = obj.optString("sha256").takeIf { it.isNotBlank() && it != "null" },
                localSourcePath = obj.optString("localSourcePath").takeIf { it.isNotBlank() && it != "null" },
                safTreeUri = obj.optString("safTreeUri").takeIf { it.isNotBlank() && it != "null" },
                savedDisplayPath = obj.optString("savedDisplayPath").takeIf { it.isNotBlank() && it != "null" },
                tdFileId = obj.optInt("tdFileId", 0),
                error = obj.optString("error").takeIf { it.isNotBlank() && it != "null" },
                retryReason = obj.optString("retryReason").takeIf { it.isNotBlank() && it != "null" },
                retryAtMillis = obj.optLong("retryAtMillis", 0L),
                attempt = obj.optInt("attempt", 0),
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            )
        }
    }
}
