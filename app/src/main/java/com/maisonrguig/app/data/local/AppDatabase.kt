package com.maisonrguig.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DeviceSettingsEntity::class,
        ReferenceCounterEntity::class,
        OrderEntity::class,
        OrderLineEntity::class,
        PassageRequestEntity::class,
        OutboxCommandEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun localRecordDao(): LocalRecordDao

    abstract fun outboxDao(): OutboxDao

    companion object {
        const val FILE_NAME = "maison-rguig.db"

        /**
         * Opens the on-device database. No destructive migration fallback: local orders that have not
         * synced yet must never be wiped by a schema change.
         */
        fun open(context: Context, fileName: String = FILE_NAME): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, fileName).build()
    }
}
