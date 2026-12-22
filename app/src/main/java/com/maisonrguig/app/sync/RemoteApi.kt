package com.maisonrguig.app.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/*
 * App-owned view of the shared backend (the command_api migration in supabase/migrations). The Supabase SDK
 * stays behind this interface so tests can use an in-memory server and the SDK can be upgraded.
 */
interface RemoteApi : CommandGateway {
    /** True when this tablet has a stored backend session. */
    suspend fun hasSession(): Boolean

    /** Signs this tablet in with its own account (created by the admin). Throws [RemoteProblem] on failure. */
    suspend fun signIn(email: String, password: String)

    suspend fun pullDirectory(): DirectoryDto

    suspend fun pullChanges(afterSeq: Long, limit: Int): ChangesDto

    /**
     * One order's audit history (Manager and Admin; checked by the server). Throws [RemoteProblem]
     * without a connection.
     */
    suspend fun orderHistory(orderId: String, actorStaffId: String): HistoryResponseDto
}

/** A failure staff should see, with a French explanation. */
class RemoteProblem(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Lenient decoding: new server fields must not break an older app. */
internal val RemoteJson = Json { ignoreUnknownKeys = true }

@Serializable
data class DirectoryDto(
    val tablet: TabletDto,
    val teams: List<TeamDto>,
    val staff: List<StaffDto>,
)

@Serializable
data class TabletDto(
    val id: String,
    val code: String,
    val kind: String,
    val teamCodes: List<String> = emptyList(),
)

@Serializable
data class TeamDto(
    val code: String,
    val name: String,
    val active: Boolean,
)

@Serializable
data class StaffDto(
    val id: String,
    val displayName: String,
    val active: Boolean,
    val pinHash: String? = null,
    val roles: List<String> = emptyList(),
    val teamCodes: List<String> = emptyList(),
)

@Serializable
data class ChangesDto(
    val orders: List<RemoteOrderDto> = emptyList(),
    val passageRequests: List<RemotePassageDto> = emptyList(),
    val workItems: List<RemoteWorkItemDto> = emptyList(),
    val catalogueItems: List<RemoteCatalogueItemDto> = emptyList(),
    val lastSeq: Long,
    val hasMore: Boolean,
)

@Serializable
data class RemoteOrderDto(
    val orderId: String,
    val reference: String,
    val tabletCode: String,
    val takenByStaffId: String,
    val customerName: String,
    val customerPhone: String,
    val pickupLocalDate: String,
    val pickupLocalTime: String,
    val pickupTimeZone: String,
    val description: String? = null,
    val lifecycleState: String,
    val totalCentimes: Long,
    val createdAtEpochMs: Long,
    val revision: Int,
    val serverSeq: Long,
    val lines: List<RemoteOrderLineDto>,
    val collectedAtEpochMs: Long? = null,
    val collectedByStaffId: String? = null,
    val collectionOverrideReason: String? = null,
)

@Serializable
data class RemoteOrderLineDto(
    val lineId: String,
    val lineNumber: Int,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val unitPriceCentimes: Long,
    val lineTotalCentimes: Long,
    val instructions: String? = null,
    val teamCode: String? = null,
    val assignedByStaffId: String? = null,
    val catalogueItemId: String? = null,
)

@Serializable
data class RemoteWorkItemDto(
    val workItemId: String,
    val sourceType: String,
    val sourceReference: String,
    val teamCode: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val instructions: String? = null,
    val dueLocalDate: String? = null,
    val dueLocalTime: String? = null,
    val status: String,
    val serverSeq: Long,
    /** The order line or passage request ID. */
    val sourceId: String? = null,
    val completedAtEpochMs: Long? = null,
    val completedByStaffId: String? = null,
)

@Serializable
data class RemoteCatalogueItemDto(
    val itemId: String,
    val name: String,
    val category: String? = null,
    val unit: String,
    val suggestedUnitPriceCentimes: Long,
    val defaultTeamCode: String? = null,
    val active: Boolean,
    val revision: Int,
    val serverSeq: Long,
)

/** public.order_history: status "ok" with events, or "rejected" with a code and a French message. */
@Serializable
data class HistoryResponseDto(
    val status: String,
    val code: String? = null,
    val message: String? = null,
    val events: List<HistoryEventDto> = emptyList(),
)

@Serializable
data class HistoryEventDto(
    val eventId: String,
    val eventType: String,
    val entityType: String,
    val actorStaffId: String,
    val actorName: String,
    val actorRoles: List<String> = emptyList(),
    /** tablet_reported: the person was named by the authenticated tablet, not verified by the server. */
    val actorAttribution: String,
    val tabletCode: String,
    val localActionAtEpochMs: Long,
    val serverReceivedAtEpochMs: Long,
    val details: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class RemotePassageDto(
    val requestId: String,
    val reference: String,
    val tabletCode: String,
    val createdByStaffId: String,
    val articleName: String,
    val quantityMilli: Long,
    val unit: String,
    val teamCode: String? = null,
    val note: String? = null,
    val createdAtEpochMs: Long,
    val serverSeq: Long,
)
