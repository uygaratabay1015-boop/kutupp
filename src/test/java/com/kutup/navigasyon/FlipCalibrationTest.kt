package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class FlipCalibrationTest {
    private fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }

    @Test fun flipRemovesCameraAxisBiasDespiteTiltedTable() {
        val g = 9.80665
        val bias = doubleArrayOf(0.06, -0.04, 0.12)        // ~0.7 derece z sapmasi
        val t = Math.toRadians(2.0)                          // masa 2 derece egik
        val trueUp = doubleArrayOf(sin(t), 0.0, cos(t))      // ekran yukari: cihaz z ~ yukari
        val faceUp = DoubleArray(3) { g * trueUp[it] + bias[it] }
        // ters cevir (cihazin y ekseni etrafinda 180 derece): x -> -x, z -> -z
        val faceDown = doubleArrayOf(-g * trueUp[0] + bias[0], g * trueUp[1] + bias[1], -g * trueUp[2] + bias[2])
        // dik (alt kenar asagi), kitaba 15 derece yaslanmis; bas asagi ayni aciyla
        val l = Math.toRadians(15.0)
        val stand = doubleArrayOf(bias[0], g * cos(l) + bias[1], g * sin(l) + bias[2])
        val standInv = doubleArrayOf(bias[0], -g * cos(l) + bias[1], g * sin(l) + bias[2])
        val r = FlipCalibration.compute(mapOf(2 to (faceUp to faceDown), 1 to (stand to standInv)))!!
        assertEquals(0.12, r.bias[2], 1e-9); assertEquals(-0.04, r.bias[1], 1e-9)
        // Gunes olcumu: kamera Gunes'e (yukseklik 30) bakiyor; kamera z = -cihaz z
        val alt = Math.toRadians(30.0)
        val upCam = doubleArrayOf(0.0, -cos(alt), sin(alt))
        // cihaz cercevesinde yukari: x_c = x_d, y_c = -y_d, z_c = -z_d (arka kamera, portre)
        val upDev = doubleArrayOf(upCam[0], -upCam[1], -upCam[2])
        val measDev = unit(DoubleArray(3) { g * upDev[it] + bias[it] })
        val measCam = doubleArrayOf(measDev[0], -measDev[1], -measDev[2])
        val c = TiltCalibration(); c.addExternal(0, r.deltaCam(0), 3, 0.3)
        val fixed = c.correct(0, measCam)
        fun zen(u: DoubleArray) = Math.toDegrees(acos(u[2].coerceIn(-1.0, 1.0)))
        val before = abs(zen(measCam) - zen(upCam)); val after = abs(zen(fixed) - zen(upCam))
        println("MASA KALIBRASYONU: Gunes zenit hatasi once %.3f deg, sonra %.4f deg".format(before, after))
        assertTrue(after < 0.01 && before > 0.3)
    }

    @Test fun rejectsWrongOrientation() {
        assertNull(FlipCalibration.compute(mapOf(2 to (doubleArrayOf(0.0, 9.8, 0.0) to doubleArrayOf(0.0, 0.0, -9.8)))))
    }
}
