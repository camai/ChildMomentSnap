package com.jg.childmomentsnap.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** v3 초안을 원래 상태 그대로 보존한다. 이전이나 앱 재시작으로 분석을 요청하지 않는다. */
@Entity(tableName = "moment_draft_table")
data class MomentDraftEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "date")
    val date: String,
    @ColumnInfo(name = "image_path")
    val imagePath: String,
    @ColumnInfo(name = "story")
    val story: String,
    @ColumnInfo(name = "content")
    val content: String,
    @ColumnInfo(name = "emotion")
    val emotion: String? = null,
    @ColumnInfo(name = "suggestion")
    val suggestion: String? = null,
    @ColumnInfo(name = "suggestion_emotion")
    val suggestionEmotion: String? = null,
    @ColumnInfo(name = "status")
    val status: String,
    @ColumnInfo(name = "error")
    val error: String? = null,
    @ColumnInfo(name = "revision")
    val revision: Long = 0,
    @ColumnInfo(name = "attempt_count")
    val attemptCount: Int = 0,
    @ColumnInfo(name = "run_token") // 지금 분석을 맡은 작업의 표시. 분석 중일 때만 있다.
    val runToken: String? = null,
    @ColumnInfo(name = "saved_diary_id") // 일기를 지워도 남겨 다시 저장되지 않게 한다.
    val savedDiaryId: Long? = null
)
