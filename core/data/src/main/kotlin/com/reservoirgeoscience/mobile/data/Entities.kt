package com.reservoirgeoscience.mobile.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "well", indices = [Index("name")])
data class WellEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Id of the well in the Windows software, to send changes back to the same well. */
    val sourceId: String?,
    val name: String,
    val x: Double?,
    val y: Double?,
    val kb: Double?,
    val latitude: Double?,
    val longitude: Double?,
    /** Track layout from the Windows software (wtracks), kept as JSON. */
    val tracksJson: String?,
    val importedFrom: String?,
    val importedAt: Long,
)

/**
 * One curve per row. Depths and values are packed as little-endian doubles in
 * BLOBs: a 13 000-sample curve is about 200 kB instead of 13 000 rows.
 */
@Entity(
    tableName = "curve",
    foreignKeys = [ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("wellId")],
)
data class CurveEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val wellId: Long,
    val name: String,
    val unit: String,
    val sampleCount: Int,
    val topDepth: Double?,
    val baseDepth: Double?,
    val depths: ByteArray,
    val samples: ByteArray,
)

/** Curve list entry without the data blobs, for fast screens. */
data class CurveHeader(
    val id: Long,
    val wellId: Long,
    val name: String,
    val unit: String,
    val sampleCount: Int,
    val topDepth: Double?,
    val baseDepth: Double?,
)

@Entity(
    tableName = "top",
    foreignKeys = [ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("wellId")],
)
data class TopEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val wellId: Long,
    val name: String,
    val depth: Double,
    val color: String?,
)

/** A described core; the full description (meta + beds) is kept as the original JSON. */
@Entity(
    tableName = "core",
    foreignKeys = [ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("wellId")],
)
data class CoreEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val wellId: Long,
    val sourceId: String?,
    val number: String,
    val topDepth: Double?,
    val bedCount: Int,
    val rawJson: String?,
)

/** Project-level settings read from the last "Export all wells" import. */
@Entity(tableName = "project_setting")
data class ProjectSettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

/** Well list row with counts. */
data class WellSummary(
    val id: Long,
    val name: String,
    val x: Double?,
    val y: Double?,
    val curveCount: Int,
    val topCount: Int,
    val coreCount: Int,
)
