package com.maisonrguig.app.domain

/** The catalogue article form, exactly as typed. */
data class CatalogueDraft(
    val name: String = "",
    val category: String = "",
    val unit: String = "pièce",
    val suggestedPrice: String = "",
    val defaultTeamCode: String = "",
    val active: Boolean = true,
)

data class ValidCatalogueItem(
    val name: String,
    val category: String?,
    val unit: String,
    val suggestedUnitPriceCentimes: Long,
    val defaultTeamCode: String?,
    val active: Boolean,
)

/** Same limits as app.catalogue_items on the server, with French messages for the manager. */
object CatalogueValidator {
    private const val MAX_NAME = 200
    private const val MAX_CATEGORY = 80
    private const val MAX_UNIT = 30

    /** [otherNames] are the names of the other catalogue articles; a duplicate is refused here and on the server. */
    fun validate(draft: CatalogueDraft, otherNames: Collection<String>): Validation<ValidCatalogueItem> {
        val errors = mutableListOf<String>()
        val name = draft.name.trim()
        when {
            name.isEmpty() -> errors += "Nom de l'article obligatoire."
            name.length > MAX_NAME -> errors += "Nom : $MAX_NAME caractères au plus."
            otherNames.any { it.trim().equals(name, ignoreCase = true) } -> errors += "Un article du catalogue s'appelle déjà « $name »."
        }
        val category = draft.category.trim()
        if (category.length > MAX_CATEGORY) errors += "Catégorie : $MAX_CATEGORY caractères au plus."
        val unit = draft.unit.trim()
        when {
            unit.isEmpty() -> errors += "Unité obligatoire."
            unit.length > MAX_UNIT -> errors += "Unité : $MAX_UNIT caractères au plus."
        }
        val price =
            when (val parsed = Amounts.parse(draft.suggestedPrice, Amounts.CENTIMES_SCALE)) {
                is ScaledInput.Value -> parsed.scaled
                ScaledInput.Malformed -> null.also { errors += "Prix suggéré obligatoire (ex. 12,50)." }
                ScaledInput.TooPrecise -> null.also { errors += "Prix suggéré : 2 décimales au plus." }
                ScaledInput.TooLarge -> null.also { errors += "Prix suggéré trop élevé." }
            }
        return if (errors.isEmpty() && price != null) {
            Validation.Valid(
                ValidCatalogueItem(
                    name = name,
                    category = category.ifEmpty { null },
                    unit = unit,
                    suggestedUnitPriceCentimes = price,
                    defaultTeamCode = draft.defaultTeamCode.trim().uppercase().ifEmpty { null },
                    active = draft.active,
                ),
            )
        } else {
            Validation.Invalid(errors)
        }
    }
}
