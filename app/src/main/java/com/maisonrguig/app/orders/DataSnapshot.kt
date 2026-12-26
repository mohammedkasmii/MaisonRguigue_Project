package com.maisonrguig.app.orders

import kotlinx.serialization.Serializable
import java.time.LocalDate

/** Far above any real order number; a counter beyond it is not from this app. */
private const val MAX_NUMBER = 1_000_000_000L

/** Lower than [MAX_NUMBER], so the tablet can still add orders and back them up after a restore. */
internal const val MAX_RESTORED_NUMBER = MAX_NUMBER / 2

/** Everything the tablet knows. This is what a backup contains. */
@Serializable
data class DataSnapshot(
    val clients: List<Client>,
    val cafes: List<Cafe>,
    val orders: List<Order>,
    /** Highest number ever issued per table, so deleted order numbers are not given again. */
    val sequences: Map<String, Long>,
) {
    /** True when the records are consistent with each other and with the business rules. */
    fun isConsistent(): Boolean {
        val clientIds = clients.map { it.id }.toSet()
        val cafeIds = cafes.map { it.id }.toSet()
        val usualKeys = orders.mapNotNull { it.cleHabituelle }
        val submissions = orders.mapNotNull { it.soumissionId }
        return clientIds.size == clients.size &&
            cafeIds.size == cafes.size &&
            orders.map { it.id }.toSet().size == orders.size &&
            (clientIds + cafeIds + orders.map { it.id }).all { it > 0 } &&
            usualKeys.toSet().size == usualKeys.size &&
            submissions.toSet().size == submissions.size &&
            cafes.all { it.prixHabituelCentimes >= 0 } &&
            orders.all { it.isConsistent(clientIds, cafeIds) } &&
            sequences.keys.all { it in setOf("clients", "cafes", "commandes") } &&
            sequenceCovers("clients", clientIds) &&
            sequenceCovers("cafes", cafeIds) &&
            sequenceCovers("commandes", orders.map { it.id })
    }

    /** Checked before a file replaces the data. */
    fun leavesRoomForNewNumbers(): Boolean = sequences.values.all { it <= MAX_RESTORED_NUMBER }

    /** A wrong counter would give a number twice, or leave no numbers at all. */
    private fun sequenceCovers(table: String, ids: Collection<Long>): Boolean =
        (sequences[table] ?: 0) in (ids.maxOrNull() ?: 0)..MAX_NUMBER

    private fun Order.isConsistent(clientIds: Set<Long>, cafeIds: Set<Long>): Boolean {
        val date = runCatching { LocalDate.parse(dateRecuperation) }.getOrNull() ?: return false
        if (prixCentimes < 0) return false
        return when (type) {
            OrderType.PARTICULIER -> clientId in clientIds && cafeId == null && nature == null && cleHabituelle == null
            OrderType.CAFE ->
                cafeId in cafeIds && clientId == null && nature != null &&
                    cleHabituelle == (if (nature == CafeNature.HABITUELLE) usualOrderKey(cafeId!!, date) else null)
        }
    }
}
