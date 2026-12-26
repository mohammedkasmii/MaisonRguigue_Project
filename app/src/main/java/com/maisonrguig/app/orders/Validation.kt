package com.maisonrguig.app.orders

import java.time.LocalDate

enum class FormField { PHONE, LAST_NAME, FIRST_NAME, DATE, CONTENT, PRICE }

typealias FormErrors = Map<FormField, String>

data class ContactInput(val nom: String = "", val prenom: String = "", val telephone: String = "")

data class DraftInput(val contenu: String = "", val prix: String = "", val date: LocalDate)

object Messages {
    const val PHONE_REQUIRED = "Saisissez le numéro de téléphone."
    const val PHONE_INVALID = "Numéro de téléphone invalide (8 à 15 chiffres)."
    const val LAST_NAME = "Renseignez le nom."
    const val FIRST_NAME = "Renseignez le prénom."
    const val CAFE_NAME = "Renseignez le nom du café."
    const val CONTENT = "Renseignez les détails de la commande."
    const val USUAL_CONTENT = "Renseignez la commande habituelle."
    const val PRICE = "Saisissez un prix positif ou nul, avec deux décimales au maximum."
    const val PAST_DATE = "La date de récupération est passée. Choisissez une nouvelle date."
    const val PHONE_KNOWN = "Ce numéro existe déjà. Sélectionnez la fiche du client."
    const val USUAL_EXISTS = "Ce café a déjà une commande habituelle à cette date."
    const val EXTRA_DATE = "La date d’une commande supplémentaire ne peut pas être modifiée."
    const val CAFE_REMOVED = "Ce café est retiré de la liste quotidienne."
    const val NOT_FOUND = "Cet enregistrement n’existe plus."
}

fun validateContact(contact: ContactInput, isCafe: Boolean): FormErrors =
    buildMap {
        when {
            contact.telephone.isBlank() -> put(FormField.PHONE, Messages.PHONE_REQUIRED)
            !isValidPhone(contact.telephone) -> put(FormField.PHONE, Messages.PHONE_INVALID)
        }
        if (contact.nom.isBlank()) put(FormField.LAST_NAME, if (isCafe) Messages.CAFE_NAME else Messages.LAST_NAME)
        if (!isCafe && contact.prenom.isBlank()) put(FormField.FIRST_NAME, Messages.FIRST_NAME)
    }

fun validateDraft(contenu: String, prix: String, usual: Boolean = false): FormErrors =
    buildMap {
        if (contenu.isBlank()) put(FormField.CONTENT, if (usual) Messages.USUAL_CONTENT else Messages.CONTENT)
        if (parsePrice(prix) == null) put(FormField.PRICE, Messages.PRICE)
    }

fun validateNewDate(date: LocalDate, today: LocalDate): FormErrors =
    if (date < today) mapOf(FormField.DATE to Messages.PAST_DATE) else emptyMap()

/** The repository checks again what the form already showed, so no caller can save an invalid order. */
internal fun FormErrors.throwIfAny() {
    values.firstOrNull()?.let { throw UserMessageException(it) }
}
