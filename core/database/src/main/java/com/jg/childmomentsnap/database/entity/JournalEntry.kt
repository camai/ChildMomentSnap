package com.jg.childmomentsnap.database.entity

import androidx.room.Embedded
import androidx.room.Junction
import androidx.room.Relation

data class JournalEntry(
    @Embedded val diary: DiaryEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = JournalChildLink::class,
            parentColumn = "diary_id",
            entityColumn = "child_id"
        )
    )
    val children: List<JournalChildEntity>
)
