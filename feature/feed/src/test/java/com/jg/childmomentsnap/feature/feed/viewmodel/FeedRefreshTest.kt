package com.jg.childmomentsnap.feature.feed.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.DeleteDiaryUseCase
import com.jg.childmomentsnap.core.domain.usecase.GetDiariesByDateUseCase
import com.jg.childmomentsnap.core.domain.usecase.SearchDiaryContentUseCase
import com.jg.childmomentsnap.core.domain.usecase.ToggleDiaryFavoriteUseCase
import com.jg.childmomentsnap.core.model.Diary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FeedRefreshTest {
    private val dispatcher = StandardTestDispatcher()
    private val models = mutableListOf<FeedViewModel>()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    @Test fun returningToFeedReloadsTheSelectedDay() = runTest(dispatcher) {
        val date = LocalDate.of(2026, 1, 15)
        var diaries = listOf(diary(1, "before"))
        val requestedDates = mutableListOf<LocalDate>()
        val model = model { requested -> requestedDates += requested; diaries }
        model.onDateClick(date)
        advanceUntilIdle()
        diaries = listOf(diary(1, "after"), diary(2, "new record"))

        model.refreshCurrentDate()
        advanceUntilIdle()

        assertEquals(listOf(date, date), requestedDates)
        assertEquals(date, model.uiState.value.selectedDate)
        assertEquals(listOf("after", "new record"), model.uiState.value.feedList.map { it.content })
    }

    @Test fun savedRecordSelectsItsMonthAndExitsSearch() = runTest(dispatcher) {
        val date = LocalDate.of(2025, 2, 7)
        val model = model { listOf(diary(1, "saved")) }
        model.toggleSearchMode(true)
        model.searchDiaryContent("previous query")
        advanceUntilIdle()

        model.showSavedDiaryDate(date)
        advanceUntilIdle()

        assertEquals(date, model.uiState.value.selectedDate)
        assertEquals(YearMonth.from(date), model.uiState.value.currentMonth)
        assertEquals(false, model.uiState.value.isSearchMode)
        assertEquals("", model.uiState.value.searchQuery)
        assertEquals("saved", model.uiState.value.feedList.single().content)
    }

    @Test fun anOlderSlowQueryCannotReplaceTheSavedDateResults() = runTest(dispatcher) {
        val firstDate = LocalDate.of(2026, 1, 14)
        val secondDate = firstDate.plusDays(1)
        val releaseOldQuery = CompletableDeferred<Unit>()
        val model = model { date ->
            if (date == firstDate) {
                withContext(NonCancellable) { releaseOldQuery.await() }
                listOf(diary(1, "old"))
            } else listOf(diary(2, "saved"))
        }
        model.onDateClick(firstDate)
        dispatcher.scheduler.runCurrent()
        model.showSavedDiaryDate(secondDate)
        dispatcher.scheduler.runCurrent()
        releaseOldQuery.complete(Unit)
        advanceUntilIdle()

        assertEquals(secondDate, model.uiState.value.selectedDate)
        assertEquals("saved", model.uiState.value.feedList.single().content)
    }

    @Test fun recreatedFeedRestoresTheSelectedDayAcrossAMonthBoundary() = runTest(dispatcher) {
        val date = LocalDate.of(2025, 11, 30) // 일요일: 이 주의 나머지 날짜는 모두 12월이다.
        val handle = SavedStateHandle()
        model(handle) { emptyList() }.onDateClick(date)
        advanceUntilIdle()

        val requestedDates = mutableListOf<LocalDate>()
        val restored = model(copyHandle(handle)) { requested ->
            requestedDates += requested
            listOf(diary(1, "updated"))
        }

        val state = restored.uiState.value
        assertEquals(date, state.selectedDate)
        assertEquals(YearMonth.of(2025, 11), state.currentMonth)
        assertEquals((1..30).map { LocalDate.of(2025, 11, it) }, state.monthlyDays.filterNotNull())
        assertEquals((0L..6L).map(date::plusDays), state.weeklyDays)

        restored.refreshCurrentDate()
        advanceUntilIdle()

        assertEquals(listOf(date), requestedDates)
        assertEquals("updated", restored.uiState.value.feedList.single().content)
    }

    @Test fun missingOrMalformedSavedDateFallsBackToToday() = runTest(dispatcher) {
        // 저장 키를 테스트에 중복하지 않도록 VM이 실제로 쓴 키의 값만 바꾼다.
        val written = SavedStateHandle()
        model(written) { emptyList() }.onDateClick(LocalDate.of(2025, 11, 30))
        val key = written.keys().single()
        val handles = listOf(SavedStateHandle()) +
            listOf(null, "", "wrong-date", "2025-02-30").map { SavedStateHandle(mapOf(key to it)) }

        handles.forEach { handle ->
            val requestedDates = mutableListOf<LocalDate>()
            val before = LocalDate.now()
            val model = model(handle) { requested -> requestedDates += requested; emptyList() }
            model.refreshCurrentDate()
            advanceUntilIdle()
            val today = before..LocalDate.now() // 실행 중 자정이 지나도 허용한다.

            val state = model.uiState.value
            assertNull(state.selectedDate)
            assertTrue(state.currentMonth in YearMonth.from(today.start)..YearMonth.from(today.endInclusive))
            assertTrue(state.weeklyDays.any { it in today })
            assertTrue(requestedDates.single() in today)
        }
    }

    private fun copyHandle(handle: SavedStateHandle) = SavedStateHandle(
        handle.keys().associateWith { handle.get<Any?>(it) }
    )

    private fun model(
        handle: SavedStateHandle = SavedStateHandle(),
        load: suspend (LocalDate) -> List<Diary>
    ): FeedViewModel = FeedViewModel(
        handle,
        object : GetDiariesByDateUseCase {
            override suspend fun invoke(date: LocalDate): DomainResult<List<Diary>, String> =
                DomainResult.Success(load(date))
        },
        object : ToggleDiaryFavoriteUseCase {
            override suspend fun invoke(id: Long, isFavorite: Boolean): DomainResult<Boolean, String> =
                DomainResult.Success(true)
        },
        object : DeleteDiaryUseCase {
            override suspend fun invoke(diary: Diary): DomainResult<Boolean, String> = DomainResult.Success(true)
        },
        object : SearchDiaryContentUseCase {
            override fun invoke(query: String): Flow<DomainResult<List<Diary>, String>> =
                flowOf(DomainResult.Success(emptyList()))
        }
    ).also(models::add)

    private fun diary(id: Long, content: String) = Diary(
        id = id, date = "2026-01-15 12:00:00", content = content, imagePath = "", isFavorite = false
    )
}
