package com.maisonrguig.app.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.maisonrguig.app.domain.OrderDraft
import com.maisonrguig.app.domain.OrderLineDraft
import com.maisonrguig.app.domain.PassageDraft

/*
 * Savers that keep unsaved form drafts across rotation and other Activity recreation (and process
 * death). Drafts are flattened to lists of Strings, which a Bundle can always store.
 * Keep the field order in save() and restore() identical when adding fields.
 */

private const val ORDER_HEADER_FIELDS = 5
private const val ORDER_LINE_FIELDS = 7

internal val OrderDraftSaver: Saver<OrderDraft, Any> =
    listSaver(
        save = { draft ->
            listOf(draft.customerName, draft.customerPhone, draft.pickupDate, draft.pickupTime, draft.description) +
                draft.lines.flatMap { line ->
                    listOf(line.articleName, line.quantity, line.unit, line.unitPrice, line.instructions, line.teamCode, line.catalogueItemId)
                }
        },
        restore = { values ->
            val lines =
                values.drop(ORDER_HEADER_FIELDS).chunked(ORDER_LINE_FIELDS).filter { it.size == ORDER_LINE_FIELDS }.map { f ->
                    OrderLineDraft(
                        articleName = f[0],
                        quantity = f[1],
                        unit = f[2],
                        unitPrice = f[3],
                        instructions = f[4],
                        teamCode = f[5],
                        catalogueItemId = f[6],
                    )
                }
            OrderDraft(
                customerName = values[0],
                customerPhone = values[1],
                pickupDate = values[2],
                pickupTime = values[3],
                description = values[4],
                lines = lines.ifEmpty { listOf(OrderLineDraft()) },
            )
        },
    )

internal val PassageDraftSaver: Saver<PassageDraft, Any> =
    listSaver(
        save = { draft -> listOf(draft.articleName, draft.quantity, draft.unit, draft.teamCode, draft.note) },
        restore = { values ->
            PassageDraft(articleName = values[0], quantity = values[1], unit = values[2], teamCode = values[3], note = values[4])
        },
    )
