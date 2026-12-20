package com.maisonrguig.app.sync

import androidx.room.withTransaction
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.OrderEntity
import com.maisonrguig.app.data.local.OrderLineEntity
import com.maisonrguig.app.data.local.PassageRequestEntity
import com.maisonrguig.app.data.local.RecordOrigin
import com.maisonrguig.app.data.local.WorkItemEntity
import com.maisonrguig.app.data.local.ReferenceCounterEntity
import com.maisonrguig.app.data.local.StaffEntity
import com.maisonrguig.app.data.local.SyncStateEntity
import com.maisonrguig.app.data.local.TeamEntity
import com.maisonrguig.app.data.local.WorkStatus
import com.maisonrguig.app.domain.LocalReferences
import com.maisonrguig.app.domain.ReferenceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.util.Locale

/** What one sync pass did. [problem] is the French explanation when it stopped early. */
data class SyncOutcome(
    val accepted: Int = 0,
    val rejected: Int = 0,
    val received: Int = 0,
    val problem: String? = null,
) {
    val completed: Boolean get() = problem == null
}

/**
 * Uploads queued commands, then downloads the staff directory and changes from other tablets.
 *
 * - One pass at a time ([mutex]); WorkManager and the "Synchroniser" button share this instance.
 * - Commands go in local order. A refusal marks only that command REJECTED (visible as "needs
 *   attention") and the pass continues. A temporary failure keeps it PENDING and ends the pass.
 * - A command left IN_FLIGHT by a crash is sent again; the server returns its recorded result.
 * - Downloaded records are stored once: a known record ID is never inserted twice.
 */
class SyncEngine(
    private val database: AppDatabase,
    private val store: LocalRecordStore,
    private val api: RemoteApi?,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val mutex = Mutex()
    private val outbox = database.outboxDao()
    private val records = database.localRecordDao()
    private val directory = database.directoryDao()
    private val syncState = database.syncStateDao()
    private val workItems = database.workItemDao()

    val isConfigured: Boolean get() = api != null

    /** First connection of this tablet: signs in, then adopts the server's tablet code and directory. */
    suspend fun enroll(email: String, password: String): String =
        mutex.withLock {
            val remote = api ?: throw RemoteProblem(NOT_CONFIGURED)
            remote.signIn(email, password)
            val fetched = remote.pullDirectory()
            val code = store.recordEnrollment(fetched.tablet.code, fetched.tablet.id, fetched.tablet.kind)
            saveDirectory(fetched)
            // Before anyone saves: if this tablet code already has records on the server (app
            // reinstalled), the download moves the local counters past them so references stay unique.
            download(remote, syncState.get()?.lastPulledSeq ?: 0)
            code
        }

    suspend fun syncOnce(): SyncOutcome =
        mutex.withLock {
            val now = clock.millis()
            val previous = syncState.get() ?: SyncStateEntity()
            val outcome = runPass(previous)
            val latest = syncState.get() ?: previous
            syncState.put(
                latest.copy(
                    lastAttemptAtEpochMs = now,
                    lastSuccessAtEpochMs = if (outcome.completed) clock.millis() else latest.lastSuccessAtEpochMs,
                    lastProblem = outcome.problem,
                ),
            )
            outcome
        }

    private suspend fun runPass(previous: SyncStateEntity): SyncOutcome {
        val remote = api ?: return SyncOutcome(problem = NOT_CONFIGURED)
        if (records.deviceSettings()?.serverTabletId == null) return SyncOutcome(problem = NOT_ENROLLED)
        var accepted = 0
        var rejected = 0
        try {
            if (!remote.hasSession()) return SyncOutcome(problem = SupabaseRemoteApi.NOT_SIGNED_IN)
            outbox.resetInFlight()
            while (true) {
                val batch = outbox.pending(UPLOAD_BATCH)
                if (batch.isEmpty()) break
                for (command in batch) {
                    if (outbox.markInFlight(command.commandId) == 0) continue
                    val result =
                        remote.submit(
                            OutgoingCommand(
                                commandId = command.commandId,
                                commandType = command.commandType,
                                payloadJson = command.payloadJson,
                                payloadSha256 = command.payloadSha256,
                                dependsOnCommandId = command.dependsOnCommandId,
                            ),
                        )
                    val at = clock.millis()
                    when (result) {
                        is SubmitResult.Accepted -> {
                            outbox.recordAttempt(command.commandId, OutboxStatus.ACCEPTED.name, at, error = null, errorCode = null)
                            accepted++
                        }
                        is SubmitResult.Rejected -> {
                            outbox.recordAttempt(command.commandId, OutboxStatus.REJECTED.name, at, result.message, result.code)
                            rejected++
                        }
                        is SubmitResult.RetryLater -> {
                            outbox.recordAttempt(command.commandId, OutboxStatus.PENDING.name, at, error = result.reason, errorCode = null)
                            return SyncOutcome(accepted, rejected, problem = result.reason)
                        }
                    }
                }
            }
            saveDirectory(remote.pullDirectory())
            val received = download(remote, previous.lastPulledSeq)
            return SyncOutcome(accepted, rejected, received)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: RemoteProblem) {
            return SyncOutcome(accepted, rejected, problem = problem.message)
        } catch (unexpected: Exception) {
            return SyncOutcome(accepted, rejected, problem = "Synchronisation interrompue : ${unexpected.javaClass.simpleName}.")
        }
    }

    private suspend fun saveDirectory(fetched: DirectoryDto) {
        val localCode = records.deviceSettings()?.tabletCode
        if (localCode != null && localCode != fetched.tablet.code) {
            throw RemoteProblem("Le compte connecté appartient à la tablette ${fetched.tablet.code}, pas à $localCode.")
        }
        database.withTransaction {
            directory.clearStaff()
            directory.insertStaff(
                fetched.staff.map { person ->
                    StaffEntity(
                        id = person.id,
                        displayName = person.displayName,
                        active = person.active,
                        roles = person.roles.joinToString(","),
                        teamCodes = person.teamCodes.joinToString(","),
                        pinHash = person.pinHash,
                    )
                },
            )
            directory.clearTeams()
            directory.insertTeams(fetched.teams.map { TeamEntity(code = it.code, name = it.name, active = it.active) })
        }
    }

    /** Stores every change after [afterSeq]; returns how many records were new on this tablet. */
    private suspend fun download(remote: RemoteApi, afterSeq: Long): Int {
        val localCode = records.deviceSettings()?.tabletCode
        var cursor = afterSeq
        var received = 0
        while (true) {
            val changes = remote.pullChanges(cursor, DOWNLOAD_BATCH)
            database.withTransaction {
                for (order in changes.orders) {
                    if (records.order(order.orderId) == null) {
                        records.insertOrder(order.toEntity())
                        records.insertOrderLines(order.lines.map { it.toEntity(order.orderId) })
                        advanceCounterPast(order.reference, localCode, ReferenceKind.ORDER)
                        received++
                    } else {
                        records.setOrderServerSeq(order.orderId, order.serverSeq)
                    }
                }
                for (request in changes.passageRequests) {
                    if (records.passageRequest(request.requestId) == null) {
                        records.insertPassageRequest(request.toEntity())
                        advanceCounterPast(request.reference, localCode, ReferenceKind.PASSAGE)
                        received++
                    } else {
                        records.setPassageServerSeq(request.requestId, request.serverSeq)
                    }
                }
                for (item in changes.workItems) {
                    // Newer server state wins; an older copy never overwrites a newer one.
                    val known = workItems.byId(item.workItemId)
                    if (known == null || known.serverSeq < item.serverSeq) {
                        workItems.upsert(item.toEntity())
                        if (known == null) received++
                    }
                }
                // Saved with the records, so a crash cannot skip or repeat a batch: every kind of
                // record in this batch (orders, passage requests, work items) is stored first.
                val state = syncState.get() ?: SyncStateEntity()
                syncState.put(state.copy(lastPulledSeq = maxOf(state.lastPulledSeq, changes.lastSeq)))
            }
            if (!changes.hasMore || changes.lastSeq <= cursor) break
            cursor = changes.lastSeq
        }
        return received
    }

    /** Must run inside the download transaction. */
    private suspend fun advanceCounterPast(reference: String, localCode: String?, kind: ReferenceKind) {
        val issued = localCode?.let { LocalReferences.sequenceOf(reference, it, kind) } ?: return
        if ((records.lastReferenceValue(kind.storageKey) ?: 0L) < issued) {
            records.upsertReferenceCounter(ReferenceCounterEntity(kind = kind.storageKey, lastValue = issued))
        }
    }

    companion object {
        const val NOT_CONFIGURED = "Serveur non configuré dans cette version : les enregistrements restent sur cette tablette."
        const val NOT_ENROLLED = "Tablette non connectée au serveur."
        private const val UPLOAD_BATCH = 50
        private const val DOWNLOAD_BATCH = 200
    }
}

