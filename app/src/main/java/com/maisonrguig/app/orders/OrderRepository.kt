package com.maisonrguig.app.orders

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.LocalDate

data class UsualOrderInput(val cafeId: Long, val contenu: String, val prix: String)

/** Every write is one transaction: an order is either completely saved or not at all. */
class OrderRepository(
    private val database: MaisonDatabase,
    private val clock: () -> Clock = { Clock.systemDefaultZone() },
) {
    private val clients = database.clients()
    private val cafes = database.cafes()
    private val orders = database.orders()
    private val meta = database.meta()

    fun today(): LocalDate = LocalDate.now(clock())

    private fun now(): Long = clock().millis()

    /** Changes with every write; the backup uses it to know whether anything is new. */
    val revision: Flow<Long> = meta.observe(REVISION).map { it ?: 0L }

    suspend fun currentRevision(): Long = meta.value(REVISION) ?: 0L

    private suspend fun <T> write(block: suspend () -> T): T =
        database.withTransaction {
            block().also { meta.set(REVISION, currentRevision() + 1) }
        }

    // ---- Orders ----

    /** Saves the order and, when [clientId] is null, its new directory entry. */
    suspend fun createIndividual(
        contact: ContactInput,
        draft: DraftInput,
        clientId: Long?,
        submissionId: String,
    ): Order {
        if (clientId == null) validateContact(contact, isCafe = false).throwIfAny()
        (validateDraft(draft.contenu, draft.prix) + validateNewDate(draft.date, today())).throwIfAny()
        return write {
            orders.bySubmission(submissionId) ?: run {
                val client =
                    if (clientId != null) {
                        clients.byId(clientId) ?: throw UserMessageException(Messages.NOT_FOUND)
                    } else {
                        if (clients.byPhone(normalizePhone(contact.telephone)).isNotEmpty()) {
                            throw UserMessageException(Messages.PHONE_KNOWN)
                        }
                        val created = contact.toClient(now())
                        created.copy(id = clients.insert(created))
                    }
                insert(
                    newOrder(draft.contenu, draft.prix, draft.date, submissionId).copy(
                        type = OrderType.PARTICULIER,
                        clientId = client.id,
                        nom = client.nom,
                        prenom = client.prenom,
                        telephone = client.telephone,
                        telephoneNormalise = client.telephoneNormalise,
                        recherche = client.recherche,
                    ),
                )
            }
        }
    }

    /** An extra order is always for today, whatever the caller shows. */
    suspend fun createExtra(cafeId: Long, contenu: String, prix: String, submissionId: String): Order {
        validateDraft(contenu, prix).throwIfAny()
        return write {
            orders.bySubmission(submissionId)
                ?: insert(cafeOrder(activeCafe(cafeId), CafeNature.SUPPLEMENTAIRE, contenu, prix, today(), submissionId))
        }
    }

    /**
     * Creates the usual orders that do not exist yet for [date] and returns only those.
     * One invalid entry cancels the whole batch, so nothing is half saved.
     */
    suspend fun createUsual(date: LocalDate, entries: List<UsualOrderInput>): List<Order> {
        entries.forEach { validateDraft(it.contenu, it.prix).throwIfAny() }
        validateNewDate(date, today()).throwIfAny()
        return write {
            entries.mapNotNull { entry ->
                val cafe = activeCafe(entry.cafeId)
                val key = usualOrderKey(cafe.id, date)
                if (orders.byUsualKey(key) != null) {
                    null
                } else {
                    insert(
                        cafeOrder(cafe, CafeNature.HABITUELLE, entry.contenu, entry.prix, date, null)
                            .copy(cleHabituelle = key),
                    )
                }
            }
        }
    }

    /** Keeps the number, the creation time, the status and the link to the customer or café. */
    suspend fun updateOrder(id: Long, contact: ContactInput, draft: DraftInput): Order {
        return write {
            val old = order(id)
            val isCafe = old.type == OrderType.CAFE
            (validateContact(contact, isCafe) + validateDraft(draft.contenu, draft.prix)).throwIfAny()
            if (old.nature == CafeNature.SUPPLEMENTAIRE && draft.date != old.pickupDate) {
                throw UserMessageException(Messages.EXTRA_DATE)
            }
            val key = if (old.nature == CafeNature.HABITUELLE) usualOrderKey(old.cafeId!!, draft.date) else null
            if (key != null && orders.byUsualKey(key).let { it != null && it.id != id }) {
                throw UserMessageException(Messages.USUAL_EXISTS)
            }
            val nom = contact.nom.trim()
            val prenom = if (isCafe) "" else contact.prenom.trim()
            save(
                old.copy(
                    nom = nom,
                    prenom = prenom,
                    telephone = contact.telephone.trim(),
                    telephoneNormalise = normalizePhone(contact.telephone),
                    recherche = personSearchKey(nom, prenom),
                    contenu = draft.contenu.trimEnd(),
                    prixCentimes = parsePrice(draft.prix)!!,
                    dateRecuperation = draft.date.toString(),
                    cleHabituelle = key,
                ),
            )
        }
    }

    /** Staff confirmed the customer has the order. Confirming twice keeps the first time. */
    suspend fun markCollected(id: Long): Order =
        write {
            val old = order(id)
            when (old.statut) {
                OrderStatus.RECUPEREE -> old
                OrderStatus.ANNULEE -> throw UserMessageException("Cette commande est annulée. Remettez-la d’abord en attente.")
                OrderStatus.EN_ATTENTE -> save(old.copy(statut = OrderStatus.RECUPEREE, recupereeAt = now()))
            }
        }

    suspend fun cancel(id: Long): Order =
        write {
            val old = order(id)
            when (old.statut) {
                OrderStatus.ANNULEE -> old
                OrderStatus.RECUPEREE -> throw UserMessageException("Cette commande est déjà récupérée. Remettez-la d’abord en attente.")
                OrderStatus.EN_ATTENTE -> save(old.copy(statut = OrderStatus.ANNULEE, annuleeAt = now()))
            }
        }

    /** Corrects a collection or a cancellation recorded by mistake. */
    suspend fun reopen(id: Long): Order =
        write { save(order(id).copy(statut = OrderStatus.EN_ATTENTE, recupereeAt = null, annuleeAt = null)) }

    suspend fun deleteOrder(id: Long) {
        write { if (orders.delete(id) != 1) throw UserMessageException(Messages.NOT_FOUND) }
    }

    fun observeOrder(id: Long): Flow<Order?> = orders.observe(id)

    fun observeOrders(ids: List<Long>): Flow<List<Order>> = orders.observeAll(ids)

    fun observeDay(date: LocalDate): Flow<List<Order>> = orders.observeDay(date.toString())

    fun observeOverdue(today: LocalDate, limit: Int): Flow<List<Order>> = orders.observeOverdue(today.toString(), limit)

    fun countOverdue(today: LocalDate): Flow<Int> = orders.countOverdue(today.toString())

    fun searchIndividuals(input: String, limit: Int): Flow<List<Order>> =
        SearchTerm.of(input).let { orders.searchIndividuals(it.text, it.phone, it.number, limit) }

    suspend fun order(id: Long): Order = orders.byId(id) ?: throw UserMessageException(Messages.NOT_FOUND)

    suspend fun ordersOn(date: LocalDate): List<Order> = orders.onDay(date.toString())

    // ---- Customers ----

    fun observeClient(id: Long): Flow<Client?> = clients.observe(id)

    fun observeClientOrders(id: Long): Flow<List<Order>> = orders.observeClient(id)

    fun searchClients(input: String, limit: Int): Flow<List<ClientWithCount>> =
        SearchTerm.of(input).let { clients.search(it.text, it.phone, limit) }

    /** Directory entries whose number contains what was typed, from the fourth digit. */
    fun suggestClients(phone: String): Flow<List<Client>> {
        val normalized = normalizePhone(phone)
        return if (normalized.length < 4) flowOf(emptyList()) else clients.suggest(normalized, SUGGESTIONS)
    }

    suspend fun client(id: Long): Client = clients.byId(id) ?: throw UserMessageException(Messages.NOT_FOUND)

    suspend fun clientOrders(id: Long): List<Order> = orders.ofClient(id)

    /** Other customers already using this number, so the staff can decide knowingly. */
    suspend fun othersWithPhone(id: Long, phone: String): List<Client> =
        clients.byPhone(normalizePhone(phone)).filter { it.id != id }

    /** Existing orders keep the name and number printed on their tickets. */
    suspend fun updateClient(id: Long, contact: ContactInput) {
        validateContact(contact, isCafe = false).throwIfAny()
        write { clients.update(contact.toClient(client(id).createdAt).copy(id = id)) }
    }

    /** Deletes the customer and all their orders. */
    suspend fun deleteClient(id: Long) {
        write { if (clients.delete(id) != 1) throw UserMessageException(Messages.NOT_FOUND) }
    }

    // ---- Cafés ----

    fun observeCafe(id: Long): Flow<Cafe?> = cafes.observe(id)

    fun observeActiveCafes(): Flow<List<Cafe>> = cafes.observeActive()

    fun searchCafes(input: String): Flow<List<Cafe>> = SearchTerm.of(input).let { cafes.search(it.text, it.phone) }

    fun observeCafeOrders(id: Long, start: LocalDate, end: LocalDate): Flow<List<Order>> =
        orders.observeCafe(id, start.toString(), end.toString())

    suspend fun cafePeriod(id: Long, start: LocalDate, end: LocalDate): CafePeriod {
        periodError(start, end, today())?.let { throw UserMessageException(it) }
        val cafe = cafes.byId(id) ?: throw UserMessageException(Messages.NOT_FOUND)
        return CafePeriod(cafe, start, end, orders.ofCafe(id, start.toString(), end.toString()))
    }

    /** Changes the next proposals only; saved orders keep their content and price. */
    suspend fun saveCafe(id: Long?, nom: String, telephone: String, contenu: String, prix: String): Long {
        (validateContact(ContactInput(nom, "", telephone), isCafe = true) + validateDraft(contenu, prix, usual = true)).throwIfAny()
        return write {
            val old = id?.let { cafes.byId(it) ?: throw UserMessageException(Messages.NOT_FOUND) }
            val cafe =
                Cafe(
                    id = old?.id ?: 0,
                    nom = nom.trim(),
                    telephone = telephone.trim(),
                    telephoneNormalise = normalizePhone(telephone),
                    recherche = searchKey(nom),
                    commandeHabituelle = contenu.trimEnd(),
                    prixHabituelCentimes = parsePrice(prix)!!,
                    createdAt = old?.createdAt ?: now(),
                    actif = old?.actif ?: true,
                )
            if (old == null) cafes.insert(cafe) else cafe.id.also { cafes.update(cafe) }
        }
    }

    suspend fun setCafeActive(id: Long, active: Boolean) {
        write {
            val cafe = cafes.byId(id) ?: throw UserMessageException(Messages.NOT_FOUND)
            cafes.update(cafe.copy(actif = active))
        }
    }

    // ---- Everything, for the backup ----

    suspend fun exportAll(): DataSnapshot =
        database.withTransaction {
            DataSnapshot(clients.all(), cafes.all(), orders.all(), readSequences())
        }

    /**
     * Replaces all data in one transaction: a failure leaves the current data untouched.
     * The next numbers continue after the highest one ever issued here or in the backup.
     */
    suspend fun replaceAll(snapshot: DataSnapshot) {
        write {
            val issued = readSequences()
            orders.deleteAll()
            clients.deleteAll()
            cafes.deleteAll()
            clients.insertAll(snapshot.clients)
            cafes.insertAll(snapshot.cafes)
            orders.insertAll(snapshot.orders)
            NUMBERED_TABLES.forEach { table ->
                val here = (issued[table] ?: 0).takeIf { it <= MAX_RESTORED_NUMBER } ?: 0
                writeSequence(table, maxOf(here, snapshot.sequences[table] ?: 0))
            }
        }
    }

    suspend fun hasData(): Boolean = orders.count() > 0 || clients.all().isNotEmpty() || cafes.all().isNotEmpty()

    private fun readSequences(): Map<String, Long> =
        database.openHelper.writableDatabase.query("SELECT name, seq FROM sqlite_sequence").use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    if (cursor.getString(0) in NUMBERED_TABLES) put(cursor.getString(0), cursor.getLong(1))
                }
            }
        }

    private fun writeSequence(table: String, value: Long) {
        val db = database.openHelper.writableDatabase
        db.execSQL(
            "INSERT INTO sqlite_sequence(name, seq) SELECT ?, 0 WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = ?)",
            arrayOf(table, table),
        )
        db.execSQL("UPDATE sqlite_sequence SET seq = ? WHERE name = ?", arrayOf<Any>(value, table))
    }

    private suspend fun activeCafe(id: Long): Cafe {
        val cafe = cafes.byId(id) ?: throw UserMessageException(Messages.NOT_FOUND)
        if (!cafe.actif) throw UserMessageException(Messages.CAFE_REMOVED)
        return cafe
    }

    private fun newOrder(contenu: String, prix: String, date: LocalDate, submissionId: String?): Order {
        val created = now()
        return Order(
            type = OrderType.PARTICULIER,
            nom = "",
            prenom = "",
            telephone = "",
            telephoneNormalise = "",
            recherche = "",
            contenu = contenu.trimEnd(),
            prixCentimes = parsePrice(prix)!!,
            dateRecuperation = date.toString(),
            createdAt = created,
            updatedAt = created,
            soumissionId = submissionId,
        )
    }

    private fun cafeOrder(
        cafe: Cafe,
        nature: CafeNature,
        contenu: String,
        prix: String,
        date: LocalDate,
        submissionId: String?,
    ): Order =
        newOrder(contenu, prix, date, submissionId).copy(
            type = OrderType.CAFE,
            nature = nature,
            cafeId = cafe.id,
            nom = cafe.nom,
            telephone = cafe.telephone,
            telephoneNormalise = cafe.telephoneNormalise,
            recherche = cafe.recherche,
        )

    private suspend fun insert(order: Order): Order = order.copy(id = orders.insert(order))

    private suspend fun save(order: Order): Order = order.copy(updatedAt = now()).also { orders.update(it) }

    private fun ContactInput.toClient(createdAt: Long): Client =
        Client(
            nom = nom.trim(),
            prenom = prenom.trim(),
            telephone = telephone.trim(),
            telephoneNormalise = normalizePhone(telephone),
            recherche = personSearchKey(nom, prenom),
            createdAt = createdAt,
        )

    companion object {
        private const val REVISION = "revision"
        private const val SUGGESTIONS = 8
        internal val NUMBERED_TABLES = listOf("clients", "cafes", "commandes")
    }
}
