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
    /** Asks for a background sync (WorkManager: runs when connected, retries with backoff). */
    private val requestSync: () -> Unit = {},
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

    /** Catalogue edits the server applied that this tablet has not downloaded yet: article ID → name. */
    val cataloguePendingRefresh: StateFlow<Map<String, String>> =
        store.observeCatalogueChangesPendingRefresh().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())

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
        runAction(_detailFeedback, Permission.COMPLETE_WORK, success = "Travail enregistré comme terminé.") { actor ->
            actions.completeWork(WorkSourceTypes.ORDER_ITEM, lineId, actor.id)
        }

    fun completePassage(requestId: String) =
        runAction(_passageFeedback, Permission.COMPLETE_WORK, success = "Demande enregistrée comme terminée.") { actor ->
            actions.completeWork(WorkSourceTypes.PASSAGE, requestId, actor.id)
        }

    /** [overrideReason] is needed only while production work is unfinished; the server checks it too. */
    fun collect(orderId: String, overrideReason: String?) =
        runAction(_detailFeedback, Permission.COLLECT_ORDER, success = "Commande marquée « Récupérée ».") { actor ->
            actions.collect(orderId, overrideReason, actor.id)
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
                    success = "Article « ${result.value.name} » enregistré dans le catalogue.",
                    onAccepted = onSaved,
                ) { actor -> actions.saveCatalogueItem(existing, result.value, actor.id) }
        }
    }

    fun clearCatalogueFeedback() {
        _catalogueFeedback.value = null
    }

    /** [onAccepted] runs once the server has the change, whether or not the tablet shows it yet. */
    private fun runAction(
        feedback: MutableStateFlow<FormFeedback?>,
        permission: Permission,
        success: String,
        onAccepted: () -> Unit = {},
        send: suspend (StaffMember) -> OnlineResult,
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
                val result = send(actor)
                if (result is OnlineResult.Done || result is OnlineResult.AcceptedRefreshPending) onAccepted()
                if (result is OnlineResult.AcceptedRefreshPending) requestSync()
                feedback.value = actionFeedback(result, success)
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
                        actions = ManagerActions(app.database, app.localRecordStore, app.syncEngine),
                        syncEngine = app.syncEngine,
                        currentStaff = app.staffSession.current,
                        requestSync = app.syncScheduler::requestSync,
                    )
                }
            }
    }
}

/**
 * What the screen says after an online action. "Accepted, tablet not updated yet" is neither a
 * success nor a failure: it says plainly that the server has it and the tablet will catch up, so
 * staff do not repeat it.
 */
internal fun actionFeedback(result: OnlineResult, success: String): FormFeedback =
    when (result) {
        OnlineResult.Done -> FormFeedback(isError = false, messages = listOf(success))
        is OnlineResult.AcceptedRefreshPending ->
            FormFeedback(
                isError = false,
                messages = listOf(REFRESH_PENDING_TITLE, "$REFRESH_PENDING_DETAIL ${result.message}".trim()),
            )
        is OnlineResult.Refused -> FormFeedback(isError = true, messages = listOf("Refusé par le serveur : ${result.message}"))
        is OnlineResult.NeedsConnection ->
            FormFeedback(isError = true, messages = listOf("Non enregistré : ${result.message} Réessayez une fois la connexion revenue."))
    }

internal const val REFRESH_PENDING_TITLE = "Enregistré sur le serveur, mais cette tablette n'est pas encore à jour."
internal const val REFRESH_PENDING_DETAIL =
    "Ne refaites pas l'action : la tablette se mettra à jour automatiquement à la prochaine synchronisation."
