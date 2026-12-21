package com.maisonrguig.app.data

import androidx.room.withTransaction
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.CatalogueItemEntity
import com.maisonrguig.app.data.local.TeamEntity
import com.maisonrguig.app.data.local.DeviceSettingsEntity
import com.maisonrguig.app.data.local.OrderEntity
import com.maisonrguig.app.data.local.OrderLifecycle
import com.maisonrguig.app.data.local.OrderLineEntity
import com.maisonrguig.app.data.local.OutboxCommandEntity
import com.maisonrguig.app.data.local.PassageRequestEntity
import com.maisonrguig.app.data.local.ReferenceCounterEntity
import com.maisonrguig.app.data.local.WorkStatus
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.LocalReferences
import com.maisonrguig.app.domain.ReferenceKind
import com.maisonrguig.app.domain.TabletCodes
import com.maisonrguig.app.domain.ValidOrder
import com.maisonrguig.app.domain.ValidPassageRequest
import com.maisonrguig.app.sync.AggregateTypes
import com.maisonrguig.app.sync.CommandJson
import com.maisonrguig.app.sync.CommandTypes
import com.maisonrguig.app.sync.CreateOrderPayload
import com.maisonrguig.app.sync.CreatePassagePayload
import com.maisonrguig.app.sync.OrderLinePayload
import com.maisonrguig.app.sync.OutboxStatus
import com.maisonrguig.app.sync.SyncStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.format.DateTimeFormatter
import java.util.UUID

class TabletNotProvisionedException : IllegalStateException("Cette tablette n'a pas encore de code tablette.")

class InvalidTabletCodeException(raw: String) :
    IllegalArgumentException("Code tablette invalide : « $raw ». Une lettre suivie d'au plus deux lettres ou chiffres.")

class TabletCodeMismatchException(local: String, server: String) :
    IllegalStateException(
        "Cette tablette utilise déjà le code $local, mais le compte connecté correspond à la tablette $server. " +
            "Connectez le compte de la tablette $local.",
    )

class TabletAlreadyProvisionedException(existing: String) :
    IllegalStateException("Cette tablette utilise déjà le code $existing ; il ne peut pas être modifié.")

/** Result of a local save: the permanent reference plus the queued upload command. */
data class SavedRecord(
    val id: String,
    val reference: String,
    val commandId: String,
)

data class OrderListItem(
    val id: String,
    val reference: String,
    val customerName: String,
    val customerPhone: String,
    /** OrderLifecycle value (CONFIRMEE, RECUPEREE, ...). */
    val lifecycleState: String,
    val pickupLocalDate: String,
    val pickupLocalTime: String,
    val totalCentimes: Long,
    val syncStatus: SyncStatus,
    val tabletCode: String,
    /** Who took the order, from the staff directory; null if unknown on this tablet. */
    val takenByName: String?,
    /** The server's French explanation when the upload was refused. */
    val problem: String?,
    /** Production progress, kept apart from collection: articles assigned to a team, and finished. */
    val assignedCount: Int = 0,
    val doneCount: Int = 0,
    /** Collected or work finished on the server, not yet downloaded to this tablet. */
    val refreshPending: Boolean = false,
)

data class PassageListItem(
    val id: String,
    val reference: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val teamCode: String?,
    val syncStatus: SyncStatus,
    val tabletCode: String,
    val createdByName: String?,
    val problem: String?,
    /** Server work status (a_faire, termine...); null until the work item is downloaded. */
    val workStatus: String? = null,
    /** Marked done on the server, not yet downloaded to this tablet. */
    val completionPendingRefresh: Boolean = false,
)

/** Everything the order detail screen shows, from this tablet's database. */
data class OrderDetail(
    val order: OrderEntity,
    val syncStatus: SyncStatus,
    val problem: String?,
    val takenByName: String?,
    val collectedByName: String?,
    val lines: List<OrderLineDetail>,
    /** Marked « Récupérée » on the server, not yet downloaded to this tablet. */
    val collectionPendingRefresh: Boolean = false,
)

data class OrderLineDetail(
    val line: OrderLineEntity,
    val assignedByName: String?,
    /** Server work status; null while the order is not uploaded or the line has no team. */
    val workStatus: String?,
    val workCompletedAtEpochMs: Long?,
    val workCompletedByName: String?,
    /** Marked done on the server, not yet downloaded to this tablet. */
    val completionPendingRefresh: Boolean = false,
) {
    val needsProduction: Boolean get() = line.teamCode != null
    val isDone: Boolean get() = workStatus == WorkStatus.SERVER_DONE
}

