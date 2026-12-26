package com.maisonrguig.app.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.maisonrguig.app.AppServices
import com.maisonrguig.app.MainActivity
import com.maisonrguig.app.MaisonRguigApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals

typealias AppRule = AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>

/** Uses the app as the staff do: by the words on screen. */
class AppRobot(private val rule: AppRule) {
    val services: AppServices get() = ApplicationProvider.getApplicationContext<MaisonRguigApplication>().services
    val repository get() = services.repository

    private fun first(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        try {
            rule.waitUntil(10_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: ComposeTimeoutException) {
            val shown = rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
            val texts = shown.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            throw AssertionError("Not shown: ${matcher.description}\nOn screen: ${texts.joinToString(" | ")}", e)
        }
        return rule.onAllNodes(matcher).onFirst()
    }

    private fun SemanticsNodeInteraction.reveal() = apply { runCatching { performScrollTo() } }

    fun sees(text: String) {
        first(hasText(text, substring = true))
    }

    fun doesNotSee(text: String) {
        rule.waitUntil("« $text » is gone", 10_000) {
            rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isEmpty()
        }
    }

    fun tap(text: String) {
        first(hasText(text) and hasClickAction()).reveal().performClick()
        rule.waitForIdle()
    }

    /** A tile or card, which contains more than its title. */
    fun open(text: String) {
        first(hasText(text, substring = true) and hasClickAction()).reveal().performClick()
        rule.waitForIdle()
    }

    fun tapInDialog(text: String) {
        first(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()
    }

    fun type(label: String, value: String) {
        first(hasText(label) and hasSetTextAction()).reveal().performTextReplacement(value)
        rule.waitForIdle()
    }

    fun fieldContains(label: String, value: String) {
        val node = first(hasText(label) and hasSetTextAction()).fetchSemanticsNode()
        assertEquals(value, node.config[SemanticsProperties.EditableText].text)
    }

    fun pressBack() {
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    fun viewModel(block: (AppViewModel) -> Unit) {
        rule.activityRule.scenario.onActivity { block(ViewModelProvider(it, AppViewModel.Factory)[AppViewModel::class.java]) }
        rule.waitForIdle()
    }

    fun <T> data(block: suspend AppServices.() -> T): T = runBlocking { services.block() }
}
