package com.kutup.navigasyon

import kotlin.math.*

/** Bir Gunes olcumu: zaman ve DUZELTILMIS (kirilma+paralaks) geometrik zenit uzakligi. */
data class SunSighting(
    val epochMs: Long, val zenithDeg: Double, val sigmaDeg: Double, val azimuthHintDeg: Double? = null,
    /** Sabit egim sapmasini birlikte kestirmek icin: kamera cercevesinde (kalibrasyon sonrasi) olculen yukari vektoru ve Gunes yonu. */
    val upCam: DoubleArray? = null, val vCam: DoubleArray? = null,
    /** Sistematik sapma haric rastgele belirsizlik (derece). */
    val noiseSigmaDeg: Double? = null,
    /** Olcumun alindigi ekran donusu (0/90/180/270); bilinmiyorsa -1. Kalibrasyon ayni donusle eslesmeli. */
    val rotDeg: Int = -1,
    /** Hareket (running fix): bu olcumun yapildigi yerden REFERANS (son olcum) konumuna yer degistirme, km. */
    val dNorthKm: Double = 0.0, val dEastKm: Double = 0.0,
    /**
     * Yapay ufuk: olculen zenit uzakliginin kamera odak olcegi hatasina (eps, oransal) duyarliligi, derece/birim eps.
     * Gunes-yansima acisi olceklenir: dz/deps ~ gorunen yukseklik (derece). 0: duyarsiz.
     */
    val scaleArmDeg: Double = 0.0
)

/** Bilinen konumda Gunesle bulunan sabit egim sapmasi (kamera cercevesinde, birim vektor farki). */
class SunBiasCal(
    val delta: DoubleArray,
    /** Kalan belirsizlik (derece, 3 bilesenin kok-kare toplami): buyukse yonler yetersizdi. */
    val sigmaDeg: Double,
    /** Duzeltme sonrasi olcum artiklarinin RMS'i (derece). */
    val rmsDeg: Double,
    val n: Int
) { val deltaDeg: Double get() = Math.toDegrees(sqrt(delta[0] * delta[0] + delta[1] * delta[1] + delta[2] * delta[2])) }

class NextBest(val epochMs: Long, val expectedKm: Double)

data class SunFix(
    val latDeg: Double, val lonDeg: Double, val errorKm68: Double, val rmsResidualDeg: Double,
    val ambiguous: Boolean, val altLatDeg: Double?, val altLonDeg: Double?, val count: Int,
    /** Birlikte kestirilen sabit egim sapmasinin buyuklugu (derece); null: kestirilmedi. */
    val biasDeg: Double? = null
)

/** Gunes yuksekliklerinden konum (konum dairelerinin kesisimi, agirlikli en kucuk kareler). Pusula istege bagli ipucu. */
object SunSolver {
    private const val COMPASS_SIGMA_DEG = 15.0

    /** Olcum anindaki konum = referans konumdan hareket kadar geri. */
    private fun zd(lat: Double, lon: Double, p: SunPosition, s: SunSighting): Double =
        if (s.dNorthKm == 0.0 && s.dEastKm == 0.0) SunEphemeris.zenithDistanceDeg(lat, lon, p)
        else SunEphemeris.zenithDistanceDeg(lat - s.dNorthKm / 111.195, lon - s.dEastKm / (111.195 * cos(lat * D2R).coerceAtLeast(0.01)), p)

    private fun azd(lat: Double, lon: Double, p: SunPosition, s: SunSighting): Double =
        if (s.dNorthKm == 0.0 && s.dEastKm == 0.0) SunEphemeris.azimuthDeg(lat, lon, p)
        else SunEphemeris.azimuthDeg(lat - s.dNorthKm / 111.195, lon - s.dEastKm / (111.195 * cos(lat * D2R).coerceAtLeast(0.01)), p)

