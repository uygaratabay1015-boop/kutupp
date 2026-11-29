package com.kutup.navigasyon

import kotlin.math.*

/** Tek bir konum sonucu (gece tek kare, gece seri, gunduz Gunes). err68Km: %68 yaricap. */
data class FixRecord(val epochMs: Long, val latDeg: Double, val lonDeg: Double, val err68Km: Double, val kind: String)

data class CombinedFix(val latDeg: Double, val lonDeg: Double, val err68Km: Double, val count: Int, val kinds: Set<String>)

/**
 * Ayni yerden alinan bagimsiz sonuclari hata agirlikli birlestirir (gece + gunduz, birden cok seri).
 * Birbiriyle tutarsiz (uzak) sonuclar disarida kalir; dagilim beklenenden buyukse hata sisirilir.
 * Ortak sistematik hatalar (cekul sapmasi, kalibrasyon) yuzunden hata, en iyi tek sonucun 0.6 katinin altina inmez.
 */
object FixCombiner {
    private const val R_KM = 6371.0

    fun combine(recs: List<FixRecord>, nowMs: Long, maxAgeMs: Long = 48L * 3600_000L): CombinedFix? {
        val fresh = recs.filter { nowMs - it.epochMs in 0..maxAgeMs && it.err68Km > 0 && it.err68Km < 500 }
        if (fresh.size < 2) return null
        val anchor = fresh.maxByOrNull { it.epochMs }!!
        val lat0 = Math.toRadians(anchor.latDeg)
        fun en(r: FixRecord): DoubleArray {
            var dLon = r.lonDeg - anchor.lonDeg
            if (dLon > 180) dLon -= 360.0; if (dLon < -180) dLon += 360.0
            return doubleArrayOf(Math.toRadians(dLon) * cos(lat0) * R_KM, Math.toRadians(r.latDeg - anchor.latDeg) * R_KM)
        }
        // en iyi sonuca gore tutarli kume
        val best = fresh.minByOrNull { it.err68Km }!!
        val pb = en(best)
        val used = fresh.filter { r ->
            val p = en(r); val d = hypot(p[0] - pb[0], p[1] - pb[1])
            d <= 2.5 * hypot(r.err68Km, best.err68Km)
        }
        if (used.size < 2) return null
        var sw = 0.0; var sx = 0.0; var sy = 0.0
        for (r in used) { val s = r.err68Km / 1.51; val w = 1.0 / (s * s); val p = en(r); sw += w; sx += w * p[0]; sy += w * p[1] }
        val mx = sx / sw; val my = sy / sw
        var chi2 = 0.0
        for (r in used) { val s = r.err68Km / 1.51; val p = en(r); chi2 += ((p[0] - mx).pow(2) + (p[1] - my).pow(2)) / (s * s) }
        val infl = max(1.0, sqrt(chi2 / (2.0 * (used.size - 1))))
        var sigma = sqrt(1.0 / sw) * infl
        sigma = max(sigma, 0.6 * used.minOf { it.err68Km } / 1.51)
        val lat = anchor.latDeg + Math.toDegrees(my / R_KM)
        var lon = anchor.lonDeg + Math.toDegrees(mx / (R_KM * cos(lat0)))
        lon = ((lon + 540.0) % 360.0) - 180.0
        return CombinedFix(lat, lon, 1.51 * sigma, used.size, used.map { it.kind }.toSet())
    }

    fun serialize(recs: List<FixRecord>): String = recs.joinToString("\n") { "${it.epochMs},${it.latDeg},${it.lonDeg},${it.err68Km},${it.kind}" }

    fun deserialize(text: String?): MutableList<FixRecord> {
        val out = ArrayList<FixRecord>()
        if (text.isNullOrBlank()) return out
        for (line in text.lines()) {
            val p = line.split(",")
            if (p.size < 5) continue
            try { out.add(FixRecord(p[0].toLong(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4])) } catch (_: NumberFormatException) {}
        }
        return out
    }
}
