package com.jg.childmomentsnap.feature.diary.screen

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.GetDiaryByIdUseCase
import com.jg.childmomentsnap.core.domain.usecase.UpdateDiaryContentUseCase
import com.jg.childmomentsnap.core.model.Diary
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import com.jg.childmomentsnap.feature.diary.viewmodel.DiaryDetailViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiaryDetailScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val original = Diary(12, "2026-12-01 12:00:00", "기존 일기", "", isFavorite = true)
    private var lookup: DomainResult<Diary?, String> = DomainResult.Success(original)
    private var update: DomainResult<Boolean, String> = DomainResult.Success(true)
    private val writes = mutableListOf<Pair<Long, String>>()
    private var backCalls = 0
    private var savedCalls = 0

    @Test fun textOnlyDiaryOpensWithoutAnImageAndCleanEditingCanBeCancelled() {
        showDetail()
        compose.onNodeWithText("기존 일기").assertIsDisplayed()
        compose.onNodeWithContentDescription("일기 사진").assertDoesNotExist()
        compose.onNodeWithText("수정하기").performClick()
        compose.onNodeWithTag("diary_content").assertTextContains("기존 일기")
        compose.onNodeWithContentDescription("뒤로가기").performClick()
        compose.onNodeWithText("기존 일기").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, backCalls); assertEquals(0, writes.size) }
    }

    @Test fun editingAndSavingShowsTheNewBodyInDetailWithoutLeavingTheScreen() {
        showDetail()
        compose.onNodeWithText("수정하기").performClick()
        compose.onNodeWithTag("diary_content").performTextReplacement("고친 일기")
        compose.onNodeWithText("저장하기").performClick()
        compose.onNodeWithText("고친 일기").assertIsDisplayed()
        compose.onNodeWithText("수정하기").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(12L to "고친 일기"), writes)
            assertEquals(1, savedCalls)
            assertEquals(0, backCalls)
        }
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.runOnIdle { assertEquals(1, backCalls) }
    }

    @Test fun systemBackConfirmsDiscardAndReturnsToTheUnchangedDetail() {
        showDetail()
        compose.onNodeWithText("수정하기").performClick()
        compose.onNodeWithTag("diary_content").performTextReplacement("버릴 내용")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("저장하지 않은 내용이 사라집니다.").assertIsDisplayed()
        compose.onNodeWithText("내용 버리기").performClick()
        compose.onNodeWithText("기존 일기").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, backCalls); assertEquals(0, writes.size) }
    }

    @Test fun aDeletedRecordKeepsTheDraftAndCanRetry() {
        update = DomainResult.Success(false)
        showDetail()
        compose.onNodeWithText("수정하기").performClick()
        compose.onNodeWithTag("diary_content").performTextReplacement("남겨 둘 초안")
        compose.onNodeWithText("저장하기").performClick()
        compose.onNodeWithText("일기가 삭제되어 저장할 수 없어요. 입력한 내용은 유지했어요.").assertIsDisplayed()
        compose.onNodeWithTag("diary_content").assertTextContains("남겨 둘 초안")
        compose.runOnIdle { assertEquals(0, savedCalls) }
        update = DomainResult.Success(true)
        compose.onNodeWithText("저장하기").performClick()
        compose.onNodeWithText("남겨 둘 초안").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, savedCalls) }
    }

    @Test fun missingRecordShowsAnExplanationAndCanReload() {
        lookup = DomainResult.Success(null)
        showDetail()
        compose.onNodeWithText("일기를 찾을 수 없어요. 삭제된 일기일 수 있어요.").assertIsDisplayed()
        compose.onNodeWithText("수정하기").assertDoesNotExist()
        lookup = DomainResult.Success(original)
        compose.onNodeWithText("다시 불러오기").performClick()
        compose.onNodeWithText("기존 일기").assertIsDisplayed()
    }

    @Test fun restoredDraftIsProtectedEvenWhenReloadFails() {
        lookup = DomainResult.Fail("database unavailable")
        showDetail(mapOf("diary_detail_editing" to true, "diary_detail_draft" to "복원한 초안"))
        compose.onNodeWithText("일기를 불러오지 못했어요. 다시 시도해 주세요.").assertIsDisplayed()
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.onNodeWithText("수정을 취소할까요?").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, backCalls) }
        compose.onNodeWithText("계속 수정").performClick()
        lookup = DomainResult.Success(original)
        compose.onNodeWithText("다시 불러오기").performClick()
        compose.onNodeWithTag("diary_content").assertTextContains("복원한 초안")
    }

    private fun showDetail(restored: Map<String, Any> = emptyMap()) {
        compose.setContent {
            val viewModel = remember {
                DiaryDetailViewModel(
                    SavedStateHandle(restored + ("id" to 12L)),
                    object : GetDiaryByIdUseCase {
                        override suspend fun invoke(id: Long): DomainResult<Diary?, String> = lookup
                    },
                    object : UpdateDiaryContentUseCase {
                        override suspend fun invoke(id: Long, content: String): DomainResult<Boolean, String> {
                            writes += id to content
                            return update
                        }
                    }
                )
            }
            MomentsTheme {
                DiaryDetailScreenRoute(onBack = { backCalls++ }, onSaved = { savedCalls++ }, viewModel = viewModel)
            }
        }
    }
}