    /**
     * Hareketli gozlemci (tekne/arac): sabit rota ve hizla, her olcumu son olcumun yapildigi ana "ilerletir" (running fix).
     * Sonuc, SON olcum anindaki konumdur.
     */
    fun applyMotion(sightings: List<SunSighting>, courseDeg: Double, speedKmh: Double): List<SunSighting> {
        if (sightings.isEmpty() || speedKmh <= 0.0) return sightings
        val tRef = sightings.maxOf { it.epochMs }
        val c = Math.toRadians(courseDeg)
        return sightings.map {
            val d = speedKmh * (tRef - it.epochMs) / 3_600_000.0
            it.copy(dNorthKm = d * cos(c), dEastKm = d * sin(c))
        }
    }
    private const val D2R = PI / 180.0
    private class Cand(val lat: Double, val lon: Double, val cost: Double)

    private fun cost(lat: Double, lon: Double, ps: List<SunPosition>, s: List<SunSighting>): Double {
        var c = 0.0
        for (i in s.indices) { val r = (zd(lat, lon, ps[i], s[i]) - s[i].zenithDeg) / s[i].sigmaDeg; c += r * r }
        return c
    }

    /** Saglam cozum: >=5 olcumde, 3.5 sigmadan fazla sapan (parlama/oynama) olcumler en fazla 2 tane atilir. */
    fun solve(sightings: List<SunSighting>): SunFix? {
        var cur = sightings
        var fix = solveRaw(cur) ?: return null
        repeat(2) {
            if (cur.size < 5 || fix.ambiguous) return fix
            val ps = cur.map { SunEphemeris.position(it.epochMs) }
            val z = cur.indices.map { i -> abs(zd(fix.latDeg, fix.lonDeg, ps[i], cur[i]) - cur[i].zenithDeg) / cur[i].sigmaDeg }
            val worst = z.indices.maxByOrNull { z[it] } ?: return fix
            if (z[worst] < 3.5) return fix
            cur = cur.filterIndexed { i, _ -> i != worst }
            fix = solveRaw(cur) ?: return fix
        }
        return fix
    }

    private fun solveRaw(sightings: List<SunSighting>): SunFix? {
        if (sightings.size < 2) return null
        val ps = sightings.map { SunEphemeris.position(it.epochMs) }
        // 1) kaba izgara
        val coarse = ArrayList<Cand>()
        var lat = -88.0
        while (lat <= 88.0) { var lon = -180.0; while (lon < 180.0) { coarse.add(Cand(lat, lon, cost(lat, lon, ps, sightings))); lon += 2.0 }; lat += 2.0 }
        coarse.sortBy { it.cost }
        val first = refine(coarse[0].lat, coarse[0].lon, ps, sightings)
        val farther = coarse.firstOrNull { SunFixMath.km(it.lat, it.lon, first.lat, first.lon) > 1500.0 }
        val second = farther?.let { refine(it.lat, it.lon, ps, sightings) }
        var chosen = first; var other = second
        val n = sightings.size
        // pusula ipucu: iki aday gerceklikle uyusuyorsa pusulaya yakin olan secilir
        val hints = sightings.mapIndexedNotNull { i, s -> s.azimuthHintDeg?.let { i to it } }
        var ambiguous = second != null && second.cost < first.cost + 9.0
        if (ambiguous && hints.isNotEmpty() && second != null) {
            // Pusula (sigma ~15 derece) ile olasilik orani: tum olcumlerin karesel uyumsuzluk farki
            fun chi(c: Cand): Double = hints.sumOf { (i, h) ->
                val a = azd(c.lat, c.lon, ps[i], sightings[i]); val d = ((a - h + 540.0) % 360.0) - 180.0
                (d / COMPASS_SIGMA_DEG).pow(2)
            }
            val c1 = chi(first); val c2 = chi(second)
            if (abs(c1 - c2) > 6.0) { if (c2 < c1) { chosen = second; other = first }; ambiguous = false }
        }
        val cov = covariance(chosen.lat, chosen.lon, ps, sightings)
        val chi2 = chosen.cost
        val infl = if (n > 2) max(1.0, chi2 / (n - 2)) else 1.0
        val err = sqrt(((cov[0] + cov[3] * cos(chosen.lat * D2R).pow(2)) * infl)) * 111.195
        val rms = sqrt(sightings.indices.sumOf { i -> (zd(chosen.lat, chosen.lon, ps[i], sightings[i]) - sightings[i].zenithDeg).pow(2) } / n)
        return SunFix(chosen.lat, chosen.lon, err, rms, ambiguous, other?.lat.takeIf { ambiguous || other != null }, other?.lon.takeIf { ambiguous || other != null }, n)
    }

