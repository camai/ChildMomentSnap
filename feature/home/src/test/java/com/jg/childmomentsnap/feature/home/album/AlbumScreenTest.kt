package com.jg.childmomentsnap.feature.home.album

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class AlbumScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var entries by mutableStateOf(emptyList<JournalMoment>())
    private var selected by mutableStateOf<String?>(null)
    private var month by mutableStateOf(leapMonth)
    private val opened = mutableListOf<String>()
    private val rendered = mutableSetOf<String>()

    @Test
    fun matchingLocalAndFamilyNamesSelectSeparateChildIds() {
        val shared = childA.copy(id = "familyChild", familyId = "space")
        compose.setContent {
            MomentsTheme {
                ChildFilters(listOf(childA, shared), selected) { selected = it }
            }
        }
        compose.onNodeWithText("첫째 · 가족").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals("familyChild", selected) }
        compose.onNodeWithText("첫째 · 기기").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(childA.id, selected) }
    }

    @Test
    fun firstAndLatestOpenOriginalsAndChangingChildLeavesJustOneCard() {
        entries = listOf(
            moment("first", month.atDay(1), listOf(childA), photo = "content://test/1"),
            moment("both", month.atEndOfMonth(), listOf(childA, childB))
        )
        showAlbum()
        compose.onNodeWithText("2일 동안 남긴 일기 2개").assertIsDisplayed()
        compose.onNodeWithText("첫 기록 · 1일").performClick()
        compose.onNodeWithText("최근 기록 · 29일").performClick()
        compose.runOnIdle {
            assertEquals(listOf("first", "both"), opened)
            assertEquals(setOf("first"), rendered)
        }
        compose.onNodeWithText("둘째").performClick().assertIsSelected()
        compose.onNodeWithText("이달의 기록 · 29일").assertIsDisplayed()
        compose.onNodeWithText("1일 동안 남긴 일기 1개").assertIsDisplayed()
        compose.onNodeWithText("첫 기록 · 1일").assertDoesNotExist()
        compose.onNodeWithText("최근 기록 · 29일").assertDoesNotExist()
    }

    @Test
    fun calendarOpensOneOriginalOrListsAllEntriesOnThatDay() {
        entries = listOf(
            moment("first", month.atDay(1), saved = 1L),
            moment("second", month.atDay(1), saved = 2L, photo = "content://test/2"),
            moment("another", month.atDay(2))
        )
        showAlbum()
        val single = "2024년 2월 2일 금요일, 일기 1개"
        val multiple = "2024년 2월 1일 목요일, 일기 2개"
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription(single))
        compose.onNodeWithContentDescription(single).performClick()
        compose.onNodeWithContentDescription(multiple).performClick()
        compose.onNodeWithText("2월 1일 일기 2개").assertIsDisplayed()
        compose.onNode(hasAnyAncestor(isDialog()) and hasText("본문 first")).performClick()
        compose.runOnIdle { assertEquals(listOf("another", "first"), opened) }
        compose.onNodeWithContentDescription(multiple).performClick()
        val beforeRefresh = entries
        compose.runOnIdle { entries = emptyList() }
        compose.onNodeWithText("2월 1일 일기 2개").assertDoesNotExist()
        compose.onNodeWithText("이달에 볼 기록이 없어요").assertIsDisplayed()
        compose.runOnIdle { entries = beforeRefresh }
        compose.onNodeWithText("2월 1일 일기 2개").assertDoesNotExist()
    }

    @Test
    fun hiddenPhotoIsNeverLoadedUntilRestoreAndCanBeHiddenAgain() {
        entries = listOf(
            moment("secret", month.atDay(1), hidden = true, photo = "file:///test")
                .copy(canEdit = false, visibility = "가족")
        )
        showAlbum()
        compose.onNodeWithText("1일 · 시각 미상 · 작성자").assertIsDisplayed()
        compose.onNodeWithText("본문 secret").assertDoesNotExist()
        compose.runOnIdle { assertTrue(rendered.isEmpty()) }
        compose.onNodeWithText("다시 표시하기").performClick()
        compose.onNodeWithText("이달의 기록 · 1일").assertIsDisplayed()
        compose.runOnIdle { assertEquals(setOf("secret"), rendered) }
        val hide = hasContentDescription("내 돌아보기에서 빼기", substring = true)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hide)
        compose.onNode(hide).performClick()
        compose.onNodeWithText("다시 표시하기").assertIsDisplayed()
        compose.onNodeWithText("본문 secret").assertDoesNotExist()
        compose.onNodeWithText("사진 달력").assertDoesNotExist()
    }

    @Test
    fun monthPickerCanJumpAcrossYearsAndStopsAtCurrentMonth() {
        showAlbum()
        compose.onNodeWithText("2024년 2월").performClick()
        compose.onNodeWithText("2월").assertIsSelected()
        compose.onNodeWithContentDescription("이전 해").performClick()
        compose.onNodeWithText("9월").performClick()
        compose.onNodeWithText("2023년 9월").assertIsDisplayed()
        compose.onNodeWithText("이번 달 보기").performClick()
        compose.onNodeWithContentDescription("다음 달").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w320dp-h844dp")
    fun emptyMonthLinksToEarlierRecordsAtDoubleFontSize() {
        entries = listOf(moment("december", leapMonth.minusMonths(2).atEndOfMonth()))
        showAlbum(fontScale = 2f)
        val previous = "12월 일기 1개 돌아보기"
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(previous))
        compose.onNodeWithText(previous).performClick()
        compose.onNodeWithText("2023년 12월").assertIsDisplayed()
        compose.onNodeWithContentDescription("다음 달").performClick()
        compose.onNodeWithText("2024년 1월").assertIsDisplayed()
        compose.onNodeWithContentDescription("이전 달").performClick()
        compose.onNodeWithText("2023년 12월").assertIsDisplayed()
    }

    private fun showAlbum(fontScale: Float = 1f) {
        compose.setContent {
            val density = Density(LocalDensity.current.density, fontScale = fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                MomentsTheme(darkTheme = false) {
                    AlbumScreen(
                        entries = entries,
                        children = listOf(childA, childB),
                        month = month,
                        selectedChildId = selected,
                        onSelectChild = { selected = it },
                        onMonth = { month = it },
                        onOpen = { opened += it },
                        onHidden = { key, hidden ->
                            entries = entries.map { if (it.key == key) it.copy(hidden = hidden) else it }
                        },
                        photo = { entry, modifier ->
                            SideEffect { rendered += entry.key }
                            Box(modifier)
                        }
                    )
                }
            }
        }
    }
}
