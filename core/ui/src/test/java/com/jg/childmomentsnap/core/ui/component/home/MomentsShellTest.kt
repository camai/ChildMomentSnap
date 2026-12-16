package com.jg.childmomentsnap.core.ui.component.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
class MomentsShellTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var selected by mutableStateOf<MomentsTab?>(MomentsTab.DIARY)
    private var canWrite by mutableStateOf(true)
    private var width by mutableStateOf(320.dp)
    private var writes = 0

    @Test
    fun compactTabsExposeSelectionAndDiaryWriterAtDoubleFontSize() {
        showShell()
        val body = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        listOf("일기", "돌아보기", "가족").forEach { label ->
            val target = compose.onNodeWithText(label)
            target.assertIsDisplayed().assertHasClickAction()
            target.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            assertTrue(target.getUnclippedBoundsInRoot().top >= body.bottom)
        }
        compose.onNodeWithText("일기").assertIsSelected()
        compose.onNodeWithText("기록하기", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("기록하기").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, writes) }
        compose.onNodeWithText("돌아보기").performClick().assertIsSelected()
        compose.onNodeWithText("일기").assertIsNotSelected()
        assertNoWriter()
        compose.onNodeWithText("가족").performClick().assertIsSelected()
        assertNoWriter()
    }

    @Test
    fun removingPermissionAndLeavingTopLevelHideWritingActions() {
        showShell()
        compose.onNodeWithContentDescription("기록하기").assertIsDisplayed()
        compose.runOnIdle { canWrite = false }
        compose.onNodeWithText("일기").assertIsSelected()
        assertNoWriter()
        compose.runOnIdle {
            canWrite = true
            selected = null
        }
        compose.onNodeWithText("일기").assertDoesNotExist()
        compose.onNodeWithText("돌아보기").assertDoesNotExist()
        compose.onNodeWithText("가족").assertDoesNotExist()
        compose.onNodeWithTag("content").assertIsDisplayed()
        assertNoWriter()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun resizingMovesNavigationLeftAndExpandsItWithoutLosingSelection() {
        width = 599.dp
        showShell(dark = true)
        compose.onNodeWithText("기록하기", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { width = 600.dp }
        compose.onNodeWithText("일기").assertIsSelected()
        val compact = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        assertTrue(compose.onNodeWithText("돌아보기").getUnclippedBoundsInRoot().right <= compact.left)
        compose.onNodeWithContentDescription("기록하기").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, writes)
            width = 1200.dp
        }
        val expanded = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        assertTrue(expanded.left > compact.left)
        compose.onNodeWithText("일기").assertIsSelected()
        compose.onNodeWithText("기록하기", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { canWrite = false }
        assertNoWriter()
        compose.onNodeWithText("가족").performClick().assertIsSelected()
    }

    private fun showShell(dark: Boolean = false) {
        compose.setContent {
            val density = Density(LocalDensity.current.density, fontScale = 2f)
            CompositionLocalProvider(LocalDensity provides density) {
                MomentsTheme(darkTheme = dark) {
                    Box(Modifier.fillMaxSize()) {
                        MomentsShell(
                            selected = selected,
                            canWrite = canWrite,
                            onSelect = { selected = it },
                            onWrite = { writes++ },
                            modifier = Modifier.width(width)
                        ) {
                            Box(Modifier.fillMaxSize().testTag("content"))
                        }
                    }
                }
            }
        }
    }

    private fun assertNoWriter() {
        compose.onNodeWithText("기록하기", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("기록하기").assertDoesNotExist()
    }
}
