package com.jg.childmomentsnap.core.network.api

import com.jg.childmomentsnap.core.common.result.HttpStatusException
import retrofit2.HttpException

/** 다른 계층이 Retrofit을 몰라도 되도록 HTTP 오류를 [HttpStatusException]으로 바꾼다. */
suspend fun <T> withHttpStatus(block: suspend () -> T): T =
    try {
        block()
    } catch (e: HttpException) {
        throw HttpStatusException(e.code())
    }
