package com.maisonrguig.app.sync

import com.maisonrguig.app.data.local.AppDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** Command types queued in the local outbox. The server will expose one idempotent entry point per type. */
object CommandTypes {
    const val CREATE_ORDER = "CREATE_ORDER"
    const val CREATE_PASSAGE_REQUEST = "CREATE_PASSAGE_REQUEST"
}

object AggregateTypes {
    const val ORDER = "order"
    const val PASSAGE_REQUEST = "passage_request"
}

/** Lifecycle of one outbox row. Rows are never deleted on rejection (PROJECT_PLAN.md §6 "needs attention"). */
enum class OutboxStatus {
    PENDING,
    IN_FLIGHT,
    ACCEPTED,
    REJECTED,
}

/** What staff see next to a record. */
enum class SyncStatus {
    /** Saved on this tablet only; other tablets and the backup do not have it yet. */
    LOCAL_PENDING,
    SYNCING,
    SYNCED,

    /** Refused by the server: staff must check it. */
    NEEDS_ATTENTION,

    /** Saved before the v2 update: stays on this tablet and is never sent ([AppDatabase.LEGACY_V1_CODE]). */
    LOCAL_ONLY,

    /** Defensive: a record without its upload command. Should never happen because both are saved atomically. */
    MISSING_COMMAND,
    ;

    companion object {
        fun fromOutboxStatus(status: String?, errorCode: String? = null): SyncStatus =
            when (status) {
                null -> MISSING_COMMAND
                OutboxStatus.PENDING.name -> LOCAL_PENDING
                OutboxStatus.IN_FLIGHT.name -> SYNCING
                OutboxStatus.ACCEPTED.name -> SYNCED
                OutboxStatus.REJECTED.name -> if (errorCode == AppDatabase.LEGACY_V1_CODE) LOCAL_ONLY else NEEDS_ATTENTION
                else -> NEEDS_ATTENTION
            }
    }
}

/**
 * Payload schema version 2 (server: public.submit_command). Version 2 adds the acting staff member;
 * the server refuses version 1.
 */
const val PAYLOAD_SCHEMA_VERSION = 2

@Serializable
data class OrderLinePayload(
    val lineId: String,
    val lineNumber: Int,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val unitPriceCentimes: Long,
    val lineTotalCentimes: Long,
    val instructions: String?,
    val teamCode: String?,
)

@Serializable
data class CreateOrderPayload(
    val schemaVersion: Int = PAYLOAD_SCHEMA_VERSION,
    val orderId: String,
    val reference: String,
    val tabletCode: String,
    /** The signed-in staff member who took the order and assigned its articles. */
    val actorStaffId: String,
    val customerName: String,
    val customerPhone: String,
    val pickupLocalDate: String,
    val pickupLocalTime: String,
    val pickupTimeZone: String,
    val description: String?,
    val totalCentimes: Long,
    val createdAtEpochMs: Long,
    val lines: List<OrderLinePayload>,
)

/** Passage requests carry no customer or price fields (PROJECT_PLAN.md §3.6). */
@Serializable
data class CreatePassagePayload(
    val schemaVersion: Int = PAYLOAD_SCHEMA_VERSION,
    val requestId: String,
    val reference: String,
    val tabletCode: String,
    val actorStaffId: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val teamCode: String?,
    val note: String?,
    val createdAtEpochMs: Long,
)

object CommandJson {
    private val json = Json { encodeDefaults = true }

    fun encode(payload: CreateOrderPayload): String = json.encodeToString(CreateOrderPayload.serializer(), payload)

    fun encode(payload: CreatePassagePayload): String = json.encodeToString(CreatePassagePayload.serializer(), payload)

    fun decodeOrder(payloadJson: String): CreateOrderPayload = json.decodeFromString(CreateOrderPayload.serializer(), payloadJson)

    fun decodePassage(payloadJson: String): CreatePassagePayload =
        json.decodeFromString(CreatePassagePayload.serializer(), payloadJson)

    /** Hash of the exact payload bytes; the server stores it to reject a reused command ID with changed content. */
    fun sha256Hex(payloadJson: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(payloadJson.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
}
