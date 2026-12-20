package com.maisonrguig.app.data

import com.maisonrguig.app.domain.ValidOrder
import com.maisonrguig.app.domain.ValidOrderLine
import com.maisonrguig.app.domain.ValidPassageRequest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Fictional data only. */
object TestFixtures {
    /** The fictional caissier from supabase/seed.sql (development PIN 333333). */
    const val ACTOR_ID = "10000000-0000-4000-8000-000000000003"

    val fixedClock: Clock = Clock.fixed(Instant.parse("2026-12-20T09:00:00Z"), ZoneOffset.UTC)

    fun order(customerName: String = "Client Fictif"): ValidOrder =
        ValidOrder(
            customerName = customerName,
            customerPhone = "0600000000",
            pickupDate = LocalDate.of(2026, 12, 21),
            pickupTime = LocalTime.of(17, 0),
            description = "Commande d'essai",
            lines =
                listOf(
                    ValidOrderLine("Gâteau d'anniversaire (fictif)", 1_000, "pièce", 25_000, 25_000, "Joyeux anniversaire", "PAT"),
                    ValidOrderLine("Sablés (fictif)", 1_500, "kg", 12_050, 18_075, null, "VIE"),
                ),
        )

    fun passage(articleName: String = "Pain au chocolat (fictif)"): ValidPassageRequest =
        ValidPassageRequest(articleName = articleName, quantityMilli = 60_000, unit = "pièce", teamCode = "VIE", note = null)
}
