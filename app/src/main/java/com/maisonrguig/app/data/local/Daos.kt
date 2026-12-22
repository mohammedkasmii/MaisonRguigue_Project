package com.maisonrguig.app.data.local

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** List row for the order list, with the status of its CREATE_ORDER command (null = missing command). */
data class OrderSummaryRow(
    val id: String,
    val reference: String,
    val customerName: String,
    val customerPhone: String,
    val lifecycleState: String,
    val pickupLocalDate: String,
    val pickupLocalTime: String,
    val totalCentimes: Long,
    val createdAtEpochMs: Long,
    val outboxStatus: String?,
    val outboxErrorMessage: String?,
    val outboxErrorCode: String?,
    val tabletCode: String,
    val takenByName: String?,
    /** Lines assigned to a production team, and how many of those the server reports finished. */
    val assignedCount: Int,
    val doneCount: Int,
)

data class OrderLineIdRow(val id: String, val orderId: String)

/** The order detail header: the order, its upload status, and the names of the people involved. */
data class OrderDetailRow(
    @Embedded val order: OrderEntity,
    val outboxStatus: String?,
    val outboxErrorMessage: String?,
    val outboxErrorCode: String?,
    val takenByName: String?,
    val collectedByName: String?,
)

/** One order line with who assigned it and its production state (null until the work is downloaded). */
data class OrderLineDetailRow(
    @Embedded val line: OrderLineEntity,
    val assignedByName: String?,
    val workStatus: String?,
    val workCompletedAtEpochMs: Long?,
    val workCompletedByName: String?,
)

data class PassageSummaryRow(
    val id: String,
    val reference: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val teamCode: String?,
    val createdAtEpochMs: Long,
    val outboxStatus: String?,
    val outboxErrorMessage: String?,
    val outboxErrorCode: String?,
    val tabletCode: String,
    val createdByName: String?,
    /** Production state from the server; null until its work item is downloaded. */
    val workStatus: String?,
)

@Dao
interface LocalRecordDao {
    @Query("SELECT * FROM device_settings WHERE id = 1")
    suspend fun deviceSettings(): DeviceSettingsEntity?

    @Query("SELECT * FROM device_settings WHERE id = 1")
    fun observeDeviceSettings(): Flow<DeviceSettingsEntity?>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDeviceSettings(settings: DeviceSettingsEntity)

    @Query(
        """
        UPDATE device_settings
        SET serverTabletId = :serverTabletId, tabletKind = :tabletKind, enrolledAtEpochMs = :enrolledAtEpochMs
        WHERE id = 1
        """,
    )
    suspend fun recordEnrollment(serverTabletId: String, tabletKind: String, enrolledAtEpochMs: Long): Int

    @Query("SELECT lastValue FROM reference_counters WHERE kind = :kind")
    suspend fun lastReferenceValue(kind: String): Long?

