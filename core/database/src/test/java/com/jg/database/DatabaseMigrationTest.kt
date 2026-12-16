package com.jg.database

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.room.BabyDatabase
import com.jg.childmomentsnap.database.room.DiaryDatabase
import com.jg.childmomentsnap.database.room.UserDatabase
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val FILE = "migration_test"
private const val DIARIES = "SELECT id, date, content, image_path, bgType, bgValue, " +
    "is_favorite, location, emotion FROM diary_table ORDER BY id"
private const val DRAFTS = "SELECT * FROM moment_draft_table ORDER BY id"
private const val USERS = "SELECT * FROM user_table ORDER BY id"
private const val BABIES = "SELECT * FROM baby_table ORDER BY id"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DatabaseMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun tearDown() {
        context.deleteDatabase(FILE)
    }

    @Test
    fun diaryV1PreservesAllColumns() = checkDiaries(1)

    @Test
    fun diaryV2PreservesAllColumns() = checkDiaries(2)

    @Test
    fun diaryV3PreservesDraftEditsAndSavedDiaryLinkWithoutDuplicatingRows() = checkDiaries(3)

    private fun checkDiaries(version: Int) {
        createDiaries(version)
        val diaries = readRows(DIARIES)
        val drafts = if (version == 3) readRows(DRAFTS) else emptyList()
        assertEquals(2, diaries.size)
        if (version == 3) assertEquals(3, drafts.size)

        repeat(2) {
            DiaryDatabase.builder(context, FILE).withDatabase { room ->
                val db = room.openHelper.writableDatabase
                assertEquals(5, db.version)
                assertEquals(diaries, db.query(DIARIES).rows())
                assertEquals(drafts, db.query(DRAFTS).rows())
                assertEquals(
                    List(diaries.size) { listOf(null, null, null) },
                    db.query("SELECT created_at_millis, author_id, family_id FROM diary_table").rows()
                )
            }
        }
    }

    @Test
    fun diaryV4KeepsOriginalMetadataAndDraftsPrivateWithoutGuessingChildren() {
        createDiaries(4)
        fileDatabase().use {
            it.execSQL(
                "UPDATE diary_table SET created_at_millis = 1796000000123, " +
                    "author_id = 'existing', family_id = 'original' WHERE id = 7"
            )
        }
        val columns = "SELECT id, date, content, image_path, bgType, bgValue, is_favorite, " +
            "location, emotion, created_at_millis, author_id, family_id FROM diary_table ORDER BY id"
        val diaries = readRows(columns)
        val drafts = readRows(DRAFTS)
        repeat(2) {
            DiaryDatabase.builder(context, FILE).withDatabase { room ->
                val db = room.openHelper.writableDatabase
                assertEquals(5, db.version)
                assertEquals(diaries, db.query(columns).rows())
                assertEquals(drafts, db.query(DRAFTS).rows())
                assertEquals(
                    List(2) { listOf(null, "0", "0", "PRIVATE", null) },
                    db.query(
                        "SELECT stable_id, revision, hidden, sync_state, remote_revision FROM diary_table"
                    ).rows()
                )
                assertTrue(db.query("SELECT * FROM journal_child").rows().isEmpty())
                assertTrue(db.query("SELECT * FROM journal_child_link").rows().isEmpty())
                assertTrue(db.query("PRAGMA foreign_key_check").rows().isEmpty())
            }
        }
    }

    @Test
    fun newDiaryStoresActualCreationTimeSeparatelyFromSelectedDate() = runTest {
        createDiaries(3)
        val entry = DiaryEntity(
            id = 19,
            date = "2026-01-01 00:00:00",
            content = "나중에 적은 일기",
            imagePath = "",
            createdAtMillis = 1796000000123L,
            authorId = "writer",
            familyId = "family"
        )
        DiaryDatabase.builder(context, FILE).withDatabase {
            it.diaryDao().insertDiary(entry)
        }
        DiaryDatabase.builder(context, FILE).withDatabase {
            assertEquals(entry, it.diaryDao().getDiaryById(entry.id))
        }
    }

    @Test
    fun userV1PreservesAllColumns() = checkUsers(1)

    @Test
    fun userV2PreservesAllColumns() = checkUsers(2)

    private fun checkUsers(version: Int) {
        createUsers(version)
        val users = readRows(USERS)
        assertEquals(2, users.size)
        repeat(2) {
            UserDatabase.builder(context, FILE).withDatabase {
                val db = it.openHelper.writableDatabase
                assertEquals(2, db.version)
                assertEquals(users, db.query(USERS).rows())
            }
        }
    }

    @Test
    fun babyV1PreservesItsOwnUsersAndChildRelationships() {
        createBabies()
        val users = readRows(USERS)
        val babies = readRows(BABIES)
        assertEquals(1, users.size)
        assertEquals(2, babies.size)
        repeat(2) {
            BabyDatabase.builder(context, FILE).withDatabase {
                val db = it.openHelper.writableDatabase
                assertEquals(users, db.query(USERS).rows())
                assertEquals(babies, db.query(BABIES).rows())
                assertTrue(db.query("PRAGMA foreign_key_check").rows().isEmpty())
            }
        }
    }

    @Test
    fun unknownDiaryVersionDoesNotWipeDiariesOrDrafts() {
        createDiaries(3)
        fileDatabase().use { it.version = 99 }
        checkFailedOpen(DiaryDatabase.builder(context, FILE), 99, DIARIES, DRAFTS)
    }

    @Test
    fun unknownUserVersionDoesNotWipeUsers() {
        createUsers(2)
        fileDatabase().use { it.version = 99 }
        checkFailedOpen(UserDatabase.builder(context, FILE), 99, USERS)
    }

    @Test
    fun unknownBabyVersionDoesNotWipeUsersOrBabies() {
        createBabies()
        fileDatabase().use { it.version = 99 }
        checkFailedOpen(BabyDatabase.builder(context, FILE), 99, USERS, BABIES)
    }

    @Test
    fun conflictingColumnRollsBackPreviousAlterStatementAndKeepsBothTables() {
        createDiaries(3)
        // 두 번째 ALTER가 실패하도록 만든다. 첫 번째 ALTER도 취소되어야 한다.
        fileDatabase().use { it.execSQL("ALTER TABLE diary_table ADD COLUMN author_id TEXT") }
        checkFailedOpen(
            DiaryDatabase.builder(context, FILE), 3,
            "PRAGMA table_info(diary_table)", "SELECT * FROM diary_table ORDER BY id", DRAFTS
        )
    }

    private fun checkFailedOpen(
        builder: RoomDatabase.Builder<out RoomDatabase>,
        version: Int,
        vararg queries: String
    ) {
        val before = queries.map(::readRows)
        builder.withDatabase { room ->
            assertTrue(runCatching { room.openHelper.writableDatabase }.isFailure)
        }
        fileDatabase().use { assertEquals(version, it.version) }
        assertEquals(before, queries.map(::readRows))
    }

    private fun createDiaries(version: Int) = createFile(DiaryDatabase::class.java, version) {
        execSQL(
            """
            INSERT INTO diary_table
              (id, date, content, image_path, bgType, bgValue, is_favorite, location, emotion) VALUES
              (7, '2026-02-01 10:00:00', '첫 줄
            ''둘째'' 줄', 'file:///moment_drafts/7.img', 'CUSTOM', 'background', 1, '놀이터', 'JOY,UNKNOWN'),
              (12, '2026-04-30 23:59:59', '', 'content://photos/12', NULL, NULL, 0, NULL, NULL)
            """.trimIndent()
        )
        if (version >= 3) {
            execSQL(
                """
                INSERT INTO moment_draft_table VALUES
                  ('saved', '2026-02-01', 'file:///moment_drafts/7.img', '확인한 문장', '수정한 본문',
                   'JOY', '원래 제안', 'CALM', 'SAVED', NULL, 6, 2, NULL, 7),
                  ('waiting', '2026-02-02', 'file:///moment_drafts/8.img', '', '오프라인 메모',
                   NULL, NULL, NULL, 'WAITING', 'NETWORK', 3, 1, NULL, NULL),
                  ('running', '2026-02-03', 'file:///moment_drafts/9.img', '전사', '작성 중',
                   NULL, NULL, NULL, 'ANALYZING', NULL, 4, 2, 'token', NULL)
                """.trimIndent()
            )
        }
    }

    private fun createUsers(version: Int) = createFile(UserDatabase::class.java, version) {
        execSQL(
            """
            INSERT INTO user_table VALUES
              (1, 'CUSTOM', '보호자', 'content://avatar/1', '첫째', '2021-01-10', 0, '2026-01-10'),
              (5, 'MOTHER', NULL, NULL, '둘째', '2027-02-10', 1, '2026-08-10')
            """.trimIndent()
        )
    }

    private fun createBabies() = createFile(BabyDatabase::class.java, 1) {
        execSQL(
            "INSERT INTO user_table VALUES " +
                "(1, 'FATHER', NULL, NULL, '하나', '2022-11-01', 0, '2025-01-01')"
        )
        execSQL(
            """
            INSERT INTO baby_table VALUES
              (3, 1, '하나', '2022-11-01', 0, 'content://avatar/3'),
              (4, 1, '두리', '2027-01-01', 1, NULL)
            """.trimIndent()
        )
    }

    /** 저장소에 내보낸 버전별 Room 스키마와 identity hash로 기존 설치본을 재현한다. */
    private fun createFile(type: Class<out RoomDatabase>, version: Int, seed: SQLiteDatabase.() -> Unit) {
        val path = "/${type.name}/$version.json"
        val source = checkNotNull(javaClass.getResourceAsStream(path)) { path }
        val schema = JSONObject(source.bufferedReader().use { it.readText() }).getJSONObject("database")
        assertEquals(version, schema.getInt("version"))
        fileDatabase().use { db ->
            val tables = schema.getJSONArray("entities")
            for (index in 0 until tables.length()) {
                val table = tables.getJSONObject(index)
                fun create(definition: JSONObject) {
                    val sql = definition.getString("createSql")
                    db.execSQL(sql.replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                create(table)
                val indices = table.optJSONArray("indices") ?: continue
                for (i in 0 until indices.length()) create(indices.getJSONObject(i))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
            db.seed()
        }
    }

    private fun fileDatabase() = context.openOrCreateDatabase(FILE, Context.MODE_PRIVATE, null)

    private fun readRows(query: String) = fileDatabase().use { it.rawQuery(query, null).rows() }

    private fun Cursor.rows(): List<List<String?>> = use {
        buildList {
            while (moveToNext()) add(List(columnCount) { column -> getString(column) })
        }
    }

    private inline fun <T : RoomDatabase> RoomDatabase.Builder<T>.withDatabase(block: (T) -> Unit) {
        val db = allowMainThreadQueries().build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }
}
