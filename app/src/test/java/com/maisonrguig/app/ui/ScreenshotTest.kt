package com.maisonrguig.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.MainActivity
import com.maisonrguig.app.orders.CafeNature
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Opens every screen with fictional data, and saves pictures for a person to review. */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()
    private val app = AppRobot(rule)

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-mdpi")
    fun portrait() = everyScreen("portrait")

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun landscape() = everyScreen("paysage")

    private fun everyScreen(folder: String) {
        val data = app.data { demoData(repository.today(), clock().zone).also { repository.replaceAll(it) } }
        val today = app.data { repository.today() }
        val extra = data.orders.last { it.nature == CafeNature.SUPPLEMENTAIRE }
        val individual = data.orders.last { it.clientId != null && it.dateRecuperation == today.toString() }
        listOf(
            Triple("01-accueil", Route.Home, "Que souhaitez-vous faire ?"),
            Triple("02-nouvelle-commande", Route.NewOrder, "Valider et imprimer"),
            Triple("03-commandes-cafes", Route.CafeDay, "à valider"),
            Triple("04-supplementaire", Route.Extra(1), "Café Atlas"),
            Triple("05-lot", Route.Batch(data.orders.takeLast(3).map { it.id }), "3 commande(s) enregistrée(s)"),
            Triple("06-commande", Route.OrderPage(individual.id), "Actions"),
            Triple("07-commande-supplementaire", Route.OrderPage(extra.id), "Actions"),
            Triple("08-modifier-commande", Route.EditOrder(individual.id), "Enregistrer les modifications"),
            Triple("09-commandes-du-jour", Route.Planning, "commande(s) ·"),
            Triple("10-en-retard", Route.Overdue, "En retard"),
            Triple("11-historique", Route.History, "n°"),
            Triple("12-clients", Route.Clients, "commande(s)"),
            Triple("13-client", Route.ClientPage(1), "Historique"),
            Triple("14-modifier-client", Route.ClientForm(1), "Enregistrer"),
            Triple("15-cafes", Route.Cafes, "Café Atlas"),
            Triple("16-cafe", Route.CafePage(1), "Historique de la période"),
            Triple("17-modifier-cafe", Route.CafeForm(1), "Enregistrer"),
            Triple("18-imprimante", Route.Printer, "Mode d’impression"),
            Triple("19-sauvegarde", Route.Backup, "Restaurer"),
        ).forEach { (name, route, expected) ->
            app.viewModel { if (route != Route.Home) it.go(route) }
            app.sees(expected)
            picture(folder, name)
            app.viewModel { it.back() }
        }
        app.viewModel { it.go(Route.NewOrder) }
        app.tap("Valider et imprimer")
        app.sees("champs à corriger")
        picture(folder, "20-champs-a-corriger")
    }

    private fun picture(folder: String, name: String) {
        rule.waitForIdle()
        rule.activityRule.scenario.onActivity { activity ->
            val view = activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val file = File("build/screenshots/$folder/$name.png").apply { parentFile!!.mkdirs() }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
