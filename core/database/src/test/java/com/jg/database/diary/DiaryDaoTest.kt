package com.jg.database.diary

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.core.model.EmotionKey
import com.jg.childmomentsnap.database.dao.DiaryDao
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import junit.framework.TestCase.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.robolectric.annotation.Config
import kotlin.test.DefaultAsserter.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DiaryDaoTest {

    private lateinit var database: DiaryDatabase
    private lateinit var diaryDao: DiaryDao

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, DiaryDatabase::class.java)
            .allowMainThreadQueries() // 테스트 환경이므로 메인 스레드 쿼리 허용
            .build()

        diaryDao = database.diaryDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `일기를_저장한_일기가_삭제가_되는지_점검한다`() = runTest {
        val targetDate = "2026-02-26"

        val todayDiary = DiaryEntity(
            id = 1,
            date = "$targetDate 14:30:00",
            content = "오늘 놀이터에 다녀옴",
            imagePath = "",
            emotion = EmotionKey.JOY.name
        )

        val today2Diary = DiaryEntity(
            id = 2,
            date = "$targetDate 14:30:00",
            content = "오늘 놀이터에 다녀옴",
            imagePath = "",
            emotion = EmotionKey.JOY.name
        )

        diaryDao.insertDiary(todayDiary)
        diaryDao.insertDiary(today2Diary)

        // When (실행)
        val startDate = "$targetDate 00:00:00"
        val endDate = "$targetDate 23:59:59"
        diaryDao.deleteDiary(todayDiary)
        val result = diaryDao.getDiaryListByDate(startDate, endDate)

        // Then (검증)
        // 조회된 리스트의 크기가 1개여야 한다 (오늘 날짜 1개만)
        assertEquals(1, result.size)

        diaryDao.deleteDiary(today2Diary)
        val result2 = diaryDao.getDiaryListByDate(startDate, endDate)

        // Then (검증)
        // 조회된 리스트의 크기가 1개여야 한다 (오늘 날짜 1개만)
        assertEquals(0, result2.size)
    }

    @Test
    fun `선택한_날짜_일기가_있으면_리스트를_반환한다`() = runTest {
        val targetDate = "2026-02-24"
        val todayDiary = DiaryEntity(
            id = 1,
            date = "$targetDate 14:30:00",
            content = "오늘 놀이터에 다녀옴",
            imagePath = "",
            bgType = "COLOR",
            bgValue = "놀이터",
            isFavorite = true,
            emotion = EmotionKey.JOY.name
        )
        val yesterdayDiary = DiaryEntity(
            id = 2,
            date = "2026-02-23 10:00:00",
            content = "어제 낮잠을 잠",
            imagePath = "",
            bgType = "COLOR",
            bgValue = "집",
            isFavorite = false,
            emotion = EmotionKey.CALM.name
        )

        diaryDao.insertDiary(todayDiary)
        diaryDao.insertDiary(yesterdayDiary)

        // When (실행)
        val startDate = "$targetDate 00:00:00"
        val endDate = "$targetDate 23:59:59"
        val result = diaryDao.getDiaryListByDate(startDate, endDate)

        // Then (검증)
        // 조회된 리스트의 크기가 1개여야 한다 (오늘 날짜 1개만)
        assertEquals(1, result.size)
    }

    @Test
    fun `선택한_날짜가_일기가 없으면_빈_리스트를_반환한다`() = runTest {
        val existingDiary = DiaryEntity(
            id = 1,
            date = "2026-02-24 14:30:00",
            content = "오늘 일기",
            imagePath = "",
            bgType = "",
            bgValue = "",
            isFavorite = false,
            emotion = EmotionKey.JOY.name
        )
        diaryDao.insertDiary(diary = existingDiary)

        // 데이터가 없는 내일 날짜로 조회 시도
        val targetDate = "2026-02-25"
        val startDate = "$targetDate 00:00:00"
        val endDate = "$targetDate 23:59:59"
        val emptyResult = diaryDao.getDiaryListByDate(startDate, endDate)
        assertTrue("해당 날짜에 데이터가 없으므로 리스트는 비어있어야 합니다.", emptyResult.isEmpty())

    }

    @Test
    fun `선택한_피드에_좋아요_클릭하여_상태_확인한다` () = runTest {
        val existingDiary = DiaryEntity(
            id = 1,
            date = "2026-02-24 14:30:00",
            content = "오늘 일기",
            imagePath = "",
            bgType = "",
            bgValue = "",
            isFavorite = false,
            emotion = EmotionKey.JOY.name
        )
        diaryDao.insertDiary(diary = existingDiary)

        diaryDao.updateFavoriteStatus(1, true)
        val updatedDiary = diaryDao.getFavoriteDiaryList()
        assertEquals(true, updatedDiary.size == 1)
    }

    @Test
    fun `ID로_단건_조회하고_없는_ID는_null을_반환한다`() = runTest {
        val diary = DiaryEntity(id = 12, date = "2026-12-01 13:00:00", content = "원본", imagePath = "")
        diaryDao.insertDiary(diary)
        assertEquals(diary, diaryDao.getDiaryById(12))
        assertNull(diaryDao.getDiaryById(13))
        assertNull(diaryDao.getDiaryById(0))
        assertNull(diaryDao.getDiaryById(-1))
    }

    @Test
    fun `본문_수정은_다른_열과_행수를_보존한다`() = runTest {
        val original = DiaryEntity(
            id = 12, date = "2026-12-01 13:00:00", content = "원본",
            imagePath = "/photos/original.jpg", bgType = "CUSTOM", bgValue = "background",
            isFavorite = true, location = "놀이터", emotion = "JOY,UNKNOWN_FUTURE_EMOTION"
        )
        val other = original.copy(id = 13, content = "다른 일기")
        diaryDao.insertDiary(original)
        diaryDao.insertDiary(other)

        assertEquals(1, diaryDao.updateDiaryContent(12, "수정한 본문"))
        assertEquals(original.copy(content = "수정한 본문"), diaryDao.getDiaryById(12))
        assertEquals(other, diaryDao.getDiaryById(13))
        assertEquals(2, diaryDao.getDiaryList("2026-12").size)
    }

    @Test
    fun `삭제된_ID와_유효하지_않은_ID의_수정은_행을_생성하지_않는다`() = runTest {
        val original = DiaryEntity(id = 12, date = "2026-12-01 13:00:00", content = "원본", imagePath = "")
        diaryDao.insertDiary(original)
        diaryDao.deleteDiary(original)
        assertEquals(0, diaryDao.updateDiaryContent(12, "수정"))
        assertEquals(0, diaryDao.updateDiaryContent(0, "수정"))
        assertEquals(0, diaryDao.updateDiaryContent(-1, "수정"))
        assertNull(diaryDao.getDiaryById(12))
        assertEquals(0, diaryDao.getDiaryList("2026-12").size)
    }

    @Test
    fun `사진_없는_새_일기가_양수_ID로_저장되어_날짜별로_조회된다`() = runTest {
        val original = DiaryEntity(date = "2026-12-01 13:00:00", content = "직접 쓴 일기", imagePath = "")
        diaryDao.insertDiary(original)
        val diaries = diaryDao.getDiaryListByDate("2026-12-01 00:00:00", "2026-12-01 23:59:59")
        assertEquals(1, diaries.size)
        val saved = diaries.single()
        assertTrue("새 ID는 양수여야 합니다", saved.id > 0)
        assertEquals(original.copy(id = saved.id), saved)
        assertEquals(saved, diaryDao.getDiaryById(saved.id))
    }

    @Test
    fun `본문_수정이_검색_Flow에_반영되고_검색어가_사라지면_결과에서_빠진다`() = runTest {
        val events = Channel<List<DiaryEntity>>(Channel.UNLIMITED)
        val collector = backgroundScope.launch {
            diaryDao.searchDiary("놀이터").collect { events.send(it) }
        }
        assertEquals(emptyList<DiaryEntity>(), events.receive())
        val original = DiaryEntity(id = 12, date = "2026-12-01 13:00:00", content = "놀이터에 갔다", imagePath = "")
        diaryDao.insertDiary(original)
        var result = events.receive()
        while (result != listOf(original)) result = events.receive()
        assertEquals(listOf(original), result)

        diaryDao.updateDiaryContent(12, "놀이터에서 친구를 만났다")
        val edited = original.copy(content = "놀이터에서 친구를 만났다")
        result = events.receive()
        while (result != listOf(edited)) result = events.receive()
        assertEquals(listOf(edited), result)

        diaryDao.updateDiaryContent(12, "집에서 쉬었다")
        result = events.receive()
        while (result.isNotEmpty()) result = events.receive()
        assertEquals(emptyList<DiaryEntity>(), result)
        assertEquals("집에서 쉬었다", diaryDao.getDiaryById(12)?.content)
        collector.cancel()
        events.close()
    }
}
