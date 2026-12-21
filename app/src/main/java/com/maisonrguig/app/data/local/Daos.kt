package com.maisonrguig.app.data.local

import androidx.room.Dao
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
    val pickupLocalDate: String,
    val pickupLocalTime: String,
    val totalCentimes: Long,
    val createdAtEpochMs: Long,
    val outboxStatus: String?,
    val outboxErrorMessage: String?,
    val outboxErrorCode: String?,
    val tabletCode: String,
    val takenByName: String?,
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
        SELECT o.id, o.reference, o.customerName, o.pickupLocalDate, o.pickupLocalTime,
               o.totalCentimes, o.createdAtEpochMs, o.tabletCode,
               CASE WHEN o.origin = 'REMOTE' THEN 'ACCEPTED' ELSE c.status END AS outboxStatus,
               c.lastError AS outboxErrorMessage,
               c.lastErrorCode AS outboxErrorCode,
               s.displayName AS takenByName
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
               s.displayName AS createdByName
        FROM passage_requests p
        LEFT JOIN outbox_commands c
               ON c.aggregateId = p.id AND c.commandType = 'CREATE_PASSAGE_REQUEST'
        LEFT JOIN staff_directory s ON s.id = p.createdByStaffId
        ORDER BY p.createdAtEpochMs DESC, p.reference DESC
        """,
    )
    fun observePassageSummaries(): Flow<List<PassageSummaryRow>>

    @Query("SELECT * FROM orders WHERE reference = :reference")
    suspend fun orderByReference(reference: String): OrderEntity?

    @Query("SELECT * FROM passage_requests WHERE reference = :reference")
    suspend fun passageRequestByReference(reference: String): PassageRequestEntity?

    @Query("UPDATE orders SET serverSeq = :serverSeq WHERE id = :id")
    suspend fun setOrderServerSeq(id: String, serverSeq: Long): Int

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
