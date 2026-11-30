package com.jg.childmomentsnap.feature.feed.viewmodel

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

    private fun model(load: suspend (LocalDate) -> List<Diary>): FeedViewModel = FeedViewModel(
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
