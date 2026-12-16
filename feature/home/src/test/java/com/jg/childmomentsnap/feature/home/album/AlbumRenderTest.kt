package com.jg.childmomentsnap.feature.home.album

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.ui.component.home.MomentsPanes
import com.jg.childmomentsnap.core.ui.component.home.MomentsShell
import com.jg.childmomentsnap.core.ui.component.home.MomentsTab
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme
import java.io.File
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AlbumRenderTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()
    private var dark by mutableStateOf(false)

    @Test
    fun lightAndDarkRenderTheSameMonthWithReadableNavigation() {
        showMonth()
        compose.onNodeWithText("첫 기록 · 1일").assertIsDisplayed()
        compose.onNodeWithText("최근 기록 · 15일").assertIsDisplayed()
        capture("light", 0xFFFDFBF6.toInt())
        compose.runOnIdle { dark = true }
        capture("dark", 0xFF141C1A.toInt())
    }

    @Test
    @Config(qualifiers = "w320dp-h800dp-xhdpi")
    fun smallWindowAtDoubleFontSizeRetainsLabels() {
        showMonth(fontScale = 2f)
        compose.onNodeWithText("일기").assertIsDisplayed()
        compose.onNodeWithText("가족").assertIsDisplayed()
        capture("large-text", 0xFFFDFBF6.toInt())
    }

    @Test
    @Config(qualifiers = "w840dp-h640dp-land-xhdpi")
    fun wideWindowDoesNotOpenAnEntryUntilSelected() {
        showMonth()
        compose.onNodeWithText("목록에서 일기를 선택해 주세요.").assertIsDisplayed()
        capture("wide", 0xFFF4F2EC.toInt())
    }

    private fun showMonth(fontScale: Float = 1f) {
        // design의 가상 가족 예시만 사용한다. 시안 폴더가 없는 빌드에서는 글만 있는 달을 검사한다.
        val samples = File("../../design/assets")
        val photos = listOf("tangerine", "blocks", "snow-ducks").mapNotNull { name ->
            val file = samples.resolve("$name.webp").takeIf { it.isFile } ?: return@mapNotNull null
            name to requireNotNull(BitmapFactory.decodeFile(file.absolutePath)).asImageBitmap()
        }.toMap()
        val month = YearMonth.of(2026, 12)
        val children = listOf(JournalChild("a", "하루"), JournalChild("b", "윤슬"))
        fun sample(day: Int, title: String, file: String = "", ids: List<Int> = listOf(0, 1)) =
            moment(title, month.atDay(day), ids.map(children::get), saved = if (file.isEmpty()) 1L else 2L)
                .copy(text = title, photo = file.takeIf { it in photos }.orEmpty())
        val entries = listOf(
            sample(1, "귤 한 송이", "tangerine", listOf(0)),
            sample(5, "도서관 가는 길"),
            sample(7, "먼저 잠든 날"),
            sample(10, "맨 위엔 빨간 지붕", "blocks", listOf(1)),
            sample(12, "혼자 신은 양말", ids = listOf(1)),
            sample(15, "오늘의 한마디", ids = listOf(0)),
            sample(15, "눈오리 세 마리", "snow-ducks")
        )
        compose.setContent {
            val density = Density(LocalDensity.current.density, fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                MomentsTheme(darkTheme = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        MomentsShell(MomentsTab.MONTH, canWrite = true, onSelect = {}, onWrite = {}) {
                            MomentsPanes(
                                showDetail = false,
                                list = {
                                    AlbumScreen(
                                        entries, children, month, null,
                                        onSelectChild = {}, onMonth = {}, onOpen = {}, onHidden = { _, _ -> },
                                        photo = { entry, modifier ->
                                            Image(
                                                photos.getValue(entry.photo), null, modifier,
                                                contentScale = ContentScale.Crop
                                            )
                                        }
                                    )
                                },
                                detail = { error("선택하기 전에 일기를 열었습니다.") }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun capture(name: String, expectedSurface: Int) {
        compose.onNode(hasText("돌아보기") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("6일 동안 남긴 일기 7개").assertIsDisplayed()
        // Robolectric에서는 실제 디스플레이의 PixelCopy 콜백을 기다리지 않고 같은 View를 그린다.
        val image = compose.runOnIdle {
            val root = requireNotNull(compose.activity.findViewById<View>(android.R.id.content))
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            bitmap
        }
        val directory = File("build/reports/moments").apply { mkdirs() }
        directory.resolve("album-$name.png").outputStream().use {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        assertEquals(expectedSurface, image.getPixel(4, 4))
    }
}
