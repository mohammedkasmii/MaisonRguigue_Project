package com.maisonrguig.app.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maisonrguig.app.AppServices
import com.maisonrguig.app.MaisonRguigApplication
import com.maisonrguig.app.backup.BackupContent
import com.maisonrguig.app.exports.ExportRequest
import com.maisonrguig.app.exports.Workbook
import com.maisonrguig.app.orders.Order
import com.maisonrguig.app.orders.UserMessageException
import com.maisonrguig.app.orders.usualOrderKey
import com.maisonrguig.app.tickets.PrintState
import com.maisonrguig.app.tickets.Ticket
import com.maisonrguig.app.tickets.TicketKind
import com.maisonrguig.app.tickets.dayTicket
import com.maisonrguig.app.tickets.orderTickets
import com.maisonrguig.app.tickets.periodTicket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

data class Notice(val title: String, val text: String)

@Serializable
data class CafeDraft(val contenu: String, val prix: String)

/** Navigation, and every action that outlives one screen. Saved state survives rotation and process death. */
class AppViewModel(private val saved: SavedStateHandle, val services: AppServices) : ViewModel() {
    val repository = services.repository

    private fun <T> restore(key: String, serializer: KSerializer<T>): T? =
        saved.get<String>(key)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }

    private fun <T> keep(key: String, serializer: KSerializer<T>, value: T) {
        saved[key] = Json.encodeToString(serializer, value)
    }

    // ---- Navigation ----

    private val pagesState =
        MutableStateFlow(restore(PAGES, ListSerializer(Page.serializer()))?.ifEmpty { null } ?: listOf(Page(0, Route.Home)))
    val pages: StateFlow<List<Page>> = pagesState

    private fun show(pages: List<Page>) {
        pagesState.value = pages
        keep(PAGES, ListSerializer(Page.serializer()), pages)
    }

    /** Never reused, so a new page cannot find the form of a closed one. */
    private fun nextKey(): Long = ((saved.get<Long>(LAST_KEY) ?: 0L) + 1).also { saved[LAST_KEY] = it }

    fun go(route: Route) {
        // A double tap must not open the same page twice.
        if (pagesState.value.last().route != route) show(pagesState.value + Page(nextKey(), route))
    }

    fun back() {
        if (pagesState.value.size > 1) show(pagesState.value.dropLast(1))
    }

    // ---- Actions ----

    private val busyState = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = busyState
    private val noticeState = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = noticeState

    fun dismissNotice() {
        noticeState.value = null
    }

    fun tell(title: String, text: String) {
        noticeState.value = Notice(title, text)
    }

    /** One action at a time: a second tap while the first is running does nothing. */
    fun run(action: suspend () -> Unit) {
        if (!busyState.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: UserMessageException) {
                tell("Maison Rguig", e.message)
            } catch (_: Exception) {
                tell("Maison Rguig", "L’opération n’a pas abouti. Vérifiez l’enregistrement, puis réessayez.")
            } finally {
                busyState.value = false
            }
        }
    }

    // ---- Date ----

    private val todayState = MutableStateFlow(repository.today())
    val today: StateFlow<LocalDate> = todayState

    fun refreshToday() {
        val now = repository.today()
        if (now == todayState.value) return
        todayState.value = now
        // Proposals for days that are over are no longer useful.
        saveDrafts(cafeDrafts.filterKeys { it.substringAfter('|') >= now.toString() })
    }

    // ---- Café proposals changed but not validated yet ----

    private val drafts = MapSerializer(String.serializer(), CafeDraft.serializer())

    /** Compose state, not a flow: a text field must see each letter at once. */
    var cafeDrafts by mutableStateOf(restore(DRAFTS, drafts).orEmpty())
        private set

    private fun saveDrafts(value: Map<String, CafeDraft>) {
        cafeDrafts = value
        keep(DRAFTS, drafts, value)
    }

    fun editCafeDraft(cafeId: Long, date: LocalDate, draft: CafeDraft?) {
        val key = usualOrderKey(cafeId, date)
        saveDrafts(if (draft == null) cafeDrafts - key else cafeDrafts + (key to draft))
    }

    init {
        // Midnight, and any manual change of the tablet's clock within a minute.
        viewModelScope.launch {
            while (true) {
                val now = LocalDateTime.now(services.clock())
                val midnight = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis()
                delay(minOf(60_000L, midnight + 50))
                refreshToday()
            }
        }
    }

    // ---- Printing ----

    private val previewState = MutableStateFlow<Long?>(null)

    /** The batch shown in the full-screen print result. */
    val preview: StateFlow<Long?> = previewState

    fun closePreview() {
        previewState.value = null
    }

    private fun zone() = services.clock().zone

    fun print(tickets: List<Ticket>) {
        if (tickets.isNotEmpty()) previewState.value = services.prints.submit(tickets)
    }

    /** Prints what is saved now. [kinds] null means every ticket of the order. */
    fun printOrder(id: Long, kinds: Set<TicketKind>? = null) = run {
        print(orderTickets(repository.order(id), zone()).filter { kinds == null || it.kind in kinds })
    }

    /** From the order page: the result appears on the page itself. */
    fun reprintInPlace(id: Long, kind: TicketKind) = run {
        services.prints.submit(orderTickets(repository.order(id), zone()).filter { it.kind == kind })
    }

    fun printDay(date: LocalDate) = run { print(listOf(dayTicket(date, repository.ordersOn(date)))) }

    fun printPeriod(cafeId: Long, start: LocalDate, end: LocalDate) =
        run { print(listOf(periodTicket(repository.cafePeriod(cafeId, start, end)))) }

    /** Sends again only the tickets whose latest attempt failed. */
    fun reprintFailed(orderIds: List<Long>) = run {
        val failed =
            services.prints.jobs.value
                .filter { it.ticket.orderId in orderIds }
                .groupBy { it.ticket.orderId to it.ticket.kind }
                .values.map { it.last() }
                .filter { it.state == PrintState.FAILED }
        val tickets =
            failed.map { it.ticket.orderId!! }.distinct().flatMap { id ->
                val kinds = failed.filter { it.ticket.orderId == id }.map { it.ticket.kind }
                orderTickets(repository.order(id), zone()).filter { it.kind in kinds }
            }
        if (tickets.isNotEmpty()) services.prints.submit(tickets)
    }

    /**
     * After the orders are saved: print, then show them with home directly behind, so going back
     * never returns to a form that was already saved.
     */
    fun finish(orders: List<Order>, batch: Boolean) {
        val route = if (batch) Route.Batch(orders.map { it.id }) else Route.OrderPage(orders.first().id)
        show(listOf(Page(0, Route.Home), Page(nextKey(), route)))
        services.prints.submit(orders.flatMap { orderTickets(it, zone()) })
    }

    // ---- Excel ----

    private val exportNames = Channel<String>(Channel.CONFLATED)

    /** File names to propose in Android's file picker. */
    val exportPicker = exportNames.receiveAsFlow()

    fun export(request: ExportRequest) {
        keep(EXPORT, ExportRequest.serializer(), request)
        exportNames.trySend(request.fileName)
    }

    fun onExportPicked(uri: Uri?) {
        val request = restore(EXPORT, ExportRequest.serializer())
        saved.remove<String>(EXPORT)
        if (uri == null || request == null) return
        run {
            val sheets = services.exports.build(request)
            val bytes = ByteArrayOutputStream().also { Workbook.write(it, sheets) }.toByteArray()
            services.documents.write(uri, bytes)
            tell("Export Excel", "${services.documents.name(uri, request.fileName)} enregistré.")
        }
    }

    // ---- Backup ----

    private val restoreState = MutableStateFlow<BackupContent?>(null)

    /** A checked backup waiting for the staff to confirm the replacement. */
    val restoreCandidate: StateFlow<BackupContent?> = restoreState

    /** Runs beyond this screen, so leaving the app does not interrupt it. */
    fun backUpAutomatically() {
        services.scope.launch { services.backups.backUpAutomatically() }
    }

    fun onBackupPicked(uri: Uri?) {
        if (uri == null) return
        run {
            val revision = repository.currentRevision()
            val bytes = services.backups.create()
            services.documents.write(uri, bytes)
            services.backups.recordManualBackup(revision)
            tell("Sauvegarde", "Sauvegarde enregistrée et vérifiée. Gardez-en une copie hors de la tablette.")
        }
    }

    fun onFolderPicked(uri: Uri?) {
        if (uri == null) return
        run {
            services.documents.keepAccess(uri)
            services.backups.useFolder(uri.toString())
            backUpNowInFolder()
        }
    }

    fun backUpNow() = run { backUpNowInFolder() }

    private suspend fun backUpNowInFolder() {
        val done = services.backups.backUpAutomatically(force = true)
        val problem = services.backups.status.value.problem
        when {
            done -> tell("Sauvegarde", "Sauvegarde enregistrée et vérifiée dans le dossier choisi.")
            problem != null -> tell("Sauvegarde", problem)
            else -> tell("Sauvegarde", "Dossier enregistré. La première sauvegarde se fera dès la première commande.")
        }
    }

    fun onRestorePicked(uri: Uri?) {
        if (uri == null) return
        run { showRestore(services.backups.read(services.documents.read(uri))) }
    }

    fun showRestore(content: BackupContent) {
        restoreState.value = content
    }

    fun cancelRestore() {
        restoreState.value = null
    }

    fun confirmRestore() {
        val content = restoreState.value ?: return
        restoreState.value = null
        run {
            services.backups.restore(content)
            saveDrafts(emptyMap())
            show(listOf(Page(0, Route.Home)))
            tell("Restauration", "Données restaurées : ${content.manifest.orders} commande(s), ${content.manifest.clients} client(s), ${content.manifest.cafes} café(s).")
        }
    }

    fun undoRestore() = run {
        services.backups.undoRestore()
        saveDrafts(emptyMap())
        show(listOf(Page(0, Route.Home)))
        tell("Restauration", "Les données d’avant la restauration sont revenues.")
    }

    companion object {
        private const val PAGES = "pages"
        private const val LAST_KEY = "lastKey"
        private const val DRAFTS = "drafts"
        private const val EXPORT = "export"

        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    AppViewModel(createSavedStateHandle(), (this[APPLICATION_KEY] as MaisonRguigApplication).services)
                }
            }
    }
}
