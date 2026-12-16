package com.jg.childmomentsnap.database.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jg.childmomentsnap.database.dao.UserDao
import com.jg.childmomentsnap.database.entity.UserEntity

@Database(
    entities = [UserEntity::class],
    version = 2,
    exportSchema = true
)
abstract class UserDatabase : RoomDatabase() {

    abstract fun userDao(): UserDao

    companion object {
        const val DATABASE_NAME = "user_db"

        // 사용자 DB v1과 v2의 테이블과 인덱스는 동일하다.
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        @Volatile
        private var Instance: UserDatabase? = null

        fun getInstance(context: Context): UserDatabase {
            return Instance ?: synchronized(this) {
                Instance ?: builder(context, DATABASE_NAME)
                    .build()
                    .also { Instance = it }
            }
        }

        internal fun builder(context: Context, name: String): RoomDatabase.Builder<UserDatabase> =
            Room.databaseBuilder(
                context = context.applicationContext,
                klass = UserDatabase::class.java,
                name = name
            ).addMigrations(MIGRATION_1_2)
    }
}
