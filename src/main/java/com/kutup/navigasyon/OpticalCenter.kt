package com.kutup.navigasyon

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max

/**
 * Kameranin gercek optik merkezi (ana nokta). Telefon lensleri goruntu merkezinden onlarca piksel kayik olabilir;
 * goruntu merkezini optik eksen saymak, kamera cercevesinde sabit ~0.1-0.7 derecelik hata (10-70 km) demektir.
 * Camera2 LENS_INTRINSIC_CALIBRATION bildirirse bu kayma dogrudan duzeltilir.
 */
object OpticalCenter {
    class Intrinsics(
        /** Aktif dizi merkezinden optik merkeze kayma (aktif dizi pikseli, sensor yonunde). */
        val dxActive: Double, val dyActive: Double,
        val activeW: Int, val activeH: Int,
        /** Aktif dizinin uzun kenarina gore yatay gorus acisi (derece), fx'ten. */
        val longSideFovDeg: Double
    )

    /**
     * @param intr [fx, fy, cx, cy, s]
     * @param preCorrection API 28+: icsel degerler on-duzeltme dizisinin sol-ust kosesine goredir; daha eskide aktif diziye.
     */
    fun fromCamera2(
        intr: FloatArray?, preLeft: Int, preTop: Int,
        activeLeft: Int, activeTop: Int, activeW: Int, activeH: Int, preCorrection: Boolean
    ): Intrinsics? {
        if (intr == null || intr.size < 4 || activeW <= 0 || activeH <= 0) return null
        val fx = intr[0].toDouble(); val fy = intr[1].toDouble()
        if (fx <= 0.0 || fy <= 0.0 || abs(fx / fy - 1.0) > 0.05) return null
        val ox = if (preCorrection) (activeLeft - preLeft).toDouble() else 0.0
        val oy = if (preCorrection) (activeTop - preTop).toDouble() else 0.0
        val dx = intr[2] - (ox + activeW / 2.0)
        val dy = intr[3] - (oy + activeH / 2.0)
        // makul degil (>3 derece) ise guvenme
        if (abs(dx) > 0.05 * fx || abs(dy) > 0.05 * fy) return null
        val fov = Math.toDegrees(2.0 * atan(max(activeW, activeH) / 2.0 / fx))
        if (fov !in 20.0..130.0) return null
        return Intrinsics(dx, dy, activeW, activeH, fov)
    }

    /**
     * Sensor yonundeki kaymayi, saat yonunde [rotationDeg] dondurulmus ve olceklenmis bitmap pikseline cevirir.
     * (rotateBitmap: Matrix.postRotate; 90 derecede (x,y) -> (H-1-y, x), yani kayma (dx,dy) -> (-dy, dx).)
     */
    fun offsetInBitmap(c: Intrinsics, rotationDeg: Int, bmpW: Int, bmpH: Int): DoubleArray {
        val s = max(bmpW, bmpH).toDouble() / max(c.activeW, c.activeH)
        val x = c.dxActive * s; val y = c.dyActive * s
        return when (((rotationDeg % 360) + 360) % 360) {
            90 -> doubleArrayOf(-y, x)
            180 -> doubleArrayOf(-x, -y)
            270 -> doubleArrayOf(y, -x)
            else -> doubleArrayOf(x, y)
        }
    }

    /** Yildiz koordinatlarini, cozucunun (goruntu merkezi = optik eksen) kabulune uyacak sekilde kaydirir. */
    fun shiftStars(stars: List<Star>, off: DoubleArray?): List<Star> =
        if (off == null || (off[0] == 0.0 && off[1] == 0.0)) stars
        else stars.map { Star((it.x - off[0]).toFloat(), (it.y - off[1]).toFloat(), it.brightness) }
}
