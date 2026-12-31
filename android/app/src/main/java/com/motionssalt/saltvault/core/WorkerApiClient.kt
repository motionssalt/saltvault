package com.motionssalt.saltvault.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class ChannelInfo(
    val id: String,
    val slug: String,
    val name: String,
    val status: String,
    val tgChannelId: String?,
    val tgTitle: String?,
    val tgKind: String,
)

data class SlotInfo(
    val id: String,
    val label: String,
    val status: String,
    val hasSession: Boolean,
    val tgUserId: String?,
    val tgUsername: String?,
    val tgPhoneMasked: String?,
    val isPremium: Boolean,
    val maxUploadBytes: Long,
    val leaseState: String,
    val leaseHolderLabel: String?,
    val lastError: String?,
)

data class ApiKeyInfo(
    val id: String,
    val label: String,
    val keyPrefix: String,
    val allowedSpaces: List<String>,
    val createdAt: Long,
    val lastUsedAt: Long?,
    val revokedAt: Long?,
    val hasSecret: Boolean = false,
)

data class CreatedApiKey(
    val info: ApiKeyInfo,
    val rawKey: String,
)

data class ConnectJobStatus(
    val jobId: String,
    val status: String,
    val errorMessage: String?,
)

data class ClientBundleInfo(
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val downloadPath: String,
)

data class AgentGuidePayload(
    val baseUrl: String,
    val guideVersion: String,
    val filename: String,
    val markdown: String,
    val client: ClientBundleInfo,
)

data class TelegramConfig(
    val configured: Boolean,
    val apiId: Int,
    val apiHash: String,
)

class WorkerApiException(val code: String, override val message: String, val status: Int = 0) : RuntimeException(message)

