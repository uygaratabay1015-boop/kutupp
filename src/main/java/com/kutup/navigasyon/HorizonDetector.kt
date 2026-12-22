package com.kutup.navigasyon

import kotlin.math.*

/** Goruntude bulunan ufuk dogrusu: y = a*x + b (piksel), kalite olcutleri ile. */
data class HorizonLine(val a: Double, val b: Double, val rmsPx: Double, val inliers: Int, val candidates: Int, val spanFrac: Double)

/**
 * Deniz/duz arazi ufkunu bulur (sekstant mantigi: gercek dikey referans, ivmeolcer gerekmez).
 * Gunes etrafindaki sutunlar (hale) disarida birakilir. Ufuk dogru degilse (dag, bina) null doner.
 */
object HorizonDetector {
    fun detect(gray: IntArray, w: Int, h: Int, sunX: Double? = null): HorizonLine? {
        if (w < 200 || h < 200) return null
        // gama kaldirma: kisa pozda gokyuzu/deniz koyu kalir, sqrt ile kontrast artar
        val lut = IntArray(256) { (sqrt(it / 255.0) * 255.0 * 4.0).roundToInt() }
        val step = max(8, w / 72)
        val half = 3
        val s = max(5, h / 150)
        val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
        var cand = 0
        var x = step
        while (x < w - step) {
            cand++
            if (sunX != null && abs(x - sunX) < 0.12 * w) { x += step; continue }
            val prof = DoubleArray(h)
            for (y in 0 until h) { var sum = 0; for (dx in -half..half) sum += lut[gray[y * w + (x + dx).coerceIn(0, w - 1)]]; prof[y] = sum / (2.0 * half + 1) }
            val cs = DoubleArray(h + 1); for (y in 0 until h) cs[y + 1] = cs[y] + prof[y]
            fun mean(a: Int, b: Int) = (cs[b] - cs[a]) / (b - a)
            var bestY = -1; var bestG = 0.0
            val gArr = DoubleArray(h)
            for (y in (h * 0.05).toInt() + s until (h * 0.95).toInt() - s) {
                val g = abs(mean(y, y + s) - mean(y - s, y)); gArr[y] = g
                if (g > bestG) { bestG = g; bestY = y }
            }
            if (bestY < 0 || bestG < 10.0) { x += step; continue }
            var sw = 0.0; var sy = 0.0
            for (y in max(0, bestY - s)..min(h - 1, bestY + s)) { sw += gArr[y]; sy += gArr[y] * y }
            xs.add(x.toDouble()); ys.add(if (sw > 0) sy / sw - 0.5 else bestY.toDouble())
            x += step
        }
        val n = xs.size
        if (n < 10 || n < cand * 0.4) return null
        val rnd = java.util.Random(7)
        var bestIn: List<Int> = emptyList()
        repeat(250) {
            val i = rnd.nextInt(n); val j = rnd.nextInt(n)
            if (abs(xs[i] - xs[j]) < w * 0.2) return@repeat
            val a = (ys[j] - ys[i]) / (xs[j] - xs[i]); val b = ys[i] - a * xs[i]
            if (abs(a) > 1.0) return@repeat
            val inl = (0 until n).filter { abs(ys[it] - (a * xs[it] + b)) < 2.5 }
            if (inl.size > bestIn.size) bestIn = inl
        }
        if (bestIn.size < max(8, (cand * 0.4).toInt())) return null
        var inl = bestIn
        var a = 0.0; var b = 0.0
        repeat(3) {
            val m = inl.size
            val mx = inl.sumOf { xs[it] } / m; val my = inl.sumOf { ys[it] } / m
            var sxx = 0.0; var sxy = 0.0
            for (i in inl) { sxx += (xs[i] - mx) * (xs[i] - mx); sxy += (xs[i] - mx) * (ys[i] - my) }
            if (sxx < 1e-9) return null
            a = sxy / sxx; b = my - a * mx
            inl = (0 until n).filter { abs(ys[it] - (a * xs[it] + b)) < 2.0 }
            if (inl.size < 8) return null
        }
        val rms = sqrt(inl.sumOf { (ys[it] - (a * xs[it] + b)).pow(2) } / inl.size)
        val span = (inl.maxOf { xs[it] } - inl.minOf { xs[it] }) / w
        if (span < 0.45 || rms > 1.2) return null
        return HorizonLine(a, b, rms, inl.size, cand, span)
    }
}