    @Upsert
    suspend fun upsertReferenceCounter(counter: ReferenceCounterEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOrder(order: OrderEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOrderLines(lines: List<OrderLineEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPassageRequest(request: PassageRequestEntity)

    @Query("SELECT * FROM orders WHERE id = :id")
    suspend fun order(id: String): OrderEntity?

    @Query("SELECT * FROM order_lines WHERE orderId = :orderId ORDER BY lineNumber")
    suspend fun orderLines(orderId: String): List<OrderLineEntity>

    @Query("SELECT * FROM passage_requests WHERE id = :id")
    suspend fun passageRequest(id: String): PassageRequestEntity?

    @Query("SELECT COUNT(*) FROM orders")
    suspend fun orderCount(): Int

    @Query("SELECT COUNT(*) FROM order_lines")
    suspend fun orderLineCount(): Int

    @Query("SELECT COUNT(*) FROM passage_requests")
    suspend fun passageRequestCount(): Int

    @Query(
        """
        SELECT o.id, o.reference, o.customerName, o.customerPhone, o.lifecycleState, o.pickupLocalDate, o.pickupLocalTime,
               o.totalCentimes, o.createdAtEpochMs, o.tabletCode,
               CASE WHEN o.origin = 'REMOTE' THEN 'ACCEPTED' ELSE c.status END AS outboxStatus,
               c.lastError AS outboxErrorMessage,
               c.lastErrorCode AS outboxErrorCode,
               s.displayName AS takenByName,
               (SELECT COUNT(*) FROM order_lines l WHERE l.orderId = o.id AND l.teamCode IS NOT NULL) AS assignedCount,
               (SELECT COUNT(*) FROM order_lines l JOIN work_items w ON w.sourceId = l.id
                 WHERE l.orderId = o.id AND l.teamCode IS NOT NULL AND w.status = 'termine') AS doneCount
        FROM orders o
        LEFT JOIN outbox_commands c
               ON c.aggregateId = o.id AND c.commandType = 'CREATE_ORDER'
        LEFT JOIN staff_directory s ON s.id = o.takenByStaffId
        ORDER BY o.createdAtEpochMs DESC, o.reference DESC
        """,
    )
    fun observeOrderSummaries(): Flow<List<OrderSummaryRow>>

    @Query(
        """
        SELECT p.id, p.reference, p.articleName, p.quantityMilli, p.unit, p.teamCode,
               p.createdAtEpochMs, p.tabletCode,
               CASE WHEN p.origin = 'REMOTE' THEN 'ACCEPTED' ELSE c.status END AS outboxStatus,
               c.lastError AS outboxErrorMessage,
               c.lastErrorCode AS outboxErrorCode,
               s.displayName AS createdByName,
               w.status AS workStatus
        FROM passage_requests p
        LEFT JOIN outbox_commands c
               ON c.aggregateId = p.id AND c.commandType = 'CREATE_PASSAGE_REQUEST'
        LEFT JOIN staff_directory s ON s.id = p.createdByStaffId
        LEFT JOIN work_items w ON w.sourceId = p.id
        ORDER BY p.createdAtEpochMs DESC, p.reference DESC
        """,
    )
    fun observePassageSummaries(): Flow<List<PassageSummaryRow>>

    @Query(
        """
        SELECT o.*,
               CASE WHEN o.origin = 'REMOTE' THEN 'ACCEPTED' ELSE c.status END AS outboxStatus,
               c.lastError AS outboxErrorMessage,
               c.lastErrorCode AS outboxErrorCode,
               taker.displayName AS takenByName,
               collector.displayName AS collectedByName
        FROM orders o
        LEFT JOIN outbox_commands c ON c.aggregateId = o.id AND c.commandType = 'CREATE_ORDER'
        LEFT JOIN staff_directory taker ON taker.id = o.takenByStaffId
        LEFT JOIN staff_directory collector ON collector.id = o.collectedByStaffId
        WHERE o.id = :id
        """,
    )
    fun observeOrderDetail(id: String): Flow<OrderDetailRow?>

    @Query("SELECT id, orderId FROM order_lines")
    fun observeOrderLineIds(): Flow<List<OrderLineIdRow>>

    @Query(
        """
        SELECT l.*,
               assigner.displayName AS assignedByName,
               w.status AS workStatus,
               w.completedAtEpochMs AS workCompletedAtEpochMs,
               finisher.displayName AS workCompletedByName
        FROM order_lines l
        LEFT JOIN staff_directory assigner ON assigner.id = l.assignedByStaffId
        LEFT JOIN work_items w ON w.sourceId = l.id
        LEFT JOIN staff_directory finisher ON finisher.id = w.completedByStaffId
        WHERE l.orderId = :orderId
        ORDER BY l.lineNumber
        """,
    )
    fun observeOrderLineDetails(orderId: String): Flow<List<OrderLineDetailRow>>

    /** Applies the server's state of an order this tablet already has (collection, revision). */
    @Query(
        """
        UPDATE orders
        SET lifecycleState = :lifecycleState, revision = :revision, serverSeq = :serverSeq,
            collectedAtEpochMs = :collectedAtEpochMs, collectedByStaffId = :collectedByStaffId,
            collectionOverrideReason = :collectionOverrideReason
        WHERE id = :id
        """,
    )
    suspend fun applyServerOrderState(
        id: String,
        lifecycleState: String,
        revision: Int,
        serverSeq: Long,
        collectedAtEpochMs: Long?,
        collectedByStaffId: String?,
        collectionOverrideReason: String?,
    ): Int

    @Query("SELECT * FROM orders WHERE reference = :reference")
    suspend fun orderByReference(reference: String): OrderEntity?

    @Query("SELECT * FROM passage_requests WHERE reference = :reference")
    suspend fun passageRequestByReference(reference: String): PassageRequestEntity?

    @Query("UPDATE passage_requests SET serverSeq = :serverSeq WHERE id = :id")
    suspend fun setPassageServerSeq(id: String, serverSeq: Long): Int
}

@Dao
interface DirectoryDao {
    @Query("SELECT * FROM staff_directory ORDER BY displayName, id")
    fun observeStaff(): Flow<List<StaffEntity>>

    @Query("SELECT * FROM staff_directory WHERE id = :id")
    suspend fun staff(id: String): StaffEntity?

    @Query("SELECT * FROM teams ORDER BY code")
    fun observeTeams(): Flow<List<TeamEntity>>

    @Query("DELETE FROM staff_directory")
    suspend fun clearStaff()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStaff(staff: List<StaffEntity>)

    @Query("DELETE FROM teams")
    suspend fun clearTeams()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTeams(teams: List<TeamEntity>)
}

/** Counts shown in the sync banner. */
data class OutboxCounts(
    val pending: Int,
    /** Refused by the server. */
    val rejected: Int,
    /** Saved before the v2 update: never sent, so not a server refusal. */
    val localOnly: Int = 0,
)

@Dao
interface WorkItemDao {
    @Query("SELECT * FROM work_items WHERE id = :id")
    suspend fun byId(id: String): WorkItemEntity?

    @Upsert
    suspend fun upsert(item: WorkItemEntity)

    @Query("SELECT * FROM work_items ORDER BY dueLocalDate IS NULL, dueLocalDate, dueLocalTime, serverSeq")
    suspend fun all(): List<WorkItemEntity>

    @Query("SELECT * FROM work_items ORDER BY dueLocalDate IS NULL, dueLocalDate, dueLocalTime, serverSeq")
    fun observeAll(): Flow<List<WorkItemEntity>>

    @Query("SELECT * FROM work_items WHERE sourceId = :sourceId LIMIT 1")
    suspend fun bySourceId(sourceId: String): WorkItemEntity?
}

@Dao
interface OnlineActionDao {
    @Insert
    suspend fun insert(action: OnlineActionEntity)

    @Query("SELECT * FROM online_actions WHERE commandId = :commandId")
    suspend fun byCommandId(commandId: String): OnlineActionEntity?

    @Query("SELECT * FROM online_actions WHERE reuseKey = :reuseKey AND state = 'PREPARED' ORDER BY createdAtEpochMs LIMIT 1")
    suspend fun preparedFor(reuseKey: String): OnlineActionEntity?

    @Query("SELECT * FROM online_actions WHERE targetKey = :targetKey AND state = 'ACCEPTED' LIMIT 1")
    suspend fun acceptedFor(targetKey: String): OnlineActionEntity?

    @Query("UPDATE online_actions SET state = 'ACCEPTED', acceptedAtEpochMs = :atEpochMs WHERE commandId = :commandId")
    suspend fun markAccepted(commandId: String, atEpochMs: Long): Int

    @Query("DELETE FROM online_actions WHERE commandId = :commandId")
    suspend fun delete(commandId: String): Int

    @Query("SELECT * FROM online_actions ORDER BY createdAtEpochMs")
    suspend fun all(): List<OnlineActionEntity>

    /** Actions applied by the server whose result this tablet has not downloaded yet. */
    @Query("SELECT * FROM online_actions WHERE state = 'ACCEPTED' ORDER BY acceptedAtEpochMs")
    fun observeAccepted(): Flow<List<OnlineActionEntity>>
}

@Dao
interface CatalogueDao {
    @Query("SELECT * FROM catalogue_items ORDER BY active DESC, category IS NULL, category, name")
    fun observeAll(): Flow<List<CatalogueItemEntity>>

    @Query("SELECT * FROM catalogue_items WHERE id = :id")
    suspend fun byId(id: String): CatalogueItemEntity?

    @Query("SELECT * FROM catalogue_items ORDER BY name")
    suspend fun all(): List<CatalogueItemEntity>

    @Upsert
    suspend fun upsert(item: CatalogueItemEntity)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun get(): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE id = 1")
    fun observe(): Flow<SyncStateEntity?>

    @Upsert
    suspend fun put(state: SyncStateEntity)
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(command: OutboxCommandEntity): Long

    @Query("SELECT * FROM outbox_commands ORDER BY localSeq")
    suspend fun all(): List<OutboxCommandEntity>

    @Query("SELECT * FROM outbox_commands WHERE aggregateId = :aggregateId ORDER BY localSeq")
    suspend fun forAggregate(aggregateId: String): List<OutboxCommandEntity>

    @Query("SELECT * FROM outbox_commands WHERE status = 'PENDING' ORDER BY localSeq LIMIT :limit")
    suspend fun pending(limit: Int): List<OutboxCommandEntity>

    /** Records the outcome of one upload attempt. */
    @Query(
        """
        UPDATE outbox_commands
        SET status = :status, attemptCount = attemptCount + 1,
            lastAttemptAtEpochMs = :attemptedAtEpochMs, lastError = :error, lastErrorCode = :errorCode
        WHERE commandId = :commandId
        """,
    )
    suspend fun recordAttempt(
        commandId: String,
        status: String,
        attemptedAtEpochMs: Long,
        error: String?,
        errorCode: String?,
    ): Int

    @Query("UPDATE outbox_commands SET status = 'IN_FLIGHT' WHERE commandId = :commandId AND status = 'PENDING'")
    suspend fun markInFlight(commandId: String): Int

    /**
     * After a crash or a killed process, an upload may have stopped mid-way. Sending it again is safe:
     * the server returns the recorded result for a known command ID.
     */
    @Query("UPDATE outbox_commands SET status = 'PENDING' WHERE status = 'IN_FLIGHT'")
    suspend fun resetInFlight(): Int

    @Query(
        """
        SELECT COALESCE(SUM(CASE WHEN status IN ('PENDING', 'IN_FLIGHT') THEN 1 ELSE 0 END), 0) AS pending,
               COALESCE(SUM(CASE WHEN status = 'REJECTED' AND lastErrorCode IS NOT '${AppDatabase.LEGACY_V1_CODE}' THEN 1 ELSE 0 END), 0) AS rejected,
               COALESCE(SUM(CASE WHEN status = 'REJECTED' AND lastErrorCode IS '${AppDatabase.LEGACY_V1_CODE}' THEN 1 ELSE 0 END), 0) AS localOnly
        FROM outbox_commands
        """,
    )
    fun observeCounts(): Flow<OutboxCounts>

    @Query("SELECT * FROM outbox_commands WHERE commandId = :commandId")
    suspend fun byCommandId(commandId: String): OutboxCommandEntity?
}
