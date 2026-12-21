package com.maisonrguig.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.data.local.CatalogueItemEntity
import com.maisonrguig.app.data.local.TeamEntity
import com.maisonrguig.app.domain.Amounts
import com.maisonrguig.app.domain.CatalogueDraft
import com.maisonrguig.app.domain.OrderSearch

/** "" = no article open; NEW = a new article; otherwise the ID of the article being edited. */
private const val NEW_ITEM = "new"

/** Catalogue management (Manager and Admin). Saving needs a connection; the list works offline. */
@Composable
internal fun CatalogueScreen(manager: ManagerViewModel) {
    val articles by manager.catalogue.collectAsStateWithLifecycle()
    val teams by manager.teams.collectAsStateWithLifecycle()
    val busy by manager.busy.collectAsStateWithLifecycle()
    val feedback by manager.catalogueFeedback.collectAsStateWithLifecycle()
    val pendingRefresh by manager.cataloguePendingRefresh.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Catalogue (${articles.count { it.active }} actifs)", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                Button(onClick = {
                    manager.clearCatalogueFeedback()
                    editing = NEW_ITEM
                }, modifier = Modifier.heightIn(min = 56.dp)) { Text("+ Ajouter un article") }
            }
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text("Filtrer le catalogue") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            // New articles the server has but this tablet has not downloaded yet.
            val notYetHere = pendingRefresh.filterKeys { id -> articles.none { it.id == id } }.values
            if (notYetHere.isNotEmpty()) {
                Text(
                    "Enregistré sur le serveur, pas encore sur cette tablette : " + notYetHere.joinToString(", ") { "« $it »" } +
                        ". La liste se mettra à jour à la prochaine synchronisation.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (articles.isEmpty()) {
                Text("Catalogue vide sur cette tablette : synchronisez pour le télécharger, ou ajoutez un article.")
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shown = articles.filter { OrderSearch.fold(it.name + " " + it.category.orEmpty()).contains(OrderSearch.fold(filter.trim())) }
                items(shown, key = { it.id }) { item ->
                    CatalogueRow(item, selected = item.id == editing, refreshPending = item.id in pendingRefresh) {
                        manager.clearCatalogueFeedback()
                        editing = item.id
                    }
                }
            }
        }
        Column(Modifier.weight(1f)) {
            val existing = articles.firstOrNull { it.id == editing }
            if (editing == NEW_ITEM || existing != null) {
                // Keyed by article and revision: a newer download replaces a stale form.
                androidx.compose.runtime.key(editing, existing?.revision) {
                    CatalogueEditor(
                        existing = existing,
                        teams = teams,
                        busy = busy,
                        refreshPending = existing != null && existing.id in pendingRefresh,
                        feedback = feedback,
                        onSave = { draft -> manager.saveCatalogueItem(existing, draft) { editing = "" } },
                        onCancel = { editing = "" },
                    )
                }
            } else {
                FeedbackText(feedback)
                Text(
                    "Touchez un article pour le modifier ou le désactiver. Un prix du catalogue est une suggestion : " +
                        "le prix convenu se saisit sur chaque commande, et modifier le catalogue ne change jamais une commande existante.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CatalogueRow(item: CatalogueItemEntity, selected: Boolean, refreshPending: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors =
            CardDefaults.cardColors(
                containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(16.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = if (item.active) FontWeight.SemiBold else FontWeight.Normal)
                Text(
                    listOfNotNull(item.category, item.unit, item.defaultTeamCode?.let { "équipe $it" } ?: "sans équipe").joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Amounts.formatMad(item.suggestedUnitPriceCentimes), style = MaterialTheme.typography.titleMedium)
                if (!item.active) Pill("Désactivé", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                if (refreshPending) RefreshPendingPill("Modifié sur le serveur")
            }
        }
    }
}

private val CatalogueDraftSaver =
    listSaver<CatalogueDraft, Any>(
        save = { listOf(it.name, it.category, it.unit, it.suggestedPrice, it.defaultTeamCode, it.active) },
        restore = { CatalogueDraft(it[0] as String, it[1] as String, it[2] as String, it[3] as String, it[4] as String, it[5] as Boolean) },
    )

@Composable
private fun CatalogueEditor(
    existing: CatalogueItemEntity?,
    teams: List<TeamEntity>,
    busy: Boolean,
    refreshPending: Boolean,
    feedback: FormFeedback?,
    onSave: (CatalogueDraft) -> Unit,
    onCancel: () -> Unit,
) {
    var draft by rememberSaveable(stateSaver = CatalogueDraftSaver) {
        mutableStateOf(
            existing?.let {
                CatalogueDraft(
                    name = it.name,
                    category = it.category.orEmpty(),
                    unit = it.unit,
                    suggestedPrice = Amounts.formatPrice(it.suggestedUnitPriceCentimes),
                    defaultTeamCode = it.defaultTeamCode.orEmpty(),
                    active = it.active,
                )
            } ?: CatalogueDraft(),
        )
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (existing == null) "Nouvel article" else "Modifier « ${existing.name} »", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, label = { Text("Nom de l'article") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(draft.category, { draft = draft.copy(category = it) }, label = { Text("Catégorie (facultatif)") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(draft.unit, { draft = draft.copy(unit = it) }, label = { Text("Unité") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(
            draft.suggestedPrice,
            { draft = draft.copy(suggestedPrice = it) },
            label = { Text("Prix unitaire suggéré (MAD)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Équipe par défaut", style = MaterialTheme.typography.titleSmall)
        TeamChips(teams = teams, selected = draft.defaultTeamCode, noneLabel = "Aucune (pas de production)") {
            draft = draft.copy(defaultTeamCode = it)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = draft.active, onCheckedChange = { draft = draft.copy(active = it) })
            Text(if (draft.active) "Actif : proposé lors de la prise de commande" else "Désactivé : n'est plus proposé (les commandes existantes ne changent pas)")
        }
        FeedbackText(feedback)
        if (refreshPending) {
            // Editing now would be based on the old revision and be refused as a conflict.
            Text(
                "Une modification de cet article est enregistrée sur le serveur mais pas encore sur cette tablette. " +
                    "Modification possible après la prochaine synchronisation.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { onSave(draft) }, enabled = !busy && !refreshPending, modifier = Modifier.heightIn(min = 56.dp)) {
                Text(if (busy) "Enregistrement…" else "Enregistrer sur le serveur")
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = 56.dp)) { Text("Fermer") }
        }
        Text(
            "Connexion nécessaire : le catalogue est partagé par toutes les tablettes et modifié directement sur le serveur.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Team choice as large chips; "" means no team. Inactive teams are not offered. */
@Composable
internal fun TeamChips(teams: List<TeamEntity>, selected: String, noneLabel: String = "Aucune équipe", onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = selected.isBlank(), onClick = { onSelect("") }, label = { Text(noneLabel) }, modifier = Modifier.heightIn(min = 48.dp))
        teams.filter { it.active || it.code == selected }.forEach { team ->
            FilterChip(
                selected = selected.equals(team.code, ignoreCase = true),
                onClick = { onSelect(team.code) },
                label = { Text("${team.code} · ${team.name}") },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}
