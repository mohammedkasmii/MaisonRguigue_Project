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
        WorkItemEntity::class,
        CatalogueItemEntity::class,
        OnlineActionEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun localRecordDao(): LocalRecordDao

    abstract fun outboxDao(): OutboxDao

    abstract fun directoryDao(): DirectoryDao

    abstract fun syncStateDao(): SyncStateDao

    abstract fun workItemDao(): WorkItemDao

    abstract fun catalogueDao(): CatalogueDao

    abstract fun onlineActionDao(): OnlineActionDao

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
         * from, the downloaded staff directory, production work items, and the sync position.
         * Existing rows are kept.
         *
         * Limitation: commands queued by v1 do not name the person who acted, so the server cannot
         * accept them. They are marked here as refused with [LEGACY_V1_CODE] and are never sent: the
         * records stay on this tablet only, shown as needing attention, and must be entered again
         * if other tablets need them.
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
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `work_items` (`id` TEXT NOT NULL, `sourceType` TEXT NOT NULL, " +
                            "`sourceReference` TEXT NOT NULL, `teamCode` TEXT NOT NULL, `articleName` TEXT NOT NULL, " +
                            "`quantityMilli` INTEGER NOT NULL, `unit` TEXT NOT NULL, `instructions` TEXT, " +
                            "`dueLocalDate` TEXT, `dueLocalTime` TEXT, `status` TEXT NOT NULL, `serverSeq` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`))",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_work_items_teamCode_status` ON `work_items` (`teamCode`, `status`)")
                    db.execSQL(
                        "UPDATE outbox_commands SET status = 'REJECTED', lastErrorCode = ?, lastError = ? " +
                            "WHERE status IN ('PENDING', 'IN_FLIGHT')",
                        arrayOf(LEGACY_V1_CODE, LEGACY_V1_MESSAGE),
                    )
                }
            }

        /**
         * v2 → v3: manager demo. Adds the article catalogue, the catalogue article of each order line,
         * the collection of an order, and the link and completion of each work item. Orders, their
         * lines, and the outbox are kept unchanged.
         *
         * Work items are a pure copy of server data and lack the new link to their order line, so
         * they are cleared and the download position is reset: the next sync downloads everything
         * again (known orders are updated, never duplicated) including the catalogue.
         */
        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE orders ADD COLUMN collectedAtEpochMs INTEGER")
                    db.execSQL("ALTER TABLE orders ADD COLUMN collectedByStaffId TEXT")
                    db.execSQL("ALTER TABLE orders ADD COLUMN collectionOverrideReason TEXT")
                    db.execSQL("ALTER TABLE order_lines ADD COLUMN catalogueItemId TEXT")
                    db.execSQL("ALTER TABLE work_items ADD COLUMN sourceId TEXT")
                    db.execSQL("ALTER TABLE work_items ADD COLUMN completedAtEpochMs INTEGER")
                    db.execSQL("ALTER TABLE work_items ADD COLUMN completedByStaffId TEXT")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_work_items_sourceId` ON `work_items` (`sourceId`)")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `catalogue_items` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                            "`category` TEXT, `unit` TEXT NOT NULL, `suggestedUnitPriceCentimes` INTEGER NOT NULL, " +
                            "`defaultTeamCode` TEXT, `active` INTEGER NOT NULL, `revision` INTEGER NOT NULL, " +
                            "`serverSeq` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    )
                    db.execSQL("DELETE FROM work_items")
                    db.execSQL("UPDATE sync_state SET lastPulledSeq = 0")
                }
            }

        /** v3 → v4: manager actions kept until the tablet has downloaded their result. */
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `online_actions` (`commandId` TEXT NOT NULL, `commandType` TEXT NOT NULL, " +
                            "`targetKey` TEXT NOT NULL, `targetId` TEXT NOT NULL, `minRevision` INTEGER, `reuseKey` TEXT NOT NULL, " +
                            "`payloadJson` TEXT NOT NULL, `payloadSha256` TEXT NOT NULL, `state` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                            "`createdAtEpochMs` INTEGER NOT NULL, `acceptedAtEpochMs` INTEGER, PRIMARY KEY(`commandId`))",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_online_actions_targetKey` ON `online_actions` (`targetKey`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_online_actions_reuseKey` ON `online_actions` (`reuseKey`)")
                }
            }

        const val LEGACY_V1_CODE = "LEGACY_V1_COMMAND"
        const val LEGACY_V1_MESSAGE =
            "Enregistré avant la mise à jour de l'application : reste sur cette tablette et ne peut pas être " +
                "synchronisé. Ressaisissez-le si d'autres tablettes en ont besoin."

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
    }
}
