package com.jg.childmomentsnap.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class DiaryPhotoDao {
    @Query(
        "SELECT image_path FROM diary_table WHERE image_path != '' " +
            "UNION SELECT image_path FROM moment_draft_table WHERE image_path != ''"
    )
    abstract suspend fun references(): List<String>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM diary_table WHERE image_path = :path) " +
            "OR EXISTS(SELECT 1 FROM moment_draft_table WHERE image_path = :path)"
    )
    abstract suspend fun referenced(path: String): Boolean

    @Query("UPDATE diary_table SET image_path = :copy WHERE image_path = :original")
    protected abstract suspend fun replaceDiaries(original: String, copy: String): Int

    @Query("UPDATE moment_draft_table SET image_path = :copy WHERE image_path = :original")
    protected abstract suspend fun replaceDrafts(original: String, copy: String): Int

    // 다른 파일로 바뀐 행은 건드리지 않는다. 자동 이전은 같은 원본을 쓰는 초안도 함께 갱신한다.
    @Transaction
    open suspend fun preserve(original: String, copy: String): Int =
        replaceDiaries(original, copy) + replaceDrafts(original, copy)
}
