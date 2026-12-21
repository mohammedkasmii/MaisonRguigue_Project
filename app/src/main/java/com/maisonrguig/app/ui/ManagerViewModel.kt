package com.maisonrguig.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maisonrguig.app.MaisonRguigApplication
import com.maisonrguig.app.data.LocalRecordStore
import com.maisonrguig.app.data.ManagerActions
import com.maisonrguig.app.data.OrderDetail
import com.maisonrguig.app.data.OrderListItem
import com.maisonrguig.app.data.PassageListItem
import com.maisonrguig.app.data.local.CatalogueItemEntity
import com.maisonrguig.app.data.local.TeamEntity
import com.maisonrguig.app.domain.CatalogueDraft
import com.maisonrguig.app.domain.CatalogueValidator
import com.maisonrguig.app.domain.Permission
import com.maisonrguig.app.domain.StaffMember
import com.maisonrguig.app.domain.Validation
import com.maisonrguig.app.sync.HistoryEventDto
import com.maisonrguig.app.sync.HistoryResult
import com.maisonrguig.app.sync.OnlineResult
import com.maisonrguig.app.sync.OutgoingCommand
import com.maisonrguig.app.sync.SyncEngine
import com.maisonrguig.app.sync.WorkSourceTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDateTime

/** The order history panel. */
sealed interface HistoryState {
    data object NotAllowed : HistoryState

    data object Loading : HistoryState

    data class Loaded(val events: List<HistoryEventDto>) : HistoryState

    data class Unavailable(val message: String) : HistoryState
}

