package com.smsagent.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SmsMessageEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class SmsAgentDatabase : RoomDatabase() {

    abstract fun smsMessageDao(): SmsMessageDao

    companion object {
        @Volatile
        private var instance: SmsAgentDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN systemSmsId INTEGER DEFAULT NULL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN simSlot INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN appPackage TEXT DEFAULT NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_source_receivedAtMillis` ON `sms_messages` (`source`, `receivedAtMillis`)")
            }
        }

        fun get(context: Context): SmsAgentDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SmsAgentDatabase::class.java,
                    "sms_agent.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
