package com.jg.childmomentsnap.core.data.cloud

import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.model.FamilyState
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

class ServiceSettings(val url: String, val publicKey: String, debug: Boolean) {
    val enabled: Boolean = url.toHttpUrlOrNull()?.let { endpoint ->
        endpoint.username.isBlank() && endpoint.password.isBlank() && endpoint.encodedPath == "/" &&
            endpoint.query == null && endpoint.fragment == null &&
            (endpoint.isHttps || (debug && endpoint.host in listOf("127.0.0.1", "10.0.2.2", "localhost"))) &&
            publicKey.matches(Regex("sb_publishable_[a-zA-Z0-9_-]+"))
    } == true
}

class ServiceError(val code: String, val status: Int = 0) : IOException("Moments request failed")

/** 인증 토큰은 지정한 서비스에만 보낸다. 요청·응답 로깅, 디스크 캐시, 리다이렉트, 자동 재시도 없음. */
@Singleton
internal class MomentsCloud internal constructor(
    val settings: ServiceSettings,
    private val vault: SessionVault,
    private val client: OkHttpClient
) {
    @Inject constructor(settings: ServiceSettings, vault: DeviceVault) : this(
        settings, vault, OkHttpClient.Builder()
            .callTimeout(40, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    )

    private val auth = Mutex()
    suspend fun currentUser(): String? = withContext(Dispatchers.IO) { auth.withLock { vault.read()?.userId } }

    // 복원할 때 가족 정보나 사진을 노출하지 않고 마지막으로 확인한 쓰기 제한만 적용한다.
    suspend fun offlineAccount(): FamilyState = withContext(Dispatchers.IO) {
        auth.withLock {
            val session = vault.read()
            FamilyState(configured = settings.enabled, userId = session?.userId,
                role = if (session?.readOnly == true) "viewer" else null)
        }
    }

    suspend fun rememberAccess(state: FamilyState) = withContext(Dispatchers.IO) {
        auth.withLock {
            val session = vault.read()?.takeIf { it.userId == state.userId } ?: throw ServiceError("signed_out")
            val readOnly = !state.canWrite
            if (session.readOnly != readOnly) vault.store(session.withReadOnly(readOnly))
        }
    }

    suspend fun login(email: String, password: String, create: Boolean) = withContext(Dispatchers.IO) {
        require(settings.enabled && email.isNotBlank() && password.isNotBlank())
        auth.withLock {
            val path = if (create) "signup" else "token?grant_type=password"
            val payload = JSONObject().put("email", email.trim()).put("password", password)
            val result = JSONObject(post("auth/v1/$path", payload, null))
            if (!result.has("access_token")) throw ServiceError("verify_email")
            val session = Session.parse(result)
            // 삭제가 접수된 계정은 Auth 정리가 끝나기 전에도 오프라인으로 복귀하면 안 된다.
            val status = JSONObject(post("rest/v1/rpc/family_state", JSONObject(), session.access))
            val family = parseFamily(status)
            check(family.userId == session.userId)
            vault.store(session.withReadOnly(!family.canWrite))
            family
        }
    }

    suspend fun logout(remote: Boolean = true) = withContext(Dispatchers.IO) {
        val old = auth.withLock { vault.read().also { vault.store(null) } }
        if (remote && old != null) {
            safeRunCatching { post("auth/v1/logout?scope=local", JSONObject(), old.access) }
        }
        Unit
    }

    private suspend fun access(userId: String): String = withContext(Dispatchers.IO) {
        auth.withLock {
            val session = vault.read()?.takeIf { it.userId == userId } ?: throw ServiceError("signed_out")
            if (session.expires > System.currentTimeMillis() / 1000 + 60) return@withLock session.access
            try {
                val body = JSONObject().put("refresh_token", session.refresh)
                val fresh = Session.parse(JSONObject(post("auth/v1/token?grant_type=refresh_token", body, null)))
                check(fresh.userId == userId)
                vault.store(fresh.withReadOnly(session.readOnly))
                fresh.access
            } catch (e: ServiceError) {
                if (e.status == 400 || e.status == 401) {
                    vault.store(null)
                    throw ServiceError("signed_out", 401)
                }
                throw e
            }
        }
    }

    suspend fun rpc(userId: String, name: String, params: JSONObject = JSONObject()): String {
        require(name.matches(Regex("family_[a-z_]+")))
        return post("rest/v1/rpc/$name", params, access(userId))
    }

    suspend fun deletionReceived(receipt: String): Boolean = JSONObject(
        post("rest/v1/rpc/family_deletion_received", JSONObject().put("p_receipt", receipt), null)
    ).getBoolean("received")

    suspend fun draft(userId: String, params: JSONObject): JSONObject =
        JSONObject(post("functions/v1/diary-draft", params, access(userId)))

    suspend fun upload(userId: String, path: String, jpeg: ByteArray) {
        require(path.matches(PHOTO))
        val payload = jpeg.toRequestBody("image/jpeg".toMediaType())
        val req = request("storage/v1/object/family-photos/$path", access(userId))
            .post(payload).header("x-upsert", "false").build()
        try {
            execute(req)
        } catch (e: ServiceError) {
            // 재시도라면 같은 사용자·일기·요청 UUID로 올린 객체만 재사용한다.
            if (e.status != 409 && e.code != "Duplicate") throw e
        }
    }

    suspend fun photo(userId: String, path: String): ByteArray {
        require(path.matches(PHOTO))
        return execute(request("storage/v1/object/authenticated/family-photos/$path", access(userId)).get().build())
    }

    private suspend fun post(path: String, data: JSONObject, token: String?): String {
        val body: RequestBody = data.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        return execute(request(path, token).post(body).build()).toString(Charsets.UTF_8)
    }

    private fun request(path: String, token: String?): Request.Builder {
        if (!settings.enabled) throw ServiceError("unconfigured")
        return Request.Builder().url("${settings.url}/$path")
            .header("apikey", settings.publicKey)
            .header("Cache-Control", "no-store")
            .apply { if (token != null) header("Authorization", "Bearer $token") }
    }

    private suspend fun execute(request: Request): ByteArray = suspendCancellableCoroutine { next ->
        val call = client.newCall(request)
        next.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                next.resumeWithException(ServiceError("offline"))
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    response.use {
                        if (it.isSuccessful) {
                            it.body.bytes()
                        } else {
                            val error = safeRunCatching { JSONObject(it.body.string()) }.getOrNull()
                            val code = listOf("message", "error", "error_code").firstNotNullOfOrNull { field ->
                                error?.optString(field)?.takeIf { key -> key.matches(Regex("[a-zA-Z_]{1,60}")) }
                            } ?: "http_error"
                            throw ServiceError(code, it.code)
                        }
                    }
                } catch (e: Exception) {
                    next.resumeWithException(e as? ServiceError ?: ServiceError("offline"))
                    return
                }
                next.resume(bytes)
            }
        })
    }

    private companion object {
        val PHOTO = Regex("([a-f0-9-]{36}/){4}(photo|thumb)\\.jpg")
    }
}
