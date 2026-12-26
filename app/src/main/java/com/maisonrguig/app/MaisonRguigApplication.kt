package com.maisonrguig.app

import android.app.Application
import android.content.Context
import android.net.Uri
import com.maisonrguig.app.backup.BackupManager
import com.maisonrguig.app.backup.BackupStatusStore
import com.maisonrguig.app.backup.DocumentTreeFolder
import com.maisonrguig.app.exports.Exports
import com.maisonrguig.app.orders.MaisonDatabase
import com.maisonrguig.app.orders.OrderRepository
import com.maisonrguig.app.tickets.BluetoothPrinters
import com.maisonrguig.app.tickets.PrintCenter
import com.maisonrguig.app.tickets.PrinterSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.time.Clock

class MaisonRguigApplication : Application() {
    val services: AppServices by lazy { AppServices(this, MaisonDatabase.open(this)) }
}

/** Everything the screens need. All of it works on the tablet alone. */
class AppServices(
    context: Context,
    database: MaisonDatabase,
    val clock: () -> Clock = { Clock.systemDefaultZone() },
) {
    /** Outlives a screen: printing and automatic backups finish even after the app is left. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val repository = OrderRepository(database, clock)
    val printerSettings = PrinterSettingsStore(context)
    val bluetooth = BluetoothPrinters(context)
    val prints =
        PrintCenter(scope, Dispatchers.IO.limitedParallelism(1), printerSettings.settings, bluetooth)
    val exports = Exports(repository) { clock().zone }
    val documents = Documents(context.contentResolver)
    val backups =
        BackupManager(
            repository = repository,
            store = BackupStatusStore(context),
            safetyFile = File(context.filesDir, "avant-restauration.mrbackup"),
            appVersion = BuildConfig.VERSION_NAME,
            folder = { DocumentTreeFolder(context, Uri.parse(it)) },
            clock = clock,
        )
}
