package com.maisonrguig.app

import android.app.Application
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.PreferencesUnlockAttemptStore
import com.maisonrguig.app.data.StaffSession
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.sync.PreferencesSessionManager
import com.maisonrguig.app.sync.RemoteApi
import com.maisonrguig.app.sync.SupabaseRemoteApi
import com.maisonrguig.app.sync.SyncEngine
import com.maisonrguig.app.sync.WorkManagerSyncScheduler

/** Manual dependency wiring; small enough that a DI framework is not needed yet. */
class MaisonRguigApplication : Application() {
    val database: AppDatabase by lazy { AppDatabase.open(this) }

    val localRecordStore: LocalRecordStore by lazy { LocalRecordStore(database) }

    val staffSession: StaffSession by lazy { StaffSession(database.directoryDao(), PreferencesUnlockAttemptStore(this)) }

    /** Null when this build has no backend address (see README "Connect the app to a backend"). */
    val remoteApi: RemoteApi? by lazy {
        val url = BuildConfig.SUPABASE_URL
        val key = BuildConfig.SUPABASE_KEY
        if (url.isBlank() || key.isBlank()) null else SupabaseRemoteApi(url, key, PreferencesSessionManager(this))
    }

    val syncEngine: SyncEngine by lazy { SyncEngine(database, localRecordStore, remoteApi) }

    val syncScheduler: WorkManagerSyncScheduler by lazy { WorkManagerSyncScheduler(this) }
}
