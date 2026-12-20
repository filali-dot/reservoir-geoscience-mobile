package com.reservoirgeoscience.mobile.compute

import com.reservoirgeoscience.mobile.model.Curve
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Reference values come from the ML code of the Windows software
 * (ALG() in RESERVOIR-GEOSCIENCE_ML-phase13_TEST.html) run with Node on the
 * same synthetic data: the port must give the same numbers.
 */
class ElectrofaciesMLTest {
    private val n = 600
    private val p = 3
    private val x = DoubleArray(n * p).also { x ->
        for (i in 0 until n) { val g = i % 4; for (j in 0 until p) x[i * p + j] = (g * (j + 1)) % 3 * 1.7 + sin(i * 0.37 + j * 1.3) * 0.6 + cos(i * 0.011 * (j + 2)) }
    }

    @Test
    fun kmeansMatchesWindows() {
        val o = ElectrofaciesML.kmeans(x, n, p, 4, 42, 10, 300)
        assertEquals(1038.445714574106, o.inertia, 1e-9)
        val first = IntArray(40) { o.lab[it] }
        assertArrayEquals(IntArray(40) { intArrayOf(2, 0, 3, 2)[it % 4] }, first)
        val q = ElectrofaciesML.quality(x, n, p, o.lab, 4, 3000, 42)
        assertEquals(496.55737688423994, q.ch!!, 1e-9)
        assertEquals(1.247043823018983, q.db!!, 1e-9)
        assertEquals(0.29939491755208025, q.silhouette!!, 1e-9)
    }

    @Test
    fun randomForestMatchesWindows() {
        val y = IntArray(n) { if (it % 4 == 3) 2 else it % 4 }
        val f = ElectrofaciesML.trainForest(x, n, p, y, 3, nTrees = 20, seed = 42)
        assertEquals(0.655, f.oobAccuracy!!, 1e-12)
        assertEquals(0.7055555555555556, f.oobBalanced!!, 1e-12)
        assertArrayEquals(doubleArrayOf(0.3493061307801518, 0.5789219940449832, 0.07177187517486497), f.importance, 1e-12)
        val pr = ElectrofaciesML.predict(f, x, n)
        assertArrayEquals(doubleArrayOf(0.5971096773322847, 0.06666666666666668, 0.33622365600104864, 0.0, 1.0, 0.0), pr.copyOf(6), 1e-12)
    }

    @Test
    fun datasetAndClassesOnCurves() {
        val d = DoubleArray(400) { 1000 + it * 0.1 }
        val gr = Curve("GR", "API", d, DoubleArray(400) { if ((it / 50) % 2 == 0) 30.0 + it % 7 else 120.0 + it % 5 })
        val rhob = Curve("RHOB", "g/cm3", d, DoubleArray(400) { if (it == 10) -999.25 else if ((it / 50) % 2 == 0) 2.3 + (it % 3) * 0.01 else 2.6 })
        val rt = Curve("RESD", "ohm.m", d, DoubleArray(400) { if ((it / 50) % 2 == 0) 50.0 else 2.0 })
        val ds = ElectrofaciesML.buildDataset(listOf(gr, rhob, rt))
        assertEquals(400, ds.gridSize)
        // the -999.25 sample is a gap wider than 1.5 steps: not interpolated, as in Windows
        assertTrue(ds.incomplete >= 1)
        assertEquals(ds.gridSize - ds.incomplete, ds.n)
        assertEquals(listOf(false, false, true), ds.log10)
        val c = ElectrofaciesML.unsupervised(ds, 2)
        // classes ordered along PC1: one class per lithology
        assertEquals(2, c.classes.size)
        assertTrue(c.classes.all { it.n in 190..210 })
        assertTrue(c.classes.any { it.med[2] > 40 } && c.classes.any { it.med[2] < 3 })
        val labels = Array<String?>(ds.n) { i -> if (i % 3 == 0) (if (ds.raw[i * 3] < 80) "SAND" else "SHALE") else null }
        val (sup, forest) = ElectrofaciesML.supervised(ds, labels, nTrees = 30)
        assertEquals(listOf("SAND", "SHALE"), sup.classes.map { it.code })
        assertTrue(forest.oobBalanced!! > 0.95)
    }
}
