package com.jg.childmomentsnap.core.data.journal

import android.content.Context
import com.jg.childmomentsnap.core.data.cloud.ServiceSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 이 기기에서 확인한 삭제 요청만 추적한다. 전송을 재시도하지 않고 서버의 접수 여부만 확인한다. */
internal class AccountDeletionQueue @Inject constructor(
    @ApplicationContext context: Context,
    settings: ServiceSettings
) {
    private val service = MessageDigest.getInstance("SHA-256").digest(settings.url.toByteArray()).toHexString()
    private val prefs = context.getSharedPreferences("delete-$service", Context.MODE_PRIVATE)
    private val choices = context.getSharedPreferences("draft-choices", Context.MODE_PRIVATE)

    internal class Ticket(
        val owner: String, val token: String, val time: Long, val received: Boolean, val reauthenticated: Boolean = false
    )

    suspend fun begin(owner: String): Ticket = withContext(Dispatchers.IO) {
        val token = ByteArray(32).also { SecureRandom().nextBytes(it) }.toHexString()
        val now = System.currentTimeMillis()
        check(prefs.edit().putString(token, "$owner:$now:false:false").commit())
        Ticket(owner, token, now, false)
    }

    suspend fun pending(): List<Ticket> = withContext(Dispatchers.IO) {
        prefs.all.map { (key, value) ->
            val fields = (value as String).split(":")
            Ticket(fields[0], key, fields[1].toLong(), fields[2].toBooleanStrict(), fields.getOrNull(3) == "true")
        }
    }

    suspend fun received(ticket: Ticket) = withContext(Dispatchers.IO) {
        check(prefs.edit().putString(ticket.token, "${ticket.owner}:${ticket.time}:true:false").commit())
    }

    suspend fun validatedLogin(owner: String) = withContext(Dispatchers.IO) {
        // 최초의 요청에 사용한 세션만 격리한다. 새 로그인은 서버의 계정 검사를 다시 통과했다.
        pending().filter { it.owner == owner && !it.received }.forEach {
            check(prefs.edit().putString(it.token, "$owner:${it.time}:false:true").commit())
        }
    }

    suspend fun forget(ticket: Ticket, erased: Boolean = false) = withContext(Dispatchers.IO) {
        val user = ticket.owner
        if (erased) {
            check(choices.edit().remove(user).remove("revoked:$user").remove("generation:$user").commit())
        }
        check(prefs.edit().remove(ticket.token).commit())
    }
}