class WorkerApiClient(private val store: SecureStore) {

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        authRequired: Boolean = true,
    ): JSONObject = withContext(Dispatchers.IO) {
        val url = URL(store.workerUrl + path)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 25_000
            setRequestProperty("Accept", "application/json")
            if (authRequired) {
                val tok = store.adminToken
                if (!tok.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val json = runCatching { if (text.isBlank()) JSONObject() else JSONObject(text) }.getOrDefault(JSONObject())
        if (code !in 200..299 || !json.optBoolean("ok", true)) {
            val err = json.optJSONObject("error")
            throw WorkerApiException(
                err?.optString("code") ?: "HTTP_$code",
                err?.optString("message") ?: "Request failed ($code)",
                code,
            )
        }
        json
    }

    suspend fun adminLogin(password: String): String {
        val res = request("POST", "/api/admin/login", JSONObject().put("password", password), authRequired = false)
        val token = res.optString("token")
        if (token.isBlank()) throw WorkerApiException("NO_TOKEN", "Worker did not return a session token")
        store.adminToken = token
        return token
    }

    suspend fun adminLogout() {
        runCatching { request("POST", "/api/admin/logout", JSONObject()) }
        store.clearAdminSession()
    }

    suspend fun checkAdminSession(): Boolean = runCatching {
        val res = request("GET", "/api/admin/me")
        res.optBoolean("authenticated", false)
    }.getOrDefault(false)

    suspend fun fetchTelegramConfig(): TelegramConfig {
        val res = request("GET", "/api/admin/telegram-config")
        val cfg = TelegramConfig(
            configured = res.optBoolean("configured", false),
            apiId = res.optInt("telegram_api_id", 0),
            apiHash = res.optString("telegram_api_hash", ""),
        )
        if (cfg.configured) {
            store.telegramApiId = cfg.apiId
            store.telegramApiHash = cfg.apiHash
        }
        return cfg
    }

    suspend fun listChannels(): List<ChannelInfo> {
        val res = request("GET", "/api/admin/spaces")
        val arr = res.optJSONArray("spaces") ?: JSONArray()
        return (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            ChannelInfo(
                id = s.getString("id"),
                slug = s.getString("slug"),
                name = s.getString("name"),
                status = s.optString("status", "ready"),
                tgChannelId = s.optString("tg_channel_id").takeIf { it.isNotBlank() && it != "null" },
                tgTitle = s.optString("tg_title").takeIf { it.isNotBlank() && it != "null" },
                tgKind = s.optString("tg_kind", "channel"),
            )
        }
    }

    suspend fun listSlots(): List<SlotInfo> {
        val res = request("GET", "/api/admin/slots")
        val arr = res.optJSONArray("slots") ?: JSONArray()
        return (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            SlotInfo(
                id = s.getString("id"),
                label = s.optString("label", s.getString("id")),
                status = s.optString("status", "empty"),
                hasSession = s.optBoolean("has_session", false),
                tgUserId = s.optString("tg_user_id").takeIf { it.isNotBlank() && it != "null" },
                tgUsername = s.optString("tg_username").takeIf { it.isNotBlank() && it != "null" },
                tgPhoneMasked = s.optString("tg_phone_masked").takeIf { it.isNotBlank() && it != "null" },
                isPremium = s.optBoolean("is_premium", false),
                maxUploadBytes = s.optLong("max_upload_bytes", 2097152000L),
                leaseState = s.optString("lease_state", "unavailable"),
                leaseHolderLabel = s.optString("lease_holder_label").takeIf { it.isNotBlank() && it != "null" },
                lastError = s.optString("last_error").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }

    suspend fun addSlot(label: String): SlotInfo {
        val res = request("POST", "/api/admin/slots", JSONObject().put("label", label))
        val s = res.getJSONObject("slot")
        return SlotInfo(
            id = s.getString("id"),
            label = s.optString("label", label),
            status = s.optString("status", "empty"),
            hasSession = s.optBoolean("has_session", false),
            tgUserId = null,
            tgUsername = null,
            tgPhoneMasked = null,
            isPremium = false,
            maxUploadBytes = s.optLong("max_upload_bytes", 2097152000L),
            leaseState = "unavailable",
            leaseHolderLabel = null,
            lastError = null,
        )
    }

    suspend fun logoutSlot(slotId: String) {
        request("POST", "/api/admin/slots/$slotId/logout", JSONObject())
    }

    // Reuse existing Worker /api/connect/* phone -> code -> 2FA flow for tool slots
    suspend fun startSlotLogin(slotId: String, phone: String): String {
        val res = request("POST", "/api/connect/start", JSONObject().put("slot_id", slotId).put("phone", phone))
        return res.getString("job_id")
    }

    suspend fun pollSlotLogin(jobId: String): ConnectJobStatus {
        val res = request("GET", "/api/connect/status/$jobId")
        val job = res.optJSONObject("job") ?: res
        return ConnectJobStatus(
            jobId = jobId,
            status = job.optString("status", "unknown"),
            errorMessage = job.optString("error_message").takeIf { it.isNotBlank() && it != "null" },
        )
    }

    suspend fun submitSlotCode(jobId: String, code: String) {
        request("POST", "/api/connect/submit-code", JSONObject().put("job_id", jobId).put("code", code))
    }

    suspend fun submitSlot2fa(jobId: String, password: String) {
        request("POST", "/api/connect/submit-2fa", JSONObject().put("job_id", jobId).put("password", password))
    }

    suspend fun cancelSlotLogin(jobId: String) {
        runCatching { request("POST", "/api/connect/cancel", JSONObject().put("job_id", jobId)) }
    }

    private fun parseCreatedApiKey(k: JSONObject): CreatedApiKey {
        val spaces = k.optJSONArray("allowed_spaces")
        val spaceList = if (spaces != null) (0 until spaces.length()).map { spaces.optString(it) } else emptyList()
        return CreatedApiKey(
            info = ApiKeyInfo(
                id = k.getString("id"),
                label = k.optString("label"),
                keyPrefix = k.optString("key_prefix"),
                allowedSpaces = spaceList,
                createdAt = k.optLong("created_at", 0L),
                lastUsedAt = null,
                revokedAt = if (k.isNull("revoked_at")) null else k.optLong("revoked_at"),
                hasSecret = k.optBoolean("has_secret", true),
            ),
            rawKey = k.getString("raw_key"),
        )
    }

    suspend fun listApiKeys(): List<ApiKeyInfo> {
        val res = request("GET", "/api/admin/api-keys")
        val arr = res.optJSONArray("api_keys") ?: JSONArray()
        return (0 until arr.length()).map { i ->
            val k = arr.getJSONObject(i)
            val spaces = k.optJSONArray("allowed_spaces")
            val spaceList = if (spaces != null) (0 until spaces.length()).map { spaces.optString(it) } else emptyList()
            ApiKeyInfo(
                id = k.getString("id"),
                label = k.optString("label"),
                keyPrefix = k.optString("key_prefix"),
                allowedSpaces = spaceList,
                createdAt = k.optLong("created_at", 0L),
                lastUsedAt = if (k.isNull("last_used_at")) null else k.optLong("last_used_at"),
                revokedAt = if (k.isNull("revoked_at")) null else k.optLong("revoked_at"),
                hasSecret = k.optBoolean("has_secret", false),
            )
        }
    }

    suspend fun createApiKey(label: String, toolSlug: String? = null): CreatedApiKey {
        val body = JSONObject().put("label", label.trim())
        if (!toolSlug.isNullOrBlank()) {
            body.put("allowed_spaces", JSONArray().put(toolSlug.trim().lowercase()))
        }
        val res = request("POST", "/api/admin/api-keys", body)
        return parseCreatedApiKey(res.getJSONObject("api_key"))
    }

    suspend fun revealApiKey(keyId: String): String {
        val res = request("POST", "/api/admin/api-keys/$keyId/reveal", JSONObject())
        return res.getString("raw_key")
    }

    suspend fun rotateApiKey(keyId: String): CreatedApiKey {
        val res = request("POST", "/api/admin/api-keys/$keyId/rotate", JSONObject())
        return parseCreatedApiKey(res.getJSONObject("api_key"))
    }

    suspend fun revokeApiKey(keyId: String) {
        request("POST", "/api/admin/api-keys/$keyId/revoke", JSONObject())
    }

    suspend fun deleteApiKey(keyId: String) {
        request("DELETE", "/api/admin/api-keys/$keyId")
    }

    suspend fun fetchAgentGuide(): AgentGuidePayload {
        val res = request("GET", "/api/v1/agent-guide?format=json")
        val c = res.getJSONObject("client")
        return AgentGuidePayload(
            baseUrl = res.getString("base_url"),
            guideVersion = res.getString("guide_version"),
            filename = res.optString("filename", "USING_SALTVAULT.md"),
            markdown = res.getString("markdown"),
            client = ClientBundleInfo(
                filename = c.optString("filename", "saltvault-client.tar.gz"),
                sizeBytes = c.optLong("size_bytes", 0L),
                sha256 = c.getString("sha256"),
                downloadPath = c.optString("download_path", "/api/v1/client.tar.gz"),
            ),
        )
    }

    suspend fun downloadClientArchive(expectedSha256: String? = null): Pair<ByteArray, String> =
        withContext(Dispatchers.IO) {
            val base = store.workerUrl.trimEnd('/')
            val conn = (URL("$base/api/v1/client.tar.gz").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("Accept", "application/gzip")
                val tok = store.adminToken
                if (!tok.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errText = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw WorkerApiException("HTTP_$code", errText.ifBlank { "Client download failed ($code)" }, code)
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            val actualSha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val headerSha = conn.getHeaderField("X-Content-SHA256")?.trim()?.lowercase()
            val checkSha = expectedSha256?.trim()?.lowercase() ?: headerSha
            if (!checkSha.isNullOrBlank() && actualSha != checkSha) {
                throw WorkerApiException("CHECKSUM_MISMATCH", "Downloaded client failed SHA-256 check.")
            }
            bytes to actualSha
        }
}
