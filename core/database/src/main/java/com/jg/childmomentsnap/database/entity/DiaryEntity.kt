package com.jg.childmomentsnap.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "diary_table",
    indices = [Index(value = ["stable_id"], unique = true)]
)
data class DiaryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "date")
    val date: String,
    @ColumnInfo(name = "content")
    val content: String,
    @ColumnInfo(name = "image_path")
    val imagePath: String,
    @ColumnInfo(name = "bgType") // 배경 타입 ("PRESET", "CUSTOM") (추후)
    val bgType: String? = null,
    @ColumnInfo(name = "bgValue") // 배경 리소스 ID 또는 파일 경로 (추후)
    val bgValue: String? = null,
    @ColumnInfo(name = "is_favorite")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "location") // 장소
    val location: String? = null,
    @ColumnInfo(name = "emotion") // 감정
    val emotion: String? = null,
    // 기록일(date)과 실제 작성 시각은 다를 수 있다. 이전 기록의 시각과 소유자는 추정하지 않는다.
    @ColumnInfo(name = "created_at_millis")
    val createdAtMillis: Long? = null,
    @ColumnInfo(name = "author_id")
    val authorId: String? = null,
    @ColumnInfo(name = "family_id")
    val familyId: String? = null,
    @ColumnInfo(name = "stable_id")
    val stableId: String? = null,
    @ColumnInfo(defaultValue = "0")
    val revision: Long = 0,
    @ColumnInfo(defaultValue = "0")
    val hidden: Boolean = false,
    @ColumnInfo(name = "sync_state", defaultValue = "'PRIVATE'")
    val syncState: String = "PRIVATE",
    @ColumnInfo(name = "remote_revision")
    val remoteRevision: Long? = null,
    @ColumnInfo(name = "mutation_id")
    val mutationId: String? = null,
    @ColumnInfo(name = "server_photo")
    val serverPhoto: String? = null
)
