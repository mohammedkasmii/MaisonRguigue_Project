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
import com.maisonrguig.app.data.StaffSession
import com.maisonrguig.app.data.UnlockResult
import com.maisonrguig.app.data.local.OutboxCounts
import com.maisonrguig.app.data.local.SyncStateDao
import com.maisonrguig.app.data.local.DeviceSettingsEntity
import com.maisonrguig.app.data.local.OutboxDao
import com.maisonrguig.app.domain.DraftValidator
import com.maisonrguig.app.domain.OrderDraft
import com.maisonrguig.app.domain.PassageDraft
import com.maisonrguig.app.domain.Permission
import com.maisonrguig.app.domain.StaffMember
import com.maisonrguig.app.domain.Validation
import com.maisonrguig.app.sync.SyncEngine
import com.maisonrguig.app.sync.SyncScheduler
import com.maisonrguig.app.sync.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface TabletState {
    data object Loading : TabletState

    /** No backend in this build: the tablet code is typed once, as in the first foundation PR. */
    data object NotProvisioned : TabletState

    /**
     * Backend configured but this tablet has not signed in yet; the server assigns its code.
     * [existingCode] is set for a tablet that already has a local code (for example one upgraded
     * from the offline-only version): it must sign in with the account for that same code.
     */
    data class NeedsEnrollment(val existingCode: String? = null) : TabletState

    data class Ready(val code: String) : TabletState
}

/** Which first screen a tablet shows. With a backend, a tablet is ready only once it has signed in. */
fun tabletStateOf(settings: DeviceSettingsEntity?, backendConfigured: Boolean): TabletState =
    when {
        backendConfigured && settings?.serverTabletId == null -> TabletState.NeedsEnrollment(settings?.tabletCode)
        settings?.tabletCode != null -> TabletState.Ready(settings.tabletCode)
        else -> TabletState.NotProvisioned
    }

/** [saved] is set after a successful save so the confirmation can follow that record's sync status. */
data class FormFeedback(val isError: Boolean, val messages: List<String>, val saved: SavedRef? = null)

data class SavedRef(val kind: SavedKind, val id: String, val reference: String)

/** The sync line at the top of the screen. Never shows a local save as received by other tablets. */
data class SyncBanner(
    val configured: Boolean,
    val pending: Int,
    val rejected: Int,
    val lastSuccessAtEpochMs: Long?,
    val problem: String?,
    /** Saved before the v2 update and never sent; not counted as pending or refused. */
    val localOnly: Int = 0,
)

private fun savedFeedback(ref: SavedRef): FormFeedback =
    saveConfirmation(ref.kind, ref.reference, status = null).copy(saved = ref)

/** A save confirmation is rebuilt from the record's current status; other feedback is shown as is. */
internal fun FormFeedback?.followingSyncStatus(statusOf: (String) -> SyncStatus?): FormFeedback? {
    val ref = this?.saved ?: return this
    return saveConfirmation(ref.kind, ref.reference, statusOf(ref.id)).copy(saved = ref)
}

