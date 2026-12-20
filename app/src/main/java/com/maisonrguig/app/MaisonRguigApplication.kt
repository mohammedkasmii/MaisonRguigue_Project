package com.maisonrguig.app

import android.app.Application
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.local.AppDatabase

/** Manual dependency wiring; small enough that a DI framework is not needed yet. */
class MaisonRguigApplication : Application() {
    val database: AppDatabase by lazy { AppDatabase.open(this) }

    val localRecordStore: LocalRecordStore by lazy { LocalRecordStore(database) }
}
