package com.reservoirgeoscience.mobile.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface GeoscienceDao {

    @Query(
        """
        SELECT w.id, w.name, w.x, w.y,
          (SELECT COUNT(*) FROM curve c WHERE c.wellId = w.id) AS curveCount,
          (SELECT COUNT(*) FROM top t WHERE t.wellId = w.id) AS topCount,
          (SELECT COUNT(*) FROM core k WHERE k.wellId = w.id) AS coreCount
        FROM well w ORDER BY w.name COLLATE NOCASE
        """
    )
    fun observeWells(): Flow<List<WellSummary>>

    @Query("SELECT * FROM well WHERE id = :wellId")
    suspend fun well(wellId: Long): WellEntity?

    @Query("SELECT id, wellId, name, unit, sampleCount, topDepth, baseDepth FROM curve WHERE wellId = :wellId ORDER BY id")
    suspend fun curveHeaders(wellId: Long): List<CurveHeader>

    @Query("SELECT * FROM curve WHERE wellId = :wellId AND name IN (:names)")
    suspend fun curves(wellId: Long, names: List<String>): List<CurveEntity>

    @Query("SELECT * FROM top WHERE wellId = :wellId ORDER BY depth")
    suspend fun tops(wellId: Long): List<TopEntity>

    @Query("SELECT * FROM core WHERE wellId = :wellId ORDER BY topDepth")
    suspend fun cores(wellId: Long): List<CoreEntity>

    @Insert
    suspend fun insertWell(well: WellEntity): Long

    @Insert
    suspend fun insertCurves(curves: List<CurveEntity>)

    @Insert
    suspend fun insertTops(tops: List<TopEntity>)

    @Insert
    suspend fun insertCores(cores: List<CoreEntity>)

    @Insert
    suspend fun insertCore(core: CoreEntity): Long

    @Query("SELECT * FROM core WHERE id = :id")
    suspend fun core(id: Long): CoreEntity?

    @androidx.room.Update
    suspend fun updateCore(core: CoreEntity)

    @Query("DELETE FROM core WHERE id = :id")
    suspend fun deleteCore(id: Long)

    @Query("DELETE FROM curve WHERE wellId = :wellId AND name = :name")
    suspend fun deleteCurve(wellId: Long, name: String)

    @Query("SELECT * FROM well WHERE name = :name LIMIT 1")
    suspend fun wellByName(name: String): WellEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSetting(setting: ProjectSettingEntity)

    @Query("SELECT value FROM project_setting WHERE `key` = :key")
    suspend fun setting(key: String): String?

    @Query("DELETE FROM well WHERE name = :name")
    suspend fun deleteWellByName(name: String)

    @Query("DELETE FROM well")
    suspend fun deleteAllWells()
}
