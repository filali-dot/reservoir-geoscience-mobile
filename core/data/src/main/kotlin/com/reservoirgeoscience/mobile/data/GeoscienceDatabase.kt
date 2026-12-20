package com.reservoirgeoscience.mobile.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [WellEntity::class, CurveEntity::class, TopEntity::class, CoreEntity::class, ProjectSettingEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class GeoscienceDatabase : RoomDatabase() {
    abstract fun dao(): GeoscienceDao

    companion object {
        @Volatile private var instance: GeoscienceDatabase? = null

        fun get(context: Context): GeoscienceDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, GeoscienceDatabase::class.java, "geoscience.db")
                .build().also { instance = it }
        }

        /** Writes the pending log into the main file, so that the .db file alone holds the whole project. */
        fun checkpoint(context: Context) {
            get(context).openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        }

        /** Closes the database before its file is replaced. */
        fun closeNow() = synchronized(this) { instance?.close(); instance = null }
    }
}
