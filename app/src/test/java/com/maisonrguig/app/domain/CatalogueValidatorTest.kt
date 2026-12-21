package com.maisonrguig.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogueValidatorTest {
    @Test
    fun validArticleIsCleanedUp() {
        val result =
            CatalogueValidator.validate(
                CatalogueDraft(name = "  Msemen (fictif) ", category = " ", unit = "pièce", suggestedPrice = "2,50", defaultTeamCode = "bou"),
                otherNames = listOf("Croissant"),
            )
        val item = (result as Validation.Valid).value
        assertEquals("Msemen (fictif)", item.name)
        assertEquals(null, item.category)
        assertEquals(250L, item.suggestedUnitPriceCentimes)
        assertEquals("BOU", item.defaultTeamCode)
        assertTrue(item.active)
    }

    @Test
    fun duplicateNamesAndBadPricesAreRefusedInFrench() {
        val result =
            CatalogueValidator.validate(
                CatalogueDraft(name = "croissant", unit = "", suggestedPrice = "1,234"),
                otherNames = listOf("Croissant"),
            ) as Validation.Invalid
        assertEquals(
            listOf("Un article du catalogue s'appelle déjà « croissant ».", "Unité obligatoire.", "Prix suggéré : 2 décimales au plus."),
            result.errors,
        )
    }

    @Test
    fun noTeamMeansNoProduction() {
        val item = (CatalogueValidator.validate(CatalogueDraft(name = "Eau (fictif)", suggestedPrice = "5"), emptyList()) as Validation.Valid).value
        assertEquals(null, item.defaultTeamCode)
        assertEquals(500L, item.suggestedUnitPriceCentimes)
    }
}
