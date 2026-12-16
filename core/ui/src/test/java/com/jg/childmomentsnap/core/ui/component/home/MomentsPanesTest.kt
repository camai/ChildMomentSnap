package com.jg.childmomentsnap.core.ui.component.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MomentsPanesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private var open by mutableStateOf(false)

    @Test
    @Config(qualifiers = "w839dp-h600dp-land")
    fun compactWindowSwapsListAndDetail() {
        show()
        compose.onNodeWithTag("list").assertIsDisplayed()
        compose.onNodeWithTag("original").assertDoesNotExist()
        compose.onNodeWithText("목록에서 일기를 선택해 주세요.").assertDoesNotExist()
        compose.onNodeWithText("열기").performClick()
        compose.onNodeWithTag("list").assertDoesNotExist()
        compose.onNodeWithTag("original").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h600dp-land")
    fun wideWindowRetainsListBesideDetailEvenWithRail() {
        show()
        compose.onNodeWithText("목록에서 일기를 선택해 주세요.").assertIsDisplayed()
        compose.onNodeWithTag("original").assertDoesNotExist()
        compose.onNodeWithText("열기").performClick()
        val list = compose.onNodeWithTag("list").assertIsDisplayed().getUnclippedBoundsInRoot()
        val original = compose.onNodeWithTag("original").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(list.left > 0.dp)
        assertTrue(list.right <= original.left)
        compose.runOnIdle { open = false }
        compose.onNodeWithTag("original").assertDoesNotExist()
        compose.onNodeWithText("목록에서 일기를 선택해 주세요.").assertIsDisplayed()
    }

    private fun show() {
        compose.setContent {
            MomentsTheme {
                MomentsShell(
                    selected = MomentsTab.MONTH,
                    canWrite = false,
                    onSelect = {},
                    onWrite = {}
                ) {
                    MomentsPanes(
                        showDetail = open,
                        list = {
                            Box(Modifier.fillMaxSize().testTag("list")) {
                                Button(onClick = { open = true }) { Text("열기") }
                            }
                        },
                        detail = { Box(Modifier.fillMaxSize().testTag("original")) }
                    )
                }
            }
        }
    }
}