/**
 * Dashboard, order detail, catalogue, and the manager's online actions. Reads come from the tablet's
 * database, so the dashboard and details work offline; actions that change shared state need a
 * connection and say so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ManagerViewModel(
    private val store: LocalRecordStore,
    private val actions: ManagerActions,
    private val syncEngine: SyncEngine,
    currentStaff: StateFlow<StaffMember?>,
    private val clock: Clock = Clock.systemUTC(),
) : ViewModel() {
    val staff: StateFlow<StaffMember?> = currentStaff

    /** Local time in Oujda, refreshed every 30 seconds so "en retard" appears without a tap. */
    private val now: StateFlow<LocalDateTime> =
        flow {
            while (true) {
                emit(Dashboard.now(clock))
                delay(CLOCK_TICK_MS)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), Dashboard.now(clock))

    val orders: StateFlow<List<OrderListItem>> =
        store.observeOrders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val passages: StateFlow<List<PassageListItem>> =
        store.observePassageRequests().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val catalogue: StateFlow<List<CatalogueItemEntity>> =
        store.observeCatalogue().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val teams: StateFlow<List<TeamEntity>> =
        store.observeTeams().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private val _bucket = MutableStateFlow(DashboardBucket.TODAY)
    val bucket: StateFlow<DashboardBucket> = _bucket.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    val dashboard: StateFlow<DashboardView> =
        combine(orders, _bucket, _query, now) { list, selected, text, time -> Dashboard.view(list, selected, text, time) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DashboardView(emptyMap(), emptyList()))

    val currentTime: StateFlow<LocalDateTime> = now

    private val _openOrderId = MutableStateFlow<String?>(null)
    val openOrderId: StateFlow<String?> = _openOrderId.asStateFlow()

    val openOrder: StateFlow<OrderDetail?> =
        _openOrderId
            .flatMapLatest { id -> if (id == null) flowOf(null) else store.observeOrderDetail(id) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val _history = MutableStateFlow<HistoryState>(HistoryState.NotAllowed)
    val history: StateFlow<HistoryState> = _history.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Result of the last action on the order detail screen. */
    private val _detailFeedback = MutableStateFlow<FormFeedback?>(null)
    val detailFeedback: StateFlow<FormFeedback?> = _detailFeedback.asStateFlow()

    private val _catalogueFeedback = MutableStateFlow<FormFeedback?>(null)
    val catalogueFeedback: StateFlow<FormFeedback?> = _catalogueFeedback.asStateFlow()

    private val _passageFeedback = MutableStateFlow<FormFeedback?>(null)
    val passageFeedback: StateFlow<FormFeedback?> = _passageFeedback.asStateFlow()

    /**
     * Prepared commands waiting for a definite answer, by action. Retrying after "no connection"
     * sends the same command (same ID and payload), so the server can never apply it twice.
     */
    private val pending = mutableMapOf<String, OutgoingCommand>()

    fun selectBucket(bucket: DashboardBucket) {
        _bucket.value = bucket
    }

    fun search(text: String) {
        _query.value = text
    }

    fun openOrder(orderId: String) {
        _openOrderId.value = orderId
        _detailFeedback.value = null
        loadHistory()
    }

    fun closeOrder() {
        _openOrderId.value = null
        _detailFeedback.value = null
        _history.value = HistoryState.NotAllowed
    }

    fun loadHistory() {
        val orderId = _openOrderId.value ?: return
        val actor = staff.value
        if (actor == null || !actor.may(Permission.VIEW_AUDIT)) {
            _history.value = HistoryState.NotAllowed
            return
        }
        _history.value = HistoryState.Loading
        viewModelScope.launch {
            _history.value =
                when (val result = syncEngine.orderHistory(orderId, actor.id)) {
                    is HistoryResult.Events -> HistoryState.Loaded(result.events)
                    is HistoryResult.Refused -> HistoryState.Unavailable(result.message)
                    is HistoryResult.NeedsConnection ->
                        HistoryState.Unavailable("Historique disponible avec une connexion au serveur. ${result.message}")
                }
        }
    }

    fun completeLineWork(lineId: String) =
        runAction(_detailFeedback, Permission.COMPLETE_WORK, key = "work:$lineId", success = "Travail enregistré comme terminé.") { actor ->
            actions.prepareCompleteWork(WorkSourceTypes.ORDER_ITEM, lineId, actor.id)
        }

    fun completePassage(requestId: String) =
        runAction(_passageFeedback, Permission.COMPLETE_WORK, key = "work:$requestId", success = "Demande enregistrée comme terminée.") { actor ->
            actions.prepareCompleteWork(WorkSourceTypes.PASSAGE, requestId, actor.id)
        }

    /** [overrideReason] is needed only while production work is unfinished; the server checks it too. */
    fun collect(orderId: String, overrideReason: String?) {
        val reason = overrideReason?.trim()?.ifEmpty { null }
        runAction(_detailFeedback, Permission.COLLECT_ORDER, key = "collect:$orderId:${reason.orEmpty()}", success = "Commande marquée « Récupérée ».") { actor ->
            actions.prepareCollect(orderId, reason, actor.id)
        }
    }

    /** [existing] is null for a new article. [onSaved] runs once the server accepted it. */
    fun saveCatalogueItem(existing: CatalogueItemEntity?, draft: CatalogueDraft, onSaved: () -> Unit) {
        val others = catalogue.value.filter { it.id != existing?.id }.map { it.name }
        when (val result = CatalogueValidator.validate(draft, others)) {
            is Validation.Invalid -> _catalogueFeedback.value = FormFeedback(isError = true, messages = result.errors)
            is Validation.Valid ->
                runAction(
                    _catalogueFeedback,
                    Permission.MANAGE_CATALOGUE,
                    key = "catalogue:${existing?.id}:${existing?.revision}:${result.value}",
                    success = "Article « ${result.value.name} » enregistré dans le catalogue.",
                    onDone = onSaved,
                ) { actor -> actions.prepareCatalogueItem(existing, result.value, actor.id) }
        }
    }

    fun clearCatalogueFeedback() {
        _catalogueFeedback.value = null
    }

    private fun runAction(
        feedback: MutableStateFlow<FormFeedback?>,
        permission: Permission,
        key: String,
        success: String,
        onDone: () -> Unit = {},
        prepare: suspend (StaffMember) -> OutgoingCommand,
    ) {
        if (_busy.value) return
        val actor = staff.value
        if (actor == null || !actor.may(permission)) {
            feedback.value = FormFeedback(isError = true, messages = listOf("Votre rôle ne permet pas cette action."))
            return
        }
        _busy.value = true
        viewModelScope.launch {
            try {
                val actionKey = "${actor.id}:$key"
                val command = pending[actionKey] ?: prepare(actor).also { pending[actionKey] = it }
                feedback.value =
                    when (val result = actions.send(command)) {
                        OnlineResult.Done -> {
                            pending.remove(actionKey)
                            onDone()
                            FormFeedback(isError = false, messages = listOf(success))
                        }
                        is OnlineResult.Refused -> {
                            pending.remove(actionKey)
                            FormFeedback(isError = true, messages = listOf("Refusé par le serveur : ${result.message}"))
                        }
                        is OnlineResult.NeedsConnection ->
                            FormFeedback(
                                isError = true,
                                messages = listOf("Non enregistré : ${result.message} Réessayez une fois la connexion revenue."),
                            )
                    }
                if (_openOrderId.value != null) loadHistory()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                feedback.value = FormFeedback(isError = true, messages = listOf(failure.message ?: "Action impossible."))
            } finally {
                _busy.value = false
            }
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val CLOCK_TICK_MS = 30_000L

        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as MaisonRguigApplication
                    ManagerViewModel(
                        store = app.localRecordStore,
                        actions = ManagerActions(app.localRecordStore, app.syncEngine),
                        syncEngine = app.syncEngine,
                        currentStaff = app.staffSession.current,
                    )
                }
            }
    }
}
