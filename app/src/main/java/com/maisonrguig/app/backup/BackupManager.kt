package com.maisonrguig.app.backup

import android.content.Context
import com.maisonrguig.app.orders.OrderRepository
import com.maisonrguig.app.orders.UserMessageException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class BackupStatus(
    val folderUri: String? = null,
    val lastSuccessAt: Long? = null,
    /** Data revision in the last backup; a different current revision means there is something new. */
    val lastRevision: Long = -1,
    /** Why the last automatic backup failed, or null when it worked. */
    val problem: String? = null,
)

class BackupStatusStore(context: Context) {
    private val prefs = context.getSharedPreferences("sauvegarde", Context.MODE_PRIVATE)
    private val state =
        MutableStateFlow(
            BackupStatus(
                folderUri = prefs.getString("dossier", null),
                lastSuccessAt = prefs.getLong("derniere", 0).takeIf { it > 0 },
                lastRevision = prefs.getLong("revision", -1),
                problem = prefs.getString("probleme", null),
            ),
        )
    val status: StateFlow<BackupStatus> = state

    fun update(change: (BackupStatus) -> BackupStatus) {
        val new = change(state.value)
        prefs.edit()
            .putString("dossier", new.folderUri)
            .putLong("derniere", new.lastSuccessAt ?: 0)
            .putLong("revision", new.lastRevision)
            .putString("probleme", new.problem)
            .apply()
        state.value = new
    }
}

/**
 * Creates and restores backups. The tablet holds the only copy of the orders, so a backup counts
 * only after it was read back and matched, and a restore keeps a copy of what it replaces.
 */
class BackupManager(
    private val repository: OrderRepository,
    private val store: BackupStatusStore,
    private val safetyFile: File,
    private val appVersion: String,
    private val folder: (String) -> BackupFolder,
    private val clock: () -> Clock = { Clock.systemDefaultZone() },
) {
    val status: StateFlow<BackupStatus> = store.status
    private val lock = Mutex()

    suspend fun create(): ByteArray =
        withContext(Dispatchers.IO) {
            try {
                BackupCodec.encode(repository.exportAll(), clock().millis(), appVersion)
            } catch (_: OutOfMemoryError) {
                throw UserMessageException(BackupCodec.TOO_LARGE)
            }
        }

    fun suggestedName(): String = manualName(LocalDateTime.now(clock()))

    /** Call after a manual backup was written and read back by the caller. */
    fun recordManualBackup(revision: Long) {
        store.update { it.copy(lastSuccessAt = clock().millis(), lastRevision = revision, problem = null) }
    }

    fun useFolder(uri: String?) = store.update { it.copy(folderUri = uri, problem = null) }

    /**
     * Writes to the chosen folder when there is something new. [force] ignores the minimum delay.
     * Returns true when a backup was written.
     */
    suspend fun backUpAutomatically(force: Boolean = false): Boolean =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val current = store.status.value
                val uri = current.folderUri ?: return@withContext false
                try {
                    val now = clock().millis()
                    val revision = repository.currentRevision()
                    val recent = current.problem == null && current.lastSuccessAt.let { it != null && now - it in 0 until MIN_DELAY_MS }
                    // An empty database after a problem must not push good backups out of the folder.
                    if (!force && (revision == current.lastRevision || recent)) return@withContext false
                    if (!repository.hasData()) return@withContext false
                    val target = folder(uri)
                    val bytes = create()
                    val stored = target.write(automaticName(LocalDateTime.now(clock())), bytes)
                    if (!stored.contentEquals(bytes)) throw UserMessageException("La sauvegarde relue est différente de l’original.")
                    // It only counts, and older ones are only removed, when it can really be restored.
                    BackupCodec.decode(stored)
                    store.update { it.copy(lastSuccessAt = now, lastRevision = revision, problem = null) }
                    // Old files are only removed after a good new one exists.
                    runCatching { obsolete(target.names()).forEach(target::delete) }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = (e as? UserMessageException)?.message ?: "Le dossier de sauvegarde est inaccessible."
                    store.update { it.copy(problem = reason) }
                    false
                }
            }
        }

    suspend fun read(bytes: ByteArray): BackupContent =
        withContext(Dispatchers.IO) {
            BackupCodec.decode(bytes).also {
                if (!it.data.leavesRoomForNewNumbers()) throw UserMessageException(BackupCodec.DAMAGED)
            }
        }

    /** Replaces the data after keeping a copy of it on the tablet; see [undoRestore]. */
    suspend fun restore(content: BackupContent) {
        lock.withLock {
            withContext(Dispatchers.IO) {
                if (repository.hasData()) {
                    val partial = File(safetyFile.path + ".tmp")
                    partial.writeBytes(create())
                    BackupCodec.decode(partial.readBytes())
                    if (!partial.renameTo(safetyFile)) throw UserMessageException("Impossible de garder une copie des données actuelles.")
                }
                repository.replaceAll(content.data)
            }
        }
    }

    fun canUndoRestore(): Boolean = safetyFile.exists()

    suspend fun undoRestore() {
        val content = withContext(Dispatchers.IO) { BackupCodec.decode(safetyFile.readBytes()) }
        restore(content)
    }

    companion object {
        private const val MIN_DELAY_MS = 30 * 60 * 1000L
        private const val KEEP_NEWEST = 5
        private const val KEEP_DAYS = 30
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
        private val AUTOMATIC = Regex("""MaisonRguig_auto_(\d{4}-\d{2}-\d{2})_\d{2}-\d{2}-\d{2}\.mrbackup""")

        fun automaticName(at: LocalDateTime): String = "MaisonRguig_auto_${at.format(STAMP)}.${BackupCodec.EXTENSION}"

        fun manualName(at: LocalDateTime): String = "MaisonRguig_${at.format(STAMP)}.${BackupCodec.EXTENSION}"

        /** Keeps the newest files and the last one of each recent day. Never touches any other file. */
        fun obsolete(names: List<String>): List<String> {
            val automatic = names.filter { AUTOMATIC.matches(it) }.sortedDescending()
            val lastOfDay =
                automatic.groupBy { AUTOMATIC.matchEntire(it)!!.groupValues[1] }
                    .toSortedMap(reverseOrder())
                    .values.take(KEEP_DAYS)
                    .map { it.first() }
            return automatic - automatic.take(KEEP_NEWEST).toSet() - lastOfDay.toSet()
        }

        /** Shown on the home screen: the staff must notice when the only copy is not protected. */
        fun warning(status: BackupStatus, revision: Long, hasOrders: Boolean, now: Instant): String? {
            if (!hasOrders) return null
            val last = status.lastSuccessAt
            return when {
                last == null -> "Aucune sauvegarde : si la tablette est perdue, les commandes le sont aussi."
                status.problem != null -> "La dernière sauvegarde automatique a échoué. ${status.problem}"
                revision != status.lastRevision && now.toEpochMilli() - last > 24 * 60 * 60 * 1000L ->
                    "Dernière sauvegarde il y a plus d’un jour."
                else -> null
            }
        }
    }
}
