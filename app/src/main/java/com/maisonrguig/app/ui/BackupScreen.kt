package com.maisonrguig.app.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maisonrguig.app.backup.BackupManager
import com.maisonrguig.app.orders.formatMoment

@Composable
fun BackupScreen(viewModel: AppViewModel) {
    val backups = viewModel.services.backups
    val status by backups.status.collectAsStateWithLifecycle()
    val revision = load { viewModel.repository.revision }.value ?: 0
    var undoing by rememberSaveable { mutableStateOf(false) }
    val saveFile = rememberLauncherForActivityResult(CreateDocument("application/octet-stream"), viewModel::onBackupPicked)
    val openFile = rememberLauncherForActivityResult(OpenDocument(), viewModel::onRestorePicked)
    val chooseFolder = rememberLauncherForActivityResult(OpenDocumentTree(), viewModel::onFolderPicked)

    fun pick(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            viewModel.tell("Sauvegarde", NO_FILE_PICKER)
        }
    }

    ListPage(Route.Backup.title) {
        item(key = "sauvegarde") {
            TwoPanes(
                first = {
                    AppCard {
                        SectionTitle("État")
                        Fact("Dernière sauvegarde", status.lastSuccessAt?.let { formatMoment(it, viewModel.services.clock().zone) } ?: "Aucune")
                        Fact("Dossier automatique", status.folderUri?.let(viewModel.services.documents::folderName) ?: "Non choisi")
                        BackupManager.warning(status, revision, revision > 0, viewModel.services.clock().instant())?.let { ErrorText(it) }
                        Text("Cette tablette contient la seule copie des commandes. Gardez aussi une sauvegarde ailleurs : clé USB, carte SD ou ordinateur.")
                    }
                    AppCard {
                        SectionTitle("Sauvegarde automatique")
                        Text("L’application enregistre une copie dans ce dossier à l’ouverture et à la fermeture, s’il y a du nouveau.")
                        ButtonRow {
                            PrimaryButton(if (status.folderUri == null) "Choisir le dossier" else "Changer de dossier") {
                                pick { chooseFolder.launch(null) }
                            }
                            if (status.folderUri != null) SecondaryButton("Sauvegarder maintenant") { viewModel.backUpNow() }
                        }
                    }
                },
                second = {
                    AppCard {
                        SectionTitle("Copie manuelle")
                        Text("Enregistre un fichier à l’endroit de votre choix. Il contient les noms et téléphones des clients : gardez-le en lieu sûr.")
                        SecondaryButton("Enregistrer une sauvegarde") { pick { saveFile.launch(backups.suggestedName()) } }
                    }
                    AppCard {
                        SectionTitle("Restaurer")
                        Text("Remplace toutes les données de la tablette par celles d’une sauvegarde. Son contenu est vérifié et affiché avant confirmation.")
                        SecondaryButton("Choisir une sauvegarde", danger = true) { pick { openFile.launch(arrayOf("*/*")) } }
                        if (backups.canUndoRestore()) {
                            SecondaryButton("Annuler la dernière restauration") { undoing = true }
                        }
                    }
                },
            )
        }
        item(key = "essai") { DemoTools(viewModel) }
    }
    if (undoing) {
        ConfirmDialog(
            title = "Annuler la dernière restauration ?",
            text = "Les données d’avant la restauration remplaceront les données actuelles.",
            confirm = "Annuler la restauration",
            danger = true,
            onDismiss = { undoing = false },
            onConfirm = viewModel::undoRestore,
        )
    }
}
