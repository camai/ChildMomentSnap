package com.jg.childmomentsnap.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.jg.childmomentsnap.database.entity.MomentDraftEntity
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.entity.JournalChildEntity
import com.jg.childmomentsnap.database.entity.JournalChildLink
import com.jg.childmomentsnap.database.entity.JournalEntry
import java.util.UUID
import kotlinx.coroutines.flow.Flow

private val syncStates = setOf(
    "PRIVATE", "SHARE_PENDING", "SHARE_UNCERTAIN", "WITHDRAW_PENDING", "SHARED", "EDIT_PENDING",
    "PRIVATE_PENDING", "DELETE_PENDING"
)

@Dao
abstract class JournalDao {
    @Transaction
    @Query("SELECT * FROM diary_table ORDER BY date DESC, created_at_millis DESC, id DESC")
    abstract fun observeEntries(): Flow<List<JournalEntry>>

    @Query("SELECT * FROM journal_child ORDER BY nickname, id")
    abstract fun observeChildren(): Flow<List<JournalChildEntity>>

    @Transaction
    @Query("SELECT * FROM diary_table WHERE id = :id")
    abstract suspend fun findEntry(id: Long): JournalEntry?

    @Query("SELECT * FROM journal_child WHERE id = :id")
    abstract suspend fun findChild(id: String): JournalChildEntity?

    @Query("SELECT * FROM diary_table WHERE author_id = :author AND family_id IS NOT NULL AND sync_state != 'PRIVATE'")
    abstract suspend fun ownedShared(author: String): List<DiaryEntity>

    @Query("DELETE FROM diary_table WHERE author_id = :author")
    abstract suspend fun removeAccountEntries(author: String)

    @Query("DELETE FROM journal_child WHERE owner_id = :author AND family_id IS NULL")
    abstract suspend fun removeAccountChildren(author: String)

    @Transaction
    open suspend fun clearAccount(author: String) {
        removeAccountEntries(author)
        removeAccountChildren(author)
        removeUnusedRemoteChildren()
    }

    @Query("SELECT * FROM moment_draft_table WHERE saved_diary_id IS NULL AND status != 'SAVED' ORDER BY date DESC")
    abstract fun observeDrafts(): Flow<List<MomentDraftEntity>>

    @Query("SELECT image_path FROM moment_draft_table WHERE id = :id AND saved_diary_id IS NULL AND status != 'SAVED'")
    abstract suspend fun unsavedDraftPhoto(id: String): String?

    // 같은 주소를 다시 골라 복구한 초안만 사본을 가리킨다. 다른 사진으로 바꿔도 원래 초안은 남긴다.
    @Query("UPDATE moment_draft_table SET saved_diary_id=:entryId, status='SAVED', run_token=NULL, " +
        "image_path = CASE WHEN image_path = :reselectedPath THEN :savedPhoto ELSE image_path END " +
        "WHERE id=:draftId AND saved_diary_id IS NULL AND status != 'SAVED'")
    abstract suspend fun markSaved(draftId: String, entryId: Long, reselectedPath: String?, savedPhoto: String): Int

    @Query("SELECT * FROM journal_child WHERE family_id IS NULL")
    abstract suspend fun localChildren(): List<JournalChildEntity>

    @Upsert
    abstract suspend fun refreshChildren(items: List<JournalChildEntity>)

    @Query("DELETE FROM journal_child WHERE family_id IS NOT NULL AND " +
        "NOT EXISTS (SELECT 1 FROM journal_child_link WHERE child_id = journal_child.id)")
    abstract suspend fun removeUnusedRemoteChildren()

    @Query("UPDATE diary_table SET sync_state='SHARE_UNCERTAIN' WHERE id=:id AND revision=:revision " +
        "AND sync_state='SHARE_PENDING' AND mutation_id=:request")
    abstract suspend fun markSending(id: Long, revision: Long, request: String): Int

    @Query("UPDATE diary_table SET sync_state='WITHDRAW_PENDING', mutation_id=:request, " +
        "revision=revision+1 WHERE id=:id AND revision=:revision AND sync_state='SHARE_UNCERTAIN'")
    abstract suspend fun startWithdraw(id: Long, revision: Long, request: String): Int

    @Query("UPDATE diary_table SET family_id=NULL, stable_id=:privateId, mutation_id=NULL, server_photo=NULL, " +
        "sync_state='PRIVATE', remote_revision=NULL, revision=revision+1 WHERE id=:id AND revision=:revision")
    abstract suspend fun makePrivate(id: Long, revision: Long, privateId: String): Int

    @Query("DELETE FROM journal_child_link WHERE diary_id=:entryId AND child_id IN " +
        "(SELECT id FROM journal_child WHERE family_id IS NOT NULL)")
    abstract suspend fun unlinkFamily(entryId: Long)

    @Insert
    abstract suspend fun addChild(child: JournalChildEntity)

    /** 원문과 아이 연결을 함께 바꾼다. 저장 도중 아이가 사라져도 이전 내용은 남는다. */
    @Transaction
    open suspend fun saveEntry(diary: DiaryEntity, childIds: List<String>): Long {
        require(diary.syncState in syncStates)
        require(diary.stableId == null || diary.stableId.isNotBlank())
        val ids = childIds.distinct()
        val id = if (diary.id == 0L) {
            require(ids.isNotEmpty())
            insertDiary(diary.copy(stableId = diary.stableId ?: UUID.randomUUID().toString()))
        } else {
            val current = checkNotNull(findEntry(diary.id))
            val previous = current.diary
            check(previous.revision == diary.revision)
            check(previous.stableId == null || previous.stableId == diary.stableId)
            // 예전 미분류 글은 아이를 정하지 않아도 비공개로 수정할 수 있다.
            require(ids.isNotEmpty() || (
                current.children.isEmpty() && previous.syncState == "PRIVATE" && diary.syncState == "PRIVATE"
            ))
            // 회고 숨김은 별도 설정이다. 이전에 열어 둔 편집 화면으로 덮어쓰지 않는다.
            val updated = diary.copy(revision = previous.revision + 1, hidden = previous.hidden)
            check(updateDiary(updated) == 1)
            clearLinks(diary.id)
            diary.id
        }
        if (ids.isNotEmpty()) insertLinks(ids.map { JournalChildLink(id, it) })
        return id
    }

    @Query("DELETE FROM diary_table WHERE id = :id AND revision = :revision")
    abstract suspend fun removeEntry(id: Long, revision: Long): Int

    @Query("UPDATE diary_table SET hidden = :hidden WHERE id = :id")
    abstract suspend fun setHidden(id: Long, hidden: Boolean): Int

    @Insert
    protected abstract suspend fun insertDiary(diary: DiaryEntity): Long

    @Update
    protected abstract suspend fun updateDiary(diary: DiaryEntity): Int

    @Query("DELETE FROM journal_child_link WHERE diary_id = :diaryId")
    protected abstract suspend fun clearLinks(diaryId: Long)

    @Insert
    protected abstract suspend fun insertLinks(links: List<JournalChildLink>)
}
