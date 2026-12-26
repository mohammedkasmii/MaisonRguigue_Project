package com.maisonrguig.app.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.R
import com.maisonrguig.app.exports.Workbook
import com.maisonrguig.app.orders.formatMoment
import kotlinx.coroutines.delay

@Composable
fun MaisonApp(viewModel: AppViewModel) {
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val saver = rememberSaveableStateHolder()
    val page = pages.last()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshToday()
        viewModel.backUpAutomatically()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.backUpAutomatically() }
    BackHandler(enabled = pages.size > 1) { viewModel.back() }

    // Forget the forms of pages that were closed.
    var known by remember { mutableStateOf(pages.map { it.key }.toSet()) }
    LaunchedEffect(pages) {
        val open = pages.map { it.key }.toSet()
        (known - open).forEach { saver.removeState(it) }
        known = open
    }

    Surface(Modifier.fillMaxSize(), color = Colors.Cream) {
        Column(Modifier.background(Color.White).safeDrawingPadding().background(Colors.Cream)) {
            TopBar(canGoBack = pages.size > 1)
            BusyLine(viewModel)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                CompositionLocalProvider(LocalWide provides (maxWidth >= 840.dp)) {
                    saver.SaveableStateProvider(page.key) { PageContent(viewModel, page.route) }
                }
            }
        }
    }

    PrintPreview(viewModel)
    RestoreConfirmation(viewModel)
    ExportPicker(viewModel)
    notice?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissNotice,
            title = { Text(it.title) },
            text = { Text(it.text) },
            confirmButton = { PrimaryButton("OK", onClick = viewModel::dismissNotice) },
        )
    }
}

@Composable
private fun PageContent(viewModel: AppViewModel, route: Route) {
    when (route) {
        Route.Home -> HomeScreen(viewModel)
        Route.NewOrder -> NewOrderScreen(viewModel)
        Route.CafeDay -> CafeDayScreen(viewModel)
        is Route.Extra -> ExtraScreen(viewModel, route.cafeId)
        is Route.Batch -> BatchScreen(viewModel, route.orderIds)
        is Route.OrderPage -> OrderScreen(viewModel, route.id)
        is Route.EditOrder -> EditOrderScreen(viewModel, route.id)
        Route.Planning -> PlanningScreen(viewModel)
        Route.Overdue -> OverdueScreen(viewModel)
        Route.History -> HistoryScreen(viewModel)
        Route.Clients -> ClientsScreen(viewModel)
        is Route.ClientPage -> ClientScreen(viewModel, route.id)
        is Route.ClientForm -> ClientFormScreen(viewModel, route.id)
        Route.Cafes -> CafesScreen(viewModel)
        is Route.CafePage -> CafeScreen(viewModel, route.id)
        is Route.CafeForm -> CafeFormScreen(viewModel, route.id)
        Route.Printer -> PrinterScreen(viewModel)
        Route.Backup -> BackupScreen(viewModel)
    }
}

@Composable
private fun TopBar(canGoBack: Boolean) {
    // Same path as Android's back gesture, so an unsaved form is protected both ways.
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    Surface(color = Color.White, border = BorderStroke(1.dp, Colors.Line)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canGoBack) {
                TextButton({ dispatcher?.onBackPressed() }, Modifier.heightIn(min = 52.dp)) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = null, Modifier.size(24.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Retour")
                }
            }
            Text(
                "MAISON RGUIG",
                Modifier.weight(1f).padding(horizontal = 10.dp),
                color = Colors.Brown,
                fontWeight = FontWeight.Black,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("● Hors ligne", color = Colors.Green, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Only for actions long enough to notice. */
@Composable
private fun BusyLine(viewModel: AppViewModel) {
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) delay(400)
        visible = busy
    }
    if (visible) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Colors.Gold)
}

@Composable
private fun ExportPicker(viewModel: AppViewModel) {
    val picker = rememberLauncherForActivityResult(CreateDocument(Workbook.MIME), viewModel::onExportPicked)
    LaunchedEffect(viewModel) {
        viewModel.exportPicker.collect { name ->
            try {
                picker.launch(name)
            } catch (_: ActivityNotFoundException) {
                viewModel.tell("Export Excel", NO_FILE_PICKER)
            }
        }
    }
}

const val NO_FILE_PICKER = "Cette tablette n’a pas d’application pour choisir un fichier."

@Composable
private fun RestoreConfirmation(viewModel: AppViewModel) {
    val candidate by viewModel.restoreCandidate.collectAsStateWithLifecycle()
    val manifest = candidate?.manifest ?: return
    val date = formatMoment(manifest.createdAt, viewModel.services.clock().zone)
    ConfirmDialog(
        title = "Remplacer toutes les données ?",
        text =
            "Sauvegarde du $date : ${manifest.orders} commande(s), ${manifest.clients} client(s), ${manifest.cafes} café(s).\n\n" +
                "Elle remplacera toutes les données actuelles de cette tablette. Une copie des données actuelles sera gardée pour pouvoir revenir en arrière.",
        confirm = "Remplacer",
        danger = true,
        dismiss = "Annuler",
        onDismiss = viewModel::cancelRestore,
        onConfirm = viewModel::confirmRestore,
    )
}
