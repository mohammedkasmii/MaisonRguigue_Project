package com.maisonrguig.app.ui

import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.MainActivity
import com.maisonrguig.app.orders.ContactInput
import com.maisonrguig.app.orders.DraftInput
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.OrderStatus
import com.maisonrguig.app.tickets.PrinterMode
import com.maisonrguig.app.tickets.PrinterSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The whole app, from the home screen to the database, as the staff use it. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w800dp-h1280dp-port-mdpi")
class AppFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()
    private val app = AppRobot(rule)

    private fun rotate(landscape: Boolean) {
        RuntimeEnvironment.setQualifiers(if (landscape) "w1280dp-h800dp-land-mdpi" else "w800dp-h1280dp-port-mdpi")
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
    }

    private fun saved(): List<Order> = app.data { repository.exportAll().orders }

    private fun existingOrder(daysFromToday: Long = 0): Order =
        app.data {
            val today = repository.today()
            val order =
                repository.createIndividual(ContactInput("Alaoui", "Salma", "0600000001"), DraftInput("1 fraisier", "250", today), null, "t")
            repository.updateOrder(order.id, ContactInput("Alaoui", "Salma", "0600000001"), DraftInput("1 fraisier", "250", today.plusDays(daysFromToday)))
        }

    private fun cafes(count: Int) =
        app.data { (1..count).map { repository.saveCafe(null, "Café $it", "050000000$it", "$it croissants", "100") } }

    private fun fillOrder() {
        app.type("Téléphone", "0612345678")
        app.type("Nom", "Tazi")
        app.type("Prénom", "Inès")
        app.type("Détails de la commande", "2 tartes\n1 cake")
        app.type("Prix total (DH)", "350,25")
    }

    @Test
    fun anOrderIsSavedPrintedAndLeadsBackHome() {
        app.open("Nouvelle commande particulier")
        fillOrder()
        app.tap("Valider et imprimer")
        app.sees("Commande n°1")
        app.sees("350,25 DH")
        app.sees("Simulation : aperçu généré")
        val order = saved().single()
        assertEquals("2 tartes\n1 cake", order.contenu)
        assertEquals(35025L, order.prixCentimes)
        app.pressBack()
        app.sees("Que souhaitez-vous faire ?")
    }

    @Test
    fun missingFieldsAreShownAndNothingIsSaved() {
        app.open("Nouvelle commande particulier")
        app.type("Téléphone", "12")
        app.tap("Valider et imprimer")
        app.sees("Numéro de téléphone invalide")
        app.sees("Renseignez le nom.")
        app.sees("Renseignez les détails de la commande.")
        app.sees("5 champs à corriger")
        assertEquals(0, saved().size)
    }

    @Test
    fun rotationKeepsTheFormAndLeavingAsksFirst() {
        app.open("Nouvelle commande particulier")
        fillOrder()
        rotate(landscape = true)
        app.fieldContains("Détails de la commande", "2 tartes\n1 cake")
        app.fieldContains("Prix total (DH)", "350,25")
        app.pressBack()
        app.sees("Brouillon non enregistré")
        rotate(landscape = false)
        app.tapInDialog("Continuer la saisie")
        app.fieldContains("Nom", "Tazi")
        app.tap("Valider et imprimer")
        app.sees("Commande n°1")
        assertEquals(1, saved().size)
    }

    @Test
    fun aKnownCustomerIsSelectedFromTheNumber() {
        val existing = existingOrder()
        app.open("Nouvelle commande particulier")
        app.type("Téléphone", "0600")
        app.tap("Alaoui Salma · 0600000001")
        app.sees("Changer de client")
        app.type("Détails de la commande", "1 cake")
        app.type("Prix total (DH)", "80")
        app.tap("Valider et imprimer")
        app.sees("Commande n°2")
        assertEquals(listOf(existing.clientId, existing.clientId), saved().map { it.clientId })
    }

    @Test
    fun anOverdueOrderWaitsForStaffConfirmation() {
        existingOrder(daysFromToday = -3)
        app.sees("1 commande en retard")
        app.open("1 commande en retard")
        app.sees("Alaoui Salma")
        app.tap("Marquer récupérée")
        assertEquals("tapping once is not enough", OrderStatus.EN_ATTENTE, saved().single().statut)
        app.tapInDialog("Oui, récupérée")
        app.sees("Aucune commande en retard.")
        assertEquals(OrderStatus.RECUPEREE, saved().single().statut)
    }

    @Test
    fun everyCafeIsValidatedOnceWithItsChanges() {
        cafes(3)
        app.open("Commandes cafés")
        app.sees("3 à valider · 0 enregistrée(s)")
        app.viewModel { it.editCafeDraft(2, it.today.value, CafeDraft("99 brioches", "120")) }
        rotate(landscape = true)
        app.tap("Tout valider et imprimer (3)")
        app.sees("3 commande(s) enregistrée(s)")
        app.pressBack()
        app.open("Commandes cafés")
        app.sees("0 à valider · 3 enregistrée(s)")
        app.doesNotSee("Tout valider et imprimer")
        assertEquals(listOf("1 croissants", "99 brioches", "3 croissants"), saved().sortedBy { it.cafeId }.map { it.contenu })
        app.tap("Demain")
        app.sees("3 à valider · 0 enregistrée(s)")
    }

    @Test
    fun extraOrdersCanBeAddedAgainAndAgain() {
        cafes(1)
        repeat(2) {
            app.open("Commandes cafés")
            app.tap("Ajouter une commande supplémentaire")
            app.type("Détails de la commande", "10 brioches")
            app.type("Prix total (DH)", "55")
            app.tap("Valider et imprimer")
            app.sees("Commande n°${it + 1}")
            app.sees("BON CAFÉ · Supplémentaire")
            app.pressBack()
        }
        assertEquals(2, saved().size)
    }

    @Test
    fun aPrinterFailureKeepsTheOrderAndAllowsReprintingOneTicket() {
        app.data { printerSettings.save(PrinterSettings(PrinterMode.PARTIEL)) }
        app.open("Nouvelle commande particulier")
        fillOrder()
        app.tap("Valider et imprimer")
        app.sees("Simulation : connexion interrompue.")
        assertEquals(1, saved().size)
        app.data { printerSettings.save(PrinterSettings(PrinterMode.SIMULATION)) }
        app.viewModel { it.reprintFailed(listOf(1)) }
        app.doesNotSee("Simulation : connexion interrompue.")
        assertEquals(3, app.data { prints.jobs.value.size })
    }

    @Test
    fun cancellingAndDeletingBothAskFirst() {
        existingOrder()
        app.open("Commandes du jour")
        app.open("n°1 · Alaoui Salma")
        app.tap("Annuler la commande")
        app.tapInDialog("Annuler la commande")
        app.sees("Remettre en attente")
        assertEquals(OrderStatus.ANNULEE, saved().single().statut)
        app.tap("Supprimer")
        app.tapInDialog("Retour")
        assertEquals(1, saved().size)
        app.tap("Supprimer")
        app.tapInDialog("Supprimer")
        app.sees("Aucune commande pour cette date.")
        assertEquals(0, saved().size)
    }

    @Test
    fun anOrderCanBeEditedAndPrintedSelectively() {
        existingOrder()
        app.viewModel { it.go(Route.OrderPage(1)) }
        app.tap("Modifier")
        app.type("Prix total (DH)", "")
        app.sees("Saisissez un prix positif ou nul")
        app.type("Prix total (DH)", "300")
        app.tap("Enregistrer les modifications")
        app.sees("300,00 DH")
        app.tap("Imprimer / réimprimer")
        app.tapInDialog("Bon laboratoire")
        app.sees("Résultat d’impression")
        assertEquals(1, app.data { prints.jobs.value.size })
        assertFalse(app.data { prints.jobs.value.single().ticket.text.contains("DH") })
        app.tapInDialog("Fermer")
    }

    @Test
    fun theHistoryKeepsItsSearchWhenComingBack() {
        existingOrder()
        app.open("Historique particuliers")
        app.type("Rechercher", "salma")
        app.open("n°1 · Alaoui Salma")
        app.sees("Actions")
        app.pressBack()
        app.fieldContains("Rechercher", "salma")
        app.type("Rechercher", "zzz")
        app.sees("Aucune commande trouvée.")
    }

    @Test
    fun aBackupIsConfirmedBeforeReplacingAnything() {
        existingOrder()
        val file = app.data { backups.create() }
        app.data { repository.deleteOrder(1) }
        app.viewModel { model -> model.run { model.showRestore(model.services.backups.read(file)) } }
        app.sees("Remplacer toutes les données ?")
        app.tapInDialog("Annuler")
        assertEquals(0, saved().size)
        app.viewModel { model -> model.run { model.showRestore(model.services.backups.read(file)) } }
        app.tapInDialog("Remplacer")
        app.sees("Données restaurées : 1 commande(s)")
        assertEquals(1, saved().size)
    }

    @Test
    fun theAppNeverAsksForTheNetwork() {
        val info = rule.activity.packageManager.getPackageInfo(rule.activity.packageName, PackageManager.GET_PERMISSIONS)
        val permissions = info.requestedPermissions.orEmpty().toList()
        assertFalse(permissions.any { it.endsWith("INTERNET") || it.endsWith("ACCESS_NETWORK_STATE") })
        assertTrue(permissions.contains("android.permission.BLUETOOTH_CONNECT"))
    }
}
