package com.reservoirgeoscience.mobile.compute

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Reference values come from the Windows ML module (ALG(), estimateDens,
 * buildClasses, bayesFit/bayesPost/mkFolds of RESERVOIR-GEOSCIENCE_ML
 * phase 13) run with Node on the same synthetic data.
 */
class EasyTraceTest {
    private val n = 600
    private val p = 3
    private val x = DoubleArray(n * p).also { x ->
        for (i in 0 until n) { val g = i % 4; for (j in 0 until p) x[i * p + j] = (g * (j + 1)) % 3 * 1.7 + sin(i * 0.37 + j * 1.3) * 0.6 + cos(i * 0.011 * (j + 2)) }
    }
    private val ds = ElectrofaciesML.Dataset(
        listOf("a", "b", "c"), listOf(false, false, false), 0.1, DoubleArray(n) { 1000 + it * 0.1 }, x.copyOf(), x.copyOf(),
        List(p) { ElectrofaciesML.NormParam(0.0, 1.0) }, n, 0, emptyList(),
    )

    @Test
    fun gmmFcmWardMatchWindows() {
        val g1 = Clustering.gmm(x, n, p, 4, false, 42, 3, 300)!!
        assertEquals(-2739.7488323644507, g1.ll, 1e-7)
        assertEquals(5652.214765419737, g1.bic, 1e-7)
        assertArrayEquals(intArrayOf(3, 3, 2, 3, 3, 3, 2, 0, 0, 3, 2, 0, 0, 3, 2, 0, 0, 3, 2, 3), g1.lab.copyOf(20))
        assertEquals(0.719822842309604, g1.conf[0], 1e-9)
        val g2 = Clustering.gmm(x, n, p, 3, true, 42, 3, 300)!!
        assertEquals(-2765.785417650506, g2.ll, 1e-7)
        assertArrayEquals(intArrayOf(1, 2, 1, 1, 1, 2, 1, 0, 0, 2, 1, 0, 0, 2, 1, 0, 0, 2, 1, 1), g2.lab.copyOf(20))
        val f = Clustering.fcm(x, n, p, 4, 2.0, 42, 5, 300)
        assertEquals(603.8542425691984, f.obj, 1e-8)
        assertEquals(0.509658372071478, f.pc, 1e-12)
        val m = Clustering.ward(x, n, p)
        assertEquals(Triple(563, 580, 0.0001229873044452723), m[0])
        assertEquals(1815.0247763493435, m[n - 2].third, 1e-8)
        assertArrayEquals(intArrayOf(0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0, 0, 1, 2, 0), Clustering.cutTree(m, n, 4).copyOf(20))
        val ws = Clustering.wardLabels(x, n, p, 4, 200, 42)
        assertArrayEquals(intArrayOf(1, 0, 2, 1, 1, 0, 2, 1, 1, 0, 2, 1, 1, 0, 2, 1, 1, 0, 2, 1, 1, 0, 2, 1, 1, 0, 2, 1, 1, 0), ws.lab.copyOf(30))
        assertEquals(0.2749028986780781, ElectrofaciesML.quality(x, n, p, ws.lab, 4, 3000, 42).silhouette!!, 1e-12)
    }

    @Test
    fun gradientBoostingMatchesWindows() {
        val y = IntArray(n) { if (it % 4 == 3) 2 else it % 4 }
        val b = Supervised.trainBoost(x, n, p, y, 3, Supervised.Params(algo = Supervised.Algo.GB, rounds = 20, gbDepth = 3, minLeaf = 5, lr = 0.1))
        assertArrayEquals(doubleArrayOf(0.4588744588744589, 0.42424242424242425, 0.11688311688311688), b.importance, 1e-12)
        val pr = Supervised.predictBoost(b, x, n)
        assertArrayEquals(doubleArrayOf(0.6561039823087268, 0.03083009845645038, 0.3130659192348227, 0.01525343549300296, 0.9511407354910401, 0.03360582901595689), pr.copyOf(6), 1e-12)
    }

    @Test
    fun densityModesAndBayesMatchWindows() {
        val h = DensityModes.hSuggest(600, 3, DensityModes.Kernel.EPAN)
        assertEquals(0.5825969697741467, h, 1e-15)
        val e = DensityModes.estimate(ds, h, h, DensityModes.Kernel.EPAN, 2000, 42)
        assertEquals(44, e.modes.size)
        assertEquals(15, e.dropped)
        assertEquals(0.031069954857230186, e.mx.toDouble(), 1e-12)
        assertEquals(37, e.modes[2].mem.size)
        assertEquals(0.8198262587785599, e.modes[2].pk, 1e-12)
        assertEquals(-1.5052761932447296, e.modes[2].pos, 1e-9)
        val sel = DensityModes.preselect(e, 1.0, 0.25)
        assertEquals(36, sel.size)
        val chosen = e.modes.filter { it.id in sel }
        val r = DensityModes.buildClasses(ds, e, chosen, 0.5, chosen.map { null })
        assertEquals(457, r.typical!!.count { it })
        assertArrayEquals(intArrayOf(11, 16, 26, 36, 28, 12, 15, 13, 28, 28, 16, 18, 18, 26, 17, 9, 6, 11, 19, 13, 12, 17, 16, 12, 11, 27, 16, 11, 14, 17, 26, 12, 11, 12, 12, 8), r.classes.map { it.n }.toIntArray())
        assertArrayEquals(intArrayOf(12, 29, 30, 14, 14, 35, 34, 13, 13, 29, 30, 12, 12, 29, 23, 12, 12, 29, 30, 14), r.labels.copyOf(20))
        val z = DensityModes.zp(ds).z
        val rows = (0 until n).filter { r.typical!![it] }
        val k = chosen.size
        for ((meth, sum, trace) in listOf(
            Triple(BayesDiscriminant.Method.LINEAR, 551.4498722839894, 442.0),
            Triple(BayesDiscriminant.Method.QUAD, 572.4148318858903, 426.0),
            Triple(BayesDiscriminant.Method.NONPAR, 335.5002218910426, 447.0),
        )) {
            val o = BayesDiscriminant.Options(meth, false, 0.4, 1500, 42)
            val a = BayesDiscriminant.assign(r, o)
            assertEquals(meth.name, sum, a.confidence!!.sum(), 1e-8)
            val v = BayesDiscriminant.validate(z, r.labels, rows, p, k, o, 10)
            var t = 0.0; for (c in 0 until k) t += v.cv!![c * k + c]
            assertEquals(meth.name, trace, t, 0.0)
        }
    }
}