class HomeViewModel(
    private val store: LocalRecordStore,
    private val staffSession: StaffSession,
    private val syncEngine: SyncEngine,
    private val scheduler: SyncScheduler,
    outbox: OutboxDao,
    syncState: SyncStateDao,
) : ViewModel() {
    val tabletState: StateFlow<TabletState> =
        store.observeDeviceSettings()
            .map { settings -> tabletStateOf(settings, syncEngine.isConfigured) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TabletState.Loading)

    val currentStaff: StateFlow<StaffMember?> = staffSession.current

    /** People who can sign in on this tablet. */
    val signInCandidates: StateFlow<List<StaffMember>> =
        staffSession.observeDirectory()
            .map { people -> people.filter { it.canSignIn } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val orders: StateFlow<List<OrderListItem>> =
        store.observeOrders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val passageRequests: StateFlow<List<PassageListItem>> =
        store.observePassageRequests()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val syncBanner: StateFlow<SyncBanner> =
        combine(outbox.observeCounts(), syncState.observe()) { counts: OutboxCounts, state ->
            SyncBanner(
                configured = syncEngine.isConfigured,
                pending = counts.pending,
                rejected = counts.rejected,
                localOnly = counts.localOnly,
                lastSuccessAtEpochMs = state?.lastSuccessAtEpochMs,
                problem = state?.lastProblem,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            SyncBanner(syncEngine.isConfigured, 0, 0, null, null),
        )

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _setupFeedback = MutableStateFlow<FormFeedback?>(null)
    val setupFeedback: StateFlow<FormFeedback?> = _setupFeedback.asStateFlow()

    private val _staffFeedback = MutableStateFlow<FormFeedback?>(null)
    val staffFeedback: StateFlow<FormFeedback?> = _staffFeedback.asStateFlow()

    private val _orderFeedback = MutableStateFlow<FormFeedback?>(null)
    val orderFeedback: StateFlow<FormFeedback?> =
        combine(_orderFeedback, orders) { feedback, list ->
            feedback.followingSyncStatus { id -> list.firstOrNull { it.id == id }?.syncStatus }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val _passageFeedback = MutableStateFlow<FormFeedback?>(null)
    val passageFeedback: StateFlow<FormFeedback?> =
        combine(_passageFeedback, passageRequests) { feedback, list ->
            feedback.followingSyncStatus { id -> list.firstOrNull { it.id == id }?.syncStatus }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    fun provisionTablet(code: String) {
        runSave(_setupFeedback) {
            store.provisionTablet(code)
            _setupFeedback.value = null
        }
    }

    /** First connection: the tablet account's email and password, given by the admin. */
    fun enrollTablet(email: String, password: String) {
        runSave(_setupFeedback) {
            syncEngine.enroll(email, password)
            _setupFeedback.value = null
            scheduler.requestSync()
        }
    }

    fun unlockStaff(staffId: String, pin: String) {
        runSave(_staffFeedback) {
            _staffFeedback.value =
                when (val result = staffSession.unlock(staffId, pin)) {
                    is UnlockResult.Unlocked -> null
                    is UnlockResult.Refused -> FormFeedback(isError = true, messages = listOf(result.message))
                }
        }
    }

    fun lockStaff() {
        staffSession.lock()
        _orderFeedback.value = null
        _passageFeedback.value = null
    }

    fun syncNow() {
        if (_isSyncing.value) return
        _isSyncing.value = true
        viewModelScope.launch {
            try {
                syncEngine.syncOnce()
            } finally {
                _isSyncing.value = false
            }
        }
    }

    /** [onSaved] runs only after the order and its upload command are both stored. */
    fun saveOrder(draft: OrderDraft, onSaved: () -> Unit) {
        val actor = actorFor(Permission.CREATE_ORDER, _orderFeedback) ?: return
        when (val result = validateSafely(_orderFeedback) { DraftValidator.validateOrder(draft) }) {
            null -> Unit
            is Validation.Invalid -> _orderFeedback.value = FormFeedback(isError = true, messages = result.errors)
            is Validation.Valid ->
                runSave(_orderFeedback) {
                    val saved = store.createOrder(result.value, actor.id)
                    _orderFeedback.value = savedFeedback(SavedRef(SavedKind.ORDER, saved.id, saved.reference))
                    onSaved()
                    scheduler.requestSync()
                }
        }
    }

    fun savePassageRequest(draft: PassageDraft, onSaved: () -> Unit) {
        val actor = actorFor(Permission.CREATE_PASSAGE, _passageFeedback) ?: return
        when (val result = validateSafely(_passageFeedback) { DraftValidator.validatePassage(draft) }) {
            null -> Unit
            is Validation.Invalid -> _passageFeedback.value = FormFeedback(isError = true, messages = result.errors)
            is Validation.Valid ->
                runSave(_passageFeedback) {
                    val saved = store.createPassageRequest(result.value, actor.id)
                    _passageFeedback.value = savedFeedback(SavedRef(SavedKind.PASSAGE, saved.id, saved.reference))
                    onSaved()
                    scheduler.requestSync()
                }
        }
    }

    /** The signed-in person, if they may do this; the server checks again on upload. */
    private fun actorFor(permission: Permission, feedback: MutableStateFlow<FormFeedback?>): StaffMember? {
        val actor = currentStaff.value
        if (actor == null || !actor.may(permission)) {
            feedback.value = FormFeedback(isError = true, messages = listOf("Votre rôle ne permet pas cette action."))
            return null
        }
        return actor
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
                    HomeViewModel(
                        store = app.localRecordStore,
                        staffSession = app.staffSession,
                        syncEngine = app.syncEngine,
                        scheduler = app.syncScheduler,
                        outbox = app.database.outboxDao(),
                        syncState = app.database.syncStateDao(),
                    )
                }
            }
    }
}
