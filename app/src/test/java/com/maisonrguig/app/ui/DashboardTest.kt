package com.maisonrguig.app.ui

import com.maisonrguig.app.data.OrderListItem
import com.maisonrguig.app.data.local.OrderLifecycle
import com.maisonrguig.app.sync.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.ZoneId
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Dashboard groups use the pickup date in Africa/Casablanca, never the creation date. Fictional data. */
class DashboardTest {
    private fun order(
        reference: String,
        date: String,
        time: String,
        lifecycle: String = OrderLifecycle.CONFIRMEE,
        assigned: Int = 0,
        done: Int = 0,
        name: String = "Client Fictif",
        phone: String = "0600000000",
    ) = OrderListItem(
        id = "id-$reference",
        reference = reference,
        customerName = name,
        customerPhone = phone,
        lifecycleState = lifecycle,
        pickupLocalDate = date,
        pickupLocalTime = time,
        totalCentimes = 10_000,
        syncStatus = SyncStatus.SYNCED,
        tabletCode = "A",
        takenByName = "Karim Exemple",
        problem = null,
        assignedCount = assigned,
        doneCount = done,
    )

    /** The tablet clock is UTC-based; the dashboard must convert it with the Africa/Casablanca rules. */
    private fun clockAtOujda(local: LocalDateTime): Clock =
        Clock.fixed(local.atZone(ZoneId.of("Africa/Casablanca")).toInstant(), ZoneOffset.UTC)

    @Test
    fun todayFollowsCasablancaNotTheDeviceOrUtc() {
        // Half an hour after midnight in Oujda, whatever the UTC date is at that instant.
        val now = Dashboard.now(clockAtOujda(LocalDateTime.of(2026, 12, 22, 0, 30)))
        assertEquals(LocalDateTime.of(2026, 12, 22, 0, 30), now)
        // A tablet set to another time zone still sees Oujda's date.
        val tokyo = Clock.fixed(clockAtOujda(LocalDateTime.of(2026, 12, 22, 0, 30)).instant(), ZoneId.of("Asia/Tokyo"))
        assertEquals(now, Dashboard.now(tokyo))
        // Same check in July, when the offset rules may differ.
        assertEquals(LocalDateTime.of(2026, 7, 1, 0, 30), Dashboard.now(clockAtOujda(LocalDateTime.of(2026, 7, 1, 0, 30))))
        val todayLocal = order("A-0001", "2026-12-22", "10:00")
        val yesterdayLocal = order("A-0002", "2026-12-21", "18:00")
        assertTrue(Dashboard.inBucket(todayLocal, DashboardBucket.TODAY, now))
        assertFalse(Dashboard.inBucket(todayLocal, DashboardBucket.UPCOMING, now))
        assertFalse(Dashboard.inBucket(yesterdayLocal, DashboardBucket.TODAY, now))
        assertTrue(Dashboard.inBucket(yesterdayLocal, DashboardBucket.OVERDUE, now))
    }

    @Test
    fun boundariesAroundMidnightAndThePickupMinute() {
        val now = LocalDateTime.of(2026, 12, 21, 23, 59)
        val lateToday = order("A-0001", "2026-12-21", "23:59")
        val earlyTomorrow = order("A-0002", "2026-12-22", "00:00")
        // Exactly at the pickup minute it is not yet late; one minute after, it is.
        assertTrue(Dashboard.inBucket(lateToday, DashboardBucket.TODAY, now))
        assertFalse(Dashboard.isOverdue(lateToday, now))
        assertTrue(Dashboard.isOverdue(lateToday, now.plusMinutes(1)))
        assertTrue(Dashboard.inBucket(earlyTomorrow, DashboardBucket.UPCOMING, now))
        assertTrue(Dashboard.inBucket(earlyTomorrow, DashboardBucket.TODAY, now.plusMinutes(1)))
    }

    @Test
    fun collectedOrdersLeaveTheOpenGroupsAndAreNeverLate() {
        val now = LocalDateTime.of(2026, 12, 21, 20, 0)
        val collected = order("A-0001", "2026-12-21", "17:00", lifecycle = OrderLifecycle.RECUPEREE)
        assertFalse(Dashboard.isOverdue(collected, now))
        assertFalse(Dashboard.inBucket(collected, DashboardBucket.TODAY, now))
        assertTrue(Dashboard.inBucket(collected, DashboardBucket.COLLECTED, now))
        assertTrue(Dashboard.inBucket(collected, DashboardBucket.ALL, now))
    }

    @Test
    fun countsAndSearchUseRealOrders() {
        val now = LocalDateTime.of(2026, 12, 21, 12, 0)
        val orders =
            listOf(
                order("A-0001", "2026-12-21", "10:00", name = "Hélène Fictive"),
                order("A-0002", "2026-12-21", "17:00"),
                order("A-0003", "2026-12-23", "09:00", phone = "+212 6 11 22 33 44"),
                order("A-0004", "2026-12-20", "17:00", lifecycle = OrderLifecycle.RECUPEREE),
                order("A-0005", "2026-12-19", "17:00"),
            )
        val view = Dashboard.view(orders, DashboardBucket.TODAY, "", now)
        assertEquals(
            mapOf(
                DashboardBucket.TODAY to 2,
                DashboardBucket.UPCOMING to 1,
                DashboardBucket.OVERDUE to 2,
                DashboardBucket.COLLECTED to 1,
                DashboardBucket.ALL to 5,
            ),
            view.counts,
        )
        assertEquals(listOf("A-0001", "A-0002"), view.orders.map { it.reference })
        assertEquals(listOf("A-0001"), Dashboard.view(orders, DashboardBucket.ALL, "helene", now).orders.map { it.reference })
        assertEquals(listOf("A-0003"), Dashboard.view(orders, DashboardBucket.ALL, "0611 22", now).orders.map { it.reference })
        assertEquals(listOf("A-0005"), Dashboard.view(orders, DashboardBucket.ALL, "a-0005", now).orders.map { it.reference })
    }

    @Test
    fun readinessCountsOnlyAssignedWork() {
        assertEquals(Readiness.NO_PRODUCTION, Dashboard.readiness(order("A-1", "2026-12-21", "10:00")))
        assertEquals(Readiness.IN_PRODUCTION, Dashboard.readiness(order("A-2", "2026-12-21", "10:00", assigned = 2, done = 1)))
        assertEquals(Readiness.READY, Dashboard.readiness(order("A-3", "2026-12-21", "10:00", assigned = 2, done = 2)))
    }

    @Test
    fun knownCustomersAreFoundByNormalisedPhone() {
        val orders =
            listOf(
                order("A-1", "2026-12-21", "10:00", name = "Client Fidèle", phone = "06 12 34 56 78"),
                order("A-2", "2026-12-22", "10:00", name = "Client Fidèle", phone = "+212612345678"),
                order("A-3", "2026-12-22", "10:00", name = "Autre Client", phone = "0700000000"),
            )
        assertEquals(listOf(KnownCustomer("Client Fidèle", "06 12 34 56 78", 2)), knownCustomers(orders, "0612345678"))
        assertTrue(knownCustomers(orders, "0612").isEmpty())
    }
}
