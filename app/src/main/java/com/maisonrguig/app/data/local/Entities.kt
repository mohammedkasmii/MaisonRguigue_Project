package com.maisonrguig.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Single row (id = 1): the code this tablet uses in every reference. The code is written once and
 * never changed. The enrollment columns are filled when the tablet signs in to the shared backend,
 * which assigns the code (v2).
 */
@Entity(tableName = "device_settings")
data class DeviceSettingsEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val tabletCode: String,
    val provisionedAtEpochMs: Long,
    val serverTabletId: String? = null,
    /** "counter" or "production" (domain/Staff.kt TabletKind). */
    val tabletKind: String? = null,
    val enrolledAtEpochMs: Long? = null,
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
    /** Staff member who took the order. Null only for development rows created before v2. */
    val takenByStaffId: String? = null,
    /** LOCAL: created on this tablet (sync status from the outbox). REMOTE: received from the server. */
    @ColumnInfo(defaultValue = RecordOrigin.LOCAL) val origin: String = RecordOrigin.LOCAL,
    /** Server change number once known; null while only on this tablet. */
    val serverSeq: Long? = null,
    /** Set when the order is marked "récupérée" (v3, from the server). */
    val collectedAtEpochMs: Long? = null,
    val collectedByStaffId: String? = null,
    /** Why it was handed over before all its production work was finished, if it was. */
    val collectionOverrideReason: String? = null,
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
    /** Who assigned the team; set whenever teamCode is set (v2). */
    val assignedByStaffId: String? = null,
    /**
     * Catalogue article the line was chosen from (v3); null for a manual article. The line's own
     * name and agreed price are what was agreed: catalogue changes never rewrite them.
     */
    val catalogueItemId: String? = null,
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
    val createdByStaffId: String? = null,
    @ColumnInfo(defaultValue = RecordOrigin.LOCAL) val origin: String = RecordOrigin.LOCAL,
    val serverSeq: Long? = null,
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
    /** Server refusal code (for example ACTOR_INACTIVE) when status is REJECTED (v2). */
    val lastErrorCode: String? = null,
)

/** Staff directory downloaded from the server (public.pull_directory). Replaced on every download. */
@Entity(tableName = "staff_directory")
data class StaffEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val active: Boolean,
    /** Comma-separated role names (admin, manager, caissier, production). */
    val roles: String,
    /** Comma-separated team codes. */
    val teamCodes: String,
    val pinHash: String?,
)

@Entity(tableName = "teams")
data class TeamEntity(
    @PrimaryKey val code: String,
    val name: String,
    val active: Boolean,
)

/**
 * Production work downloaded from the server (one per assigned order article or passage request).
 * Production tablets receive only their teams' items, with no customer, price, or payment data.
 */
@Entity(
    tableName = "work_items",
    indices = [Index(value = ["teamCode", "status"]), Index(value = ["sourceId"])],
)
data class WorkItemEntity(
    @PrimaryKey val id: String,
    /** order_item or passage. */
    val sourceType: String,
    /** Order or passage reference, e.g. "A-0147". */
    val sourceReference: String,
    val teamCode: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val instructions: String?,
    val dueLocalDate: String?,
    val dueLocalTime: String?,
    /** a_faire, en_preparation or termine (server values). */
    val status: String,
    val serverSeq: Long,
    /** The order line or passage request this work is for (v3). */
    val sourceId: String? = null,
    val completedAtEpochMs: Long? = null,
    val completedByStaffId: String? = null,
)

/**
 * Article catalogue downloaded from the server (counter tablets only: it holds prices). Kept on
 * the tablet so an order taken offline can use the articles downloaded before (v3).
 */
@Entity(tableName = "catalogue_items")
data class CatalogueItemEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: String?,
    val unit: String,
    /** A suggestion: the agreed price is entered on each order line. */
    val suggestedUnitPriceCentimes: Long,
    val defaultTeamCode: String?,
    val active: Boolean,
    /** Server revision; an edit names it so a concurrent change is refused, not overwritten. */
    val revision: Int,
    val serverSeq: Long,
)

/** Single row (id = 1): download position and the last sync outcome shown to staff. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    /** Highest server change number stored on this tablet. */
    val lastPulledSeq: Long = 0,
    val lastAttemptAtEpochMs: Long? = null,
    val lastSuccessAtEpochMs: Long? = null,
    /** Why the last attempt did not complete, in French; null after a complete sync. */
    val lastProblem: String? = null,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

object RecordOrigin {
    const val LOCAL = "LOCAL"
    const val REMOTE = "REMOTE"
}

/** Lifecycle values from PROJECT_PLAN.md §3.2, stored in upper case (server values in lower case). */
object OrderLifecycle {
    const val CONFIRMEE = "CONFIRMEE"
    const val RECUPEREE = "RECUPEREE"
    const val ANNULEE = "ANNULEE"
    const val NON_RECUPEREE = "NON_RECUPEREE"
}

/**
 * Work states from PROJECT_PLAN.md §3.2 (à faire → en préparation → terminé). Passage requests
 * store A_FAIRE locally; downloaded work items keep the server's lower-case values.
 */
object WorkStatus {
    const val A_FAIRE = "A_FAIRE"
    const val SERVER_DONE = "termine"
}

/**
 * A manager action that must reach the server directly (catalogue edit, work completion,
 * collection), kept on the tablet so it survives a restart:
 *
 * - [OnlineActionState.PREPARED]: built but no definite answer yet. A retry sends this same command
 *   (same ID and payload), so the server replays it instead of applying it twice.
 * - [OnlineActionState.ACCEPTED]: the server applied it, but the tablet has not downloaded the new
 *   state yet. The screens show it as recorded on the server and block a second attempt.
 *
 * A row is deleted when the server refuses the command, or when a download shows the change on
 * this tablet ([targetId] reached the final state, or the catalogue article reached [minRevision]).
 */
@Entity(
    tableName = "online_actions",
    indices = [Index(value = ["targetKey"]), Index(value = ["reuseKey"])],
)
data class OnlineActionEntity(
    @PrimaryKey val commandId: String,
    val commandType: String,
    /** What the action changes: "order:<id>", "work:<sourceId>", or "catalogue:<itemId>". */
    val targetKey: String,
    /** Order ID, work source ID (order line or passage request), or catalogue article ID. */
    val targetId: String,
    /** Catalogue only: the revision the article has once this edit is downloaded. */
    val minRevision: Int?,
    /** The same person repeating the same action with the same content reuses this command. */
    val reuseKey: String,
    val payloadJson: String,
    val payloadSha256: String,
    val state: String,
    /** Short French description, for example the catalogue article name. */
    val label: String,
    val createdAtEpochMs: Long,
    val acceptedAtEpochMs: Long? = null,
)

object OnlineActionState {
    const val PREPARED = "PREPARED"
    const val ACCEPTED = "ACCEPTED"
}
