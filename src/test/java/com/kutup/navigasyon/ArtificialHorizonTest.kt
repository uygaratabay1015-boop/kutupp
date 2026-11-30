package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

class ArtificialHorizonTest {
    private fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }
    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** Dikey (portre) kare; kamera pitch p, roll r; Gunes yukseklik A, kamera eksenine gore yan aci yaw. */
    private class Scene(val vs: DoubleArray, val vr: DoubleArray, val upCam: DoubleArray)

    private fun scene(pDeg: Double, rDeg: Double, altDeg: Double, yawDeg: Double): Scene {
        val p = Math.toRadians(pDeg); val r = Math.toRadians(rDeg)
        val b = doubleArrayOf(0.0, cos(p), sin(p))
        val x0 = doubleArrayOf(1.0, 0.0, 0.0); val y0 = doubleArrayOf(0.0, sin(p), -cos(p))
        val x = DoubleArray(3) { cos(r) * x0[it] + sin(r) * y0[it] }
        val y = DoubleArray(3) { -sin(r) * x0[it] + cos(r) * y0[it] }
        val a = Math.toRadians(altDeg); val yw = Math.toRadians(yawDeg)
        val s = doubleArrayOf(cos(a) * sin(yw), cos(a) * cos(yw), sin(a))
        val rf = doubleArrayOf(s[0], s[1], -s[2])
        val up = doubleArrayOf(0.0, 0.0, 1.0)
        fun cam(v: DoubleArray) = doubleArrayOf(dot(x, v), dot(y, v), dot(b, v))
        return Scene(cam(s), cam(rf), cam(up))
    }

    private fun render(w: Int, h: Int, f: Double, k1: Double, sc: Scene, rng: Random, ghost: Boolean): IntArray {
        val img = DoubleArray(w * h) { 25.0 + rng.nextGaussian() * 2.0 }
        fun disk(px: DoubleArray, radius: Double, peak: Double, glow: Double) {
            val r0 = (radius * 6).toInt() + 3
            for (yy in max(0, (px[1] - r0).toInt())..min(h - 1, (px[1] + r0).toInt()))
                for (xx in max(0, (px[0] - r0).toInt())..min(w - 1, (px[0] + r0).toInt())) {
                    val d = hypot(xx - px[0], yy - px[1])
                    // alt-piksel kenar + yumusak hale
                    val core = (radius + 0.5 - d).coerceIn(0.0, 1.0)
                    img[yy * w + xx] += peak * core + glow * exp(-d * d / (2 * (radius * 2.5).pow(2)))
                }
        }
        val ps = ArtificialHorizon.pixel(sc.vs, w, h, f, k1 = k1)!!
        val pr = ArtificialHorizon.pixel(sc.vr, w, h, f, k1 = k1)!!
        val rad = f * tan(Math.toRadians(0.267))
        disk(ps, rad, 4000.0, 300.0)      // Gunes: asiri doymus
        disk(pr, rad, 140.0, 20.0)        // su yansimasi (~%3)
        if (ghost) {                       // lens parlamasi: merkeze gore simetrik
            val gx = (w - 1) - ps[0]; val gy = (h - 1) - ps[1]
            disk(doubleArrayOf(gx, gy), rad * 1.5, 170.0, 10.0)
        }
        return IntArray(w * h) { img[it].roundToInt().coerceIn(0, 255) }
    }

    @Test fun pairGivesAltitudeWithoutAccelerometer() {
        val w = 1500; val h = 2000
        val f = (h / 2.0) / tan(Math.toRadians(35.0))
        val k1 = -0.02
        val rng = Random(5)
        val errs = ArrayList<Double>(); val errsFov = ArrayList<Double>(); var found = 0; var tried = 0
        for (t in 0 until 30) {
            val alt = 8.0 + rng.nextDouble() * 22.0
            val pitch = (rng.nextDouble() - 0.5) * 8.0; val roll = (rng.nextDouble() - 0.5) * 10.0
            val yaw = 8.0 + rng.nextDouble() * 6.0     // Gunes yana kaydirilmis (ghost ayrilsin)
            val sc = scene(pitch, roll, alt, if (rng.nextBoolean()) yaw else -yaw)
            val img = render(w, h, f, k1, sc, rng, ghost = true)
            // 1.5 derece sapmali sensor
            val bias = unit(doubleArrayOf(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian())).map { it * Math.toRadians(1.5) }
            val upS = unit(DoubleArray(3) { sc.upCam[it] + bias[it] })
            tried++
            val pair = ArtificialHorizon.detectPair(img, w, h, f, 0.0, 0.0, k1, upS) ?: continue
            found++
            val vs = ArtificialHorizon.ray(pair.sunX, pair.sunY, w, h, f, k1 = k1)
            val vr = ArtificialHorizon.ray(pair.reflX, pair.reflY, w, h, f, k1 = k1)
            val zTrue = 90.0 - alt
            errs.add(abs(ArtificialHorizon.apparentZenithDeg(vs, vr) - zTrue))
            val vs2 = ArtificialHorizon.ray(pair.sunX, pair.sunY, w, h, f * 1.001, k1 = k1)
            val vr2 = ArtificialHorizon.ray(pair.reflX, pair.reflY, w, h, f * 1.001, k1 = k1)
            errsFov.add(abs(ArtificialHorizon.apparentZenithDeg(vs2, vr2) - zTrue))
            // yukari yonu de dogru olmali
            assertTrue(ArtificialHorizon.angleDeg(ArtificialHorizon.upFromPair(vs, vr), sc.upCam) < 0.05)
        }
        errs.sort(); errsFov.sort()
        println("YAPAY UFUK: %d/%d bulundu (ghost + 1.5 derece sensor sapmasi), zenit hatasi medyan %.4f maks %.4f deg | %%0.1 odak hatasiyla medyan %.4f maks %.4f deg".format(
            found, tried, errs[errs.size / 2], errs.last(), errsFov[errsFov.size / 2], errsFov.last()))
        assertTrue(found >= tried * 0.9)
        assertTrue(errs.last() < 0.02)
    }

    @Test fun ghostIsNotTakenAsReflectionWhenSensorPointsRightWay() {
        // Gunes tam dusey hatta (yaw 0) ve kamera duz: ghost tam yansima yerinde -> yansima yine dogru secilmeli ya da reddedilmeli
        val w = 1500; val h = 2000; val f = (h / 2.0) / tan(Math.toRadians(35.0))
        val sc = scene(3.0, 0.0, 20.0, 9.0)
        val img = render(w, h, f, 0.0, sc, Random(1), ghost = true)
        val p = ArtificialHorizon.detectPair(img, w, h, f, 0.0, 0.0, 0.0, sc.upCam)!!
        val vr = ArtificialHorizon.ray(p.reflX, p.reflY, w, h, f)
        assertTrue(ArtificialHorizon.angleDeg(vr, sc.vr) < 0.05)
    }
}
