package com.grocery.pricetracker

import com.grocery.pricetracker.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Test

class Migration78Test {
    @Test
    fun migrationCoversVersionSevenToEight() {
        val migration = AppDatabase.MIGRATION_7_8
        assertEquals(7, migration.startVersion)
        assertEquals(8, migration.endVersion)
    }
}
