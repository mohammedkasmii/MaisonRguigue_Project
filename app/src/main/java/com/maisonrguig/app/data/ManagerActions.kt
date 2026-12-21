package com.maisonrguig.app.data

import com.maisonrguig.app.data.local.CatalogueItemEntity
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
 * Each action is prepared once as a command with its own ID and payload (including the action
 * time). The screen keeps that prepared command and sends the SAME one again after "no connection"
 * or a lost answer, so the server replays it instead of applying it twice.
 */
class ManagerActions(
    private val store: LocalRecordStore,
    private val engine: SyncEngine,
    private val clock: Clock = Clock.systemUTC(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** [existing] is null for a new article; an edit is based on the downloaded revision. */
    suspend fun prepareCatalogueItem(existing: CatalogueItemEntity?, item: ValidCatalogueItem, actorStaffId: String): OutgoingCommand =
        prepare(
            CommandTypes.UPSERT_CATALOGUE_ITEM,
            CommandJson.encode(
                UpsertCataloguePayload.serializer(),
                UpsertCataloguePayload(
                    tabletCode = store.tabletCode(),
                    actorStaffId = actorStaffId,
                    itemId = existing?.id ?: newId(),
                    baseRevision = existing?.revision ?: 0,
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

    /** [sourceType] is WorkSourceTypes.ORDER_ITEM (sourceId = order line ID) or PASSAGE (request ID). */
    suspend fun prepareCompleteWork(sourceType: String, sourceId: String, actorStaffId: String): OutgoingCommand =
        prepare(
            CommandTypes.COMPLETE_WORK,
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

    suspend fun prepareCollect(orderId: String, overrideReason: String?, actorStaffId: String): OutgoingCommand =
        prepare(
            CommandTypes.COLLECT_ORDER,
            CommandJson.encode(
                CollectOrderPayload.serializer(),
                CollectOrderPayload(
                    tabletCode = store.tabletCode(),
                    actorStaffId = actorStaffId,
                    orderId = orderId,
                    overrideReason = overrideReason?.trim()?.ifEmpty { null },
                    actionAtEpochMs = clock.millis(),
                ),
            ),
        )

    suspend fun send(command: OutgoingCommand): OnlineResult = engine.sendNow(command)

    private fun prepare(commandType: String, payloadJson: String): OutgoingCommand =
        OutgoingCommand(
            commandId = newId(),
            commandType = commandType,
            payloadJson = payloadJson,
            payloadSha256 = CommandJson.sha256Hex(payloadJson),
            dependsOnCommandId = null,
        )
}
