package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class FixCombinerTest {
    @Test fun combiningIndependentFixesReducesError() {
        val lat = 41.0; val lon = 29.0
        val single = ArrayList<Double>(); val comb = ArrayList<Double>()
        for (seed in 1L..200L) {
            val rng = Random(seed)
            fun noisy(errKm: Double, kind: String, t: Long): FixRecord {
                val s = errKm / 1.51
                val dn = rng.nextGaussian() * s; val de = rng.nextGaussian() * s
                return FixRecord(t, lat + Math.toDegrees(dn / 6371.0), lon + Math.toDegrees(de / (6371.0 * Math.cos(Math.toRadians(lat)))), errKm, kind)
            }
            val recs = listOf(noisy(4.0, "gece", 1000L), noisy(4.0, "gece", 2000L), noisy(7.0, "gunes", 3000L))
            single.add(ZenithFix.greatCircleKm(lat, lon, recs[0].latDeg, recs[0].lonDeg))
            val c = FixCombiner.combine(recs, 4000L)!!
            comb.add(ZenithFix.greatCircleKm(lat, lon, c.latDeg, c.lonDeg))
        }
        single.sort(); comb.sort()
        println("BIRLESIK: tek gece medyan %.2f km -> 2 gece + 1 gunduz birlesik medyan %.2f km".format(single[100], comb[100]))
        assertTrue(comb[100] < single[100] * 0.8)
    }

    @Test fun outlierIsExcluded() {
        val recs = listOf(FixRecord(1, 41.0, 29.0, 3.0, "gece"), FixRecord(2, 41.01, 29.0, 3.0, "gece"), FixRecord(3, 43.0, 29.0, 5.0, "gunes"))
        val c = FixCombiner.combine(recs, 10)!!
        assertEquals(2, c.count)
        assertEquals(41.005, c.latDeg, 0.01)
    }
}
