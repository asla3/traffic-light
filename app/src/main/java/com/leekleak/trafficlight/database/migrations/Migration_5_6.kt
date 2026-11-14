package com.leekleak.trafficlight.database.migrations

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_5_6 = object : Migration(5, 6) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `DataPlan` ADD COLUMN `manualActivation` INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE `DataPlan` ADD COLUMN `weekendDataFree` INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE `DataPlan` ADD COLUMN `pauseExpiryOnWeekends` INTEGER NOT NULL DEFAULT 0")
    }
}
