package com.maisonrguig.app.ui

import kotlinx.serialization.Serializable

@Serializable
sealed interface Route {
    val title: String

    @Serializable data object Home : Route { override val title: String get() = "Accueil" }

    @Serializable data object NewOrder : Route { override val title: String get() = "Nouvelle commande particulier" }

    @Serializable data object CafeDay : Route { override val title: String get() = "Commandes cafés" }

    @Serializable data class Extra(val cafeId: Long) : Route { override val title: String get() = "Commande supplémentaire" }

    @Serializable data class Batch(val orderIds: List<Long>) : Route { override val title: String get() = "Récapitulatif du lot" }

    @Serializable data class OrderPage(val id: Long) : Route { override val title: String get() = "Fiche commande" }

    @Serializable data class EditOrder(val id: Long) : Route { override val title: String get() = "Modifier la commande" }

    @Serializable data object Planning : Route { override val title: String get() = "Commandes du jour" }

    @Serializable data object Overdue : Route { override val title: String get() = "Commandes en retard" }

    @Serializable data object History : Route { override val title: String get() = "Historique particuliers" }

    @Serializable data object Clients : Route { override val title: String get() = "Gestion des clients" }

    @Serializable data class ClientPage(val id: Long) : Route { override val title: String get() = "Fiche client" }

    @Serializable data class ClientForm(val id: Long) : Route { override val title: String get() = "Modifier le client" }

    @Serializable data object Cafes : Route { override val title: String get() = "Gestion des cafés" }

    @Serializable data class CafePage(val id: Long) : Route { override val title: String get() = "Fiche café" }

    @Serializable data class CafeForm(val id: Long? = null) : Route {
        override val title: String get() = if (id == null) "Nouveau café" else "Modifier le café"
    }

    @Serializable data object Printer : Route { override val title: String get() = "Imprimante" }

    @Serializable data object Backup : Route { override val title: String get() = "Sauvegarde" }
}

/** [key] separates two visits to the same page, so each keeps its own scroll position and form. */
@Serializable
data class Page(val key: Long, val route: Route)
