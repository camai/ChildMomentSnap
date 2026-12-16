package com.jg.childmomentsnap.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "journal_child")
data class JournalChildEntity(
    @PrimaryKey val id: String,
    val nickname: String,
    @ColumnInfo(name = "family_id") val familyId: String? = null,
    @ColumnInfo(name = "owner_id") val ownerId: String? = null
)

@Entity(
    tableName = "journal_child_link",
    primaryKeys = ["diary_id", "child_id"],
    foreignKeys = [
        ForeignKey(
            entity = DiaryEntity::class,
            parentColumns = ["id"],
            childColumns = ["diary_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = JournalChildEntity::class,
            parentColumns = ["id"],
            childColumns = ["child_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["child_id"])]
)
data class JournalChildLink(
    @ColumnInfo(name = "diary_id") val diaryId: Long,
    @ColumnInfo(name = "child_id") val childId: String
)
