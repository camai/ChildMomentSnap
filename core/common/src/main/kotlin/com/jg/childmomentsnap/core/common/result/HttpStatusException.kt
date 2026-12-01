package com.jg.childmomentsnap.core.common.result

/**
 * HTTP 오류 응답의 상태 코드만 계층 밖으로 전달한다.
 * 원본 예외에는 키가 든 URL과 응답 원문이 남아 있어 cause로도 담지 않는다.
 */
class HttpStatusException(val code: Int) : Exception("HTTP request failed")
