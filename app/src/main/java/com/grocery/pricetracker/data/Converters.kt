package com.grocery.pricetracker.data

import androidx.room.TypeConverter
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType

class Converters {
    @TypeConverter
    fun unitToString(value: UnitType?): String? = value?.name

    @TypeConverter
    fun stringToUnit(value: String?): UnitType? = value?.let(UnitType::valueOf)

    @TypeConverter
    fun storeToString(value: Store?): String? = value?.name

    @TypeConverter
    fun stringToStore(value: String?): Store? = value?.let(Store::valueOf)
}
