package com.maisonrguig.app.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import com.maisonrguig.app.domain.OrderDraft
import com.maisonrguig.app.domain.OrderLineDraft
import com.maisonrguig.app.domain.PassageDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftSaversTest {
    private val scope =
        object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }

    private fun <T : Any> roundTrip(saver: Saver<T, Any>, value: T): T {
        val saved = with(saver) { scope.save(value) }!!
        return saver.restore(saved)!!
    }

    @Test
    fun orderDraftKeepsEveryHeaderAndArticleField() {
        // Every field gets a distinct value so a swapped field would fail the comparison.
        val draft =
            OrderDraft(
                customerName = "Client Fictif",
                customerPhone = "06 00 00 00 00",
                pickupDate = "21/12/2026",
                pickupTime = "17:30",
                description = "Description fictive",
                lines =
                    listOf(
                        OrderLineDraft("Gâteau (fictif)", "1", "pièce", "250,00", "Joyeux anniversaire", "PAT", "20000000-0000-4000-8000-000000000001"),
                        OrderLineDraft("Sablés (fictif)", "1,5", "kg", "120,50", "Sans noix", "VIE"),
                        OrderLineDraft("Partiel", "", "pièce", "", "", ""),
                    ),
            )
        assertEquals(draft, roundTrip(OrderDraftSaver, draft))
    }

    @Test
    fun savedOrderDraftContainsOnlyStrings() {
        val saved = with(OrderDraftSaver) { scope.save(OrderDraft()) }
        assertTrue(saved is List<*> && saved.all { it is String })
    }

    @Test
    fun passageDraftKeepsEveryField() {
        val draft = PassageDraft("Pain au chocolat (fictif)", "60", "pièce", "VIE", "Pour la vitrine")
        assertEquals(draft, roundTrip(PassageDraftSaver, draft))
    }
}
