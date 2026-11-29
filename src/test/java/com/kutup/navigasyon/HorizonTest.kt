package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

class HorizonTest {
    private fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }

    /** Kamera pitch/roll (derece) ile ufuk goruntusu; Gunes ekran merkezinde. up_cam dondurur. */
    private fun render(w: Int, h: Int, fPx: Double, pitchDeg: Double, rollDeg: Double, dipDeg: Double, rng: Random, bumpy: Boolean = false): Pair<IntArray, DoubleArray> {
        val p = Math.toRadians(pitchDeg); val r = Math.toRadians(rollDeg)
        // yukari: pitch yukari ise z bileseni sin(p); roll ile x/y doner
        val up = unit(doubleArrayOf(sin(r) * cos(p) * -1.0, -cos(r) * cos(p), sin(p)))
        val g = IntArray(w * h)
        val cx = (w - 1) / 2.0; val cy = (h - 1) / 2.0
        val sd = sin(Math.toRadians(dipDeg))
        for (y in 0 until h) for (x in 0 until w) {
            val ray = unit(doubleArrayOf((x - cx) / fPx, (y - cy) / fPx, 1.0))
            var s = ray[0] * up[0] + ray[1] * up[1] + ray[2] * up[2] + sd
            if (bumpy) s += 0.012 * sin(x / 90.0) + 0.01 * sin(x / 37.0 + 1)   // tepeler: ufuk duz degil
            val cov = (0.5 + s * fPx).coerceIn(0.0, 1.0)
            var v = 28 + 45 * cov + rng.nextGaussian() * 2.0
            val d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy)
            v += 220.0 * exp(-d2 / (2 * 60.0 * 60.0))
            g[y * w + x] = v.roundToInt().coerceIn(0, 255)
        }
        return g to up
    }

    @Test fun horizonGivesVerticalWithoutAccelerometer() {
        val w = 1600; val h = 1200
        val fov = 70.0; val fPx = (w / 2.0) / tan(Math.toRadians(fov / 2))
        val rng = Random(3)
        val errs = ArrayList<Double>()
        for (t in 0 until 12) {
            val pitch = 5.0 + rng.nextDouble() * 15; val roll = (rng.nextDouble() - 0.5) * 16
            val dip = HorizonGeometry.dipDeg(2.0)
            val (g, upTrue) = render(w, h, fPx, pitch, roll, dip, rng)
            val line = HorizonDetector.detect(g, w, h, (w - 1) / 2.0)
            assertNotNull("ufuk bulunamadi (pitch $pitch roll $roll)", line)
            val up = HorizonGeometry.upFromHorizon(line!!, w, h, fPx)!!
            // gercek ve bulunan "yukari" arasi aci; ufuk duzlemi dip kadar kayik oldugu icin dip'i duzeltip kiyasla
            val ang = Math.toDegrees(acos((up[0] * upTrue[0] + up[1] * upTrue[1] + up[2] * upTrue[2]).coerceIn(-1.0, 1.0)))
            errs.add(abs(ang - dip))
        }
        errs.sort()
        println("UFUK: dikey kestirim hatasi medyan %.3f deg, maks %.3f deg".format(errs[errs.size / 2], errs.last()))
        assertTrue("ufuk dikey hatasi buyuk: ${errs.last()}", errs.last() < 0.06)
    }

    @Test fun bumpyHorizonIsRejected() {
        val w = 1600; val h = 1200; val fPx = (w / 2.0) / tan(Math.toRadians(35.0))
        val (g, _) = render(w, h, fPx, 20.0, 2.0, 0.04, Random(5), bumpy = true)
        assertNull("egri ufuk reddedilmeliydi", HorizonDetector.detect(g, w, h, (w - 1) / 2.0))
    }

    @Test fun sunElevationFromHorizonWithFovError() {
        val w = 1600; val h = 1200
        val fov = 70.0; val fPx = (w / 2.0) / tan(Math.toRadians(fov / 2))
        val rng = Random(11)
        val errs = ArrayList<Double>()
        for (t in 0 until 15) {
            val pitch = 6.0 + rng.nextDouble() * 14; val roll = (rng.nextDouble() - 0.5) * 12
            val dip = HorizonGeometry.dipDeg(3.0)
            val (g, upTrue) = render(w, h, fPx, pitch, roll, dip, rng)
            val line = HorizonDetector.detect(g, w, h, (w - 1) / 2.0) ?: continue
            val up = HorizonGeometry.trueUpFromHorizon(line, w, h, fPx * 1.002, dipDeg = dip)!!   // %0.2 odak hatasi
            val zMeas = Math.toDegrees(acos(up[2].coerceIn(-1.0, 1.0)))
            val zTrue = Math.toDegrees(acos(upTrue[2].coerceIn(-1.0, 1.0)))
            errs.add(abs(zMeas - zTrue))
        }
        errs.sort()
        println("UFUK+GUNES: zenit uzakligi hatasi medyan %.3f deg, maks %.3f deg (n=%d, odak hatasi %%0.2)".format(errs[errs.size / 2], errs.last(), errs.size))
        assertTrue(errs.last() < 0.08)
    }

    @Test fun coneModelRecoversTrueVertical() {
        val w = 1600; val h = 1200; val fPx = (w / 2.0) / tan(Math.toRadians(35.0))
        val rng = Random(21)
        val plane = ArrayList<Double>(); val cone = ArrayList<Double>()
        for (t in 0 until 12) {
            val pitch = 5.0 + rng.nextDouble() * 15; val roll = (rng.nextDouble() - 0.5) * 12
            val dip = HorizonGeometry.dipDeg(30.0)   // yuksek gemi gu vertesi: ~0.16 derece
            val (g, upTrue) = render(w, h, fPx, pitch, roll, dip, rng)
            val line = HorizonDetector.detect(g, w, h, (w - 1) / 2.0) ?: continue
            val c = HorizonGeometry.trueUpFromHorizon(line, w, h, fPx, dipDeg = dip)!!
            val n = HorizonGeometry.upFromHorizon(line, w, h, fPx)!!
            fun zen(u: DoubleArray) = Math.toDegrees(acos(u[2].coerceIn(-1.0, 1.0)))
            cone.add(abs(zen(c) - zen(upTrue)))
            plane.add(abs(zen(n) + dip - zen(upTrue)))
        }
        cone.sort(); plane.sort()
        println("UFUK KONI: zenit hatasi duzlem+cokus medyan %.4f deg, koni medyan %.4f deg (30 m goz yuksekligi)".format(plane[plane.size / 2], cone[cone.size / 2]))
        assertTrue(cone[cone.size / 2] <= plane[plane.size / 2] + 1e-4)
    }
}
