package com.jg.childmomentsnap.core.domain.usecase

import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.repository.DiaryRepository
import javax.inject.Inject

interface UpdateDiaryContentUseCase {
    suspend operator fun invoke(id: Long, content: String): DomainResult<Boolean, String>
}

class UpdateDiaryContentUseCaseImpl @Inject constructor(
    private val diaryRepository: DiaryRepository
) : UpdateDiaryContentUseCase {
    override suspend fun invoke(id: Long, content: String): DomainResult<Boolean, String> {
        if (id <= 0) return DomainResult.Success(false)
        if (content.isBlank()) return DomainResult.Fail("일기 내용을 입력해 주세요.")
        return when (val result = diaryRepository.updateDiaryContent(id, content)) {
            is DataResult.Success -> DomainResult.Success(result.data)
            is DataResult.Fail -> DomainResult.Fail(result.message.orEmpty())
        }
    }
}
