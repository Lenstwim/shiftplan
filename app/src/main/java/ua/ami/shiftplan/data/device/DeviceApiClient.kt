package ua.ami.shiftplan.data.device

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ua.ami.shiftplan.BuildConfig
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.update.UpdateTrust
import java.io.BufferedOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * HTTPS-only client for the ShiftPlan Cloudflare Worker device inbox endpoints.
 * Strictly requires explicit user consent before calling /register or /inbox.
 * Restricts type="update" messages strictly to official Lenstwim/shiftplan GitHub Releases.
 */
class DeviceApiClient(
    private val context: Context,
    private val deviceStore: DeviceStore,
) {
    companion object {
        const val WORKER_BASE_URL = "https://shiftplan.az19602012.workers.dev"
        const val CHANNEL_NEWS_ID = "shiftplan_news"
        private const val NEWS_NOTIFICATION_ID = 77_301
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 12_000
        private const val MAX_RESPONSE_BYTES = 256 * 1024

        private val UUID_REGEX = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
            RegexOption.IGNORE_CASE,
        )

        fun isValidUuid(raw: String): Boolean = UUID_REGEX.matches(raw.trim())

        fun isAllowedUpdateMessageUrl(url: String): Boolean {
            if (url.isBlank()) return true
            val trimmed = url.trim()
            return UpdateTrust.isAllowedOfficialUrl(trimmed) &&
                trimmed.startsWith("https://github.com/${UpdateTrust.OFFICIAL_REPO}/releases/") &&
                !trimmed.contains("..")
        }
    }

    suspend fun registerIfConsented(deviceName: String = ""): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("manufacturer", Build.MANUFACTURER.orEmpty().take(64))
                put("model", Build.MODEL.orEmpty().take(80))
                put("android_version", Build.VERSION.RELEASE.orEmpty().take(24))
                put("app_version", BuildConfig.VERSION_NAME.take(32))
                if (deviceName.isNotBlank()) {
                    put("device_name", deviceName.trim().take(64))
                }
            }.toString()

            val (code, body) = executeRequest(
                method = "POST",
                path = "/register",
                bearerToken = null,
                jsonBody = payload,
            )
            if (code !in 200..299) {
                error("Registration failed (HTTP $code)")
            }
            val obj = JSONObject(body)
            val uuid = obj.getString("uuid")
            val token = obj.getString("token")
            deviceStore.saveCredentials(uuid, token)
            uuid
        }
    }

    suspend fun syncInbox(langTag: String = Locale.getDefault().language): Result<List<InboxMessage>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val state = deviceStore.getState()
                if (!state.consentGranted) return@runCatching emptyList()
                val token = deviceStore.getDecryptedToken() ?: return@runCatching emptyList()
                val safeLang = langTag.lowercase(Locale.ROOT).take(2).takeIf {
                    it in setOf("uk", "ru", "en", "cs", "pl")
                } ?: "uk"

                val (code, body) = executeRequest(
                    method = "GET",
                    path = "/inbox?lang=$safeLang",
                    bearerToken = token,
                )
                if (code == 401) {
                    deviceStore.clearDeviceData(keepDeclined = true)
                    return@runCatching emptyList()
                }
                if (code !in 200..299) {
                    error("Inbox check failed (HTTP $code)")
                }

                val root = JSONObject(body)
                val arr = root.optJSONArray("messages")
                val parsed = mutableListOf<InboxMessage>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val type = o.optString("type", "news")
                        val url = o.optString("url", "")
                        // Defense in depth: never surface untrusted update links in the app
                        if (type == "update" && !isAllowedUpdateMessageUrl(url)) continue
                        parsed += InboxMessage(
                            id = o.optString("id"),
                            type = type,
                            title = o.optString("title"),
                            body = o.optString("body"),
                            url = url,
                            versionCode = if (o.isNull("version_code")) null else o.optInt("version_code"),
                            important = o.optBoolean("important", false),
                            sendAtMillis = o.optLong("send_at", 0L),
                            expiresAtMillis = if (o.isNull("expires_at")) null else o.optLong("expires_at"),
                            read = o.optBoolean("read", false),
                        )
                    }
                }

                val newlyArrived = parsed.filter { !it.read && it.id !in state.notifiedMessageIds }
                deviceStore.update { cur ->
                    cur.copy(
                        lastInboxCheckMillis = System.currentTimeMillis(),
                        messages = parsed,
                        notifiedMessageIds = cur.notifiedMessageIds + newlyArrived.map { it.id },
                    )
                }

                if (newlyArrived.isNotEmpty()) {
                    maybeNotifyNewMessages(newlyArrived)
                }
                parsed
            }
        }

    suspend fun markRead(messageId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(isValidUuid(messageId)) { "Invalid message id" }
            val safeId = messageId.trim()
            val token = deviceStore.getDecryptedToken() ?: return@runCatching
            deviceStore.update { cur ->
                cur.copy(messages = cur.messages.map { if (it.id == safeId) it.copy(read = true) else it })
            }
            executeRequest(
                method = "POST",
                path = "/inbox/$safeId/read",
                bearerToken = token,
                jsonBody = "{}",
            )
            Unit
        }
    }

    suspend fun deleteMyData(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val token = deviceStore.getDecryptedToken()
            if (!token.isNullOrBlank()) {
                val (code, _) = executeRequest(
                    method = "DELETE",
                    path = "/me",
                    bearerToken = token,
                )
                if (code !in 200..299 && code != 401) {
                    error("Delete failed (HTTP $code)")
                }
            }
            deviceStore.clearDeviceData(keepDeclined = true)
        }
    }

    private fun executeRequest(
        method: String,
        path: String,
        bearerToken: String?,
        jsonBody: String? = null,
    ): Pair<Int, String> {
        val url = URL("$WORKER_BASE_URL$path")
        require(url.protocol == "https") { "HTTPS required" }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-App-Version", BuildConfig.VERSION_NAME)
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (jsonBody != null) {
                BufferedOutputStream(conn.outputStream).use { os ->
                    os.write(jsonBody.toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input ->
                val buf = ByteArray(4096)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_RESPONSE_BYTES) error("Response too large")
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun maybeNotifyNewMessages(messages: List<InboxMessage>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_NEWS_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_NEWS_ID,
                    context.getString(R.string.news_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
        val top = messages.firstOrNull { it.important } ?: messages.first()
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            NEWS_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_NEWS_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(top.title.ifBlank { context.getString(R.string.news_section_title) })
            .setContentText(top.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(top.body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        manager.notify(NEWS_NOTIFICATION_ID, notif)
    }
}
