package com.maisonrguig.app.sync

import androidx.room.withTransaction
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.CatalogueItemEntity
import com.maisonrguig.app.data.local.OrderEntity
import com.maisonrguig.app.data.local.OrderLifecycle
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

/** Outcome of a command sent at once (catalogue edit, work completion, collection). */
sealed interface OnlineResult {
    /** Applied by the server (now or on an earlier attempt), and the new state is on this tablet. */
    data object Done : OnlineResult

    /**
     * Applied by the server, but this tablet has not downloaded the new state yet (the download
     * after it failed). The action is kept as accepted: screens show it as recorded on the server
     * and do not offer it again; the next successful sync updates the tablet. Never resend it.
     */
    data class AcceptedRefreshPending(val message: String) : OnlineResult

    /** The server refused it; nothing changed. [message] is in French. */
    data class Refused(val code: String, val message: String) : OnlineResult

    /** Not sent or no answer: nothing is known to have changed. Retrying the same command is safe. */
    data class NeedsConnection(val message: String) : OnlineResult
}

/** An order's audit history, or why it could not be shown. */
sealed interface HistoryResult {
    data class Events(val events: List<HistoryEventDto>) : HistoryResult

    data class Refused(val message: String) : HistoryResult

    data class NeedsConnection(val message: String) : HistoryResult
}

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
    private val catalogue = database.catalogueDao()
    private val onlineActions = database.onlineActionDao()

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

    /**
     * Sends one command now, outside the outbox: used for actions that need a connection (PROJECT_PLAN.md
     * §6 "Offline boundary"). The caller keeps the same command until it gets a definite answer, so
     * a retry after a lost response is a server replay, never a second change.
     */
    /**
     * Sends one online-only command now (not through the outbox). If the server accepts it, the
     * tablet downloads the result before answering [OnlineResult.Done]; if that download fails or
     * does not yet show the change, the answer is [OnlineResult.AcceptedRefreshPending] and the
     * action stays recorded as accepted until a later sync brings the change.
     */
    suspend fun sendNow(command: OutgoingCommand): OnlineResult =
        mutex.withLock {
            val remote = api ?: return@withLock OnlineResult.NeedsConnection(NOT_CONFIGURED)
            if (records.deviceSettings()?.serverTabletId == null) return@withLock OnlineResult.NeedsConnection(NOT_ENROLLED)
            val result =
                try {
                    if (!remote.hasSession()) return@withLock OnlineResult.NeedsConnection(SupabaseRemoteApi.NOT_SIGNED_IN)
                    remote.submit(command)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (problem: RemoteProblem) {
                    return@withLock OnlineResult.NeedsConnection(problem.message ?: CONNECTION_NEEDED)
                }
            when (result) {
                is SubmitResult.Accepted -> {
                    onlineActions.markAccepted(command.commandId, clock.millis())
                    val refreshProblem =
                        try {
                            download(remote, syncState.get()?.lastPulledSeq ?: 0)
                            null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (problem: RemoteProblem) {
                            problem.message ?: CONNECTION_NEEDED
                        } catch (unexpected: Exception) {
                            "Erreur de téléchargement (${unexpected.javaClass.simpleName})."
                        }
                    // download() settles the action once this tablet shows the change.
                    if (onlineActions.byCommandId(command.commandId) == null) {
                        OnlineResult.Done
                    } else {
                        OnlineResult.AcceptedRefreshPending(refreshProblem ?: CONNECTION_NEEDED)
                    }
                }
                is SubmitResult.Rejected -> {
                    onlineActions.delete(command.commandId)
                    OnlineResult.Refused(result.code, result.message)
                }
                is SubmitResult.RetryLater -> OnlineResult.NeedsConnection(result.reason)
            }
        }

    /** Reads one order's history from the server (it is not stored on the tablet). */
    suspend fun orderHistory(orderId: String, actorStaffId: String): HistoryResult {
        val remote = api ?: return HistoryResult.NeedsConnection(NOT_CONFIGURED)
        return try {
            if (!remote.hasSession()) return HistoryResult.NeedsConnection(SupabaseRemoteApi.NOT_SIGNED_IN)
            val response = remote.orderHistory(orderId, actorStaffId)
            if (response.status == "ok") {
                HistoryResult.Events(response.events)
            } else {
                HistoryResult.Refused(response.message ?: "Historique refusé par le serveur.")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: RemoteProblem) {
            HistoryResult.NeedsConnection(problem.message ?: CONNECTION_NEEDED)
        } catch (unexpected: Exception) {
            HistoryResult.NeedsConnection("Historique indisponible : ${unexpected.javaClass.simpleName}.")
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
                    val known = records.order(order.orderId)
                    if (known == null) {
                        records.insertOrder(order.toEntity())
                        records.insertOrderLines(order.lines.map { it.toEntity(order.orderId) })
                        advanceCounterPast(order.reference, localCode, ReferenceKind.ORDER)
                        received++
                    } else if ((known.serverSeq ?: Long.MIN_VALUE) < order.serverSeq) {
                        // A newer server state of a known order (for example collected): its lines and
                        // agreed prices never change here, only its lifecycle.
                        records.applyServerOrderState(
                            id = order.orderId,
                            lifecycleState = order.lifecycleState.uppercase(Locale.ROOT),
                            revision = order.revision,
                            serverSeq = order.serverSeq,
                            collectedAtEpochMs = order.collectedAtEpochMs,
                            collectedByStaffId = order.collectedByStaffId,
                            collectionOverrideReason = order.collectionOverrideReason,
                        )
                    }
                }
                for (item in changes.catalogueItems) {
                    val known = catalogue.byId(item.itemId)
                    if (known == null || known.serverSeq < item.serverSeq) catalogue.upsert(item.toEntity())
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
                settleOnlineActions()
                // Saved with the records, so a crash cannot skip or repeat a batch: every kind of
                // record in this batch (orders, passage requests, work items, catalogue) is stored first.
                val state = syncState.get() ?: SyncStateEntity()
                syncState.put(state.copy(lastPulledSeq = maxOf(state.lastPulledSeq, changes.lastSeq)))
            }
            if (!changes.hasMore || changes.lastSeq <= cursor) break
            cursor = changes.lastSeq
        }
        return received
    }

    /**
     * Must run inside the download transaction. Forgets online actions whose result this tablet now
     * shows: accepted ones are done, and unanswered ones are no longer needed (the order is
     * collected, the work done, or the article already at or past that edit).
     */
    private suspend fun settleOnlineActions() {
        for (action in onlineActions.all()) {
            val shown =
                when (action.commandType) {
                    CommandTypes.COLLECT_ORDER ->
                        records.order(action.targetId)?.let { it.lifecycleState != OrderLifecycle.CONFIRMEE } == true
                    CommandTypes.COMPLETE_WORK -> workItems.bySourceId(action.targetId)?.status == WorkStatus.SERVER_DONE
                    CommandTypes.UPSERT_CATALOGUE_ITEM ->
                        (catalogue.byId(action.targetId)?.revision ?: 0) >= (action.minRevision ?: Int.MAX_VALUE)
                    else -> false
                }
            if (shown) onlineActions.delete(action.commandId)
        }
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
        const val CONNECTION_NEEDED = "Connexion au serveur nécessaire pour cette action."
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
        collectedAtEpochMs = collectedAtEpochMs,
        collectedByStaffId = collectedByStaffId,
        collectionOverrideReason = collectionOverrideReason,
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
        catalogueItemId = catalogueItemId,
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
        sourceId = sourceId,
        completedAtEpochMs = completedAtEpochMs,
        completedByStaffId = completedByStaffId,
    )

private fun RemoteCatalogueItemDto.toEntity() =
    CatalogueItemEntity(
        id = itemId,
        name = name,
        category = category,
        unit = unit,
        suggestedUnitPriceCentimes = suggestedUnitPriceCentimes,
        defaultTeamCode = defaultTeamCode,
        active = active,
        revision = revision,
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
