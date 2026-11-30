package com.jg.childmomentsnap.core.domain.usecase

import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.repository.DiaryRepository
import com.jg.childmomentsnap.core.model.Diary
import javax.inject.Inject

interface GetDiaryByIdUseCase {
    suspend operator fun invoke(id: Long): DomainResult<Diary?, String>
}

class GetDiaryByIdUseCaseImpl @Inject constructor(
    private val diaryRepository: DiaryRepository
) : GetDiaryByIdUseCase {
    override suspend fun invoke(id: Long): DomainResult<Diary?, String> {
        if (id <= 0) return DomainResult.Success(null)
        return when (val result = diaryRepository.getDiaryById(id)) {
            is DataResult.Success -> DomainResult.Success(result.data)
            is DataResult.Fail -> DomainResult.Fail(result.message.orEmpty())
        }
    }
}
