package com.jg.childmomentsnap.apps.di

import com.jg.childmomentsnap.core.common.provider.ApiKeyProvider
import javax.inject.Inject

// 이전 모듈이 참조하는 인터페이스다. 앱에는 AI·Vision 제공업체 키를 넣지 않는다.
class ApiKeyProviderImpl @Inject constructor() : ApiKeyProvider {
    override fun getVisionApiKey(): String = ""
    override fun getGeminiApiKey(): String = ""
}
