package com.grocery.pricetracker.model

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str

enum class Store(val label: String) {
    COLES("Coles"),
    WOOLWORTHS("Woolworths"),
}

enum class UnitType(@androidx.annotation.StringRes private val labelRes: Int) {
    EACH(R.string.unit_each),
    KG(R.string.unit_kg),
    ;

    val label: String get() = str(labelRes)
}
