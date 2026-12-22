package com.kutup.navigasyon

import kotlin.math.abs

/**
 * MASA (ters cevirme) kalibrasyonu, ivmeolcer sapmasi icin: her eksen once +g, sonra AYNI destekte -g yonunde olculur.
 *   okuma(+) = g cos(t) + b,  okuma(-) = -g cos(t) + b   ->   b = (okuma(+) + okuma(-)) / 2
 * Yuzeyin/destegin egimi (t) iki olcumde birbirini goturur (su terazisini ters cevirme yontemi). Bilinen konum gerekmez.
 *  - z: ekran yukari / ekran asagi (masada)
 *  - y: dik (alt kenar asagida) / bas asagi (ust kenar asagida), bir kitaba ayni acıyla yaslanarak
 *  - x: yatay iki kenar uzerinde (istege bagli; yatay kullanimda onemli)
 * Gunes olcumunde kamera Gunes'e baktigi icin z ve y sapmasi zenit uzakligini dogrudan bozar.
 * Kamera modulu ile sensor arasindaki hizasizligi OLCMEZ (onu gece seri cekim / gok kalibrasyonu giderir).
 */
object FlipCalibration {
    class Result(val deltaDevice: DoubleArray, val bias: DoubleArray) {
        /** TiltCalibration kuralinda (up_dogru = birim(up_olculen - delta)) kamera cercevesi sapmasi, ekran donusune gore. */
        fun deltaCam(displayRotationDeg: Int): DoubleArray = TiltEstimator.upInCamera(deltaDevice, displayRotationDeg)
    }

    /** Bir eksen icin (+g ve -g okumalari): sapma (m/s^2) ya da tutarsizsa null. */
    fun axisBias(plus: DoubleArray, minus: DoubleArray, axis: Int): Double? {
        if (plus[axis] < 8.0 || minus[axis] > -8.0) return null      // yonler yanlis
        val b = (plus[axis] + minus[axis]) / 2.0
        val g = (plus[axis] - minus[axis]) / 2.0
        if (abs(b) > 1.0 || g !in 8.5..10.6) return null               // >~6 derece ya da hareket
        return b
    }

    /** @param pairs eksen -> (+g okumasi, -g okumasi); verilmeyen eksenin sapmasi 0 kabul edilir. */
    fun compute(pairs: Map<Int, Pair<DoubleArray, DoubleArray>>): Result? {
        val b = DoubleArray(3)
        for ((axis, p) in pairs) b[axis] = axisBias(p.first, p.second, axis) ?: return null
        if (!pairs.containsKey(2)) return null
        val g = 9.80665
        return Result(DoubleArray(3) { b[it] / g }, b)
    }

    /** Telefon kipirdamadi mi: eksen basina standart sapma (m/s^2). */
    fun isStill(std: DoubleArray): Boolean = std.all { it < 0.08 }
}
