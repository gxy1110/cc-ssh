package com.ccssh.android.core

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

data class UserInfoDto(
    val id: String,
    val username: String,
    val role: String,
    val createdAt: Long = 0,
    val hostCount: Int = 0,
    val tokenCount: Int = 0,
) {
    val isAdmin: Boolean get() = role == "admin"
}

data class AuthStatusDto(
    val initialized: Boolean,
    val unlocked: Boolean,
    val autoUnlockEnabled: Boolean,
    val multiUser: Boolean,
    val authenticated: Boolean,
    val user: UserInfoDto?,
    val version: String,
)

data class HostDto(
    val id: String,
    val alias: String,
    val group: String,
    val tags: List<String>,
    val description: String,
    val aiEnabled: Boolean,
    val address: String,
    val port: Int,
    val username: String,
    val authType: String,
    val hasPassword: Boolean,
    val hasPrivateKey: Boolean,
    val advanced: HostOptions,
)

data class HostOptions(
    val jump: String = "",
    val proxy: String = "",
    val proxyAddr: String = "",
    val proxyUser: String = "",
    val keepAlive: Int = 30,
    val proxyPassword: String = "",
    val passphrase: String = "",
)

data class SessionDto(
    val id: String,
    val hostId: String,
    val hostAlias: String,
    val ownerType: String,
    val ownerName: String,
    val takenOverBy: String,
    val closed: Boolean,
)

data class SnippetDto(
    val id: String,
    val name: String,
    val group: String,
    val command: String,
    val description: String,
)

data class ExecResultDto(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val truncated: Boolean,
    val durationMs: Long,
)

data class TokenDto(
    val id: String,
    val name: String,
    val tokenPrefix: String,
    val allowedAliases: List<String>,
    val allowedTags: List<String>,
    val allowedTools: List<String>,
    val revoked: Boolean,
    val lastUsedAt: Long,
)

data class AuditDto(
    val id: Long,
    val timestamp: Long,
    val actorType: String,
    val actorName: String,
    val hostAlias: String,
    val action: String,
    val detail: String,
    val status: String,
    val durationMs: Long,
)

data class DiskMetricDto(
    val filesystem: String,
    val mount: String,
    val totalKb: Long,
    val usedKb: Long,
    val availKb: Long,
    val percent: Double,
)

data class NetMetricDto(
    val iface: String,
    val rxBytes: Long,
    val txBytes: Long,
    val rxBps: Double,
    val txBps: Double,
)

data class ProcessMetricDto(
    val pid: String,
    val user: String,
    val cpu: String,
    val mem: String,
    val command: String,
)

data class ServerMetricsDto(
    val hostAlias: String,
    val os: String,
    val kernel: String,
    val arch: String,
    val uptimeSec: Double,
    val load1: Double,
    val load5: Double,
    val load15: Double,
    val cpuPercent: Double,
    val cpuCores: Int,
    val memTotalKb: Long,
    val memUsedKb: Long,
    val memPercent: Double,
    val swapTotalKb: Long,
    val swapUsedKb: Long,
    val disks: List<DiskMetricDto>,
    val netRxBps: Double,
    val netTxBps: Double,
    val netInterfaces: List<NetMetricDto>,
    val topProcesses: List<ProcessMetricDto>,
    val collectedAt: Long,
    val latencyMs: Long = 0,
)

data class SftpEntryDto(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val isSymlink: Boolean,
    val size: Long,
    val mode: String,
    val permOctal: String,
    val modTime: Long,
)

data class SftpListDto(
    val path: String,
    val entries: List<SftpEntryDto>,
)

data class SftpReadDto(
    val path: String,
    val content: String,
    val totalSize: Long,
    val truncated: Boolean,
)

