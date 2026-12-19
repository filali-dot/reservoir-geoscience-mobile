package com.reservoirgeoscience.mobile.model

/**
 * A well-log curve. Each curve keeps its own depth array, as in the Windows
 * "Export all wells" JSON. Missing values are stored as [Double.NaN].
 */
class Curve(
    val name: String,
    val unit: String,
    val depths: DoubleArray,
    val values: DoubleArray,
) {
    init {
        require(depths.size == values.size) {
            "Curve $name: ${depths.size} depths but ${values.size} values"
        }
    }

    val size: Int get() = depths.size

    /** Minimum and maximum of the non-missing values, or null if the curve is empty. */
    fun valueRange(): ClosedFloatingPointRange<Double>? {
        var lo = Double.POSITIVE_INFINITY
        var hi = Double.NEGATIVE_INFINITY
        for (v in values) if (!v.isNaN()) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        return if (lo <= hi) lo..hi else null
    }

    /** Depth range covered by the curve, or null if the curve is empty. */
    fun depthRange(): ClosedFloatingPointRange<Double>? =
        if (depths.isEmpty()) null else depths.first()..depths.last()

    /**
     * Value at the sample nearest to [depth], as the Windows software does
     * (function xpNear): NaN when no sample lies within [tolerance] metres.
     * Depths must be sorted in increasing order.
     */
    fun valueNear(depth: Double, tolerance: Double = 0.5): Double {
        if (depths.isEmpty()) return Double.NaN
        var lo = 0
        var hi = depths.size - 1
        while (hi - lo > 1) {
            val m = (lo + hi) ushr 1
            if (depths[m] <= depth) lo = m else hi = m
        }
        val i = if (kotlin.math.abs(depths[lo] - depth) <= kotlin.math.abs(depths[hi] - depth)) lo else hi
        return if (kotlin.math.abs(depths[i] - depth) <= tolerance) values[i] else Double.NaN
    }
}

/** A formation top or marker. */
data class Top(val name: String, val depth: Double, val color: String? = null)

/** Well head location. X/Y are projected coordinates (see the project CRS). */
data class WellLocation(
    val x: Double? = null,
    val y: Double? = null,
    val kb: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

/** One curve drawn in a track, with its display scale. */
data class TrackCurve(
    val name: String,
    val min: Double?,
    val max: Double?,
    val logarithmic: Boolean,
    val color: String?,
)

/**
 * A log track as laid out in the Windows software (wtracks).
 * [type] is "cv" for curve tracks; "lith", "fac" and "cdm" are core-description tracks.
 */
data class Track(
    val id: String,
    val type: String,
    val title: String,
    val width: Int?,
    val hidden: Boolean,
    val curves: List<TrackCurve>,
)

/** Summary of a described core. The full bed description is kept as raw JSON. */
data class CoreSummary(
    val sourceId: String?,
    val number: String,
    val top: Double?,
    val bedCount: Int,
    val rawJson: String?,
)

data class Well(
    val sourceId: String?,
    val name: String,
    val location: WellLocation = WellLocation(),
    val curves: List<Curve> = emptyList(),
    val tops: List<Top> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val cores: List<CoreSummary> = emptyList(),
) {
    fun curve(name: String): Curve? = curves.firstOrNull { it.name.equals(name, ignoreCase = true) }
}