/** Ufuk dogrusundan kamera cercevesinde "yukari" (ufuk duzleminin normali) ve ufuk cokusu. */
object HorizonGeometry {
    /** Kamera cercevesi: x sag, y asagi, z ileri. fPx: odak uzakligi (piksel). */
    fun upFromHorizon(line: HorizonLine, w: Int, h: Int, fPx: Double, ppx: Double = 0.0, ppy: Double = 0.0): DoubleArray? {
        val cx = (w - 1) / 2.0 + ppx; val cy = (h - 1) / 2.0 + ppy
        fun ray(x: Double): DoubleArray { val y = line.a * x + line.b; return doubleArrayOf((x - cx) / fPx, (y - cy) / fPx, 1.0) }
        val r1 = ray(w * 0.1); val r2 = ray(w * 0.9)
        val n = doubleArrayOf(r1[1] * r2[2] - r1[2] * r2[1], r1[2] * r2[0] - r1[0] * r2[2], r1[0] * r2[1] - r1[1] * r2[0])
        val len = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])
        if (len < 1e-9) return null
        val u = doubleArrayOf(n[0] / len, n[1] / len, n[2] / len)
        return if (u[1] > 0) doubleArrayOf(-u[0], -u[1], -u[2]) else u
    }

    /**
     * Tam koni modeli: gorunen ufuk, gercek yataydan [dipDeg] asagida (yukari vektorle 90+dip aci yapan koni).
     * Ufuk dogrusunun iki ucundaki isinlarin ikisi de up.r = -sin(dip) sartini saglar; buradan GERCEK yukari yon bulunur
     * (duzlem + sonradan cokus eklemenin aksine azimut boyunca dogru).
     */
    fun trueUpFromHorizon(line: HorizonLine, w: Int, h: Int, fPx: Double, ppx: Double = 0.0, ppy: Double = 0.0, dipDeg: Double): DoubleArray? {
        val n = upFromHorizon(line, w, h, fPx, ppx, ppy) ?: return null
        val cx = (w - 1) / 2.0 + ppx; val cy = (h - 1) / 2.0 + ppy
        fun unitRay(x: Double): DoubleArray {
            val y = line.a * x + line.b
            val v = doubleArrayOf((x - cx) / fPx, (y - cy) / fPx, 1.0)
            val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); return doubleArrayOf(v[0] / l, v[1] / l, v[2] / l)
        }
        val r1 = unitRay(w * 0.1); val r2 = unitRay(w * 0.9)
        val q0 = doubleArrayOf(r1[0] + r2[0], r1[1] + r2[1], r1[2] + r2[2])
        val ql = sqrt(q0[0] * q0[0] + q0[1] * q0[1] + q0[2] * q0[2])
        val q = doubleArrayOf(q0[0] / ql, q0[1] / ql, q0[2] / ql)
        val cq = q[0] * r1[0] + q[1] * r1[1] + q[2] * r1[2]
        val sp = (-sin(Math.toRadians(dipDeg)) / cq).coerceIn(-0.2, 0.2)
        val cp = sqrt(1.0 - sp * sp)
        return doubleArrayOf(cp * n[0] + sp * q[0], cp * n[1] + sp * q[1], cp * n[2] + sp * q[2])
    }

    /** Ufuk cokusu (derece): ~1.76 dakika * sqrt(goz yuksekligi m). */
    fun dipDeg(eyeHeightM: Double): Double = 1.76 / 60.0 * sqrt(max(0.0, eyeHeightM))
}
