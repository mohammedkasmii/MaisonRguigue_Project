package com.maisonrguig.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.R
import com.maisonrguig.app.backup.BackupManager
import com.maisonrguig.app.orders.countStatuses
import com.maisonrguig.app.orders.formatLongDay

private class Tile(val route: Route, val title: String, val hint: String, @DrawableRes val icon: Int)

private val tiles =
    listOf(
        Tile(Route.NewOrder, "Nouvelle commande particulier", "Créer un bon client", R.drawable.ic_add),
        Tile(Route.CafeDay, "Commandes cafés", "Préparer aujourd’hui ou demain", R.drawable.ic_cup),
        Tile(Route.Planning, "Commandes du jour", "Planning et récapitulatif", R.drawable.ic_calendar),
        Tile(Route.History, "Historique particuliers", "Retrouver un bon", R.drawable.ic_search),
        Tile(Route.Clients, "Gestion des clients", "Coordonnées et commandes", R.drawable.ic_person),
        Tile(Route.Cafes, "Gestion des cafés", "Répertoire et habitudes", R.drawable.ic_store),
        Tile(Route.Printer, "Imprimante", "Connexion et ticket de test", R.drawable.ic_print),
        Tile(Route.Backup, "Sauvegarde", "Protéger et restaurer les données", R.drawable.ic_save),
    )

@Composable
fun HomeScreen(viewModel: AppViewModel) {
    val repository = viewModel.repository
    val today by viewModel.today.collectAsStateWithLifecycle()
    val day = load(today) { repository.observeDay(today) }
    val overdue = load(today) { repository.countOverdue(today) }
    val revision = load { repository.revision }
    val backup by viewModel.services.backups.status.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(Modifier.fillMaxWidth(), color = Colors.Brown, shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Maison Rguig", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                Text("Les commandes de la pâtisserie", color = Colors.OnBrown)
                Text(formatLongDay(today), color = Colors.OnBrown, fontWeight = FontWeight.SemiBold)
            }
        }

        // Cards appearing one by one would move the tiles under the finger of someone already tapping.
        if (listOf(day, overdue, revision).any { !it.ready && !it.failed }) return@Column

        val late = overdue.value ?: 0
        if (late > 0) {
            AppCard(color = Colors.LateBackground, onClick = { viewModel.go(Route.Overdue) }) {
                Text(
                    if (late == 1) "1 commande en retard" else "$late commandes en retard",
                    color = Colors.Late,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text("Date passée, récupération non confirmée. Toucher pour vérifier.")
            }
        }

        val changes = revision.value ?: 0
        BackupManager.warning(backup, changes, hasOrders = changes > 0, viewModel.services.clock().instant())?.let {
            AppCard(color = Colors.LateBackground, onClick = { viewModel.go(Route.Backup) }) {
                Text("Sauvegarde à vérifier", color = Colors.Late, style = MaterialTheme.typography.titleMedium)
                Text(it)
            }
        }

        LoadStatus(day)
        day.value?.let { orders ->
            val counts = countStatuses(orders)
            Grid(
                listOf(
                    "Commandes du jour" to counts.total,
                    "En attente" to counts.pending,
                    "Récupérées" to counts.collected,
                    "Annulées" to counts.cancelled,
                ),
                columns = { if (it >= 600) 4 else 2 },
            ) { (label, value) ->
                Surface(Modifier.fillMaxSize(), color = Color.White, shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}) {
                        Text("$value", style = MaterialTheme.typography.headlineMedium, color = Colors.Brown)
                        MutedText(label)
                    }
                }
            }
        }

        SectionTitle("Que souhaitez-vous faire ?")
        Grid(tiles, columns = { if (it >= 850) 3 else if (it >= 510) 2 else 1 }) { TileCard(it) { viewModel.go(it.route) } }
    }
}

@Composable
private fun TileCard(tile: Tile, onClick: () -> Unit) {
    val primary = tile.route == Route.NewOrder
    val ink = if (primary) Color.White else Colors.Ink
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxSize(),
        color = if (primary) Colors.Brown else Color.White,
        shape = RoundedCornerShape(18.dp),
        border = if (primary) null else BorderStroke(1.dp, Colors.Line),
    ) {
        Row(
            Modifier.padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(tile.icon), null, Modifier.size(32.dp), tint = if (primary) Colors.OnBrown else Colors.Brown)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tile.title, color = ink, style = MaterialTheme.typography.titleMedium)
                Text(tile.hint, color = if (primary) Colors.OnBrown else Colors.Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Rows of equal cards; [columns] receives the available width in dp. */
@Composable
private fun <T> Grid(items: List<T>, columns: (Int) -> Int, cell: @Composable (T) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = columns(maxWidth.value.toInt())
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items.chunked(count).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { item ->
                        Column(Modifier.weight(1f).fillMaxHeight()) { cell(item) }
                    }
                    repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
