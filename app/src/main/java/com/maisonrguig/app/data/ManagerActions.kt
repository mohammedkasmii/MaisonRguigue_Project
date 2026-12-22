package com.maisonrguig.app.data

import androidx.room.withTransaction
import com.maisonrguig.app.data.local.AppDatabase
import com.maisonrguig.app.data.local.CatalogueItemEntity
import com.maisonrguig.app.data.local.OnlineActionEntity
import com.maisonrguig.app.data.local.OnlineActionState
import com.maisonrguig.app.domain.ValidCatalogueItem
import com.maisonrguig.app.sync.CollectOrderPayload
import com.maisonrguig.app.sync.CommandJson
import com.maisonrguig.app.sync.CommandTypes
import com.maisonrguig.app.sync.CompleteWorkPayload
import com.maisonrguig.app.sync.OnlineResult
import com.maisonrguig.app.sync.OutgoingCommand
import com.maisonrguig.app.sync.SyncEngine
import com.maisonrguig.app.sync.UpsertCataloguePayload
import java.time.Clock
import java.util.UUID

/**
 * Manager actions that need a connection: catalogue edits, recording finished production work, and
 * collection (PROJECT_PLAN.md §6 "Offline boundary": status and catalogue changes stay online).
 *
 * Each action is stored on the tablet (online_actions) before it is sent:
 * - Repeating the same action with the same content after "no connection" or a lost answer sends
 *   the SAME command again, even after a restart, so the server replays it instead of applying it
 *   twice.
 * - Once the server accepted it, the action stays recorded as accepted until a download shows the
 *   change on this tablet. Meanwhile a new attempt on the same order, work item, or article is not
 *   sent: it answers [OnlineResult.AcceptedRefreshPending] and asks for a sync instead.
 */
class ManagerActions(
    private val database: AppDatabase,
    private val store: LocalRecordStore,
    private val engine: SyncEngine,
    private val clock: Clock = Clock.systemUTC(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val actions = database.onlineActionDao()

    /** [existing] is null for a new article; an edit is based on the downloaded revision. */
    suspend fun saveCatalogueItem(existing: CatalogueItemEntity?, item: ValidCatalogueItem, actorStaffId: String): OnlineResult {
        val baseRevision = existing?.revision ?: 0
        return run(
            reuseKey = "catalogue|$actorStaffId|${existing?.id}|$baseRevision|$item",
            targetKeyFor = { catalogueTarget(it) },
            existingTargetId = existing?.id,
        ) { itemId ->
            Prepared(
                commandType = CommandTypes.UPSERT_CATALOGUE_ITEM,
                targetId = itemId,
                minRevision = baseRevision + 1,
                label = item.name,
                payloadJson =
                    CommandJson.encode(
                        UpsertCataloguePayload.serializer(),
                        UpsertCataloguePayload(
                            tabletCode = store.tabletCode(),
                            actorStaffId = actorStaffId,
                            itemId = itemId,
                            baseRevision = baseRevision,
                            name = item.name,
                            category = item.category,
                            unit = item.unit,
                            suggestedUnitPriceCentimes = item.suggestedUnitPriceCentimes,
                            defaultTeamCode = item.defaultTeamCode,
                            active = item.active,
                            actionAtEpochMs = clock.millis(),
                        ),
                    ),
            )
        }
    }

    /** [sourceType] is WorkSourceTypes.ORDER_ITEM (sourceId = order line ID) or PASSAGE (request ID). */
    suspend fun completeWork(sourceType: String, sourceId: String, actorStaffId: String): OnlineResult =
        run(
            reuseKey = "work|$actorStaffId|$sourceId",
            targetKeyFor = { workTarget(it) },
            existingTargetId = sourceId,
        ) {
            Prepared(
                commandType = CommandTypes.COMPLETE_WORK,
                targetId = sourceId,
                minRevision = null,
                label = sourceId,
                payloadJson =
                    CommandJson.encode(
                        CompleteWorkPayload.serializer(),
                        CompleteWorkPayload(
                            tabletCode = store.tabletCode(),
                            actorStaffId = actorStaffId,
                            sourceType = sourceType,
                            sourceId = sourceId,
                            actionAtEpochMs = clock.millis(),
                        ),
                    ),
            )
        }

    /** [overrideReason] is needed only while production work is unfinished; the server checks it too. */
    suspend fun collect(orderId: String, overrideReason: String?, actorStaffId: String): OnlineResult {
        val reason = overrideReason?.trim()?.ifEmpty { null }
        return run(
            reuseKey = "collect|$actorStaffId|$orderId|${reason.orEmpty()}",
            targetKeyFor = { orderTarget(it) },
            existingTargetId = orderId,
        ) {
            Prepared(
                commandType = CommandTypes.COLLECT_ORDER,
                targetId = orderId,
                minRevision = null,
                label = orderId,
                payloadJson =
                    CommandJson.encode(
                        CollectOrderPayload.serializer(),
                        CollectOrderPayload(
                            tabletCode = store.tabletCode(),
                            actorStaffId = actorStaffId,
                            orderId = orderId,
                            overrideReason = reason,
                            actionAtEpochMs = clock.millis(),
                        ),
                    ),
            )
        }
    }

    private class Prepared(
        val commandType: String,
        val targetId: String,
        val minRevision: Int?,
        val label: String,
        val payloadJson: String,
    )

    /**
     * [existingTargetId] is known except for a new catalogue article, whose ID is chosen when the
     * command is first prepared (and reused with it).
     */
    private suspend fun run(
        reuseKey: String,
        targetKeyFor: (String) -> String,
        existingTargetId: String?,
        prepare: suspend (targetId: String) -> Prepared,
    ): OnlineResult {
        val action =
            database.withTransaction {
                val reused = actions.preparedFor(reuseKey)
                val targetId = reused?.targetId ?: existingTargetId ?: newId()
                if (actions.acceptedFor(targetKeyFor(targetId)) != null) return@withTransaction null
                reused ?: prepare(targetId).let { built ->
                    OnlineActionEntity(
                        commandId = newId(),
                        commandType = built.commandType,
                        targetKey = targetKeyFor(built.targetId),
                        targetId = built.targetId,
                        minRevision = built.minRevision,
                        reuseKey = reuseKey,
                        payloadJson = built.payloadJson,
                        payloadSha256 = CommandJson.sha256Hex(built.payloadJson),
                        state = OnlineActionState.PREPARED,
                        label = built.label,
                        createdAtEpochMs = clock.millis(),
                    ).also { actions.insert(it) }
                }
            } ?: return OnlineResult.AcceptedRefreshPending(ALREADY_ACCEPTED)
        return engine.sendNow(
            OutgoingCommand(
                commandId = action.commandId,
                commandType = action.commandType,
                payloadJson = action.payloadJson,
                payloadSha256 = action.payloadSha256,
                dependsOnCommandId = null,
            ),
        )
    }

    companion object {
        const val ALREADY_ACCEPTED = "Cette action est déjà enregistrée sur le serveur ; la tablette attend de télécharger le résultat."

        fun orderTarget(orderId: String) = "order:$orderId"

        fun workTarget(sourceId: String) = "work:$sourceId"

        fun catalogueTarget(itemId: String) = "catalogue:$itemId"
    }
}
