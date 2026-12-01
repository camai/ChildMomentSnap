package com.jg.childmomentsnap.core.data.repository

import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.data.datasource.local.DiaryLocalDataSource
import com.jg.childmomentsnap.core.data.datasource.remote.GeminiApiRemoteDataSource
import com.jg.childmomentsnap.core.model.Diary
import com.jg.childmomentsnap.core.network.model.gemini.GeminiResponseDto
import com.jg.childmomentsnap.database.entity.DiaryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DiaryContentRepositoryTest {
    private val local = FakeLocal()
    private val repository = DiaryRepositoryImpl(local, object : GeminiApiRemoteDataSource {
        override suspend fun generateDiary(prompt: String): DataResult<GeminiResponseDto> = error("Network must not be called")
    })

    @Test fun `단건_조회는_일기와_null을_구분한다`() = runTest {
        assertEquals(DataResult.Success(null), repository.getDiaryById(4))
        local.diary = DiaryEntity(id = 4, date = "2026-12-01 13:00:00", content = "본문", imagePath = "")
        val result = repository.getDiaryById(4) as DataResult.Success<Diary?>
        assertEquals(4L, result.data?.id)
        assertEquals("본문", result.data?.content)
        assertEquals("", result.data?.imagePath)
    }

    @Test fun `유효하지_않은_ID는_저장소에_접근하지_않는다`() = runTest {
        assertEquals(DataResult.Success(null), repository.getDiaryById(0))
        assertEquals(DataResult.Success(null), repository.getDiaryById(-1))
        assertEquals(DataResult.Success(false), repository.updateDiaryContent(0, "본문"))
        assertEquals(DataResult.Success(false), repository.updateDiaryContent(-1, "본문"))
        assertEquals(0, local.reads)
        assertEquals(0, local.updates)
    }

    @Test fun `갱신_행수로_성공여부를_전달하고_insert하지_않는다`() = runTest {
        local.affectedRows = 0
        assertEquals(DataResult.Success(false), repository.updateDiaryContent(4, "수정"))
        local.affectedRows = 1
        assertEquals(DataResult.Success(true), repository.updateDiaryContent(4, "수정"))
        assertEquals(4L to "수정", local.lastUpdate)
        assertEquals(2, local.updates)
    }

    @Test fun `조회와_갱신_예외는_실패로_전달한다`() = runTest {
        local.failure = IllegalStateException("database unavailable")
        val read = repository.getDiaryById(4) as DataResult.Fail
        val write = repository.updateDiaryContent(4, "수정") as DataResult.Fail
        assertSame(local.failure, read.throwable)
        assertSame(local.failure, write.throwable)
    }

    @Test fun `조회와_갱신의_취소를_전파한다`() = runTest {
        local.failure = CancellationException("cancel")
        try {
            repository.getDiaryById(4)
            fail("취소를 전달해야 합니다")
        } catch (_: CancellationException) { }
        try {
            repository.updateDiaryContent(4, "수정")
            fail("취소를 전달해야 합니다")
        } catch (_: CancellationException) { }
    }

    private class FakeLocal : DiaryLocalDataSource {
        var diary: DiaryEntity? = null
        var reads = 0
        var updates = 0
        var affectedRows = 0
        var lastUpdate: Pair<Long, String>? = null
        var failure: Exception? = null
        override suspend fun getDiaryById(id: Long): DiaryEntity? {
            reads++
            failure?.let { throw it }
            return diary
        }
        override suspend fun updateDiaryContent(id: Long, content: String): Int {
            updates++
            failure?.let { throw it }
            lastUpdate = id to content
            return affectedRows
        }
        override suspend fun insertDiary(diary: DiaryEntity): Unit = error("Insert must not be called")
        override suspend fun updateDiary(diary: DiaryEntity): Unit = error("Whole entity update must not be called")
        override suspend fun deleteDiary(diary: DiaryEntity): Unit = error("Unexpected delete")
        override suspend fun updateFavoriteStatus(id: Long, isFavorite: Boolean): Unit = error("Unexpected favorite update")
        override suspend fun getDiaryList(yearMonth: String): List<DiaryEntity> = error("Unexpected list")
        override suspend fun getDiaryListByDate(startDate: String, endDate: String): List<DiaryEntity> = error("Unexpected list")
        override suspend fun getFavoriteDiaryList(): List<DiaryEntity> = error("Unexpected list")
        override fun searchDiary(query: String): Flow<List<DiaryEntity>> = error("Unexpected search")
    }
}
