package com.maisonrguig.app.ui

import com.maisonrguig.app.sync.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMessagesTest {
    private fun banner(pending: Int = 0, rejected: Int = 0, localOnly: Int = 0) =
        SyncBanner(configured = true, pending = pending, rejected = rejected, lastSuccessAtEpochMs = null, problem = null, localOnly = localOnly)

    @Test
    fun everythingAcceptedSaysSo() {
        assertEquals(
            listOf(BannerLine("Tous les enregistrements de cette tablette ont été acceptés par le serveur.")),
            syncBannerLines(banner()),
        )
    }

    @Test
    fun aRefusedRecordAloneIsNotCalledSentOrAccepted() {
        val lines = syncBannerLines(banner(rejected = 1))
        val text = lines.joinToString("\n") { it.text }
        assertFalse(text.contains("envoyés"))
        assertFalse(text.contains("acceptés"))
        assertEquals(BannerLine("Aucun enregistrement n'attend l'envoi."), lines.first())
        assertEquals(
            BannerLine("1 enregistrement refusé par le serveur : voir « $NEEDS_ATTENTION_LABEL » dans la liste.", isError = true),
            lines[1],
        )
        assertEquals(2, lines.size)
    }

    @Test
    fun legacyRecordsAreNeitherSentNorRefusedByTheServer() {
        val lines = syncBannerLines(banner(localOnly = 1))
        val text = lines.joinToString("\n") { it.text }
        assertFalse(text.contains("sont envoyés"))
        assertFalse(text.contains("refusé"))
        assertEquals("Aucun enregistrement n'attend l'envoi.", lines.first().text)
        assertTrue(lines[1].text.contains("d'avant la mise à jour reste sur cette tablette et ne sera pas envoyé"))
        assertTrue(lines[1].text.contains("« $LOCAL_ONLY_LABEL »"))
        assertFalse(lines[1].isError)
    }

    @Test
    fun serverRefusalsAndLegacyRecordsAreCountedSeparately() {
        val lines = syncBannerLines(banner(rejected = 2, localOnly = 3))
        assertEquals(3, lines.size)
        assertEquals(
            BannerLine("2 enregistrements refusés par le serveur : voir « $NEEDS_ATTENTION_LABEL » dans la liste.", isError = true),
            lines[1],
        )
        assertTrue(lines[2].text.startsWith("3 enregistrements d'avant la mise à jour restent sur cette tablette"))
    }

    @Test
    fun pendingRecordsAreNotCalledSent() {
        assertEquals(
            "1 enregistrement attend l'envoi : les autres tablettes ne l'ont pas encore.",
            syncBannerLines(banner(pending = 1, localOnly = 1)).first().text,
        )
    }

    @Test
    fun confirmationFollowsTheRecordStatus() {
        val pending = saveConfirmation(SavedKind.ORDER, "A-0001", SyncStatus.LOCAL_PENDING)
        assertEquals(listOf("Commande A-0001 enregistrée sur cette tablette. En attente de synchronisation."), pending.messages)

        val synced = saveConfirmation(SavedKind.ORDER, "A-0001", SyncStatus.SYNCED)
        assertFalse(synced.isError)
        assertFalse(synced.messages.single().contains("En attente"))
        assertTrue(synced.messages.single().startsWith("Commande A-0001 synchronisée"))

        val refused = saveConfirmation(SavedKind.PASSAGE, "A-0002", SyncStatus.NEEDS_ATTENTION)
        assertTrue(refused.isError)
        assertFalse(refused.messages.single().contains("En attente"))
        assertTrue(refused.messages.single().startsWith("Demande A-0002 refusée par le serveur"))
    }

    @Test
    fun savedConfirmationIsRebuiltFromTheCurrentListStatus() {
        val ref = SavedRef(SavedKind.ORDER, id = "order-1", reference = "A-0001")
        val shown = FormFeedback(false, listOf("ancien texte"), saved = ref)

        val beforeListUpdate = shown.followingSyncStatus { null }!!
        assertTrue(beforeListUpdate.messages.single().endsWith("En attente de synchronisation."))

        val afterSync = shown.followingSyncStatus { id -> if (id == "order-1") SyncStatus.SYNCED else null }!!
        assertTrue(afterSync.messages.single().startsWith("Commande A-0001 synchronisée"))
        assertEquals(ref, afterSync.saved)

        val afterRefusal = shown.followingSyncStatus { SyncStatus.NEEDS_ATTENTION }!!
        assertTrue(afterRefusal.isError)
    }

    @Test
    fun otherFeedbackIsShownUnchanged() {
        val error = FormFeedback(true, listOf("Votre rôle ne permet pas cette action."))
        assertEquals(error, error.followingSyncStatus { SyncStatus.SYNCED })
        assertNull((null as FormFeedback?).followingSyncStatus { SyncStatus.SYNCED })
    }
}
