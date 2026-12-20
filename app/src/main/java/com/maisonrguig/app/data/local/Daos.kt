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
)

@Dao
interface LocalRecordDao {
    @Query("SELECT * FROM device_settings WHERE id = 1")
    suspend fun deviceSettings(): DeviceSettingsEntity?

    @Query("SELECT * FROM device_settings WHERE id = 1")
    fun observeDeviceSettings(): Flow<DeviceSettingsEntity?>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDeviceSettings(settings: DeviceSettingsEntity)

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
               o.totalCentimes, o.createdAtEpochMs, c.status AS outboxStatus
        FROM orders o
        LEFT JOIN outbox_commands c
               ON c.aggregateId = o.id AND c.commandType = 'CREATE_ORDER'
        ORDER BY o.createdAtEpochMs DESC, o.reference DESC
        """,
    )
    fun observeOrderSummaries(): Flow<List<OrderSummaryRow>>

    @Query(
        """
        SELECT p.id, p.reference, p.articleName, p.quantityMilli, p.unit, p.teamCode,
               p.createdAtEpochMs, c.status AS outboxStatus
        FROM passage_requests p
        LEFT JOIN outbox_commands c
               ON c.aggregateId = p.id AND c.commandType = 'CREATE_PASSAGE_REQUEST'
        ORDER BY p.createdAtEpochMs DESC, p.reference DESC
        """,
    )
    fun observePassageSummaries(): Flow<List<PassageSummaryRow>>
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

    /** Used by the future sync worker to record an attempt result. */
    @Query(
        """
        UPDATE outbox_commands
        SET status = :status, attemptCount = attemptCount + 1,
            lastAttemptAtEpochMs = :attemptedAtEpochMs, lastError = :error
        WHERE commandId = :commandId
        """,
    )
    suspend fun recordAttempt(commandId: String, status: String, attemptedAtEpochMs: Long, error: String?): Int
}
