package com.maisonrguig.app.sync

import com.maisonrguig.app.domain.PinHashes
import java.security.MessageDigest

/**
 * In-memory stand-in for the shared backend, following the same rules as
 * public.submit_command / pull_directory / pull_changes (the real ones are tested by pgTAP and by
 * TwoTabletSupabaseIntegrationTest): replays return the recorded result, a reused ID with other
 * content is refused, inactive or unauthorized staff are refused, and every change gets a number.
 * Fictional data only.
 */
class FakeBackend {
    data class Tablet(
        val id: String,
        val code: String,
        val email: String,
        val password: String,
        val kind: String = "counter",
        val teams: List<String> = emptyList(),
    )

    data class Staff(
        val id: String,
        val name: String,
        val roles: List<String>,
        var active: Boolean = true,
        val teams: List<String> = emptyList(),
    )

    private data class Recorded(val hash: String, val tabletCode: String, val result: SubmitResult)

    val tablets = mutableListOf<Tablet>()
    val staff =
        mutableListOf(
            Staff(CAISSIER, "Karim Exemple", listOf("caissier")),
            Staff(MANAGER, "Nadia Exemple", listOf("manager")),
            Staff(BAKER, "Samir Exemple", listOf("production"), teams = listOf("PAT")),
        )
    val orders = mutableListOf<RemoteOrderDto>()
    val passages = mutableListOf<RemotePassageDto>()
    val workItems = mutableListOf<RemoteWorkItemDto>()
    private val commands = mutableMapOf<String, Recorded>()
    private var seq = 0L

    /** Simulates no connection: every call fails as the real API would. */
    var offline = false

    /** Applies the next command but loses the response, as after a dropped connection. */
    var loseNextResponse = false

    var submitCalls = 0
        private set

    fun enroll(code: String, kind: String = "counter", teams: List<String> = emptyList()): Tablet =
        Tablet("tablet-id-$code", code, "tablet-${code.lowercase()}@maisonrguig.test", "mot-de-passe-$code", kind, teams)
            .also { tablets += it }

    fun api(): FakeRemoteApi = FakeRemoteApi(this)

    internal fun submit(tablet: Tablet, command: OutgoingCommand): SubmitResult {
        submitCalls++
        if (offline) return SubmitResult.RetryLater(OFFLINE)
        val hash = sha256(command.payloadJson)
        commands[command.commandId]?.let { recorded ->
            return if (recorded.hash == hash && recorded.tabletCode == tablet.code) {
                recorded.result
            } else {
                SubmitResult.Rejected("COMMAND_ID_REUSED", "Cet identifiant de commande a déjà été utilisé avec un autre contenu.")
            }
        }
        val result = apply(tablet, command)
        commands[command.commandId] = Recorded(hash, tablet.code, result)
        if (loseNextResponse) {
            loseNextResponse = false
            return SubmitResult.RetryLater("Délai dépassé")
        }
        return result
    }

    private fun apply(tablet: Tablet, command: OutgoingCommand): SubmitResult =
        when (command.commandType) {
            CommandTypes.CREATE_ORDER -> {
                val payload = CommandJson.decodeOrder(command.payloadJson)
                checkActor(payload.actorStaffId, setOf("admin", "manager", "caissier"))
                    ?: when {
                        payload.tabletCode != tablet.code -> rejected("TABLET_CODE_MISMATCH")
                        orders.any { it.orderId == payload.orderId || it.reference == payload.reference } ->
                            rejected("DUPLICATE_RECORD")
                        else -> {
                            orders +=
                                RemoteOrderDto(
                                    orderId = payload.orderId,
                                    reference = payload.reference,
                                    tabletCode = payload.tabletCode,
                                    takenByStaffId = payload.actorStaffId,
                                    customerName = payload.customerName,
                                    customerPhone = payload.customerPhone,
                                    pickupLocalDate = payload.pickupLocalDate,
                                    pickupLocalTime = payload.pickupLocalTime,
                                    pickupTimeZone = payload.pickupTimeZone,
                                    description = payload.description,
                                    lifecycleState = "confirmee",
                                    totalCentimes = payload.totalCentimes,
                                    createdAtEpochMs = payload.createdAtEpochMs,
                                    revision = 1,
                                    serverSeq = ++seq,
                                    lines =
                                        payload.lines.map { line ->
                                            RemoteOrderLineDto(
                                                lineId = line.lineId,
                                                lineNumber = line.lineNumber,
                                                articleName = line.articleName,
                                                quantityMilli = line.quantityMilli,
                                                unit = line.unit,
                                                unitPriceCentimes = line.unitPriceCentimes,
                                                lineTotalCentimes = line.lineTotalCentimes,
                                                instructions = line.instructions,
                                                teamCode = line.teamCode?.uppercase(),
                                                assignedByStaffId = line.teamCode?.let { payload.actorStaffId },
                                            )
                                        },
                                )
                            // As app.apply_create_order: one production work item per assigned article.
                            for (line in payload.lines) {
                                val team = line.teamCode?.uppercase() ?: continue
                                workItems +=
                                    RemoteWorkItemDto(
                                        workItemId = "work-${line.lineId}",
                                        sourceType = "order_item",
                                        sourceReference = payload.reference,
                                        teamCode = team,
                                        articleName = line.articleName,
                                        quantityMilli = line.quantityMilli,
                                        unit = line.unit,
                                        instructions = line.instructions,
                                        dueLocalDate = payload.pickupLocalDate,
                                        dueLocalTime = payload.pickupLocalTime,
                                        status = "a_faire",
                                        serverSeq = ++seq,
                                    )
                            }
                            SubmitResult.Accepted(payload.reference)
                        }
                    }
            }
            CommandTypes.CREATE_PASSAGE_REQUEST -> {
                val payload = CommandJson.decodePassage(command.payloadJson)
                checkActor(payload.actorStaffId, setOf("admin", "manager")) ?: run {
                    passages +=
                        RemotePassageDto(
                            requestId = payload.requestId,
                            reference = payload.reference,
                            tabletCode = payload.tabletCode,
                            createdByStaffId = payload.actorStaffId,
                            articleName = payload.articleName,
                            quantityMilli = payload.quantityMilli,
                            unit = payload.unit,
                            teamCode = payload.teamCode,
                            note = payload.note,
                            createdAtEpochMs = payload.createdAtEpochMs,
                            serverSeq = ++seq,
                        )
                    payload.teamCode?.uppercase()?.let { team ->
                        workItems +=
                            RemoteWorkItemDto(
                                workItemId = "work-${payload.requestId}",
                                sourceType = "passage",
                                sourceReference = payload.reference,
                                teamCode = team,
                                articleName = payload.articleName,
                                quantityMilli = payload.quantityMilli,
                                unit = payload.unit,
                                status = "a_faire",
                                serverSeq = ++seq,
                            )
                    }
                    SubmitResult.Accepted(payload.reference)
                }
            }
            else -> rejected("UNKNOWN_COMMAND_TYPE")
        }

