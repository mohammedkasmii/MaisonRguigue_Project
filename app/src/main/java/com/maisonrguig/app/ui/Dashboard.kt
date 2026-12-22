package com.maisonrguig.app.ui

import com.maisonrguig.app.data.OrderListItem
import com.maisonrguig.app.data.local.OrderLifecycle
import com.maisonrguig.app.domain.BAKERY_TIME_ZONE
import com.maisonrguig.app.domain.OrderSearch
import com.maisonrguig.app.domain.PhoneNumbers
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Dashboard groups (PROJECT_PLAN.md §3.3). Every group uses the PICKUP date and time in
 * Africa/Casablanca, never the date the order was created.
 *
 * Provisional rules, to confirm with the owner:
 * - "Aujourd'hui", "À venir" and "En retard" list only orders not yet collected (confirmée).
 * - "En retard": not collected and the pickup time has passed (today or an earlier day).
 * - "Récupérées": collected, most recent pickup first.
 */
enum class DashboardBucket(val label: String) {
    TODAY("Aujourd'hui"),
    UPCOMING("À venir"),
    OVERDUE("En retard"),
    COLLECTED("Récupérées"),
    ALL("Toutes"),
}

/** Production progress, kept apart from collection and payment. */
enum class Readiness(val label: String) {
    NO_PRODUCTION("Sans production"),
    IN_PRODUCTION("En production"),
    READY("Prête à récupérer"),
}

data class DashboardView(
    val counts: Map<DashboardBucket, Int>,
    val orders: List<OrderListItem>,
)

object Dashboard {
    val ZONE: ZoneId = ZoneId.of(BAKERY_TIME_ZONE)

    fun now(clock: Clock): LocalDateTime = ZonedDateTime.now(clock.withZone(ZONE)).toLocalDateTime()

    fun pickupOf(order: OrderListItem): LocalDateTime? =
        runCatching { LocalDateTime.of(LocalDate.parse(order.pickupLocalDate), LocalTime.parse(order.pickupLocalTime)) }.getOrNull()

    fun isOpen(order: OrderListItem): Boolean = order.lifecycleState == OrderLifecycle.CONFIRMEE

    fun isCollected(order: OrderListItem): Boolean = order.lifecycleState == OrderLifecycle.RECUPEREE

    fun isOverdue(order: OrderListItem, now: LocalDateTime): Boolean {
        val pickup = pickupOf(order) ?: return false
        return isOpen(order) && pickup.isBefore(now)
    }

    fun readiness(order: OrderListItem): Readiness =
        when {
            order.assignedCount == 0 -> Readiness.NO_PRODUCTION
            order.doneCount >= order.assignedCount -> Readiness.READY
            else -> Readiness.IN_PRODUCTION
        }

    fun inBucket(order: OrderListItem, bucket: DashboardBucket, now: LocalDateTime): Boolean {
        val pickupDate = pickupOf(order)?.toLocalDate()
        val today = now.toLocalDate()
        return when (bucket) {
            DashboardBucket.ALL -> true
            DashboardBucket.TODAY -> isOpen(order) && pickupDate == today
            DashboardBucket.UPCOMING -> isOpen(order) && pickupDate != null && pickupDate.isAfter(today)
            DashboardBucket.OVERDUE -> isOverdue(order, now)
            DashboardBucket.COLLECTED -> isCollected(order)
        }
    }

    /** Counts for every group, and the orders of [selected] that match [query], soonest pickup first. */
    fun view(orders: List<OrderListItem>, selected: DashboardBucket, query: String, now: LocalDateTime): DashboardView {
        val counts = DashboardBucket.entries.associateWith { bucket -> orders.count { inBucket(it, bucket, now) } }
        val byPickup = compareBy<OrderListItem>({ it.pickupLocalDate }, { it.pickupLocalTime }, { it.reference })
        val listed =
            orders
                .filter { inBucket(it, selected, now) }
                .filter { OrderSearch.matches(query, it.reference, it.customerName, it.customerPhone) }
                .sortedWith(if (selected == DashboardBucket.COLLECTED) byPickup.reversed() else byPickup)
        return DashboardView(counts, listed)
    }
}

/** A customer found by telephone number in earlier orders on this tablet. */
data class KnownCustomer(val name: String, val phone: String, val orderCount: Int)

private const val MIN_LOOKUP_DIGITS = 8

/** Customers already known on this tablet with this telephone number (PROJECT_PLAN.md §3.1), most orders first. */
fun knownCustomers(orders: List<OrderListItem>, phone: String): List<KnownCustomer> {
    val digits = PhoneNumbers.normalize(phone)
    if (digits.length < MIN_LOOKUP_DIGITS) return emptyList()
    return orders
        .filter { PhoneNumbers.normalize(it.customerPhone) == digits }
        .groupBy { it.customerName.trim() }
        .map { (name, list) -> KnownCustomer(name, list.first().customerPhone, list.size) }
        .sortedByDescending { it.orderCount }
}
