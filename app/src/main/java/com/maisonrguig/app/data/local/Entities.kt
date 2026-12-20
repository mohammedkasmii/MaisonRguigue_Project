package com.maisonrguig.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Single row (id = 1): the code this tablet uses in every reference. Written once, never updated. */
@Entity(tableName = "device_settings")
data class DeviceSettingsEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val tabletCode: String,
    val provisionedAtEpochMs: Long,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

/** Last number used per reference kind on this tablet. Advanced in the same transaction as the record. */
@Entity(tableName = "reference_counters")
data class ReferenceCounterEntity(
    @PrimaryKey val kind: String,
    val lastValue: Long,
)

@Entity(
    tableName = "orders",
    indices = [Index(value = ["reference"], unique = true)],
)
data class OrderEntity(
    @PrimaryKey val id: String,
    val reference: String,
    val tabletCode: String,
    val customerName: String,
    val customerPhone: String,
    /** ISO-8601 local date in Oujda, e.g. "2026-12-21". */
    val pickupLocalDate: String,
    /** ISO-8601 local time, e.g. "17:00". */
    val pickupLocalTime: String,
    val pickupTimeZone: String,
    val description: String?,
    val lifecycleState: String,
    val totalCentimes: Long,
    val createdAtEpochMs: Long,
    val revision: Int,
)

@Entity(
    tableName = "order_lines",
    foreignKeys = [
        ForeignKey(
            entity = OrderEntity::class,
            parentColumns = ["id"],
            childColumns = ["orderId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["orderId", "lineNumber"], unique = true)],
)
data class OrderLineEntity(
    @PrimaryKey val id: String,
    val orderId: String,
    val lineNumber: Int,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val unitPriceCentimes: Long,
    val lineTotalCentimes: Long,
    val instructions: String?,
    val teamCode: String?,
)

/** Shop-display production request (*passage*): no customer, no price. */
@Entity(
    tableName = "passage_requests",
    indices = [Index(value = ["reference"], unique = true)],
)
data class PassageRequestEntity(
    @PrimaryKey val id: String,
    val reference: String,
    val tabletCode: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val teamCode: String?,
    val note: String?,
    val workStatus: String,
    val createdAtEpochMs: Long,
)

/**
 * Durable upload queue. One row per command, kept after upload for traceability.
 * localSeq gives the upload order; commandId is the server-side idempotency key.
 */
@Entity(
    tableName = "outbox_commands",
    indices = [
        Index(value = ["commandId"], unique = true),
        Index(value = ["aggregateId"]),
        Index(value = ["status"]),
    ],
)
data class OutboxCommandEntity(
    @PrimaryKey(autoGenerate = true) val localSeq: Long = 0,
    val commandId: String,
    val commandType: String,
    val aggregateType: String,
    val aggregateId: String,
    val payloadJson: String,
    val payloadSha256: String,
    val dependsOnCommandId: String?,
    val status: String,
    val attemptCount: Int,
    val lastAttemptAtEpochMs: Long?,
    val lastError: String?,
    val createdAtEpochMs: Long,
)

/** Lifecycle values from PROJECT_PLAN.md §3.2. Only CONFIRMEE is used in this PR. */
object OrderLifecycle {
    const val CONFIRMEE = "CONFIRMEE"
}

/** Work states from PROJECT_PLAN.md §3.2 (à faire → en préparation → terminé). */
object WorkStatus {
    const val A_FAIRE = "A_FAIRE"
}