private fun RemoteOrderDto.toEntity() =
    OrderEntity(
        id = orderId,
        reference = reference,
        tabletCode = tabletCode,
        customerName = customerName,
        customerPhone = customerPhone,
        pickupLocalDate = pickupLocalDate,
        pickupLocalTime = pickupLocalTime,
        pickupTimeZone = pickupTimeZone,
        description = description,
        lifecycleState = lifecycleState.uppercase(Locale.ROOT),
        totalCentimes = totalCentimes,
        createdAtEpochMs = createdAtEpochMs,
        revision = revision,
        takenByStaffId = takenByStaffId,
        origin = RecordOrigin.REMOTE,
        serverSeq = serverSeq,
    )

private fun RemoteOrderLineDto.toEntity(orderId: String) =
    OrderLineEntity(
        id = lineId,
        orderId = orderId,
        lineNumber = lineNumber,
        articleName = articleName,
        quantityMilli = quantityMilli,
        unit = unit,
        unitPriceCentimes = unitPriceCentimes,
        lineTotalCentimes = lineTotalCentimes,
        instructions = instructions,
        teamCode = teamCode,
        assignedByStaffId = assignedByStaffId,
    )

private fun RemoteWorkItemDto.toEntity() =
    WorkItemEntity(
        id = workItemId,
        sourceType = sourceType,
        sourceReference = sourceReference,
        teamCode = teamCode,
        articleName = articleName,
        quantityMilli = quantityMilli,
        unit = unit,
        instructions = instructions,
        dueLocalDate = dueLocalDate,
        dueLocalTime = dueLocalTime,
        status = status,
        serverSeq = serverSeq,
    )

private fun RemotePassageDto.toEntity() =
    PassageRequestEntity(
        id = requestId,
        reference = reference,
        tabletCode = tabletCode,
        articleName = articleName,
        quantityMilli = quantityMilli,
        unit = unit,
        teamCode = teamCode,
        note = note,
        workStatus = WorkStatus.A_FAIRE,
        createdAtEpochMs = createdAtEpochMs,
        createdByStaffId = createdByStaffId,
        origin = RecordOrigin.REMOTE,
        serverSeq = serverSeq,
    )
