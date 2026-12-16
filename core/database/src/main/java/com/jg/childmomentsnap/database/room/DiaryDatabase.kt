package com.jg.childmomentsnap.database.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jg.childmomentsnap.database.dao.DiaryDao
import com.jg.childmomentsnap.database.dao.DiaryPhotoDao
import com.jg.childmomentsnap.database.dao.JournalDao
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.entity.JournalChildEntity
import com.jg.childmomentsnap.database.entity.JournalChildLink
import com.jg.childmomentsnap.database.entity.MomentDraftEntity

@Database(
    entities = [
        DiaryEntity::class, MomentDraftEntity::class,
        JournalChildEntity::class, JournalChildLink::class
    ],
    version = 5,
    exportSchema = true
)
abstract class DiaryDatabase : RoomDatabase() {

    abstract fun diaryDao(): DiaryDao
    abstract fun diaryPhotoDao(): DiaryPhotoDao
    abstract fun journalDao(): JournalDao

    companion object {
        const val DATABASE_NAME = "diary_db"

        // 버전 1과 2는 스키마(identityHash)가 같아 바꿀 것이 없다.
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        // 기존 v3 설치본과 동일한 초안 테이블을 추가한다.
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `moment_draft_table` (" +
                        "`id` TEXT NOT NULL, " +
                        "`date` TEXT NOT NULL, " +
                        "`image_path` TEXT NOT NULL, " +
                        "`story` TEXT NOT NULL, " +
                        "`content` TEXT NOT NULL, " +
                        "`emotion` TEXT, " +
                        "`suggestion` TEXT, " +
                        "`suggestion_emotion` TEXT, " +
                        "`status` TEXT NOT NULL, " +
                        "`error` TEXT, " +
                        "`revision` INTEGER NOT NULL, " +
                        "`attempt_count` INTEGER NOT NULL, " +
                        "`run_token` TEXT, " +
                        "`saved_diary_id` INTEGER, " +
                        "PRIMARY KEY(`id`))"
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `diary_table` ADD COLUMN `created_at_millis` INTEGER")
                db.execSQL("ALTER TABLE `diary_table` ADD COLUMN `author_id` TEXT")
                db.execSQL("ALTER TABLE `diary_table` ADD COLUMN `family_id` TEXT")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 이전 기록은 비공개·미분류로 둔다. SQLite의 UNIQUE 인덱스는 여러 NULL을 허용한다.
                db.execSQL("ALTER TABLE diary_table ADD COLUMN stable_id TEXT")
                db.execSQL("ALTER TABLE diary_table ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_table ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diary_table ADD COLUMN sync_state TEXT NOT NULL DEFAULT 'PRIVATE'")
                db.execSQL("ALTER TABLE diary_table ADD COLUMN remote_revision INTEGER")
                db.execSQL("ALTER TABLE diary_table ADD COLUMN mutation_id TEXT")
                db.execSQL("ALTER TABLE diary_table ADD COLUMN server_photo TEXT")
                db.execSQL("CREATE UNIQUE INDEX index_diary_table_stable_id ON diary_table(stable_id)")
                db.execSQL(
                    """
                    CREATE TABLE journal_child (
                        id TEXT NOT NULL PRIMARY KEY,
                        nickname TEXT NOT NULL,
                        family_id TEXT,
                        owner_id TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE journal_child_link (
                        diary_id INTEGER NOT NULL,
                        child_id TEXT NOT NULL,
                        PRIMARY KEY(diary_id, child_id),
                        FOREIGN KEY(diary_id) REFERENCES diary_table(id) ON DELETE CASCADE,
                        FOREIGN KEY(child_id) REFERENCES journal_child(id) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX index_journal_child_link_child_id ON journal_child_link(child_id)")
            }
        }

        @Volatile
        private var Instance: DiaryDatabase? = null

        fun getInstance(context: Context): DiaryDatabase {
            return Instance ?: synchronized(this) {
                Instance ?: builder(context, DATABASE_NAME)
                    .build()
                    .also { Instance = it }
            }
        }

        /**
         * 마이그레이션 검사도 실제 설정을 쓰도록 나눠 둔다.
         * 일기가 지워지지 않도록 destructive migration은 쓰지 않는다.
         */
        internal fun builder(context: Context, name: String): RoomDatabase.Builder<DiaryDatabase> =
            Room.databaseBuilder(
                context = context.applicationContext,
                klass = DiaryDatabase::class.java,
                name = name
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
    }
}
