package com.jg.childmomentsnap.feature.diary.viewmodel

import androidx.lifecycle.SavedStateHandle
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.GetDiaryByIdUseCase
import com.jg.childmomentsnap.core.domain.usecase.UpdateDiaryContentUseCase
import com.jg.childmomentsnap.core.model.Diary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiaryDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val diary = Diary(id = 3, date = "2026-12-01 13:00:00", content = "원본", imagePath = "", isFavorite = true)
    private var load: suspend (Long) -> DomainResult<Diary?, String> = { DomainResult.Success(diary) }
    private var update: suspend (Long, String) -> DomainResult<Boolean, String> = { _, _ -> DomainResult.Success(true) }
    private var saveCalls = 0

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun teardown() { Dispatchers.resetMain() }

    private fun model(handle: SavedStateHandle = SavedStateHandle(mapOf("id" to 3L))) = DiaryDetailViewModel(
        handle,
        object : GetDiaryByIdUseCase {
            override suspend fun invoke(id: Long) = load(id)
        },
        object : UpdateDiaryContentUseCase {
            override suspend fun invoke(id: Long, content: String): DomainResult<Boolean, String> {
                saveCalls++
                return update(id, content)
            }
        }
    )

    @Test fun `조회_실패와_없는_ID를_구분하고_재시도한다`() = runTest(dispatcher) {
        load = { DomainResult.Fail("DB 오류") }
        val model = model()
        advanceUntilIdle()
        assertEquals(DiaryDetailLoadError.LOAD_FAILED, model.uiState.value.loadError)
        load = { DomainResult.Success(null) }
        model.retry()
        advanceUntilIdle()
        assertEquals(DiaryDetailLoadError.NOT_FOUND, model.uiState.value.loadError)
        load = { DomainResult.Success(diary) }
        model.retry()
        advanceUntilIdle()
        assertNull(model.uiState.value.loadError)
        assertEquals(diary, model.uiState.value.diary)
    }

    @Test fun `조회_예외를_오류로_표시하고_로딩을_끝낸다`() = runTest(dispatcher) {
        load = { throw IllegalStateException("DB unavailable") }
        val model = model()
        advanceUntilIdle()
        assertEquals(DiaryDetailLoadError.LOAD_FAILED, model.uiState.value.loadError)
        assertFalse(model.uiState.value.isLoading)
    }

    @Test fun `빈_본문은_저장하지_않고_편집취소는_원본으로_돌아온다`() = runTest(dispatcher) {
        val model = model()
        advanceUntilIdle()
        model.startEditing()
        model.updateContent("  \n")
        model.save()
        assertEquals(DiaryDetailSaveError.EMPTY_CONTENT, model.uiState.value.saveError)
        assertEquals(0, saveCalls)
        model.cancelEditing()
        assertFalse(model.uiState.value.isEditing)
        assertEquals(diary.content, model.uiState.value.content)
    }

    @Test fun `수정_성공은_상세본문만_갱신하고_한번_알린다`() = runTest(dispatcher) {
        val model = model()
        advanceUntilIdle()
        model.startEditing()
        model.updateContent("수정 본문")
        var events = 0
        val collector = launch { model.saved.first(); events++ }
        model.save()
        model.save()
        advanceUntilIdle()
        assertEquals(1, saveCalls)
        assertEquals(1, events)
        assertFalse(model.uiState.value.isEditing)
        assertFalse(model.uiState.value.isSaving)
        assertEquals(diary.copy(content = "수정 본문"), model.uiState.value.diary)
        collector.cancel()
    }

    @Test fun `삭제된_행의_저장실패와_예외는_입력을_유지한다`() = runTest(dispatcher) {
        val model = model()
        advanceUntilIdle()
        model.startEditing()
        model.updateContent("남길 본문")
        update = { _, _ -> DomainResult.Success(false) }
        model.save()
        advanceUntilIdle()
        assertEquals(DiaryDetailSaveError.NOT_FOUND, model.uiState.value.saveError)
        assertEquals("남길 본문", model.uiState.value.content)
        assertTrue(model.uiState.value.isEditing)
        update = { _, _ -> DomainResult.Fail("실패") }
        model.save()
        advanceUntilIdle()
        assertEquals(DiaryDetailSaveError.SAVE_FAILED, model.uiState.value.saveError)
        update = { _, _ -> throw IllegalStateException() }
        model.save()
        advanceUntilIdle()
        assertEquals(DiaryDetailSaveError.SAVE_FAILED, model.uiState.value.saveError)
        assertEquals("남길 본문", model.uiState.value.content)
        assertEquals(diary, model.uiState.value.diary)
        assertFalse(model.uiState.value.isSaving)
    }

    @Test fun `수정중_재조회와_재생성은_입력을_덮지_않는다`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf("id" to 3L))
        val first = model(handle)
        advanceUntilIdle()
        first.startEditing()
        first.updateContent("작성 중인 본문")
        first.retry()
        advanceUntilIdle()
        assertEquals("작성 중인 본문", first.uiState.value.content)
        val restoredHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val recreated = model(restoredHandle)
        advanceUntilIdle()
        assertTrue(recreated.uiState.value.isEditing)
        assertTrue(recreated.uiState.value.hasUnsavedChanges)
        assertEquals("작성 중인 본문", recreated.uiState.value.content)
        recreated.cancelEditing()
        assertEquals(diary.content, recreated.uiState.value.content)
    }

    @Test fun `저장중_중복요청과_취소를_막고_완료까지_입력을_보존한다`() = runTest(dispatcher) {
        val pending = CompletableDeferred<DomainResult<Boolean, String>>()
        update = { _, _ -> pending.await() }
        val model = model()
        advanceUntilIdle()
        model.startEditing()
        model.updateContent("저장 본문")
        model.save()
        runCurrent()
        model.save()
        model.cancelEditing()
        model.updateContent("다른 본문")
        assertEquals(1, saveCalls)
        assertTrue(model.uiState.value.isEditing)
        assertEquals("저장 본문", model.uiState.value.content)
        pending.complete(DomainResult.Success(true))
        advanceUntilIdle()
        assertFalse(model.uiState.value.isEditing)
    }

    @Test fun `코루틴_취소는_실패로_바꾸지_않고_입력을_보존한다`() = runTest(dispatcher) {
        update = { _, _ -> throw CancellationException("cancel") }
        val model = model()
        advanceUntilIdle()
        model.startEditing()
        model.updateContent("보존 본문")
        model.save()
        advanceUntilIdle()
        assertNull(model.uiState.value.saveError)
        assertFalse(model.uiState.value.isSaving)
        assertTrue(model.uiState.value.isEditing)
        assertEquals("보존 본문", model.uiState.value.content)
    }

    @Test fun `복원된_초안은_조회_실패와_재시도_뒤에도_유지된다`() = runTest(dispatcher) {
        val handle = SavedStateHandle(mapOf(
            "id" to 3L,
            "diary_detail_editing" to true,
            "diary_detail_draft" to "복원할 본문"
        ))
        load = { DomainResult.Fail("failed") }
        val model = model(handle)
        advanceUntilIdle()
        assertEquals(DiaryDetailLoadError.LOAD_FAILED, model.uiState.value.loadError)
        assertEquals("복원할 본문", model.uiState.value.content)
        assertTrue(model.uiState.value.hasUnsavedChanges)
        load = { DomainResult.Success(diary) }
        model.retry()
        advanceUntilIdle()
        assertNull(model.uiState.value.loadError)
        assertEquals("복원할 본문", model.uiState.value.content)
        assertTrue(model.uiState.value.isEditing)
    }
}
