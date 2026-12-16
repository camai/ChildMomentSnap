package com.jg.childmomentsnap.core.data.datasource.local

import com.jg.childmomentsnap.core.data.photo.DiaryPhotoStore
import com.jg.childmomentsnap.database.dao.DiaryDao
import com.jg.childmomentsnap.database.entity.DiaryEntity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class DiaryLocalDataSourceImpl @Inject constructor(
    private val diaryDao: DiaryDao,
    private val photos: DiaryPhotoStore
) : DiaryLocalDataSource {

    override suspend fun getDiaryById(id: Long): DiaryEntity? = diaryDao.getDiaryById(id)

    override suspend fun updateDiaryContent(id: Long, content: String): Int =
        diaryDao.updateDiaryContent(id, content)

    override suspend fun insertDiary(diary: DiaryEntity) {
        photos.write(diary.imagePath) { path ->
            diaryDao.insertDiary(
                diary.copy(imagePath = path, createdAtMillis = diary.createdAtMillis ?: System.currentTimeMillis())
            )
        }
    }

    override suspend fun updateDiary(diary: DiaryEntity) {
        val current = requireNotNull(diaryDao.getDiaryById(diary.id))
        photos.write(diary.imagePath, current.imagePath) { path ->
            diaryDao.updateDiary(current.copy(content = diary.content, imagePath = path, isFavorite = diary.isFavorite))
        }
    }

    override suspend fun deleteDiary(diary: DiaryEntity) {
        val current = diaryDao.getDiaryById(diary.id) ?: return
        photos.write("", current.imagePath) { diaryDao.deleteDiary(current) }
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
