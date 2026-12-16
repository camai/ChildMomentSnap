package com.jg.childmomentsnap.core.data.journal

import android.content.Context
import android.util.Base64
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.data.cloud.MomentsCloud
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.cloud.optional
import com.jg.childmomentsnap.core.data.photo.ShareableJpeg
import com.jg.childmomentsnap.core.model.DraftStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.cancellation.CancellationException

class GeneratedDraft(
    val text: String,
    val requestId: String,
    val status: DraftStatus,
    internal val deliveryId: String,
    internal val consentGeneration: Long = 0L
)

@Singleton
class DraftService @Inject internal constructor(
    @ApplicationContext context: Context,
    private val cloud: MomentsCloud,
    private val jpeg: ShareableJpeg
) {
    private val preferences = context.getSharedPreferences("draft-choices", Context.MODE_PRIVATE)
    private val consentLock = Any()

    private fun generation(user: String) = preferences.getLong("generation:$user", 0L)
    private fun blocked(user: String) = pending(user) || preferences.getBoolean("revoked:$user", false)

    private fun verifyConsent(user: String, expected: Long) {
        if (generation(user) != expected || blocked(user)) throw ServiceError("CONSENT_REQUIRED")
    }

    private fun status(json: JSONObject, user: String): DraftStatus = DraftStatus(
        enabled = json.getBoolean("enabled"),
        consented = json.getBoolean("consented") && !blocked(user),
        policyVersion = json.optional("policyVersion"),
        notice = json.optional("notice"),
        remaining = json.getInt("remaining"),
        resetAt = json.optional("resetAt"),
        pendingRevocation = pending(user),
        monthlyLimit = json.optInt("monthlyLimit").takeIf { it > 0 }
    )

    fun pending(user: String) = preferences.getBoolean(user, false)

    suspend fun status(user: String): DraftStatus {
        val result = cloud.draft(user, JSONObject().put("action", "status"))
        return status(result, user)
    }

    suspend fun revoke(user: String) = withContext(Dispatchers.IO) {
        // 네트워크를 쓸 수 없어도 이 기기에서는 전송을 즉시 중단한다.
        val revoked = synchronized(consentLock) {
            val next = generation(user) + 1
            check(preferences.edit().putBoolean(user, true)
                .putBoolean("revoked:$user", true).putLong("generation:$user", next).commit())
            next
        }
        cloud.draft(user, JSONObject().put("action", "revoke"))
        synchronized(consentLock) {
            if (revoked == generation(user)) check(preferences.edit().remove(user).commit())
        }
        Unit
    }

    suspend fun generate(
        user: String,
        displayed: DraftStatus,
        confirmed: Boolean,
        agree: Boolean,
        source: String,
        text: String,
        requestId: String
    ): GeneratedDraft = withContext(Dispatchers.IO) {
        require(source.isNotBlank() && text.isNotBlank() && text.length <= 2000 && confirmed)
        if (!displayed.enabled || displayed.notice.isNullOrBlank() || displayed.policyVersion.isNullOrBlank()) {
            throw ServiceError("UNAVAILABLE")
        }
        if (displayed.remaining <= 0) throw ServiceError("LIMIT_REACHED")
        val consentGeneration = generation(user)
        if (!agree && (!displayed.consented || blocked(user))) {
            throw ServiceError("CONSENT_REQUIRED")
        }
        val action = if (agree) "consent" else "status"
        val gate = JSONObject().put("action", action)
        if (agree) gate.put("policyVersion", displayed.policyVersion)
        val reply = cloud.draft(user, gate)
        if (agree && reply.optBoolean("enabled") && reply.optBoolean("consented") &&
            reply.optional("policyVersion") == displayed.policyVersion
        ) synchronized(consentLock) {
            if (generation(user) != consentGeneration) throw ServiceError("CONSENT_REQUIRED")
            check(preferences.edit().remove(user).remove("revoked:$user").commit())
        }
        val fresh = status(reply, user)
        if (!fresh.enabled || !fresh.consented || fresh.policyVersion != displayed.policyVersion) {
            throw ServiceError("CONSENT_REQUIRED")
        }
        if (fresh.remaining <= 0) throw ServiceError("LIMIT_REACHED")
        val remote = if (source.startsWith("family:")) cloud.photo(user, source.removePrefix("family:")) else null
        val bytes = jpeg.encode(source, forAi = true, remote = remote)
        currentCoroutineContext().ensureActive()
        verifyConsent(user, consentGeneration)
        val input = JSONObject().put("action", "generate").put("policyVersion", displayed.policyVersion)
            .put("confirmed", true).put("requestId", requestId)
            .put("transcript", text.trim()).put("photoBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
        try {
            verifyConsent(user, consentGeneration)
            val result = cloud.draft(user, input)
            verifyConsent(user, consentGeneration)
            check(result.getString("requestId") == requestId)
            val draft = result.getString("draft")
            if (draft.isBlank()) throw ServiceError("GENERATION_FAILED")
            val delivery = java.util.UUID.fromString(result.getString("deliveryId")).toString()
            val status = status(result, user)
            check(status.policyVersion == displayed.policyVersion && status.consented)
            GeneratedDraft(draft, requestId, status, delivery, consentGeneration)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                withTimeoutOrNull(3_000) {
                    safeRunCatching {
                        cloud.draft(user, JSONObject().put("action", "cancel").put("requestId", requestId))
                    }
                }
            }
            throw e
        }
    }

    /** 앱의 검토 화면에 복사한 뒤 호출한다. 응답이 끊겨도 사진과 원문을 다시 보내지 않는다. */
    suspend fun acknowledge(user: String, result: GeneratedDraft): DraftStatus {
        val payload = JSONObject().put("action", "ack").put("requestId", result.requestId)
            .put("deliveryId", result.deliveryId).put("policyVersion", result.status.policyVersion)
        repeat(2) { index ->
            currentCoroutineContext().ensureActive()
            verifyConsent(user, result.consentGeneration)
            try {
                val reply = cloud.draft(user, payload)
                verifyConsent(user, result.consentGeneration)
                check(reply.getString("requestId") == result.requestId)
                return status(reply, user)
            } catch (error: ServiceError) {
                if (index > 0 || (error.code != "offline" && error.status < 500)) throw error
            }
        }
        throw ServiceError("offline")
    }

    suspend fun report(user: String, request: String, reason: String) {
        require(reason in setOf("inaccurate", "inappropriate", "privacy", "other"))
        cloud.draft(user, JSONObject().put("action", "report").put("requestId", request).put("reason", reason))
    }
}
