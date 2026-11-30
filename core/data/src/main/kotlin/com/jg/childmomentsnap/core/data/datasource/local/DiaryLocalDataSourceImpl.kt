package com.jg.childmomentsnap.core.data.datasource.local

import com.jg.childmomentsnap.database.dao.DiaryDao
import com.jg.childmomentsnap.database.entity.DiaryEntity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class DiaryLocalDataSourceImpl @Inject constructor(
    private val diaryDao: DiaryDao
) : DiaryLocalDataSource {

    override suspend fun getDiaryById(id: Long): DiaryEntity? = diaryDao.getDiaryById(id)

    override suspend fun updateDiaryContent(id: Long, content: String): Int =
        diaryDao.updateDiaryContent(id, content)

    override suspend fun insertDiary(diary: DiaryEntity) {
        diaryDao.insertDiary(diary)
    }

    override suspend fun updateDiary(diary: DiaryEntity) {
        diaryDao.updateDiary(diary)
    }

    override suspend fun deleteDiary(diary: DiaryEntity) {
        diaryDao.deleteDiary(diary)
    }

    override suspend fun updateFavoriteStatus(id: Long, isFavorite: Boolean) {
        diaryDao.updateFavoriteStatus(id, isFavorite)
    }

    override suspend fun getDiaryList(yearMonth: String): List<DiaryEntity> {
        return diaryDao.getDiaryList(yearMonth)
    }

    override suspend fun getDiaryListByDate(startDate: String, endDate: String): List<DiaryEntity> {
        return diaryDao.getDiaryListByDate(startDate, endDate)
    }

    override suspend fun getFavoriteDiaryList(): List<DiaryEntity> {
        return diaryDao.getFavoriteDiaryList()
    }

    override fun searchDiary(query: String): Flow<List<DiaryEntity>> {
        return diaryDao.searchDiary(query)
    }
}
