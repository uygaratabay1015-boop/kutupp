package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test

class OpticalCenterTest {
    /** rotateBitmap (Matrix.postRotate + createBitmap) piksel donusumu, indeks kabulu. */
    private fun rotPoint(x: Double, y: Double, w: Int, h: Int, deg: Int): DoubleArray = when (deg) {
        90 -> doubleArrayOf(h - 1 - y, x)
        180 -> doubleArrayOf(w - 1 - x, h - 1 - y)
        270 -> doubleArrayOf(y, w - 1 - x)
        else -> doubleArrayOf(x, y)
    }

    @Test fun offsetFollowsBitmapRotation() {
        val c = OpticalCenter.fromCamera2(floatArrayOf(3000f, 3000f, 2016f + 22f, 1512f - 15f, 0f), 0, 0, 0, 0, 4032, 3024, true)!!
        assertEquals(22.0, c.dxActive, 1e-9); assertEquals(-15.0, c.dyActive, 1e-9)
        for (deg in listOf(0, 90, 180, 270)) {
            val w = 4032; val h = 3024
            // optik merkez sensor goruntusunde (indeks kabulunde merkez + kayma)
            val p = rotPoint((w - 1) / 2.0 + 22.0, (h - 1) / 2.0 - 15.0, w, h, deg)
            val bw = if (deg % 180 == 0) w else h; val bh = if (deg % 180 == 0) h else w
            val exp = doubleArrayOf(p[0] - (bw - 1) / 2.0, p[1] - (bh - 1) / 2.0)
            val got = OpticalCenter.offsetInBitmap(c, deg, bw, bh)
            assertEquals("rot $deg x", exp[0], got[0], 1e-9); assertEquals("rot $deg y", exp[1], got[1], 1e-9)
        }
        // olcekli bitmap (yarim cozunurluk)
        val half = OpticalCenter.offsetInBitmap(c, 0, 2016, 1512)
        assertEquals(11.0, half[0], 1e-9)
    }

    @Test fun preCorrectionOriginAndRejection() {
        // API 28+: on-duzeltme dizisi aktif diziden 8 px buyuk -> merkez 8 px kayar
        val c = OpticalCenter.fromCamera2(floatArrayOf(3000f, 3000f, 2024f, 1520f, 0f), 0, 0, 8, 8, 4032, 3024, true)!!
        assertEquals(0.0, c.dxActive, 1e-9); assertEquals(0.0, c.dyActive, 1e-9)
        assertNull(OpticalCenter.fromCamera2(floatArrayOf(3000f, 3000f, 2600f, 1512f, 0f), 0, 0, 0, 0, 4032, 3024, true))
        assertNull(OpticalCenter.fromCamera2(floatArrayOf(0f, 0f, 0f, 0f, 0f), 0, 0, 0, 0, 4032, 3024, true))
    }
}
