package com.jg.childmomentsnap.core.domain.usecase

import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.repository.DiaryRepository
import com.jg.childmomentsnap.core.model.Diary
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DiaryContentUseCasesTest {
    private val repository = FakeRepository()
    private val get = GetDiaryByIdUseCaseImpl(repository)
    private val update = UpdateDiaryContentUseCaseImpl(repository)

    @Test fun `유효하지_않은_ID와_빈_본문은_저장소에_전달하지_않는다`() = runTest {
        assertEquals(DomainResult.Success(null), get(0))
        assertEquals(DomainResult.Success(null), get(-1))
        assertEquals(DomainResult.Success(false), update(0, "본문"))
        assertEquals(DomainResult.Success(false), update(-1, "본문"))
        assertTrue(update(3, " \n") is DomainResult.Fail)
        assertEquals(0, repository.readCalls)
        assertEquals(0, repository.writeCalls)
    }

    @Test fun `조회_없음과_저장_실패여부를_그대로_전달한다`() = runTest {
        assertEquals(DomainResult.Success(null), get(3))
        repository.writeResult = DataResult.Success(false)
        assertEquals(DomainResult.Success(false), update(3, "본문"))
        repository.writeResult = DataResult.Success(true)
        assertEquals(DomainResult.Success(true), update(3, "  본문  "))
        assertEquals(3L to "  본문  ", repository.lastWrite)
    }

    @Test fun `저장소_오류_메시지를_도메인_실패로_전달한다`() = runTest {
        repository.readResult = DataResult.Fail(message = "read error")
        repository.writeResult = DataResult.Fail(message = "write error")
        assertEquals(DomainResult.Fail("read error"), get(3))
        assertEquals(DomainResult.Fail("write error"), update(3, "본문"))
    }

    private class FakeRepository : DiaryRepository {
        var readResult: DataResult<Diary?> = DataResult.Success(null)
        var writeResult: DataResult<Boolean> = DataResult.Success(true)
        var readCalls = 0
        var writeCalls = 0
        var lastWrite: Pair<Long, String>? = null
        override suspend fun getDiaryById(id: Long): DataResult<Diary?> {
            readCalls++
            return readResult
        }
        override suspend fun updateDiaryContent(id: Long, content: String): DataResult<Boolean> {
            writeCalls++
            lastWrite = id to content
            return writeResult
        }
        override suspend fun generateGeminiDairy(prompt: String): DataResult<String> = error("Unexpected network")
        override suspend fun setDiary(diary: Diary): DataResult<Boolean> = error("Unexpected insert")
        override suspend fun getDiariesByDate(startDate: String, endDate: String): DataResult<List<Diary>> = error("Unexpected list")
        override suspend fun getDiariesByMonth(yearMonth: YearMonth): DataResult<List<Diary>> = error("Unexpected list")
        override suspend fun setFavorite(id: Long, isFavorite: Boolean): DataResult<Boolean> = error("Unexpected favorite")
        override suspend fun deleteDiary(diary: Diary): DataResult<Boolean> = error("Unexpected delete")
        override fun searchDiary(query: String): Flow<DataResult<List<Diary>>> = error("Unexpected search")
    }
}
