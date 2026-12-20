package com.maisonrguig.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DeviceSettingsEntity::class,
        ReferenceCounterEntity::class,
        OrderEntity::class,
        OrderLineEntity::class,
        PassageRequestEntity::class,
        OutboxCommandEntity::class,
        StaffEntity::class,
        TeamEntity::class,
        SyncStateEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun localRecordDao(): LocalRecordDao

    abstract fun outboxDao(): OutboxDao

    abstract fun directoryDao(): DirectoryDao

    abstract fun syncStateDao(): SyncStateDao

    companion object {
        const val FILE_NAME = "maison-rguig.db"

        /**
         * Opens the on-device database. No destructive migration fallback: local orders that have not
         * synced yet must never be wiped by a schema change.
         */
        fun open(context: Context, fileName: String = FILE_NAME): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, fileName)
                .addMigrations(*MIGRATIONS)
                .build()

        /**
         * v1 → v2: shared-backend sync. Adds who took or assigned each record, where a record came
         * from, the downloaded staff directory, and the sync position. Existing rows are kept.
         * Commands queued by v1 carry no acting staff member; the server refuses them
         * (UNSUPPORTED_SCHEMA_VERSION) and they stay visible as needing attention.
         */
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE device_settings ADD COLUMN serverTabletId TEXT")
                    db.execSQL("ALTER TABLE device_settings ADD COLUMN tabletKind TEXT")
                    db.execSQL("ALTER TABLE device_settings ADD COLUMN enrolledAtEpochMs INTEGER")
                    db.execSQL("ALTER TABLE orders ADD COLUMN takenByStaffId TEXT")
                    db.execSQL("ALTER TABLE orders ADD COLUMN origin TEXT NOT NULL DEFAULT 'LOCAL'")
                    db.execSQL("ALTER TABLE orders ADD COLUMN serverSeq INTEGER")
                    db.execSQL("ALTER TABLE order_lines ADD COLUMN assignedByStaffId TEXT")
                    db.execSQL("ALTER TABLE passage_requests ADD COLUMN createdByStaffId TEXT")
                    db.execSQL("ALTER TABLE passage_requests ADD COLUMN origin TEXT NOT NULL DEFAULT 'LOCAL'")
                    db.execSQL("ALTER TABLE passage_requests ADD COLUMN serverSeq INTEGER")
                    db.execSQL("ALTER TABLE outbox_commands ADD COLUMN lastErrorCode TEXT")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `staff_directory` (`id` TEXT NOT NULL, `displayName` TEXT NOT NULL, " +
                            "`active` INTEGER NOT NULL, `roles` TEXT NOT NULL, `teamCodes` TEXT NOT NULL, `pinHash` TEXT, " +
                            "PRIMARY KEY(`id`))",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `teams` (`code` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                            "`active` INTEGER NOT NULL, PRIMARY KEY(`code`))",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `sync_state` (`id` INTEGER NOT NULL, `lastPulledSeq` INTEGER NOT NULL, " +
                            "`lastAttemptAtEpochMs` INTEGER, `lastSuccessAtEpochMs` INTEGER, `lastProblem` TEXT, " +
                            "PRIMARY KEY(`id`))",
                    )
                }
            }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
    }
}