    private fun checkActor(actorId: String, allowedRoles: Set<String>): SubmitResult? {
        val person = staff.firstOrNull { it.id == actorId } ?: return rejected("ACTOR_UNKNOWN")
        if (!person.active) {
            return SubmitResult.Rejected(
                "ACTOR_INACTIVE",
                "Ce membre du personnel est désactivé : une personne active doit ressaisir l'enregistrement.",
            )
        }
        if (person.roles.none { it in allowedRoles }) return rejected("ACTOR_NOT_PERMITTED")
        return null
    }

    private fun rejected(code: String) = SubmitResult.Rejected(code, "Refusé : $code")

    /** As app.may_unlock_tablet. */
    private fun mayUnlock(person: Staff, tablet: Tablet): Boolean =
        person.active &&
            when (tablet.kind) {
                "counter" -> person.roles.any { it in setOf("admin", "manager", "caissier") }
                else ->
                    person.roles.any { it in setOf("admin", "manager") } ||
                        ("production" in person.roles && person.teams.any { it in tablet.teams })
            }

    internal fun directory(tablet: Tablet) =
        DirectoryDto(
            tablet = TabletDto(tablet.id, tablet.code, tablet.kind),
            teams = listOf(TeamDto("PAT", "Pâtisserie", true), TeamDto("VIE", "Viennoiserie", true)),
            staff =
                staff.map { person ->
                    StaffDto(
                        id = person.id,
                        displayName = person.name,
                        active = person.active,
                        pinHash = if (mayUnlock(person, tablet)) PIN_HASH else null,
                        roles = person.roles,
                    )
                },
        )

    /** As public.pull_changes: production tablets get only their teams' work items. */
    internal fun changes(tablet: Tablet, afterSeq: Long, limit: Int): ChangesDto {
        val counter = tablet.kind == "counter"
        val newOrders = if (counter) orders.filter { it.serverSeq > afterSeq } else emptyList()
        val newPassages = if (counter) passages.filter { it.serverSeq > afterSeq } else emptyList()
        val newWork = workItems.filter { it.serverSeq > afterSeq && (counter || it.teamCode in tablet.teams) }
        val numbers =
            (newOrders.map { it.serverSeq } + newPassages.map { it.serverSeq } + newWork.map { it.serverSeq })
                .sorted()
                .take(limit)
        val last = numbers.lastOrNull() ?: afterSeq
        return ChangesDto(
            orders = newOrders.filter { it.serverSeq <= last },
            passageRequests = newPassages.filter { it.serverSeq <= last },
            workItems = newWork.filter { it.serverSeq <= last },
            lastSeq = last,
            hasMore = numbers.size == limit,
        )
    }

    companion object {
        const val CAISSIER = "10000000-0000-4000-8000-000000000003"
        const val MANAGER = "10000000-0000-4000-8000-000000000002"
        const val BAKER = "10000000-0000-4000-8000-000000000004"
        const val PIN = "333333"
        const val OFFLINE = "Pas de connexion au serveur. Les enregistrements restent sur cette tablette."
        val PIN_HASH: String = PinHashes.encode(PIN, ByteArray(16) { 7 }, iterations = 10_000)

        private fun sha256(text: String) =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

class FakeRemoteApi(private val backend: FakeBackend) : RemoteApi {
    private var tablet: FakeBackend.Tablet? = null

    override suspend fun hasSession(): Boolean = tablet != null

    override suspend fun signIn(email: String, password: String) {
        if (backend.offline) throw RemoteProblem(FakeBackend.OFFLINE)
        tablet = backend.tablets.firstOrNull { it.email == email && it.password == password }
            ?: throw RemoteProblem("Identifiant ou mot de passe de la tablette incorrect.")
    }

    override suspend fun submit(command: OutgoingCommand): SubmitResult =
        backend.submit(tablet ?: return SubmitResult.RetryLater(SupabaseRemoteApi.NOT_SIGNED_IN), command)

    override suspend fun pullDirectory(): DirectoryDto {
        if (backend.offline) throw RemoteProblem(FakeBackend.OFFLINE)
        return backend.directory(checkNotNull(tablet))
    }

    override suspend fun pullChanges(afterSeq: Long, limit: Int): ChangesDto {
        if (backend.offline) throw RemoteProblem(FakeBackend.OFFLINE)
        return backend.changes(checkNotNull(tablet), afterSeq, limit)
    }
}
