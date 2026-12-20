package com.reservoirgeoscience.mobile.data

import androidx.room.withTransaction
import com.reservoirgeoscience.mobile.io.AllWellsJsonReader
import com.reservoirgeoscience.mobile.io.LasReader
import com.reservoirgeoscience.mobile.model.Curve
import com.reservoirgeoscience.mobile.model.Top
import com.reservoirgeoscience.mobile.model.Track
import com.reservoirgeoscience.mobile.model.Well
import com.reservoirgeoscience.mobile.model.WellLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.Reader

data class ImportReport(val wells: Int, val curves: Int, val tops: Int, val cores: Int)

class WellRepository(private val db: GeoscienceDatabase, photoDir: java.io.File) {
    private val dao = db.dao()

    /** Core descriptions of the wells (Core & Facies). */
    val cores = CoreStore(db, photoDir)

    /** Bumped when wells or curves change (imports, saved curves): windows kept open with "Keep" then start fresh. */
    val dataVersion = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private fun bump() { dataVersion.value = dataVersion.value + 1 }

    fun observeWells(): Flow<List<WellSummary>> = dao.observeWells()

    /**
     * Imports an "Export all wells" JSON from the Windows software. Wells are
     * streamed one by one, so a 64 MB file never sits whole in memory.
     * Wells with the same name are replaced.
     */
    suspend fun importAllWells(reader: Reader, sourceName: String?, onProgress: (String) -> Unit = {}): ImportReport =
        coroutineScope {
            // The parser runs on its own thread and hands wells over one at a time;
            // each well is written in its own transaction.
            val channel = Channel<Well>(capacity = 2)
            val parsing = async(Dispatchers.IO) {
                try {
                    AllWellsJsonReader.read(reader) { well -> channel.trySendBlocking(well).getOrThrow() }
                } finally {
                    channel.close()
                }
            }
            var wells = 0; var curves = 0; var tops = 0; var cores = 0
            for (well in channel) {
                db.withTransaction { saveWell(well, sourceName) }
                bump()
                wells++; curves += well.curves.size; tops += well.tops.size; cores += well.cores.size
                onProgress(well.name)
            }
            parsing.await().mapSettingsJson?.let { dao.putSetting(ProjectSettingEntity("fmap", it)) }
            ImportReport(wells, curves, tops, cores)
        }

    /** Imports one LAS 2.0 file as a well (named from the WELL header, else from the file name). */
    suspend fun importLas(reader: Reader, fallbackName: String): ImportReport = withContext(Dispatchers.IO) {
        val las = LasReader.read(reader)
        val well = Well(sourceId = null, name = las.wellName ?: fallbackName, curves = las.curves)
        db.withTransaction { saveWell(well, fallbackName) }
        bump()
        ImportReport(1, well.curves.size, 0, 0)
    }

    private suspend fun saveWell(well: Well, sourceName: String?) {
        // Cores described or changed on the phone survive a new import of the well.
        val kept = dao.wellByName(well.name)?.let { old -> dao.cores(old.id).filter { CoreStore.isEdited(it.rawJson) } } ?: emptyList()
        dao.deleteWellByName(well.name)
        val id = dao.insertWell(
            WellEntity(
                sourceId = well.sourceId,
                name = well.name,
                x = well.location.x, y = well.location.y, kb = well.location.kb,
                latitude = well.location.latitude, longitude = well.location.longitude,
                tracksJson = TrackJson.encode(well.tracks),
                importedFrom = sourceName,
                importedAt = System.currentTimeMillis(),
            )
        )
        dao.insertCurves(well.curves.map { c ->
            CurveEntity(
                wellId = id, name = c.name, unit = c.unit, sampleCount = c.size,
                topDepth = c.depths.firstOrNull(), baseDepth = c.depths.lastOrNull(),
                depths = DoubleArrayCodec.encode(c.depths), samples = DoubleArrayCodec.encode(c.values),
            )
        })
        dao.insertTops(well.tops.map { TopEntity(wellId = id, name = it.name, depth = it.depth, color = it.color) })
        val keptNumbers = kept.map { it.number }.toSet()
        dao.insertCores(well.cores.filter { it.number !in keptNumbers }.map {
            CoreEntity(
                wellId = id, sourceId = it.sourceId, number = it.number, topDepth = it.top, bedCount = it.bedCount,
                rawJson = it.rawJson?.let { raw -> runCatching { cores.externalize(raw) }.getOrDefault(raw) },
            )
        } + kept.map { it.copy(id = 0, wellId = id) })
    }

    suspend fun curveHeaders(wellId: Long): List<CurveHeader> = dao.curveHeaders(wellId)

    /** Loads a well with only the requested curves (the viewer never needs all of them at once). */
    suspend fun loadWell(wellId: Long, curveNames: List<String>): Well? = withContext(Dispatchers.IO) {
        val w = dao.well(wellId) ?: return@withContext null
        val curves = if (curveNames.isEmpty()) emptyList() else dao.curves(wellId, curveNames).map {
            Curve(it.name, it.unit, DoubleArrayCodec.decode(it.depths), DoubleArrayCodec.decode(it.samples))
        }
        Well(
            sourceId = w.sourceId,
            name = w.name,
            location = WellLocation(w.x, w.y, w.kb, w.latitude, w.longitude),
            curves = curveNames.mapNotNull { n -> curves.firstOrNull { it.name == n } },
            tops = dao.tops(wellId).map { Top(it.name, it.depth, it.color) },
            tracks = TrackJson.decode(w.tracksJson),
        )
    }

    suspend fun clear() { dao.deleteAllWells(); bump() }

    /** Adds a curve computed on the phone (e.g. electrofacies), replacing a curve of the same name. */
    suspend fun saveCurve(wellId: Long, c: Curve) = withContext(Dispatchers.IO) {
        db.withTransaction {
            dao.deleteCurve(wellId, c.name)
            dao.insertCurves(listOf(
                CurveEntity(
                    wellId = wellId, name = c.name, unit = c.unit, sampleCount = c.size,
                    topDepth = c.depths.firstOrNull(), baseDepth = c.depths.lastOrNull(),
                    depths = DoubleArrayCodec.encode(c.depths), samples = DoubleArrayCodec.encode(c.values),
                )
            ))
        }
        bump()
    }

    /** Project-level setting (text, usually JSON), or null when never saved. */
    suspend fun setting(key: String): String? = withContext(Dispatchers.IO) { dao.setting(key) }

    suspend fun putSetting(key: String, value: String) = withContext(Dispatchers.IO) { dao.putSetting(ProjectSettingEntity(key, value)) }
}

/** Minimal JSON for the track layout, without an extra dependency. */
internal object TrackJson {
    fun encode(tracks: List<Track>): String = com.google.gson.Gson().toJson(tracks)
    fun decode(json: String?): List<Track> = if (json.isNullOrBlank()) emptyList()
    else com.google.gson.Gson().fromJson(json, Array<Track>::class.java).toList()
}