class CoreClient(
    baseUrl: String,
    startupCookie: String = "",
    private val remoteSession: AndroidKeyStoreBridge? = null,
) {
    val baseUrl: String = baseUrl.trimEnd('/')
    private val origin = this.baseUrl.toHttpUrl()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    @Volatile private var session: Cookie? = Cookie.parse(origin, startupCookie)

    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val c = cookies.firstOrNull { it.name == "cc_ssh_session" } ?: return
            session = c.takeIf { it.value.isNotEmpty() && it.matches(origin) }
            if (remoteSession != null) {
                try {
                    if (session == null) remoteSession.deleteKey()
                    else remoteSession.writeKey(c.toString().toByteArray())
                } catch (_: Exception) { remoteSession.deleteKey() }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            listOfNotNull(session?.takeIf { it.matches(url) && it.expiresAt > System.currentTimeMillis() })
    }

    private val dispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 24
    }

    // No password is persisted. A remote cookie is bound to the exact configured origin.
    private val client = OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .cookieJar(cookieJar)
        .build()

    // Dedicated client with shorter timeouts so slow/offline telemetry probes fail fast.
    private val probeClient = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun syncWebSession() = withContext(Dispatchers.Main) {
        val cookie = session ?: error("该会话已过期，请重新解锁")
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val ok = suspendCoroutine<Boolean> { result ->
            cm.setCookie(
                baseUrl,
                "cc_ssh_session=" + cookie.value + "; Path=/; HttpOnly; SameSite=Lax" +
                    (if (origin.isHttps) "; Secure" else ""),
            ) { accepted -> result.resume(accepted) }
        }
        check(ok) { "终端会话同步失败" }
    }

    suspend fun saveDownload(host: String, paths: List<String>, archive: Boolean, open: () -> java.io.OutputStream) =
        withContext(Dispatchers.IO) {
            require(paths.isNotEmpty() && host.isNotBlank() && host != "." && host != "..")
            val endpoint = origin.newBuilder().addPathSegment("api").addPathSegment("sftp").addPathSegment(host)
            val req = Request.Builder()
            if (archive) {
                val json = JSONObject().put("paths", JSONArray(paths)).toString()
                req.url(endpoint.addPathSegment("download-zip").build()).post(json.toRequestBody(jsonType))
            } else {
                req.url(endpoint.addPathSegment("download").addQueryParameter("path", paths.single()).build())
            }
            client.newCall(req.build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP " + response.code)
                val body = response.body ?: throw IOException("未收到文件")
                open().use { output -> body.byteStream().copyTo(output) }
            }
        }

    suspend fun connect(hostId: String): String =
        callJson("POST", "/api/sessions", JSONObject().put("host_id", hostId).put("cols", 48).put("rows", 24))
            .getJSONObject("session").getString("id")

    suspend fun testHost(id: String): String {
        val data = callJson("POST", "/api/hosts/$id/test")
        check(data.optBoolean("ok")) { data.optString("error", "连接失败") }
        return "在线 · " + data.optLong("latency_ms") + " ms"
    }

    suspend fun execHost(hostId: String, command: String, cwd: String = "", timeoutSec: Int = 30): ExecResultDto {
        val body = JSONObject()
            .put("command", command)
            .put("cwd", cwd)
            .put("timeout_sec", timeoutSec)
        val o = callJson("POST", "/api/hosts/$hostId/exec", body)
        return ExecResultDto(
            stdout = o.optString("stdout"),
            stderr = o.optString("stderr"),
            exitCode = o.optInt("exit_code", 0),
            truncated = o.optBoolean("truncated"),
            durationMs = o.optLong("duration_ms"),
        )
    }

    private suspend fun callJson(
        method: String,
        path: String,
        body: JSONObject? = null,
        httpClient: OkHttpClient = client,
    ): JSONObject = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder().url("$baseUrl$path")
        when (method) {
            "GET" -> reqBuilder.get()
            "DELETE" -> reqBuilder.delete()
            else -> reqBuilder.method(method, (body?.toString() ?: "{}").toRequestBody(jsonType))
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                throw IOException(msg?.ifBlank { null } ?: "HTTP ${resp.code}")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    private suspend fun callUrlJson(method: String, url: HttpUrl, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val reqBuilder = Request.Builder().url(url)
            when (method) {
                "GET" -> reqBuilder.get()
                "DELETE" -> reqBuilder.delete()
                else -> reqBuilder.method(method, (body?.toString() ?: "{}").toRequestBody(jsonType))
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                    throw IOException(msg?.ifBlank { null } ?: "HTTP ${resp.code}")
                }
                if (raw.isBlank()) JSONObject() else JSONObject(raw)
            }
        }

    // --- Auth & Users ---

    suspend fun authStatus(): AuthStatusDto {
        val j = callJson("GET", "/api/auth/status")
        val uObj = j.optJSONObject("user")
        val user = uObj?.let {
            UserInfoDto(
                id = it.optString("id"),
                username = it.optString("username"),
                role = it.optString("role", "user"),
            )
        }
        return AuthStatusDto(
            initialized = j.optBoolean("initialized"),
            unlocked = j.optBoolean("unlocked"),
            autoUnlockEnabled = j.optBoolean("auto_unlock_enabled"),
            multiUser = j.optBoolean("multi_user"),
            authenticated = j.optBoolean("authenticated"),
            user = user,
            version = j.optString("version", "dev"),
        )
    }

    suspend fun setup(password: String, username: String = "admin") {
        callJson("POST", "/api/auth/setup", JSONObject().put("username", username.ifBlank { "admin" }).put("password", password))
    }

    suspend fun login(password: String, username: String = "admin") {
        callJson("POST", "/api/auth/login", JSONObject().put("username", username.ifBlank { "admin" }).put("password", password))
    }

    suspend fun logout() {
        callJson("POST", "/api/auth/logout")
    }

    suspend fun lock() {
        callJson("POST", "/api/auth/lock")
    }

    suspend fun changePassword(oldPassword: String, newPassword: String) {
        callJson("POST", "/api/auth/change-password", JSONObject().put("old_password", oldPassword).put("new_password", newPassword))
    }

    suspend fun setAutoUnlock(enable: Boolean): Boolean {
        val j = callJson("POST", "/api/auth/auto-unlock", JSONObject().put("enable", enable))
        return j.optBoolean("auto_unlock_enabled")
    }

    suspend fun listUsers(): List<UserInfoDto> {
        val arr = callJson("GET", "/api/users").optJSONArray("users") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    UserInfoDto(
                        id = o.optString("id"),
                        username = o.optString("username"),
                        role = o.optString("role", "user"),
                        createdAt = o.optLong("created_at"),
                        hostCount = o.optInt("host_count"),
                        tokenCount = o.optInt("token_count"),
                    ),
                )
            }
        }
    }

    suspend fun createUser(username: String, password: String, role: String = "user") {
        callJson("POST", "/api/users", JSONObject().put("username", username).put("password", password).put("role", role))
    }

    suspend fun deleteUser(id: String) {
        callJson("DELETE", "/api/users/$id")
    }

    suspend fun resetUserPassword(id: String, password: String) {
        callJson("POST", "/api/users/$id/reset-password", JSONObject().put("password", password))
    }

    // --- Hosts ---

    suspend fun listHosts(): List<HostDto> {
        val arr = callJson("GET", "/api/hosts").optJSONArray("hosts") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    HostDto(
                        id = o.optString("id"),
                        alias = o.optString("alias"),
                        group = o.optString("group", "Default"),
                        tags = o.optJSONArray("tags").toStringList(),
                        description = o.optString("description"),
                        aiEnabled = o.optBoolean("ai_enabled"),
                        address = o.optString("address"),
                        port = o.optInt("port", 22),
                        username = o.optString("username"),
                        authType = o.optString("auth_type", "password"),
                        hasPassword = o.optBoolean("has_password"),
                        hasPrivateKey = o.optBoolean("has_private_key"),
                        advanced = HostOptions(
                            o.optString("jump_host_id"),
                            o.optString("proxy_type"),
                            o.optString("proxy_addr"),
                            o.optString("proxy_user"),
                            o.optInt("keep_alive_sec", 30),
                        ),
                    ),
                )
            }
        }
    }

    suspend fun saveHost(
        id: String?,
        alias: String,
        group: String,
        tags: List<String>,
        description: String,
        aiEnabled: Boolean,
        address: String,
        port: Int,
        username: String,
        authType: String,
        password: String,
        privateKey: String,
        options: HostOptions,
    ) {
        val body = JSONObject()
            .put("alias", alias)
            .put("group", group.ifBlank { "Default" })
            .put("tags", JSONArray(tags))
            .put("description", description)
            .put("ai_enabled", aiEnabled)
            .put("address", address)
            .put("port", port)
            .put("username", username)
            .put("auth_type", authType)
            .put("password", password)
            .put("update_password", id.isNullOrBlank() || password.isNotEmpty())
            .put("private_key", privateKey)
            .put("update_private_key", id.isNullOrBlank() || privateKey.isNotEmpty())
            .put("keep_alive_sec", options.keepAlive)
            .put("jump_host_id", options.jump)
            .put("proxy_type", options.proxy)
            .put("proxy_addr", options.proxyAddr)
            .put("proxy_user", options.proxyUser)
            .put("proxy_pass", options.proxyPassword)
            .put("update_proxy_pass", options.proxyPassword.isNotEmpty())
            .put("passphrase", options.passphrase)
            .put("update_passphrase", options.passphrase.isNotEmpty())
        if (id.isNullOrBlank()) {
            callJson("POST", "/api/hosts", body)
        } else {
            callJson("PUT", "/api/hosts/$id", body)
        }
    }

    suspend fun deleteHost(id: String) {
        callJson("DELETE", "/api/hosts/$id")
    }

    // --- Snippets ---

    suspend fun listSnippets(): List<SnippetDto> {
        val arr = callJson("GET", "/api/snippets").optJSONArray("snippets") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    SnippetDto(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        group = o.optString("group", "Default"),
                        command = o.optString("command"),
                        description = o.optString("description"),
                    ),
                )
            }
        }
    }

    suspend fun saveSnippet(id: String?, name: String, group: String, command: String, description: String) {
        val body = JSONObject()
            .put("name", name)
            .put("group", group.ifBlank { "Default" })
            .put("command", command)
            .put("description", description)
        if (id.isNullOrBlank()) {
            callJson("POST", "/api/snippets", body)
        } else {
            callJson("PUT", "/api/snippets/$id", body)
        }
    }

    suspend fun deleteSnippet(id: String) {
        callJson("DELETE", "/api/snippets/$id")
    }

    // --- Monitor Telemetry (Fast Probe + WebSocket Stream) ---

    suspend fun monitorSnapshot(hostId: String): ServerMetricsDto {
        val start = System.currentTimeMillis()
        val o = callJson("GET", "/api/monitor/$hostId", httpClient = probeClient)
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        return parseMetrics(o, elapsed)
    }

    fun monitorStream(hostId: String, intervalMs: Int = 1500): Flow<Result<ServerMetricsDto>> = callbackFlow {
        val wsScheme = if (origin.isHttps) "wss" else "ws"
        val wsHttpUrl = origin.newBuilder()
            .addPathSegment("api").addPathSegment("ws").addPathSegment("monitor").addPathSegment(hostId)
            .addQueryParameter("interval_ms", intervalMs.coerceIn(1000, 10000).toString())
            .build()
        val urlStr = wsHttpUrl.toString().replaceFirst(Regex("^https?"), wsScheme)
        val req = Request.Builder().url(urlStr).build()
        var lastTick = System.currentTimeMillis()
        val ws = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val now = System.currentTimeMillis()
                    runCatching {
                        val o = JSONObject(text)
                        val err = o.optString("error")
                        if (err.isNotBlank()) error(err)
                        val lag = (now - lastTick).coerceAtMost(9999L)
                        lastTick = now
                        parseMetrics(o, if (lag in 1..900) lag else 0L)
                    }.also { res -> trySend(res) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    trySend(Result.failure(t))
                    close()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    close()
                }
            },
        )
        awaitClose { ws.close(1000, "screen closed") }
    }

    private fun parseMetrics(o: JSONObject, latencyMs: Long): ServerMetricsDto {
        val disks = buildList {
            val arr = o.optJSONArray("disks") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                add(
                    DiskMetricDto(
                        filesystem = d.optString("filesystem"),
                        mount = d.optString("mount"),
                        totalKb = d.optLong("total_kb"),
                        usedKb = d.optLong("used_kb"),
                        availKb = d.optLong("avail_kb"),
                        percent = d.optDouble("percent", 0.0),
                    ),
                )
            }
        }
        val nets = buildList {
            val arr = o.optJSONArray("net_interfaces") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val n = arr.getJSONObject(i)
                add(
                    NetMetricDto(
                        iface = n.optString("interface"),
                        rxBytes = n.optLong("rx_bytes"),
                        txBytes = n.optLong("tx_bytes"),
                        rxBps = n.optDouble("rx_bps", 0.0),
                        txBps = n.optDouble("tx_bps", 0.0),
                    ),
                )
            }
        }
        val procs = buildList {
            val arr = o.optJSONArray("top_processes") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                add(
                    ProcessMetricDto(
                        pid = p.optString("pid"),
                        user = p.optString("user"),
                        cpu = p.optString("cpu"),
                        mem = p.optString("mem"),
                        command = p.optString("command"),
                    ),
                )
            }
        }
        return ServerMetricsDto(
            hostAlias = o.optString("host_alias"),
            os = o.optString("os"),
            kernel = o.optString("kernel"),
            arch = o.optString("arch"),
            uptimeSec = o.optDouble("uptime_sec", 0.0),
            load1 = o.optDouble("load_1", 0.0),
            load5 = o.optDouble("load_5", 0.0),
            load15 = o.optDouble("load_15", 0.0),
            cpuPercent = o.optDouble("cpu_percent", 0.0),
            cpuCores = o.optInt("cpu_cores", 0),
            memTotalKb = o.optLong("mem_total_kb"),
            memUsedKb = o.optLong("mem_used_kb"),
            memPercent = o.optDouble("mem_percent", 0.0),
            swapTotalKb = o.optLong("swap_total_kb"),
            swapUsedKb = o.optLong("swap_used_kb"),
            disks = disks,
            netRxBps = o.optDouble("net_rx_bps", 0.0),
            netTxBps = o.optDouble("net_tx_bps", 0.0),
            netInterfaces = nets,
            topProcesses = procs,
            collectedAt = o.optLong("collected_at"),
            latencyMs = latencyMs,
        )
    }

    // --- Native SFTP ---

    suspend fun sftpList(hostId: String, dirPath: String = ""): SftpListDto {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("list")
            .addQueryParameter("path", dirPath)
            .build()
        val o = callUrlJson("GET", url)
        val arr = o.optJSONArray("entries") ?: JSONArray()
        val entries = buildList {
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                add(
                    SftpEntryDto(
                        name = e.optString("name"),
                        path = e.optString("path"),
                        isDir = e.optBoolean("is_dir"),
                        isSymlink = e.optBoolean("is_symlink"),
                        size = e.optLong("size"),
                        mode = e.optString("mode"),
                        permOctal = e.optString("perm_octal"),
                        modTime = e.optLong("mod_time"),
                    ),
                )
            }
        }
        return SftpListDto(path = o.optString("path"), entries = entries)
    }

    suspend fun sftpRead(hostId: String, filePath: String): SftpReadDto {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("read")
            .addQueryParameter("path", filePath)
            .build()
        val o = callUrlJson("GET", url)
        return SftpReadDto(
            path = o.optString("path"),
            content = o.optString("content"),
            totalSize = o.optLong("total_size"),
            truncated = o.optBoolean("truncated"),
        )
    }

    suspend fun sftpWrite(hostId: String, filePath: String, content: String, backup: Boolean) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("write")
            .build()
        callUrlJson("PUT", url, JSONObject().put("path", filePath).put("content", content).put("backup", backup))
    }

    suspend fun sftpMkdir(hostId: String, path: String) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("mkdir")
            .build()
        callUrlJson("POST", url, JSONObject().put("path", path))
    }

    suspend fun sftpRename(hostId: String, oldPath: String, newPath: String) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("rename")
            .build()
        callUrlJson("POST", url, JSONObject().put("old_path", oldPath).put("new_path", newPath))
    }

    suspend fun sftpChmod(hostId: String, path: String, mode: String) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("chmod")
            .build()
        callUrlJson("POST", url, JSONObject().put("path", path).put("mode", mode))
    }

    suspend fun sftpRemove(hostId: String, path: String) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("remove")
            .addQueryParameter("path", path)
            .build()
        callUrlJson("DELETE", url)
    }

    suspend fun sftpBatchRemove(hostId: String, paths: List<String>) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("batch-remove")
            .build()
        callUrlJson("POST", url, JSONObject().put("paths", JSONArray(paths)))
    }

    suspend fun sftpBatchChmod(hostId: String, paths: List<String>, mode: String) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("batch-chmod")
            .build()
        callUrlJson("POST", url, JSONObject().put("paths", JSONArray(paths)).put("mode", mode))
    }

    suspend fun sftpUpload(hostId: String, dirPath: String, files: List<Pair<String, ByteArray>>): Int =
        withContext(Dispatchers.IO) {
            val url = origin.newBuilder()
                .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("upload")
                .addQueryParameter("path", dirPath.ifBlank { "." })
                .build()
            val multi = MultipartBody.Builder().setType(MultipartBody.FORM)
            val octet = "application/octet-stream".toMediaType()
            files.forEach { (name, bytes) ->
                multi.addFormDataPart("files", name, bytes.toRequestBody(octet))
            }
            val req = Request.Builder().url(url).post(multi.build()).build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                    throw IOException(msg?.ifBlank { null } ?: "HTTP ${resp.code}")
                }
                JSONObject(raw).optInt("uploaded", files.size)
            }
        }

    suspend fun sftpPreviewBytes(hostId: String, filePath: String): ByteArray = withContext(Dispatchers.IO) {
        val url = origin.newBuilder()
            .addPathSegment("api").addPathSegment("sftp").addPathSegment(hostId).addPathSegment("preview")
            .addQueryParameter("path", filePath)
            .build()
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body?.bytes() ?: throw IOException("空响应")
        }
    }

    // --- Sessions, Tokens, Audit & Backup ---

    suspend fun listSessions(): List<SessionDto> {
        val arr = callJson("GET", "/api/sessions").optJSONArray("sessions") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    SessionDto(
                        id = o.optString("id"),
                        hostId = o.optString("host_id"),
                        hostAlias = o.optString("host_alias"),
                        ownerType = o.optString("owner_type"),
                        ownerName = o.optString("owner_name"),
                        takenOverBy = o.optString("taken_over_by"),
                        closed = o.optBoolean("closed"),
                    ),
                )
            }
        }
    }

    suspend fun listTokens(): List<TokenDto> {
        val arr = callJson("GET", "/api/mcp/tokens").optJSONArray("tokens") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    TokenDto(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        tokenPrefix = o.optString("token_prefix"),
                        allowedAliases = o.optJSONArray("allowed_aliases").toStringList(),
                        allowedTags = o.optJSONArray("allowed_tags").toStringList(),
                        allowedTools = o.optJSONArray("allowed_tools").toStringList(),
                        revoked = o.optBoolean("revoked"),
                        lastUsedAt = o.optLong("last_used_at"),
                    ),
                )
            }
        }
    }

    suspend fun createToken(name: String, aliases: String, tags: String, tools: String, days: Int): String {
        fun items(value: String) = JSONArray(value.split(",", "，").map { it.trim() }.filter { it.isNotBlank() })
        val body = JSONObject()
            .put("name", name)
            .put("allowed_aliases", items(aliases))
            .put("allowed_tags", items(tags))
            .put("allowed_tools", items(tools))
            .put("expires_in_days", days)
        return callJson("POST", "/api/mcp/tokens", body).optString("raw_token")
    }

    suspend fun revokeToken(id: String) {
        callJson("POST", "/api/mcp/tokens/$id/revoke")
    }

    suspend fun deleteToken(id: String) {
        callJson("DELETE", "/api/mcp/tokens/$id")
    }

    suspend fun listAudit(limit: Int = 50): List<AuditDto> {
        val arr = callJson("GET", "/api/audit?limit=$limit").optJSONArray("items") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    AuditDto(
                        id = o.optLong("id"),
                        timestamp = o.optLong("timestamp"),
                        actorType = o.optString("actor_type"),
                        actorName = o.optString("actor_name"),
                        hostAlias = o.optString("host_alias"),
                        action = o.optString("action"),
                        detail = o.optString("detail"),
                        status = o.optString("status"),
                        durationMs = o.optLong("duration_ms"),
                    ),
                )
            }
        }
    }

    suspend fun exportBackup(password: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$baseUrl/api/backup/export")
            .post(JSONObject().put("password", password).toString().toRequestBody(jsonType))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException(runCatching { JSONObject(raw).optString("error") }.getOrNull() ?: "HTTP ${resp.code}")
            }
            raw
        }
    }

    suspend fun importBackup(bundleJson: String, password: String, mode: String = "merge"): Pair<Int, Int> {
        val body = JSONObject()
            .put("password", password)
            .put("mode", mode)
            .put("bundle", JSONObject(bundleJson))
        val res = callJson("POST", "/api/backup/import", body)
        return res.optInt("hosts_imported") to res.optInt("snippets_imported")
    }

    suspend fun takeoverSession(id: String) {
        callJson("POST", "/api/sessions/$id/takeover")
    }

    suspend fun closeSession(id: String) {
        callJson("DELETE", "/api/sessions/$id")
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) add(optString(i))
        }
    }
}
