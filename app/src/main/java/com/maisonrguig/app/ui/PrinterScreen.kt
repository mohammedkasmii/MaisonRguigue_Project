package com.maisonrguig.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.tickets.PairedPrinter
import com.maisonrguig.app.tickets.PaperWidth
import com.maisonrguig.app.tickets.PrintState
import com.maisonrguig.app.tickets.PrinterMode
import com.maisonrguig.app.tickets.testTicket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PrinterScreen(viewModel: AppViewModel) {
    val store = viewModel.services.printerSettings
    val settings by store.settings.collectAsStateWithLifecycle()
    var paired by remember { mutableStateOf<List<PairedPrinter>?>(null) }
    val context = LocalContext.current
    val list = { viewModel.run { paired = withContext(Dispatchers.IO) { viewModel.services.bluetooth.paired() } } }
    val permission =
        rememberLauncherForActivityResult(RequestPermission()) { granted ->
            if (granted) {
                list()
            } else {
                viewModel.tell("Imprimante", "Autorisation Bluetooth refusée. Accordez-la dans les réglages Android de l’application.")
            }
        }

    ListPage(Route.Printer.title) {
        item(key = "reglages") {
            TwoPanes(
                first = {
                    AppCard {
                        SectionTitle("Mode d’impression")
                        Column(Modifier.selectableGroup()) {
                            PrinterMode.entries.forEach { mode ->
                                RadioLine(mode.label, settings.mode == mode) { store.save(settings.copy(mode = mode)) }
                            }
                        }
                        if (settings.mode != PrinterMode.BLUETOOTH) {
                            Text("Aucun bon n’est imprimé sur papier dans ce mode.", color = Colors.Late, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    AppCard {
                        SectionTitle("Papier")
                        Column(Modifier.selectableGroup()) {
                            PaperWidth.entries.forEach { paper ->
                                RadioLine(paper.label, settings.paper == paper) { store.save(settings.copy(paper = paper)) }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .toggleable(settings.cut, role = Role.Switch) { store.save(settings.copy(cut = it)) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Découpe automatique", Modifier.weight(1f))
                            Switch(settings.cut, onCheckedChange = null)
                        }
                    }
                },
                second = {
                    AppCard {
                        SectionTitle("Imprimante Bluetooth")
                        Text(if (settings.address.isEmpty()) "Aucune imprimante choisie." else "Choisie : ${settings.name}")
                        MutedText("Appairez d’abord l’imprimante dans les réglages Bluetooth d’Android.")
                        SecondaryButton("Lister les appareils appairés") {
                            val missing =
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                            if (missing) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) else list()
                        }
                        if (paired?.isEmpty() == true) MutedText("Aucun appareil appairé.")
                        Column(Modifier.selectableGroup()) {
                            paired.orEmpty().forEach { device ->
                                RadioLine(device.name, settings.address == device.address) {
                                    store.save(settings.copy(address = device.address, name = device.name, mode = PrinterMode.BLUETOOTH))
                                }
                            }
                        }
                    }
                    AppCard {
                        SectionTitle("Essai")
                        PrimaryButton("Envoyer un ticket de test") { viewModel.print(listOf(testTicket(viewModel.repository.today()))) }
                    }
                },
            )
        }
    }
}

@Composable
private fun RadioLine(text: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(text)
    }
}

/** What was sent to the printer, ticket by ticket, with its text. */
@Composable
fun PrintPreview(viewModel: AppViewModel) {
    val batch by viewModel.preview.collectAsStateWithLifecycle()
    val jobs by viewModel.services.prints.jobs.collectAsStateWithLifecycle()
    if (batch == null) return
    val shown = jobs.filter { it.batchId == batch }
    Dialog(viewModel::closePreview, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Colors.Cream) {
            Column(Modifier.safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PageTitle("Résultat d’impression")
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(shown, key = { it.id }) { job ->
                        AppCard {
                            PrintResults(listOf(job))
                            Text(job.ticket.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                ButtonRow {
                    PrimaryButton("Fermer", onClick = viewModel::closePreview)
                    val failed = shown.filter { it.state == PrintState.FAILED }
                    if (failed.isNotEmpty()) {
                        SecondaryButton("Réessayer les bons en échec") { viewModel.print(failed.map { it.ticket }) }
                    }
                }
            }
        }
    }
}
