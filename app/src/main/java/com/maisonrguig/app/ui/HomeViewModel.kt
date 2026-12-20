package com.maisonrguig.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maisonrguig.app.MaisonRguigApplication
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.OrderListItem
import com.maisonrguig.app.data.PassageListItem
import com.maisonrguig.app.domain.DraftValidator
import com.maisonrguig.app.domain.OrderDraft
import com.maisonrguig.app.domain.PassageDraft
import com.maisonrguig.app.domain.Validation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface TabletState {
    data object Loading : TabletState

    data object NotProvisioned : TabletState

    data class Ready(val code: String) : TabletState
}

data class FormFeedback(val isError: Boolean, val messages: List<String>)

class HomeViewModel(private val store: LocalRecordStore) : ViewModel() {
    val tabletState: StateFlow<TabletState> =
        store.observeTabletCode()
            .map { code -> if (code == null) TabletState.NotProvisioned else TabletState.Ready(code) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TabletState.Loading)

    val orders: StateFlow<List<OrderListItem>> =
        store.observeOrders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val passageRequests: StateFlow<List<PassageListItem>> =
        store.observePassageRequests()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _setupFeedback = MutableStateFlow<FormFeedback?>(null)
    val setupFeedback: StateFlow<FormFeedback?> = _setupFeedback.asStateFlow()

    private val _orderFeedback = MutableStateFlow<FormFeedback?>(null)
    val orderFeedback: StateFlow<FormFeedback?> = _orderFeedback.asStateFlow()

    private val _passageFeedback = MutableStateFlow<FormFeedback?>(null)
    val passageFeedback: StateFlow<FormFeedback?> = _passageFeedback.asStateFlow()

    fun provisionTablet(code: String) {
        runSave(_setupFeedback) {
            store.provisionTablet(code)
            _setupFeedback.value = null
        }
    }

    /** [onSaved] runs only after the order and its upload command are both stored. */
    fun saveOrder(draft: OrderDraft, onSaved: () -> Unit) {
        when (val result = validateSafely(_orderFeedback) { DraftValidator.validateOrder(draft) }) {
            null -> Unit
            is Validation.Invalid -> _orderFeedback.value = FormFeedback(isError = true, messages = result.errors)
            is Validation.Valid ->
                runSave(_orderFeedback) {
                    val saved = store.createOrder(result.value)
                    _orderFeedback.value =
                        FormFeedback(
                            isError = false,
                            messages = listOf("Commande ${saved.reference} enregistrée sur cette tablette. En attente de synchronisation."),
                        )
                    onSaved()
                }
        }
    }

    fun savePassageRequest(draft: PassageDraft, onSaved: () -> Unit) {
        when (val result = validateSafely(_passageFeedback) { DraftValidator.validatePassage(draft) }) {
            null -> Unit
            is Validation.Invalid -> _passageFeedback.value = FormFeedback(isError = true, messages = result.errors)
            is Validation.Valid ->
                runSave(_passageFeedback) {
                    val saved = store.createPassageRequest(result.value)
                    _passageFeedback.value =
                        FormFeedback(
                            isError = false,
                            messages = listOf("Demande ${saved.reference} enregistrée sur cette tablette. En attente de synchronisation."),
                        )
                    onSaved()
                }
        }
    }

    /**
     * Validation should report problems as errors, not throw. If it throws anyway, show a French
     * message instead of crashing the screen.
     */
    private inline fun <T> validateSafely(
        feedback: MutableStateFlow<FormFeedback?>,
        validate: () -> Validation<T>,
    ): Validation<T>? =
        try {
            validate()
        } catch (unexpected: RuntimeException) {
            feedback.value =
                FormFeedback(isError = true, messages = listOf("Saisie impossible à vérifier : contrôlez les montants et les quantités."))
            null
        }

    /** Ignores a second tap while a save is running, so one tap gives one record. */
    private fun runSave(feedback: MutableStateFlow<FormFeedback?>, block: suspend () -> Unit) {
        if (_isSaving.value) return
        _isSaving.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                feedback.value = FormFeedback(isError = true, messages = listOf(failure.message ?: "Échec de l'enregistrement local."))
            } finally {
                _isSaving.value = false
            }
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as MaisonRguigApplication
                    HomeViewModel(app.localRecordStore)
                }
            }
    }
}
