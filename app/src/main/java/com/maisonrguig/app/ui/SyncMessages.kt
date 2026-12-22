package com.maisonrguig.app.ui

import com.maisonrguig.app.sync.SyncStatus

/** One line of the sync banner; [isError] lines are shown in the error colour. */
data class BannerLine(val text: String, val isError: Boolean = false)

/**
 * The banner text. Records saved before the v2 update ([SyncBanner.localOnly]) were never sent, so they
 * are neither "sent" nor "refused by the server": they get their own line.
 */
fun syncBannerLines(banner: SyncBanner): List<BannerLine> =
    buildList {
        add(
            BannerLine(
                when {
                    // "Accepted" only when nothing is waiting, refused, or kept back; otherwise say only that
                    // nothing is waiting, and the lines below explain the refused or kept-back records.
                    banner.pending == 0 && banner.rejected == 0 && banner.localOnly == 0 ->
                        "Tous les enregistrements de cette tablette ont été acceptés par le serveur."
                    banner.pending == 0 -> "Aucun enregistrement n'attend l'envoi."
                    banner.pending == 1 -> "1 enregistrement attend l'envoi : les autres tablettes ne l'ont pas encore."
                    else -> "${banner.pending} enregistrements attendent l'envoi : les autres tablettes ne les ont pas encore."
                },
            ),
        )
        if (banner.rejected > 0) {
            add(
                BannerLine(
                    if (banner.rejected == 1) {
                        "1 enregistrement refusé par le serveur : voir « $NEEDS_ATTENTION_LABEL » dans la liste."
                    } else {
                        "${banner.rejected} enregistrements refusés par le serveur : voir « $NEEDS_ATTENTION_LABEL » dans la liste."
                    },
                    isError = true,
                ),
            )
        }
        if (banner.localOnly > 0) {
            add(
                BannerLine(
                    if (banner.localOnly == 1) {
                        "1 enregistrement d'avant la mise à jour reste sur cette tablette et ne sera pas envoyé : " +
                            "voir « $LOCAL_ONLY_LABEL » dans la liste."
                    } else {
                        "${banner.localOnly} enregistrements d'avant la mise à jour restent sur cette tablette et ne seront pas envoyés : " +
                            "voir « $LOCAL_ONLY_LABEL » dans la liste."
                    },
                ),
            )
        }
    }

/** What was saved, kept so its confirmation can follow the record's sync status. */
enum class SavedKind(val label: String) {
    ORDER("Commande"),
    PASSAGE("Demande"),
}

/**
 * The confirmation under a form after a save. It follows the record's current status in the list, so it
 * never still says "waiting" once the record is synchronized or refused. [status] is null until the list
 * has the record. Both labels are feminine, hence "enregistrée".
 */
fun saveConfirmation(kind: SavedKind, reference: String, status: SyncStatus?): FormFeedback {
    val saved = "${kind.label} $reference enregistrée sur cette tablette."
    return when (status) {
        null, SyncStatus.LOCAL_PENDING -> FormFeedback(false, listOf("$saved En attente de synchronisation."))
        SyncStatus.SYNCING -> FormFeedback(false, listOf("$saved Synchronisation en cours…"))
        SyncStatus.SYNCED ->
            FormFeedback(
                false,
                listOf("${kind.label} $reference synchronisée : les autres tablettes la reçoivent à leur prochaine synchronisation."),
            )
        SyncStatus.NEEDS_ATTENTION ->
            FormFeedback(true, listOf("${kind.label} $reference refusée par le serveur : voir « $NEEDS_ATTENTION_LABEL » dans la liste."))
        SyncStatus.LOCAL_ONLY -> FormFeedback(false, listOf("$saved Elle reste sur cette tablette et ne sera pas envoyée."))
        SyncStatus.MISSING_COMMAND -> FormFeedback(true, listOf("$saved Erreur : envoi non programmé."))
    }
}

/** Badge labels, also quoted by the banner and confirmations so staff can find the record. */
const val NEEDS_ATTENTION_LABEL = "À vérifier : refusée"
const val LOCAL_ONLY_LABEL = "Reste sur cette tablette"
