package com.maisonrguig.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Rotation recreates the Activity. StateRestorationTester reproduces that for the composables:
 * it saves rememberSaveable state, disposes the composition, and composes it again.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1280dp-h800dp")
class FormStateRestorationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val restoration by lazy { StateRestorationTester(composeRule) }

    private fun field(label: String, index: Int = 0): SemanticsNodeInteraction =
        composeRule.onAllNodesWithText(label)[index].performScrollTo()

    private fun type(label: String, text: String, index: Int = 0) {
        field(label, index).performTextInput(text)
    }

    private fun assertField(label: String, expected: String, index: Int = 0) {
        field(label, index).assert(hasText(expected))
    }

    private fun setForms() {
        restoration.setContent {
            MaterialTheme {
                FormsPane(
                    isSaving = false,
                    orderFeedback = null,
                    passageFeedback = null,
                    onSaveOrder = { _, _ -> },
                    onSavePassage = { _, _ -> },
                )
            }
        }
    }

    private fun fillPartialTwoArticleOrder() {
        type("Nom complet du client", "Client Fictif")
        type("Téléphone", "0600000000")
        type("Date de retrait (JJ/MM/AAAA)", "21/12/2026")
        type("Heure (HH:MM)", "17:30")
        type("Description", "Commande d'essai")
        composeRule.onNodeWithText("+ Ajouter un article").performScrollTo().performClick()
        type("Article", "Gâteau (fictif)", index = 0)
        type("Quantité", "1", index = 0)
        field("Unité", index = 0).performTextReplacement("boîte")
        type("Prix unitaire (MAD)", "250,00", index = 0)
        type("Instructions", "Joyeux anniversaire", index = 0)
        type("Équipe", "PAT", index = 0)
        // Second article left partly filled, as staff would before rotating.
        type("Article", "Sablés (fictif)", index = 1)
        type("Quantité", "1,5", index = 1)
        field("Unité", index = 1).performTextReplacement("kg")
    }

    private fun assertPartialTwoArticleOrder() {
        assertField("Nom complet du client", "Client Fictif")
        assertField("Téléphone", "0600000000")
        assertField("Date de retrait (JJ/MM/AAAA)", "21/12/2026")
        assertField("Heure (HH:MM)", "17:30")
        assertField("Description", "Commande d'essai")
        composeRule.onAllNodesWithText("Article").assertCountEquals(2)
        assertField("Article", "Gâteau (fictif)", index = 0)
        assertField("Quantité", "1", index = 0)
        assertField("Unité", "boîte", index = 0)
        assertField("Prix unitaire (MAD)", "250,00", index = 0)
        assertField("Instructions", "Joyeux anniversaire", index = 0)
        assertField("Équipe", "PAT", index = 0)
        assertField("Article", "Sablés (fictif)", index = 1)
        assertField("Quantité", "1,5", index = 1)
        assertField("Unité", "kg", index = 1)
        assertField("Prix unitaire (MAD)", "", index = 1)
    }

    private fun fillPassage() {
        type("Article", "Pain au chocolat (fictif)")
        type("Quantité", "60")
        type("Équipe", "VIE")
        type("Note", "Pour la vitrine")
    }

    private fun assertPassage() {
        assertField("Article", "Pain au chocolat (fictif)")
        assertField("Quantité", "60")
        assertField("Unité", "pièce")
        assertField("Équipe", "VIE")
        assertField("Note", "Pour la vitrine")
    }

    @Test
    fun partiallyFilledMultiArticleOrderSurvivesRotation() {
        setForms()
        fillPartialTwoArticleOrder()

        restoration.emulateSavedInstanceStateRestore()

        assertPartialTwoArticleOrder()
    }

    @Test
    fun passageDraftSurvivesRotation() {
        setForms()
        composeRule.onNodeWithText("Production passage").performClick()
        fillPassage()

        restoration.emulateSavedInstanceStateRestore()

        assertPassage()
    }

    @Test
    fun bothDraftsSurviveSwitchingModesAndRotation() {
        setForms()
        fillPartialTwoArticleOrder()
        composeRule.onNodeWithText("Production passage").performScrollTo().performClick()
        fillPassage()

        restoration.emulateSavedInstanceStateRestore()

        assertPassage()
        composeRule.onNodeWithText("Commande client").performScrollTo().performClick()
        assertPartialTwoArticleOrder()
    }
}