/**
 * Local source of truth for records created on this tablet.
 *
 * Every create runs in ONE Room transaction that: reads this tablet's code, advances the per-tablet
 * reference counter, inserts the record (and its lines), and inserts its PENDING outbox command.
 * Either all of it is stored or none of it is (PROJECT_PLAN.md §6, acceptance check 12).
 */
class LocalRecordStore(
    private val database: AppDatabase,
    private val clock: Clock = Clock.systemUTC(),
    private val newRecordId: () -> String = { UUID.randomUUID().toString() },
    private val newCommandId: () -> String = { UUID.randomUUID().toString() },
) {
    private val records = database.localRecordDao()
    private val outbox = database.outboxDao()

    fun observeTabletCode(): Flow<String?> = records.observeDeviceSettings().map { it?.tabletCode }

    fun observeDeviceSettings(): Flow<DeviceSettingsEntity?> = records.observeDeviceSettings()

    /** Assigns this tablet's code once. Re-entering the same code is accepted; a different code is refused. */
    suspend fun provisionTablet(rawCode: String): String {
        val code = TabletCodes.normalize(rawCode) ?: throw InvalidTabletCodeException(rawCode)
        return database.withTransaction {
            val existing = records.deviceSettings()
            when {
                existing == null -> {
                    records.insertDeviceSettings(
                        DeviceSettingsEntity(tabletCode = code, provisionedAtEpochMs = clock.millis()),
                    )
                    code
                }
                existing.tabletCode == code -> code
                else -> throw TabletAlreadyProvisionedException(existing.tabletCode)
            }
        }
    }

    /**
     * Records the server enrollment. The server assigns the tablet code; a tablet that already has a
     * different local code is refused, because its existing references would collide.
     */
    suspend fun recordEnrollment(serverCode: String, serverTabletId: String, tabletKind: String): String =
        database.withTransaction {
            val existing = records.deviceSettings()
            if (existing == null) {
                records.insertDeviceSettings(
                    DeviceSettingsEntity(
                        tabletCode = serverCode,
                        provisionedAtEpochMs = clock.millis(),
                        serverTabletId = serverTabletId,
                        tabletKind = tabletKind,
                        enrolledAtEpochMs = clock.millis(),
                    ),
                )
            } else {
                if (existing.tabletCode != serverCode) throw TabletCodeMismatchException(existing.tabletCode, serverCode)
                records.recordEnrollment(serverTabletId, tabletKind, clock.millis())
            }
            serverCode
        }

    /** [actorStaffId] is the signed-in staff member; they are recorded as taking the order and assigning its teams. */
    suspend fun createOrder(order: ValidOrder, actorStaffId: String): SavedRecord =
        database.withTransaction {
            val tabletCode = requireTabletCode()
            val reference = LocalReferences.format(tabletCode, ReferenceKind.ORDER, nextSequence(ReferenceKind.ORDER))
            val now = clock.millis()
            val orderId = newRecordId()
            val pickupDate = order.pickupDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val pickupTime = order.pickupTime.format(HOUR_MINUTE)
            val lines =
                order.lines.mapIndexed { index, line ->
                    OrderLineEntity(
                        id = newRecordId(),
                        orderId = orderId,
                        lineNumber = index + 1,
                        articleName = line.articleName,
                        quantityMilli = line.quantityMilli,
                        unit = line.unit,
                        unitPriceCentimes = line.unitPriceCentimes,
                        lineTotalCentimes = line.lineTotalCentimes,
                        instructions = line.instructions,
                        teamCode = line.teamCode,
                        assignedByStaffId = line.teamCode?.let { actorStaffId },
                        catalogueItemId = line.catalogueItemId,
                    )
                }
            val entity =
                OrderEntity(
                    id = orderId,
                    reference = reference,
                    tabletCode = tabletCode,
                    customerName = order.customerName,
                    customerPhone = order.customerPhone,
                    pickupLocalDate = pickupDate,
                    pickupLocalTime = pickupTime,
                    pickupTimeZone = BAKERY_TIME_ZONE,
                    description = order.description,
                    lifecycleState = OrderLifecycle.CONFIRMEE,
                    totalCentimes = order.totalCentimes,
                    createdAtEpochMs = now,
                    revision = 1,
                    takenByStaffId = actorStaffId,
                )
            val payloadJson =
                CommandJson.encode(
                    CreateOrderPayload(
                        orderId = orderId,
                        reference = reference,
                        tabletCode = tabletCode,
                        actorStaffId = actorStaffId,
                        customerName = entity.customerName,
                        customerPhone = entity.customerPhone,
                        pickupLocalDate = pickupDate,
                        pickupLocalTime = pickupTime,
                        pickupTimeZone = BAKERY_TIME_ZONE,
                        description = entity.description,
                        totalCentimes = entity.totalCentimes,
                        createdAtEpochMs = now,
                        lines =
                            lines.map { line ->
                                OrderLinePayload(
                                    lineId = line.id,
                                    lineNumber = line.lineNumber,
                                    articleName = line.articleName,
                                    quantityMilli = line.quantityMilli,
                                    unit = line.unit,
                                    unitPriceCentimes = line.unitPriceCentimes,
                                    lineTotalCentimes = line.lineTotalCentimes,
                                    instructions = line.instructions,
                                    teamCode = line.teamCode,
                                    catalogueItemId = line.catalogueItemId,
                                )
                            },
                    ),
                )
            records.insertOrder(entity)
            records.insertOrderLines(lines)
            val commandId = enqueue(CommandTypes.CREATE_ORDER, AggregateTypes.ORDER, orderId, payloadJson, now)
            SavedRecord(id = orderId, reference = reference, commandId = commandId)
        }

    suspend fun createPassageRequest(request: ValidPassageRequest, actorStaffId: String): SavedRecord =
        database.withTransaction {
            val tabletCode = requireTabletCode()
            val reference =
                LocalReferences.format(tabletCode, ReferenceKind.PASSAGE, nextSequence(ReferenceKind.PASSAGE))
            val now = clock.millis()
            val requestId = newRecordId()
            val entity =
                PassageRequestEntity(
                    id = requestId,
                    reference = reference,
                    tabletCode = tabletCode,
                    articleName = request.articleName,
                    quantityMilli = request.quantityMilli,
                    unit = request.unit,
                    teamCode = request.teamCode,
                    note = request.note,
                    workStatus = WorkStatus.A_FAIRE,
                    createdAtEpochMs = now,
                    createdByStaffId = actorStaffId,
                )
            val payloadJson =
                CommandJson.encode(
                    CreatePassagePayload(
                        requestId = requestId,
                        reference = reference,
                        tabletCode = tabletCode,
                        actorStaffId = actorStaffId,
                        articleName = entity.articleName,
                        quantityMilli = entity.quantityMilli,
                        unit = entity.unit,
                        teamCode = entity.teamCode,
                        note = entity.note,
                        createdAtEpochMs = now,
                    ),
                )
            records.insertPassageRequest(entity)
            val commandId =
                enqueue(CommandTypes.CREATE_PASSAGE_REQUEST, AggregateTypes.PASSAGE_REQUEST, requestId, payloadJson, now)
            SavedRecord(id = requestId, reference = reference, commandId = commandId)
        }

    fun observeOrders(): Flow<List<OrderListItem>> =
        combine(records.observeOrderSummaries(), observePendingTargets(), observeLineIdsByOrder()) { rows, pending, linesByOrder ->
            rows.map { row ->
                OrderListItem(
                    id = row.id,
                    reference = row.reference,
                    customerName = row.customerName,
                    customerPhone = row.customerPhone,
                    lifecycleState = row.lifecycleState,
                    pickupLocalDate = row.pickupLocalDate,
                    pickupLocalTime = row.pickupLocalTime,
                    totalCentimes = row.totalCentimes,
                    syncStatus = SyncStatus.fromOutboxStatus(row.outboxStatus, row.outboxErrorCode),
                    tabletCode = row.tabletCode,
                    takenByName = row.takenByName,
                    problem = row.outboxErrorMessage?.takeIf { row.outboxStatus == OutboxStatus.REJECTED.name },
                    assignedCount = row.assignedCount,
                    doneCount = row.doneCount,
                    refreshPending =
                        ManagerActions.orderTarget(row.id) in pending ||
                            linesByOrder[row.id].orEmpty().any { ManagerActions.workTarget(it) in pending },
                )
            }
        }

    fun observePassageRequests(): Flow<List<PassageListItem>> =
        combine(records.observePassageSummaries(), observePendingTargets()) { rows, pending ->
            rows.map { row ->
                PassageListItem(
                    id = row.id,
                    reference = row.reference,
                    articleName = row.articleName,
                    quantityMilli = row.quantityMilli,
                    unit = row.unit,
                    teamCode = row.teamCode,
                    syncStatus = SyncStatus.fromOutboxStatus(row.outboxStatus, row.outboxErrorCode),
                    tabletCode = row.tabletCode,
                    createdByName = row.createdByName,
                    problem = row.outboxErrorMessage?.takeIf { row.outboxStatus == OutboxStatus.REJECTED.name },
                    workStatus = row.workStatus,
                    completionPendingRefresh = ManagerActions.workTarget(row.id) in pending,
                )
            }
        }

    /** One order with its lines; null if this tablet does not have it. */
    fun observeOrderDetail(orderId: String): Flow<OrderDetail?> =
        combine(records.observeOrderDetail(orderId), records.observeOrderLineDetails(orderId), observePendingTargets()) { row, lines, pending ->
            row?.let {
                OrderDetail(
                    order = it.order,
                    syncStatus = SyncStatus.fromOutboxStatus(it.outboxStatus, it.outboxErrorCode),
                    problem = it.outboxErrorMessage?.takeIf { _ -> it.outboxStatus == OutboxStatus.REJECTED.name },
                    takenByName = it.takenByName,
                    collectedByName = it.collectedByName,
                    lines =
                        lines.map { line ->
                            OrderLineDetail(
                                line = line.line,
                                assignedByName = line.assignedByName,
                                workStatus = line.workStatus,
                                workCompletedAtEpochMs = line.workCompletedAtEpochMs,
                                workCompletedByName = line.workCompletedByName,
                                completionPendingRefresh = ManagerActions.workTarget(line.line.id) in pending,
                            )
                        },
                    collectionPendingRefresh = ManagerActions.orderTarget(orderId) in pending,
                )
            }
        }

    /** Targets of actions the server applied but this tablet has not downloaded yet. */
    fun observePendingTargets(): Flow<Set<String>> =
        database.onlineActionDao().observeAccepted().map { actions -> actions.map { it.targetKey }.toSet() }

    /** Catalogue edits the server applied that are not on this tablet yet: article ID → name. */
    fun observeCatalogueChangesPendingRefresh(): Flow<Map<String, String>> =
        database.onlineActionDao().observeAccepted().map { actions ->
            actions.filter { it.commandType == CommandTypes.UPSERT_CATALOGUE_ITEM }.associate { it.targetId to it.label }
        }

    private fun observeLineIdsByOrder(): Flow<Map<String, List<String>>> =
        records.observeOrderLineIds().map { rows -> rows.groupBy({ it.orderId }, { it.id }) }

    /** The downloaded catalogue, active articles first. */
    fun observeCatalogue(): Flow<List<CatalogueItemEntity>> = database.catalogueDao().observeAll()

    fun observeTeams(): Flow<List<TeamEntity>> = database.directoryDao().observeTeams()

    suspend fun tabletCode(): String = requireTabletCode()

    private suspend fun requireTabletCode(): String =
        records.deviceSettings()?.tabletCode ?: throw TabletNotProvisionedException()

    /** Must run inside the caller's transaction so a failed save does not consume a number. */
    private suspend fun nextSequence(kind: ReferenceKind): Long {
        val next = (records.lastReferenceValue(kind.storageKey) ?: 0L) + 1
        records.upsertReferenceCounter(ReferenceCounterEntity(kind = kind.storageKey, lastValue = next))
        return next
    }

    private suspend fun enqueue(
        commandType: String,
        aggregateType: String,
        aggregateId: String,
        payloadJson: String,
        now: Long,
    ): String {
        val commandId = newCommandId()
        outbox.insert(
            OutboxCommandEntity(
                commandId = commandId,
                commandType = commandType,
                aggregateType = aggregateType,
                aggregateId = aggregateId,
                payloadJson = payloadJson,
                payloadSha256 = CommandJson.sha256Hex(payloadJson),
                dependsOnCommandId = null,
                status = OutboxStatus.PENDING.name,
                attemptCount = 0,
                lastAttemptAtEpochMs = null,
                lastError = null,
                createdAtEpochMs = now,
            ),
        )
        return commandId
    }

    private companion object {
        val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
