package com.ccssh.android.core

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class AuthStatusDto(
    val initialized: Boolean,
    val unlocked: Boolean,
    val autoUnlockEnabled: Boolean,
    val authenticated: Boolean,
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

class CoreClient(baseUrl: String) {
    val baseUrl: String = baseUrl.trimEnd('/')
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                cookieStore[url.host] = cookies.toMutableList()
                // Sync HttpOnly session cookie into Android WebView so embedded xterm.js terminal is authenticated.
                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cookies.forEach { c -> cm.setCookie(this@CoreClient.baseUrl, c.toString()) }
                    cm.flush()
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                return cookieStore[url.host] ?: emptyList()
            }
        })
        .build()

    private suspend fun callJson(method: String, path: String, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val reqBuilder = Request.Builder().url("$baseUrl$path")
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

    suspend fun authStatus(): AuthStatusDto {
        val j = callJson("GET", "/api/auth/status")
        return AuthStatusDto(
            initialized = j.optBoolean("initialized"),
            unlocked = j.optBoolean("unlocked"),
            autoUnlockEnabled = j.optBoolean("auto_unlock_enabled"),
            authenticated = j.optBoolean("authenticated"),
            version = j.optString("version", "dev"),
        )
    }

    suspend fun setup(password: String) {
        callJson("POST", "/api/auth/setup", JSONObject().put("password", password))
    }

    suspend fun login(password: String) {
        callJson("POST", "/api/auth/login", JSONObject().put("password", password))
    }

    suspend fun lock() {
        callJson("POST", "/api/auth/lock")
    }

    suspend fun setAutoUnlock(enable: Boolean): Boolean {
        val j = callJson("POST", "/api/auth/auto-unlock", JSONObject().put("enable", enable))
        return j.optBoolean("auto_unlock_enabled")
    }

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
            .put("keep_alive_sec", 30)
        if (id.isNullOrBlank()) {
            callJson("POST", "/api/hosts", body)
        } else {
            callJson("PUT", "/api/hosts/$id", body)
        }
    }

    suspend fun deleteHost(id: String) {
        callJson("DELETE", "/api/hosts/$id")
    }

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

    suspend fun createToken(name: String): String {
        val body = JSONObject()
            .put("name", name)
            .put("allowed_aliases", JSONArray())
            .put("allowed_tags", JSONArray())
            .put("allowed_tools", JSONArray())
            .put("expires_in_days", 0)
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
