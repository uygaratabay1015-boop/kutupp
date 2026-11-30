package com.kutup.navigasyon

import kotlin.math.*

/** Gunes + su yuzeyindeki yansimasi (piksel, indeks kabulu). */
data class SunPair(val sunX: Double, val sunY: Double, val reflX: Double, val reflY: Double, val sunArea: Int, val reflPeak: Int)

/**
 * YAPAY UFUK (karadaki gezginlerin su/yag kabi): sivi yuzeyi tam yataydir, yansiyan Gunes isini gercek Gunes yonunun
 * yatay duzleme gore aynasidir. Ayni karede Gunes (v_s) ve yansimasi (v_r) gorulurse:
 *   yukari = birim(v_s - v_r),   gorunen yukseklik = (v_s ile v_r arasi aci) / 2
 * Ivmeolcer ve kamera-sensor hizasi gerekmez; telefonun titremesi de onemsizdir (ikisi ayni pozlamada).
 * Kalan hata: merkez bulma, odak/distorsiyon (aci olcegi), su yuzeyinin dalgalanmasi.
 */
object ArtificialHorizon {

    /** Piksel -> kamera isini (cozucunun camVec'i ile ayni distorsiyon modeli: a *= 1 + k1 r^2). */
    fun ray(x: Double, y: Double, w: Int, h: Int, fPx: Double, ppx: Double = 0.0, ppy: Double = 0.0, k1: Double = 0.0): DoubleArray {
        val cx = (w - 1) / 2.0 + ppx; val cy = (h - 1) / 2.0 + ppy
        var a = (x - cx) / fPx; var b = (y - cy) / fPx
        val sc = 1.0 + k1 * (a * a + b * b); a *= sc; b *= sc
        val n = sqrt(a * a + b * b + 1.0)
        return doubleArrayOf(a / n, b / n, 1.0 / n)
    }

    /** Isin -> piksel (ray'in tersi; k1 icin iki adim yineleme yeterli). */
    fun pixel(v: DoubleArray, w: Int, h: Int, fPx: Double, ppx: Double = 0.0, ppy: Double = 0.0, k1: Double = 0.0): DoubleArray? {
        if (v[2] <= 1e-6) return null
        val au = v[0] / v[2]; val bu = v[1] / v[2]
        var a = au; var b = bu
        repeat(3) { val sc = 1.0 + k1 * (a * a + b * b); a = au / sc; b = bu / sc }
        return doubleArrayOf((w - 1) / 2.0 + ppx + a * fPx, (h - 1) / 2.0 + ppy + b * fPx)
    }

    fun angleDeg(a: DoubleArray, b: DoubleArray): Double =
        Math.toDegrees(acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0)))

    /** Gorunen zenit uzakligi (derece) = 90 - (Gunes-yansima acisi)/2. */
    fun apparentZenithDeg(vs: DoubleArray, vr: DoubleArray): Double = 90.0 - angleDeg(vs, vr) / 2.0

    fun upFromPair(vs: DoubleArray, vr: DoubleArray): DoubleArray {
        val d = doubleArrayOf(vs[0] - vr[0], vs[1] - vr[1], vs[2] - vr[2])
        val n = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]); return doubleArrayOf(d[0] / n, d[1] / n, d[2] / n)
    }

    /**
     * Gunesi (en buyuk doymus leke) ve yansimasini bulur. Yansima, sensorun ongordugu yerin [searchDeg] cevresinde aranir:
     * lens parlamasi (ghost) Gunes'in merkeze gore simetrik noktasinda olusur ve tam yansima yerine dusebilir; sensor
     * ongorusu + Gunesi yana kaydirma bu karisikligi onler.
     */
    fun detectPair(gray: IntArray, w: Int, h: Int, fPx: Double, ppx: Double, ppy: Double, k1: Double,
                   sensorUp: DoubleArray, searchDeg: Double = 6.0): SunPair? {
        var mx = 0
        for (g in gray) if (g > mx) mx = g
        if (mx < 200) return null
        // 1) Gunes: en buyuk doymus bilesen
        val thr = maxOf(220, mx - 10)
        val label = IntArray(w * h); val stack = IntArray(w * h)
        var next = 0; var bestArea = 0; var bsx = 0.0; var bsy = 0.0; var bestLabel = 0
        for (i in gray.indices) {
            if (gray[i] < thr || label[i] != 0) continue
            next++
            var sp = 0; stack[sp++] = i; label[i] = next
            var area = 0; var sx = 0.0; var sy = 0.0
            while (sp > 0) {
                val p = stack[--sp]; val x = p % w; val y = p / w
                area++; sx += x; sy += y
                if (x > 0) { val q = p - 1; if (gray[q] >= thr && label[q] == 0) { label[q] = next; stack[sp++] = q } }
                if (x < w - 1) { val q = p + 1; if (gray[q] >= thr && label[q] == 0) { label[q] = next; stack[sp++] = q } }
                if (y > 0) { val q = p - w; if (gray[q] >= thr && label[q] == 0) { label[q] = next; stack[sp++] = q } }
                if (y < h - 1) { val q = p + w; if (gray[q] >= thr && label[q] == 0) { label[q] = next; stack[sp++] = q } }
            }
            if (area > bestArea) { bestArea = area; bsx = sx; bsy = sy; bestLabel = next }
        }
        if (bestArea < 6) return null
        val sx = bsx / bestArea; val sy = bsy / bestArea
        // 2) sensorle ongorulen yansima: v_r = v_s - 2 (v_s . up) up
        val vs = ray(sx, sy, w, h, fPx, ppx, ppy, k1)
        val u = sensorUp.let { val n = sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]); doubleArrayOf(it[0] / n, it[1] / n, it[2] / n) }
        val d = vs[0] * u[0] + vs[1] * u[1] + vs[2] * u[2]
        val vrp = doubleArrayOf(vs[0] - 2 * d * u[0], vs[1] - 2 * d * u[1], vs[2] - 2 * d * u[2])
        val pp = pixel(vrp, w, h, fPx, ppx, ppy, k1) ?: return null
        val rad = fPx * tan(Math.toRadians(searchDeg))
        val x0 = max(0, (pp[0] - rad).toInt()); val x1 = min(w - 1, (pp[0] + rad).toInt())
        val y0 = max(0, (pp[1] - rad).toInt()); val y1 = min(h - 1, (pp[1] + rad).toInt())
        if (x0 >= x1 || y0 >= y1) return null
        val sunR2 = (3.0 * sqrt(bestArea.toDouble()) + 10.0).pow(2)
        var pk = 0; var pkx = 0; var pky = 0
        for (y in y0..y1) for (x in x0..x1) {
            val g = gray[y * w + x]
            if (g <= pk) continue
            if ((x - sx) * (x - sx) + (y - sy) * (y - sy) < sunR2 || label[y * w + x] == bestLabel) continue
            if ((x - pp[0]) * (x - pp[0]) + (y - pp[1]) * (y - pp[1]) > rad * rad) continue
            pk = g; pkx = x; pky = y
        }
        if (pk < 60) return null
        // yansima merkezi: tepe cevresinde, (g - pk/2) agirlikli bilesen
        val t = pk / 2
        var sw = 0.0; var swx = 0.0; var swy = 0.0
        val r = 40
        for (y in max(0, pky - r)..min(h - 1, pky + r)) for (x in max(0, pkx - r)..min(w - 1, pkx + r)) {
            val g = gray[y * w + x] - t
            if (g > 0) { sw += g; swx += g * x; swy += g * y }
        }
        if (sw <= 0) return null
        return SunPair(sx, sy, swx / sw, swy / sw, bestArea, pk)
    }
}
