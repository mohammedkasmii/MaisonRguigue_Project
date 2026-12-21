package com.maisonrguig.app.ui

import com.maisonrguig.app.sync.OnlineResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionFeedbackTest {
    private val success = "Commande marquée « Récupérée »."

    @Test
    fun onlyAFullyDownloadedResultIsCalledASuccess() {
        assertEquals(FormFeedback(isError = false, messages = listOf(success)), actionFeedback(OnlineResult.Done, success))
    }

    @Test
    fun acceptedButNotDownloadedSaysSoAndAsksNotToRepeat() {
        val feedback = actionFeedback(OnlineResult.AcceptedRefreshPending("Pas de connexion au serveur."), success)
        assertFalse(feedback.isError)
        assertEquals(REFRESH_PENDING_TITLE, feedback.messages[0])
        assertTrue(feedback.messages[1].startsWith("Ne refaites pas l'action"))
        assertTrue(feedback.messages[1].endsWith("Pas de connexion au serveur."))
        assertFalse(feedback.messages.contains(success))
    }

    @Test
    fun refusalsAndMissingConnectionAreErrors() {
        val refused = actionFeedback(OnlineResult.Refused("WORK_NOT_COMPLETE", "2 article(s) pas encore terminé(s)."), success)
        assertTrue(refused.isError)
        assertEquals(listOf("Refusé par le serveur : 2 article(s) pas encore terminé(s)."), refused.messages)
        val offline = actionFeedback(OnlineResult.NeedsConnection("Pas de connexion."), success)
        assertTrue(offline.isError)
        assertTrue(offline.messages.single().startsWith("Non enregistré"))
    }
}