    private fun unit3(v: DoubleArray): DoubleArray { val n = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); return doubleArrayOf(v[0] / n, v[1] / n, v[2] / n) }

    private fun zTrueFromBias(s: SunSighting, d: DoubleArray): Double {
        val u = unit3(doubleArrayOf(s.upCam!![0] - d[0], s.upCam[1] - d[1], s.upCam[2] - d[2]))
        val v = s.vCam!!
        val z = Math.toDegrees(acos((u[0] * v[0] + u[1] * v[1] + u[2] * v[2]).coerceIn(-1.0, 1.0)))
        return SunEphemeris.trueZenithDistanceDeg(z)
    }

    private fun solveLinear(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val m = Array(n) { i -> DoubleArray(n + 1) { j -> if (j < n) a[i][j] else b[i] } }
        for (c in 0 until n) {
            var piv = c
            for (r in c + 1 until n) if (abs(m[r][c]) > abs(m[piv][c])) piv = r
            if (abs(m[piv][c]) < 1e-14) return null
            val t = m[c]; m[c] = m[piv]; m[piv] = t
            for (r in 0 until n) if (r != c) { val f = m[r][c] / m[c][c]; for (k in c..n) m[r][k] -= f * m[c][k] }
        }
        return DoubleArray(n) { m[it][n] / m[it][it] }
    }

    /**
     * Konumla birlikte kamera cercevesindeki sabit egim sapmasini (3 bilesen, zayif on bilgiyle) kestirir.
     * Gunes farkli yonlerdeyken (sabah-aksam) sapma, zenit uzakliklarinda cos(azimut) deseni birakir; cozum onu ayirir.
     */
    /**
     * Yapay ufuk olcumleri icin: konumla birlikte SABIT odak olcegi hatasini (eps) kestirir.
     * Model: z_olculen = z_gercek + eps * kol. Gunes farkli yuksekliklerde olculdukce eps ayrisir; on bilgi [priorEps].
     */
    fun solveWithScale(sightings: List<SunSighting>, priorEps: Double = 0.003): SunFix? {
        val base = solve(sightings) ?: return null
        if (sightings.size < 4 || sightings.count { it.scaleArmDeg > 0.0 } < 4) return base
        val n = sightings.size
        val ps = sightings.map { SunEphemeris.position(it.epochMs) }
        fun resid(q: DoubleArray): DoubleArray {
            val r = DoubleArray(n + 1)
            for (i in 0 until n) {
                val sg = sightings[i].sigmaDeg
                r[i] = (zd(q[0], q[1], ps[i], sightings[i]) - (sightings[i].zenithDeg - q[2] * sightings[i].scaleArmDeg)) / sg
            }
            r[n] = q[2] / priorEps
            return r
        }
        var p = doubleArrayOf(base.latDeg, base.lonDeg, 0.0)
        var r0 = resid(p); var c = r0.sumOf { it * it }; var lam = 1e-3
        var jtjLast = Array(3) { DoubleArray(3) }
        val hStep = doubleArrayOf(1e-5, 1e-5, 1e-7)
        repeat(60) {
            val jac = Array(n + 1) { DoubleArray(3) }
            for (k in 0 until 3) {
                val q = p.copyOf(); q[k] += hStep[k]
                val rq = resid(q)
                for (i in 0..n) jac[i][k] = (rq[i] - r0[i]) / hStep[k]
            }
            val jtj = Array(3) { a -> DoubleArray(3) { b -> (0..n).sumOf { jac[it][a] * jac[it][b] } } }
            jtjLast = jtj
            val g = DoubleArray(3) { a -> (0..n).sumOf { jac[it][a] * r0[it] } }
            val aug = Array(3) { a -> DoubleArray(3) { b -> jtj[a][b] + if (a == b) lam * jtj[a][a] else 0.0 } }
            val step = solveLinear(aug, DoubleArray(3) { -g[it] }) ?: return@repeat
            val q = DoubleArray(3) { p[it] + step[it] }
            val rq = resid(q); val cq = rq.sumOf { it * it }
            if (cq < c) { p = q; r0 = rq; c = cq; lam = max(lam / 3, 1e-9) } else lam *= 4
        }
        val cLat = solveLinear(jtjLast, doubleArrayOf(1.0, 0.0, 0.0)) ?: return base
        val cLon = solveLinear(jtjLast, doubleArrayOf(0.0, 1.0, 0.0)) ?: return base
        val chi = c / max(1, n - 3)
        val infl = max(1.0, sqrt(chi))
        val km = sqrt(max(0.0, cLat[0] + cLon[1] * cos(p[0] * D2R).pow(2))) * 111.195 * infl
        val rms = sqrt((0 until n).sumOf { (r0[it] * sightings[it].sigmaDeg).pow(2) } / n)
        return base.copy(latDeg = p[0], lonDeg = ((p[1] + 540.0) % 360.0) - 180.0, errorKm68 = km, rmsResidualDeg = rms)
    }

    fun solveWithBias(sightings: List<SunSighting>, priorDeg: Double = 0.3): SunFix? {
        if (sightings.size < 4 || sightings.count { it.upCam != null && it.vCam != null } < 4) return null
        val base = solve(sightings) ?: return null
        val ps = sightings.map { SunEphemeris.position(it.epochMs) }
        val n = sightings.size
        val prior = Math.toRadians(priorDeg)
        var p = doubleArrayOf(base.latDeg, base.lonDeg, 0.0, 0.0, 0.0)
        fun resid(q: DoubleArray): DoubleArray {
            val d = doubleArrayOf(q[2], q[3], q[4])
            val r = DoubleArray(n + 3)
            for (i in 0 until n) {
                val sg = sightings[i].noiseSigmaDeg ?: sightings[i].sigmaDeg
                r[i] = (zd(q[0], q[1], ps[i], sightings[i]) - (if (sightings[i].upCam == null) sightings[i].zenithDeg else zTrueFromBias(sightings[i], d))) / sg
            }
            for (k in 0 until 3) r[n + k] = d[k] / prior
            return r
        }
        fun cost(r: DoubleArray) = r.sumOf { it * it }
        var r0 = resid(p); var c = cost(r0); var lam = 1e-3
        var jtjFinal: Array<DoubleArray>? = null
        repeat(60) {
            val jac = Array(n + 3) { DoubleArray(5) }
            for (k in 0 until 5) {
                val h = if (k < 2) 1e-4 else 1e-6
                val q = p.copyOf(); q[k] += h
                val rq = resid(q)
                for (i in 0 until n + 3) jac[i][k] = (rq[i] - r0[i]) / h
            }
            val jtj = Array(5) { a -> DoubleArray(5) { b -> (0 until n + 3).sumOf { jac[it][a] * jac[it][b] } } }
            jtjFinal = jtj
            val g = DoubleArray(5) { a -> (0 until n + 3).sumOf { jac[it][a] * r0[it] } }
            val aug = Array(5) { a -> DoubleArray(5) { b -> jtj[a][b] + if (a == b) lam * jtj[a][a] else 0.0 } }
            val step = solveLinear(aug, DoubleArray(5) { -g[it] }) ?: return@repeat
            val q = DoubleArray(5) { p[it] + step[it] }
            q[0] = q[0].coerceIn(-89.9, 89.9)
            val rq = resid(q); val cq = cost(rq)
            if (cq < c) { p = q; r0 = rq; c = cq; lam = max(lam / 3, 1e-9) } else lam *= 4
        }
        val jtj = jtjFinal ?: return null
        // kovaryans: lat/lon blogu (Schur tamamlayicisi icin tam ters)
        val cols = Array(5) { k -> solveLinear(jtj, DoubleArray(5) { if (it == k) 1.0 else 0.0 }) ?: return null }
        val varLat = cols[0][0]; val varLon = cols[1][1]
        val infl = if (n > 3) max(1.0, c / (n + 3 - 5)) else 1.0
        val err = sqrt((varLat + varLon * cos(p[0] * D2R).pow(2)) * infl) * 111.195
        val lon = ((p[1] + 540.0) % 360.0) - 180.0
        val bias = Math.toDegrees(sqrt(p[2] * p[2] + p[3] * p[3] + p[4] * p[4]))
        return SunFix(p[0], lon, err, sqrt(r0.take(n).sumOf { it * it } / n), base.ambiguous, base.altLatDeg, base.altLonDeg, n, bias)
    }

    /**
     * KONUM BILINIRKEN (harita koordinati) Gunes olcumlerinden sabit egim sapmasini cozer (3 bilesen, zayif on bilgi).
     * Konum sabit oldugu icin sapma, solveWithBias'a gore cok daha iyi ayrisir. Sonuc TiltCalibration'a eklenir
     * ve hem gunduz hem gece olcumlerinde kullanilir. En az 4 olcum (sabah/ogle/aksam, telefonu biraz dondurerek) gerekir.
     */
    fun calibrateAtSite(sightings: List<SunSighting>, latDeg: Double, lonDeg: Double, priorDeg: Double = 0.5): SunBiasCal? {
        val s = sightings.filter { it.upCam != null && it.vCam != null }
        if (s.size < 4) return null
        val n = s.size
        val ps = s.map { SunEphemeris.position(it.epochMs) }
        val zt = DoubleArray(n) { zd(latDeg, lonDeg, ps[it], s[it]) }
        val prior = Math.toRadians(priorDeg)
        fun resid(d: DoubleArray): DoubleArray {
            val r = DoubleArray(n + 3)
            for (i in 0 until n) {
                val sg = max(s[i].noiseSigmaDeg ?: s[i].sigmaDeg, 0.03)
                r[i] = (zt[i] - zTrueFromBias(s[i], d)) / sg
            }
            for (k in 0 until 3) r[n + k] = d[k] / prior
            return r
        }
        var p = DoubleArray(3)
        var r0 = resid(p); var c = r0.sumOf { it * it }; var lam = 1e-3
        var jtjLast = Array(3) { DoubleArray(3) }
        repeat(60) {
            val jac = Array(n + 3) { DoubleArray(3) }
            for (k in 0 until 3) {
                val q = p.copyOf(); q[k] += 1e-6
                val rq = resid(q)
                for (i in 0 until n + 3) jac[i][k] = (rq[i] - r0[i]) / 1e-6
            }
            val jtj = Array(3) { a -> DoubleArray(3) { b -> (0 until n + 3).sumOf { jac[it][a] * jac[it][b] } } }
            jtjLast = jtj
            val g = DoubleArray(3) { a -> (0 until n + 3).sumOf { jac[it][a] * r0[it] } }
            val aug = Array(3) { a -> DoubleArray(3) { b -> jtj[a][b] + if (a == b) lam * jtj[a][a] else 0.0 } }
            val step = solveLinear(aug, DoubleArray(3) { -g[it] }) ?: return@repeat
            val q = DoubleArray(3) { p[it] + step[it] }
            val rq = resid(q); val cq = rq.sumOf { it * it }
            if (cq < c) { p = q; r0 = rq; c = cq; lam = max(lam / 3, 1e-9) } else lam *= 4
        }
        var tr = 0.0
        for (k in 0 until 3) {
            val col = solveLinear(jtjLast, DoubleArray(3) { if (it == k) 1.0 else 0.0 }) ?: return null
            tr += col[k]
        }
        // artiklar (derece): sigma ile carpilmis halden geri
        var ss = 0.0
        for (i in 0 until n) { val sg = max(s[i].noiseSigmaDeg ?: s[i].sigmaDeg, 0.03); ss += (r0[i] * sg).pow(2) }
        return SunBiasCal(p, Math.toDegrees(sqrt(tr)), sqrt(ss / n), n)
    }

    /** Sonraki Gunes olcumu icin en iyi zaman: mevcut olcumlere eklenince beklenen hatayi en aza indiren (10 dk - 6 sa). */
    fun bestNextTime(sightings: List<SunSighting>, fix: SunFix, nowMs: Long): NextBest? {
        if (sightings.isEmpty()) return null
        val sg = sightings.last().sigmaDeg
        var best: NextBest? = null
        var t = nowMs + 10 * 60_000L
        while (t <= nowMs + 6 * 3_600_000L) {
            val alt = 90.0 - SunEphemeris.zenithDistanceDeg(fix.latDeg, fix.lonDeg, SunEphemeris.position(t))
            if (alt in 12.0..80.0) {
                val hyp = sightings + SunSighting(t, 0.0, sg)
                val cov = covariance(fix.latDeg, fix.lonDeg, hyp.map { SunEphemeris.position(it.epochMs) }, hyp)
                val km = sqrt(max(0.0, cov[0] + cov[3] * cos(fix.latDeg * D2R).pow(2))) * 111.195
                if (best == null || km < best.expectedKm) best = NextBest(t, km)
            }
            t += 10 * 60_000L
        }
        return best
    }

    private fun refine(lat0: Double, lon0: Double, ps: List<SunPosition>, s: List<SunSighting>): Cand {
        var lat = lat0; var lon = lon0; var lam = 1e-3
        var c = cost(lat, lon, ps, s)
        repeat(40) {
            val jtj = DoubleArray(4); val jtr = DoubleArray(2)
            val eps = 1e-4
            for (i in s.indices) {
                val d0 = zd(lat, lon, ps[i], s[i])
                val dLat = (zd(lat + eps, lon, ps[i], s[i]) - d0) / eps
                val dLon = (zd(lat, lon + eps, ps[i], s[i]) - d0) / eps
                val w = 1.0 / (s[i].sigmaDeg * s[i].sigmaDeg); val r = d0 - s[i].zenithDeg
                jtj[0] += w * dLat * dLat; jtj[1] += w * dLat * dLon; jtj[3] += w * dLon * dLon
                jtr[0] += w * dLat * r; jtr[1] += w * dLon * r
            }
            jtj[2] = jtj[1]
            val a = jtj[0] * (1 + lam); val d = jtj[3] * (1 + lam); val b = jtj[1]
            val det = a * d - b * b
            if (abs(det) < 1e-18) return@repeat
            val dLatStep = -(d * jtr[0] - b * jtr[1]) / det
            val dLonStep = -(-b * jtr[0] + a * jtr[1]) / det
            val nl = (lat + dLatStep).coerceIn(-89.9, 89.9); val no = lon + dLonStep
            val nc = cost(nl, no, ps, s)
            if (nc < c) { lat = nl; lon = no; c = nc; lam = max(lam / 3, 1e-9) } else lam *= 4
        }
        return Cand(lat, ((lon + 540.0) % 360.0) - 180.0, c)
    }

    /** Kovaryans (derece^2): [var_lat, cov, cov, var_lon]. */
    private fun covariance(lat: Double, lon: Double, ps: List<SunPosition>, s: List<SunSighting>): DoubleArray {
        val j = DoubleArray(4); val eps = 1e-4
        for (i in s.indices) {
            val d0 = zd(lat, lon, ps[i], s[i])
            val dLat = (zd(lat + eps, lon, ps[i], s[i]) - d0) / eps
            val dLon = (zd(lat, lon + eps, ps[i], s[i]) - d0) / eps
            val w = 1.0 / (s[i].sigmaDeg * s[i].sigmaDeg)
            j[0] += w * dLat * dLat; j[1] += w * dLat * dLon; j[3] += w * dLon * dLon
        }
        j[2] = j[1]
        val det = j[0] * j[3] - j[1] * j[1]
        if (abs(det) < 1e-12) return doubleArrayOf(1e6, 0.0, 0.0, 1e6)
        return doubleArrayOf(j[3] / det, -j[1] / det, -j[2] / det, j[0] / det)
    }
}

object SunFixMath {
    fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double = ZenithFix.greatCircleKm(lat1, lon1, lat2, lon2)
}
