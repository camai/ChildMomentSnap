package com.jg.childmomentsnap.feature.diary.viewmodel

import androidx.lifecycle.SavedStateHandle
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.WriteDiaryUseCase
import com.jg.childmomentsnap.core.model.Diary
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiaryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val writer = FakeWriter()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `selected day is saved without a photo and success publishes that day`() = runTest {
        val vm = DiaryViewModel(SavedStateHandle(mapOf("date" to "2025-02-14")), writer)
        vm.updateContent("  함께 눈사람을 만들었다.\n기억하고 싶은 하루  ")
        vm.save()
        advanceUntilIdle()

        val diary = writer.diaries.single()
        val savedAt = LocalDateTime.parse(diary.date, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        assertEquals(LocalDate.of(2025, 2, 14), savedAt.toLocalDate())
        assertEquals("  함께 눈사람을 만들었다.\n기억하고 싶은 하루  ", diary.content)
        assertEquals("", diary.imagePath)
        assertFalse(diary.isFavorite)
        assertEquals(0L, diary.id)
        assertEquals("2025-02-14", vm.uiState.value.savedDate)
        assertFalse(vm.uiState.value.isSaving)
        assertFalse(vm.uiState.value.hasUnsavedChanges)
        vm.save()
        advanceUntilIdle()
        assertEquals(1, writer.diaries.size)
    }

    @Test
    fun `missing or malformed date uses today and preserves the chosen fallback`() {
        listOf<String?>(null, "wrong-date", "2026-02-30").forEach { input ->
            val handle = SavedStateHandle(mapOf("date" to input))
            val vm = DiaryViewModel(handle, writer)
            assertEquals(LocalDate.now().toString(), vm.uiState.value.date)
            assertEquals(vm.uiState.value.date, handle.get<String>("date"))
        }
    }

    @Test
    fun `blank content never calls the writer`() = runTest {
        val vm = DiaryViewModel(SavedStateHandle(), writer)
        vm.updateContent(" \n\t ")
        vm.save()
        advanceUntilIdle()

        assertTrue(writer.diaries.isEmpty())
        assertEquals(DiaryWriteError.EMPTY_CONTENT, vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSaving)
    }

    @Test
    fun `false result keeps content and can retry successfully`() = runTest {
        writer.result = { DomainResult.Success(false) }
        val vm = DiaryViewModel(SavedStateHandle(), writer)
        vm.updateContent("아이와 산책")
        vm.save()
        advanceUntilIdle()
        assertFailedWithContent(vm)

        writer.result = { DomainResult.Success(true) }
        vm.save()
        advanceUntilIdle()
        assertEquals(2, writer.diaries.size)
        assertEquals(LocalDate.now().toString(), vm.uiState.value.savedDate)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `domain failure keeps content and editing clears the error`() = runTest {
        writer.result = { DomainResult.Fail("disk full") }
        val vm = DiaryViewModel(SavedStateHandle(), writer)
        vm.updateContent("아이와 산책")
        vm.save()
        advanceUntilIdle()
        assertFailedWithContent(vm)

        vm.updateContent("아이와 놀이터까지 산책")
        assertNull(vm.uiState.value.error)
        assertEquals("아이와 놀이터까지 산책", vm.uiState.value.content)
    }

    @Test
    fun `unexpected exception keeps input and releases saving state`() = runTest {
        writer.result = { throw IllegalStateException("storage unavailable") }
        val vm = DiaryViewModel(SavedStateHandle(), writer)
        vm.updateContent("아이와 산책")
        vm.save()
        advanceUntilIdle()
        assertFailedWithContent(vm)
    }

    @Test
    fun `cancellation is not reported as a save failure`() = runTest {
        writer.result = { throw CancellationException("cancelled") }
        val vm = DiaryViewModel(SavedStateHandle(), writer)
        vm.updateContent("아이와 산책")
        vm.save()
        advanceUntilIdle()
        assertEquals("아이와 산책", vm.uiState.value.content)
        assertFalse(vm.uiState.value.isSaving)
        assertNull(vm.uiState.value.error)
        assertNull(vm.uiState.value.savedDate)
    }

    @Test
    fun `rapid submit and changes while saving cannot create another entry`() = runTest {
        val result = CompletableDeferred<DomainResult<Boolean, String>>()
        writer.result = { result.await() }
        val vm = DiaryViewModel(SavedStateHandle(), writer)
        vm.updateContent("아이와 산책")
        vm.save()
        vm.save()
        vm.updateContent("저장 중 바뀌면 안 되는 입력")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isSaving)
        assertEquals(1, writer.diaries.size)
        assertEquals("아이와 산책", vm.uiState.value.content)
        result.complete(DomainResult.Success(true))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSaving)
    }

    @Test
    fun `new saved state handle restores draft date and content`() {
        val handle = SavedStateHandle(mapOf("date" to "2024-08-09"))
        val vm = DiaryViewModel(handle, writer)
        vm.updateContent("저장하지 않은 일기\n두 번째 줄")

        val restored = DiaryViewModel(copyHandle(handle), writer)
        assertEquals("2024-08-09", restored.uiState.value.date)
        assertEquals("저장하지 않은 일기\n두 번째 줄", restored.uiState.value.content)
        assertTrue(restored.uiState.value.hasUnsavedChanges)
        assertFalse(restored.uiState.value.isSaving)
    }

    @Test
    fun `restoring a completed save keeps navigation result and prevents another insert`() = runTest {
        val handle = SavedStateHandle(mapOf("date" to "2024-08-09"))
        val vm = DiaryViewModel(handle, writer)
        vm.updateContent("저장된 일기")
        vm.save()
        advanceUntilIdle()

        val restored = DiaryViewModel(copyHandle(handle), writer)
        restored.save()
        advanceUntilIdle()
        assertEquals("2024-08-09", restored.uiState.value.savedDate)
        assertFalse(restored.uiState.value.hasUnsavedChanges)
        assertEquals(1, writer.diaries.size)
    }

    private fun copyHandle(handle: SavedStateHandle) = SavedStateHandle(
        handle.keys().associateWith { handle.get<Any?>(it) }
    )

    private fun assertFailedWithContent(vm: DiaryViewModel) {
        assertEquals("아이와 산책", vm.uiState.value.content)
        assertEquals(DiaryWriteError.SAVE_FAILED, vm.uiState.value.error)
        assertTrue(vm.uiState.value.hasUnsavedChanges)
        assertFalse(vm.uiState.value.isSaving)
        assertNull(vm.uiState.value.savedDate)
    }

    private class FakeWriter : WriteDiaryUseCase {
        val diaries = mutableListOf<Diary>()
        var result: suspend () -> DomainResult<Boolean, String> = { DomainResult.Success(true) }

        override suspend fun invoke(diary: Diary): DomainResult<Boolean, String> {
            diaries += diary
            return result()
        }
    }
}
