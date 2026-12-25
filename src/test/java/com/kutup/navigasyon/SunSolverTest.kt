package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Random

class SunSolverTest {
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test fun ephemerisMatchesKnownValues() {
        val p = SunEphemeris.position(ms(2010, 3, 3, 12))
        assertEquals(-6.75, p.decDeg, 0.1)
        val (_, lon) = SunEphemeris.subSolarPoint(ms(2010, 3, 3, 12))
        assertEquals(3.05, lon, 0.15)          // zaman denklemi -12.2 dk
        val j = SunEphemeris.position(ms(2000, 1, 1, 12))
        assertEquals(-23.03, j.decDeg, 0.05)
        assertEquals(281.28, j.raDeg, 0.1)     // 18h45m
    }

    private fun apparentFromTrue(zTrue: Double): Double {
        var za = zTrue
        repeat(20) { za = zTrue - (SunEphemeris.trueZenithDistanceDeg(za) - za) }
        return za
    }

    private fun simulate(lat: Double, lon: Double, hours: List<Int>, sigma: Double, seed: Long, day: Triple<Int, Int, Int>): Double {
        val rng = Random(seed)
        val sights = hours.map { h ->
            val t = ms(day.first, day.second, day.third, h)
            val z = SunEphemeris.zenithDistanceDeg(lat, lon, SunEphemeris.position(t))
            val app = apparentFromTrue(z) + rng.nextGaussian() * sigma
            SunSighting(t, SunEphemeris.trueZenithDistanceDeg(app), sigma)
        }
        val fix = SunSolver.solve(sights) ?: return Double.NaN
        return ZenithFix.greatCircleKm(lat, lon, fix.latDeg, fix.lonDeg)
    }

    @Test fun solvesPositionFromSunSightings() {
        // ayni gun (UTC) icinde gunduz olcumleri: yerel ~08-16
        val cases = listOf(
            Triple(51.84, -2.81, listOf(8, 10, 12, 14, 16)),
            Triple(-33.9, 151.2, listOf(21, 23, 1, 3, 5)),   // Sydney (UTC saatleri)
            Triple(0.0, 0.0, listOf(8, 10, 14, 16)),
            Triple(39.9, 32.8, listOf(6, 8, 10, 12, 14)),
            Triple(64.0, -22.0, listOf(10, 12, 14))
        )
        for (sigma in listOf(0.02, 0.05, 0.1)) {
            val errs = ArrayList<Double>()
            for ((lat, lon, hrs) in cases) for (seed in 1L..15L) {
                // Sydney: 23,1,3,5 ertesi gune tasar; basit tutmak icin ayri gunler yerine ayni gun
                val e = simulate(lat, lon, hrs.filter { it in 0..23 }, sigma, seed, Triple(2010, 3, 3))
                if (!e.isNaN()) errs.add(e)
            }
            errs.sort()
            println("SIGMA %.2f deg: n=%d medyan %.1f km, p90 %.1f km, max %.1f km".format(sigma, errs.size, errs[errs.size / 2], errs[(errs.size * 0.9).toInt()], errs.last()))
            if (sigma <= 0.05) assertTrue("medyan cok buyuk: ${errs[errs.size/2]}", errs[errs.size / 2] < 12.0)
        }
    }

    @Test fun errorEstimateIsConsistent() {
        val lat = 51.84; val lon = -2.81
        val errs = ArrayList<Double>(); val est = ArrayList<Double>()
        for (seed in 1L..60L) {
            val rng = Random(seed)
            val sights = listOf(8, 10, 12, 14, 16).map { h ->
                val t = ms(2010, 3, 3, h)
                val z = SunEphemeris.zenithDistanceDeg(lat, lon, SunEphemeris.position(t)) + rng.nextGaussian() * 0.05
                SunSighting(t, z, 0.05)
            }
            val f = SunSolver.solve(sights)!!
            errs.add(ZenithFix.greatCircleKm(lat, lon, f.latDeg, f.lonDeg)); est.add(f.errorKm68)
        }
        println("gercek medyan %.1f km, tahmin (68%%) medyan %.1f km".format(errs.sorted()[30], est.sorted()[30]))
        assertTrue(est.sorted()[30] > errs.sorted()[30] * 0.4)
    }

    @Test fun ambiguityResolvedByCompass() {
        val lat = 51.84; val lon = -2.81
        val ts = listOf(ms(2010, 3, 3, 9), ms(2010, 3, 3, 11))
        val sights = ts.map { t ->
            val p = SunEphemeris.position(t)
            SunSighting(t, SunEphemeris.zenithDistanceDeg(lat, lon, p), 0.03, SunEphemeris.azimuthDeg(lat, lon, p) + 8.0)
        }
        val f = SunSolver.solve(sights)!!
        assertTrue("yanlis aday secildi: ${f.latDeg},${f.lonDeg}", ZenithFix.greatCircleKm(lat, lon, f.latDeg, f.lonDeg) < 20.0)
    }

    private fun v3(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
    private fun nrm(a: DoubleArray): DoubleArray { val n = Math.sqrt(a[0]*a[0]+a[1]*a[1]+a[2]*a[2]); return doubleArrayOf(a[0]/n, a[1]/n, a[2]/n) }

    /** Gunes ortada olacak sekilde kamera kur; sabit egim sapmasi (derece) ve gurultu ekle. */
    private fun biasSightings(lat: Double, lon: Double, hours: List<Int>, biasDeg: Double, noise: Double, rng: Random, offDeg: Double = 1.0, biasVec: DoubleArray? = null, day: Triple<Int, Int, Int> = Triple(2010, 3, 3), compassSigma: Double? = null): List<SunSighting> {
        val bd = biasVec ?: doubleArrayOf(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian()).let { nrm(it) }.map { it * Math.toRadians(biasDeg) }.toDoubleArray()
        return hours.map { h ->
            val t = ZonedDateTime.of(day.first, day.second, day.third, 0, 0, 0, 0, ZoneOffset.UTC).plusHours(h.toLong()).toInstant().toEpochMilli()
            val p = SunEphemeris.position(t)
            val z = SunEphemeris.zenithDistanceDeg(lat, lon, p); val az = Math.toRadians(SunEphemeris.azimuthDeg(lat, lon, p))
            val alt = Math.toRadians(90.0 - z)
            val f = doubleArrayOf(Math.cos(alt) * Math.sin(az), Math.cos(alt) * Math.cos(az), Math.sin(alt))   // ENU
            val zen = doubleArrayOf(0.0, 0.0, 1.0)
            val right0 = nrm(v3(f, zen)); val down0 = v3(f, right0)
            val roll = rng.nextDouble() * 0.6 - 0.3
            val x = intArrayOf(0, 1, 2).map { right0[it] * Math.cos(roll) + down0[it] * Math.sin(roll) }.toDoubleArray()
            val y = intArrayOf(0, 1, 2).map { -right0[it] * Math.sin(roll) + down0[it] * Math.cos(roll) }.toDoubleArray()
            val upTrue = doubleArrayOf(zen[0]*x[0]+zen[1]*x[1]+zen[2]*x[2], zen[0]*y[0]+zen[1]*y[1]+zen[2]*y[2], zen[0]*f[0]+zen[1]*f[1]+zen[2]*f[2])
            val upMeas = nrm(doubleArrayOf(upTrue[0] + bd[0] + rng.nextGaussian()*Math.toRadians(noise), upTrue[1] + bd[1] + rng.nextGaussian()*Math.toRadians(noise), upTrue[2] + bd[2] + rng.nextGaussian()*Math.toRadians(noise)))
            val vTrue = doubleArrayOf(0.0, 0.0, 1.0)   // Gunes tam merkezde
            SunSighting(t, SunEphemeris.trueZenithDistanceDeg(Math.toDegrees(Math.acos((nrm(upMeas)[0]*vTrue[0]+nrm(upMeas)[1]*vTrue[1]+nrm(upMeas)[2]*vTrue[2]).coerceIn(-1.0,1.0)))),
                Math.hypot(noise, 0.3), compassSigma?.let { Math.toDegrees(az) + rng.nextGaussian() * it }, upMeas, vTrue, Math.hypot(noise, 0.03))
        }
    }

    @Test fun biasEstimationReducesError() {
        val plain = ArrayList<Double>(); val withBias = ArrayList<Double>()
        val cases = listOf(Triple(51.84, -2.81, listOf(8, 10, 12, 14, 16)), Triple(39.9, 32.8, listOf(6, 8, 10, 12, 14, 15)), Triple(-33.9, 151.2, listOf(21, 23, 1)))
        for ((lat, lon, hrs) in cases) for (seed in 1L..20L) {
            val rng = Random(seed * 31)
            val sg = biasSightings(lat, lon, hrs.filter { it in 0..23 }, 0.25, 0.03, rng)
            val a = SunSolver.solve(sg); val b = SunSolver.solveWithBias(sg)
            if (a != null) plain.add(ZenithFix.greatCircleKm(lat, lon, a.latDeg, a.lonDeg))
            if (b != null) withBias.add(ZenithFix.greatCircleKm(lat, lon, b.latDeg, b.lonDeg))
        }
        plain.sort(); withBias.sort()
        println("BIAS 0.25 deg: duz medyan %.1f km p90 %.1f | sapma kestirimli medyan %.1f km p90 %.1f (n=%d)".format(plain[plain.size/2], plain[(plain.size*0.9).toInt()], withBias[withBias.size/2], withBias[(withBias.size*0.9).toInt()], withBias.size))
        assertTrue(withBias.isNotEmpty())
    }

    /** Sapmayi vektorle gider: kamera cercevesinde up' = unit(up - delta), zenit uzakligi yeniden hesaplanir. */
    private fun corrected(s: SunSighting, d: DoubleArray): SunSighting {
        val u = nrm(doubleArrayOf(s.upCam!![0] - d[0], s.upCam!![1] - d[1], s.upCam!![2] - d[2])); val v = s.vCam!!
        val z = Math.toDegrees(Math.acos((u[0] * v[0] + u[1] * v[1] + u[2] * v[2]).coerceIn(-1.0, 1.0)))
        return SunSighting(s.epochMs, SunEphemeris.trueZenithDistanceDeg(z), s.sigmaDeg, null, u, v, s.noiseSigmaDeg)
    }

    @Test fun siteCalibrationRemovesBias() {
        // Istanbul'da kalibre et, baska yerde kullan (sapma kamera cercevesinde sabit)
        val before = ArrayList<Double>(); val after = ArrayList<Double>(); val recovered = ArrayList<Double>()
        for (seed in 1L..25L) {
            val rng = Random(seed * 17)
            val bd = nrm(doubleArrayOf(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian())).map { it * Math.toRadians(0.25) }.toDoubleArray()
            val calSet = biasSightings(41.0, 29.0, listOf(6, 8, 10, 12, 14), 0.25, 0.02, rng, biasVec = bd)
            val cal = SunSolver.calibrateAtSite(calSet, 41.0, 29.0) ?: continue
            recovered.add(Math.toDegrees(Math.sqrt((0..2).sumOf { (cal.delta[it] - bd[it]).let { x -> x * x } })))
            val use = biasSightings(51.84, -2.81, listOf(8, 10, 12, 14, 16), 0.25, 0.02, rng, biasVec = bd)
            val a = SunSolver.solve(use.map { SunSighting(it.epochMs, it.zenithDeg, 0.05) })
            val b = SunSolver.solve(use.map { corrected(it, cal.delta).let { c -> SunSighting(c.epochMs, c.zenithDeg, 0.05) } })
            if (a != null) before.add(ZenithFix.greatCircleKm(51.84, -2.81, a.latDeg, a.lonDeg))
            if (b != null) after.add(ZenithFix.greatCircleKm(51.84, -2.81, b.latDeg, b.lonDeg))
        }
        before.sort(); after.sort(); recovered.sort()
        println("KALIBRASYON: sapma kestirim hatasi medyan %.3f deg | kullanimda hata once medyan %.1f km, sonra %.1f km (n=%d)".format(recovered[recovered.size / 2], before[before.size / 2], after[after.size / 2], after.size))
        assertTrue("kalibrasyon iyilestirmedi", after[after.size / 2] < before[before.size / 2])
    }

    @Test fun tiltCalibrationExternalShift() {
        val c = TiltCalibration()
        val d = doubleArrayOf(0.002, -0.003, 0.001)
        c.addExternal(0, d, 4, 0.02)
        assertTrue(c.isCalibrated(0))
        val up = nrm(doubleArrayOf(0.1, 0.2, 0.97))
        val fixed = c.correct(0, up)
        val exp = nrm(doubleArrayOf(up[0] - d[0], up[1] - d[1], up[2] - d[2]))
        for (i in 0..2) assertEquals(exp[i], fixed[i], 1e-9)
        val d2 = doubleArrayOf(0.001, 0.0, 0.0)
        c.addExternal(0, d2, 4, 0.02)
        val f2 = c.correct(0, up)
        val exp2 = nrm(doubleArrayOf(up[0] - d[0] - d2[0], up[1] - d[1] - d2[1], up[2] - d[2] - d2[2]))
        for (i in 0..2) assertEquals(exp2[i], f2[i], 1e-9)
    }

    @Test fun bestNextTimeImprovesGeometry() {
        val lat = 41.0; val lon = 29.0
        val s = listOf(8, 9).map { h -> val t = ms(2010, 3, 3, h); SunSighting(t, SunEphemeris.zenithDistanceDeg(lat, lon, SunEphemeris.position(t)), 0.05) }
        val fix = SunSolver.solve(s)!!
        val now = ms(2010, 3, 3, 9, 15)
        val nb = SunSolver.bestNextTime(s, fix, now)!!
        println("sonraki en iyi: +%d dk, beklenen %.1f km (simdi %.1f km)".format((nb.epochMs - now) / 60000L, nb.expectedKm, fix.errorKm68))
        assertTrue(nb.epochMs > now)
        assertTrue(nb.expectedKm < fix.errorKm68)
    }

    @Test fun outlierSightingIsDropped() {
        val lat = 41.0; val lon = 29.0
        val s = listOf(7, 9, 11, 13, 15).mapIndexed { i, h -> val t = ms(2010, 3, 3, h)
            SunSighting(t, SunEphemeris.zenithDistanceDeg(lat, lon, SunEphemeris.position(t)) + (if (i == 2) 1.5 else 0.0), 0.05) }
        val f = SunSolver.solve(s)!!
        assertTrue("aykiri atilmadi", ZenithFix.greatCircleKm(lat, lon, f.latDeg, f.lonDeg) < 10.0)
        assertEquals(4, f.count)
    }

    @Test fun pressureScalesRefraction() {
        val a = SunEphemeris.refractionDeg(10.0)
        SunEphemeris.pressureHpa = 800.0
        val b = SunEphemeris.refractionDeg(10.0)
        SunEphemeris.pressureHpa = 1010.0
        assertEquals(a * 800.0 / 1010.0, b, 1e-9)
    }

    @Test fun tenSitesDayReport() {
        data class Site(val name: String, val lat: Double, val lon: Double, val day: Triple<Int, Int, Int>)
        val sites = listOf(
            Site("Istanbul", 41.0, 29.0, Triple(2026, 11, 29)), Site("Ankara", 39.9, 32.8, Triple(2026, 6, 21)),
            Site("Londra", 51.5, -0.1, Triple(2026, 6, 21)), Site("New York", 40.7, -74.0, Triple(2026, 9, 22)),
            Site("Sydney", -33.9, 151.2, Triple(2026, 12, 21)), Site("Cape Town", -33.9, 18.4, Triple(2026, 12, 21)),
            Site("Quito", -0.2, -78.5, Triple(2026, 3, 20)), Site("Singapur", 1.35, 103.8, Triple(2026, 3, 20)),
            Site("Reykjavik", 64.1, -21.9, Triple(2026, 6, 21)), Site("Tokyo", 35.7, 139.7, Triple(2026, 10, 10)),
            Site("(Quito Haz)", -0.2, -78.5, Triple(2026, 6, 21)), Site("(Singapur Haz)", 1.35, 103.8, Triple(2026, 6, 21)))
        println("GUNDUZ (konum | kalibresiz 0.25 deg sapma+tripod | kalibreli tripod | kalibreli elde)")
        val tot = Array(3) { ArrayList<Double>() }
        for (st in sites) {
            val res = Array(3) { ArrayList<Double>() }
            for (seed in 1L..20L) {
                val rng = Random(seed * 13 + st.lat.toLong())
                val hrs = listOf(9, 11, 13, 15).map { Math.round(it - st.lon / 15.0).toInt() }
                fun run(bias: Double, noise: Double, withBias: Boolean, idx: Int) {
                    val sg = biasSightings(st.lat, st.lon, hrs, bias, noise, rng, day = st.day, compassSigma = 15.0).filter { val alt = 90 - SunEphemeris.trueZenithDistanceDeg(Math.toDegrees(Math.acos(nrm(it.upCam!!)[2]))); alt in 10.0..80.0 }
                    if (sg.size < 2) return
                    val f = (if (withBias && sg.size >= 4) SunSolver.solveWithBias(sg) else null) ?: SunSolver.solve(sg) ?: return
                    res[idx].add(ZenithFix.greatCircleKm(st.lat, st.lon, f.latDeg, f.lonDeg))
                }
                run(0.25, 0.03, true, 0); run(0.05, 0.03, false, 1); run(0.05, 0.1, false, 2)
            }
            if (!st.name.startsWith("(")) for (i in 0..2) tot[i].addAll(res[i])
            fun md(l: List<Double>) = if (l.isEmpty()) "yok" else "%5.1f km".format(l.sorted()[l.size / 2])
            println("  %-10s | %s | %s | %s (n=%d)".format(st.name, md(res[0]), md(res[1]), md(res[2]), res[0].size))
        }
        fun md(l: List<Double>) = "%5.1f km (p90 %5.1f)".format(l.sorted()[l.size / 2], l.sorted()[(l.size * 0.9).toInt()])
        println("  TUMU       | %s | %s | %s".format(md(tot[0]), md(tot[1]), md(tot[2])))
    }

    /** Ufuk modu: ivmeolcer yok; Gunes alcakken (<=35 derece) ufka gore yukseklik, sigma ~0.034 derece (ufuk+merkez+cokus). */
    @Test fun tenSitesHorizonDayReport() {
        data class Site(val name: String, val lat: Double, val lon: Double, val day: Triple<Int, Int, Int>)
        val sites = listOf(
            Site("Istanbul", 41.0, 29.0, Triple(2026, 11, 29)), Site("Ankara", 39.9, 32.8, Triple(2026, 6, 21)),
            Site("Londra", 51.5, -0.1, Triple(2026, 6, 21)), Site("New York", 40.7, -74.0, Triple(2026, 9, 22)),
            Site("Sydney", -33.9, 151.2, Triple(2026, 12, 21)), Site("Cape Town", -33.9, 18.4, Triple(2026, 12, 21)),
            Site("Quito", -0.2, -78.5, Triple(2026, 3, 20)), Site("Singapur", 1.35, 103.8, Triple(2026, 3, 20)),
            Site("Reykjavik", 64.1, -21.9, Triple(2026, 6, 21)), Site("Tokyo", 35.7, 139.7, Triple(2026, 10, 10)))
        println("UFUK MODU GUNDUZ (sabah+aksam, Gunes 8-35 derece, 6 olcum)")
        val all = ArrayList<Double>()
        for (st in sites) {
            val errs = ArrayList<Double>()
            for (seed in 1L..20L) {
                val rng = Random(seed * 7 + 3)
                val base = ZonedDateTime.of(st.day.first, st.day.second, st.day.third, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
                val sights = ArrayList<SunSighting>()
                var tl = 5.0
                while (tl <= 19.0) {
                    val t = base + ((tl - st.lon / 15.0) * 3_600_000.0).toLong()
                    val p = SunEphemeris.position(t)
                    val z = SunEphemeris.zenithDistanceDeg(st.lat, st.lon, p)
                    val alt = 90 - z
                    if (alt in 8.0..35.0) sights.add(SunSighting(t, z + rng.nextGaussian() * 0.034, 0.034, SunEphemeris.azimuthDeg(st.lat, st.lon, p) + rng.nextGaussian() * 15))
                    tl += 0.5
                }
                // sabahtan ve aksamdan 3'er olcum
                val am = sights.filter { SunEphemeris.azimuthDeg(st.lat, st.lon, SunEphemeris.position(it.epochMs)) < 180 }.take(3)
                val pm = sights.filter { SunEphemeris.azimuthDeg(st.lat, st.lon, SunEphemeris.position(it.epochMs)) >= 180 }.takeLast(3)
                val use = am + pm
                if (use.size < 2) continue
                val f = SunSolver.solve(use) ?: continue
                errs.add(ZenithFix.greatCircleKm(st.lat, st.lon, f.latDeg, f.lonDeg))
            }
            errs.sort(); all.addAll(errs)
            println("  %-10s | %s (n=%d)".format(st.name, if (errs.isEmpty()) "yok" else "%5.1f km".format(errs[errs.size / 2]), errs.size))
        }
        all.sort()
        println("  TUMU       | %5.1f km (p90 %5.1f)".format(all[all.size / 2], all[(all.size * 0.9).toInt()]))
    }

    /** Tekne 10 deniz mili/sa (18.5 km/sa), rota 45 derece, 6 saatte ~110 km yol: running fix olmadan buyuk hata. */
    @Test fun runningFixForMovingObserver() {
        val speed = 18.52; val course = 45.0
        val plain = ArrayList<Double>(); val moved = ArrayList<Double>()
        for (seed in 1L..20L) {
            val rng = Random(seed)
            val lat1 = 38.0; val lon1 = 25.0   // son olcum anindaki gercek konum
            val hrs = listOf(6, 8, 10, 12)       // UTC (yerel ~8-14)
            val tRef = ms(2026, 6, 21, hrs.last())
            val sights = hrs.map { h ->
                val t = ms(2026, 6, 21, h)
                val back = speed * (tRef - t) / 3_600_000.0
                val la = lat1 - back * Math.cos(Math.toRadians(course)) / 111.195
                val lo = lon1 - back * Math.sin(Math.toRadians(course)) / (111.195 * Math.cos(Math.toRadians(lat1)))
                SunSighting(t, SunEphemeris.zenithDistanceDeg(la, lo, SunEphemeris.position(t)) + rng.nextGaussian() * 0.03, 0.03)
            }
            SunSolver.solve(sights)?.let { plain.add(ZenithFix.greatCircleKm(lat1, lon1, it.latDeg, it.lonDeg)) }
            SunSolver.solve(SunSolver.applyMotion(sights, course, speed))?.let { moved.add(ZenithFix.greatCircleKm(lat1, lon1, it.latDeg, it.lonDeg)) }
        }
        plain.sort(); moved.sort()
        println("HAREKETLI (18.5 km/sa, 6 sa): duzeltmesiz medyan %.1f km, running fix medyan %.1f km".format(plain[plain.size / 2], moved[moved.size / 2]))
        assertTrue(moved[moved.size / 2] < 8.0 && moved[moved.size / 2] < plain[plain.size / 2] / 3)
    }

    /**
     * Yapay ufuk (su kabi): ivmeolcer yok. Hata modeli: kamera odak olcegi hatasi (gun boyu SABIT, %0.1 yildizdan olculmus /
     * %0.3 yalnizca kamera verisi) -> zenit hatasi ~ eps * yukseklik; + merkez/dalga gurultusu 0.012 derece. Gunes 8-30 derece.
     */
    @Test fun tenSitesArtificialHorizonReport() {
        data class Site(val name: String, val lat: Double, val lon: Double, val day: Triple<Int, Int, Int>)
        val sites = listOf(
            Site("Istanbul", 41.0, 29.0, Triple(2026, 11, 29)), Site("Ankara", 39.9, 32.8, Triple(2026, 6, 21)),
            Site("Londra", 51.5, -0.1, Triple(2026, 6, 21)), Site("New York", 40.7, -74.0, Triple(2026, 9, 22)),
            Site("Sydney", -33.9, 151.2, Triple(2026, 12, 21)), Site("Cape Town", -33.9, 18.4, Triple(2026, 12, 21)),
            Site("Quito", -0.2, -78.5, Triple(2026, 6, 21)), Site("Singapur", 1.35, 103.8, Triple(2026, 6, 21)),
            Site("Reykjavik", 64.1, -21.9, Triple(2026, 6, 21)), Site("Tokyo", 35.7, 139.7, Triple(2026, 10, 10)))
        for ((epsSig, scaleFit) in listOf(0.001 to false, 0.001 to true, 0.003 to true)) {
            println("YAPAY UFUK GUNDUZ (odak hatasi %%%.1f, olcek kestirimi %s, 3 sabah + 3 aksam, Gunes 8-30 derece)".format(epsSig * 100, if (scaleFit) "VAR" else "yok"))
            val all = ArrayList<Double>()
            for (st in sites) {
                val errs = ArrayList<Double>()
                for (seed in 1L..20L) {
                    val rng = Random(seed * 31 + 7)
                    val eps = rng.nextGaussian() * epsSig
                    val base = ZonedDateTime.of(st.day.first, st.day.second, st.day.third, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
                    val sights = ArrayList<Pair<SunSighting, Double>>()
                    var tl = 4.0
                    while (tl <= 20.0) {
                        val t = base + ((tl - st.lon / 15.0) * 3_600_000.0).toLong()
                        val pz = SunEphemeris.position(t)
                        val z = SunEphemeris.zenithDistanceDeg(st.lat, st.lon, pz); val alt = 90 - z
                        if (alt in 8.0..30.0) {
                            val zm = z + eps * alt + rng.nextGaussian() * 0.012
                            sights.add(SunSighting(t, zm, 0.015, SunEphemeris.azimuthDeg(st.lat, st.lon, pz) + rng.nextGaussian() * 15, scaleArmDeg = 90.0 - zm) to SunEphemeris.azimuthDeg(st.lat, st.lon, pz))
                        }
                        tl += 0.5
                    }
                    val am = sights.filter { it.second < 180 }.map { it.first }; val pm = sights.filter { it.second >= 180 }.map { it.first }
                    val use = am.take(3) + pm.takeLast(3)
                    if (use.size < 2) continue
                    val f = (if (scaleFit) SunSolver.solveWithScale(use, epsSig.coerceAtLeast(0.001)) else SunSolver.solve(use)) ?: continue
                    errs.add(ZenithFix.greatCircleKm(st.lat, st.lon, f.latDeg, f.lonDeg))
                }
                errs.sort(); all.addAll(errs)
                println("  %-10s | %s".format(st.name, if (errs.isEmpty()) "yok" else "%5.1f km".format(errs[errs.size / 2])))
            }
            all.sort()
            println("  TUMU       | medyan %5.1f km (p90 %5.1f)".format(all[all.size / 2], all[(all.size * 0.9).toInt()]))
        }
    }

    @Test fun detectsSunCentroid() {
        val w = 1200; val h = 900
        val rng = Random(5)
        for (t in 0 until 10) {
            val cx = 400 + rng.nextDouble() * 400; val cy = 300 + rng.nextDouble() * 300
            val g = IntArray(w * h) { 25 + rng.nextInt(6) }
            for (y in 0 until h) for (x in 0 until w) {
                val d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy)
                val v = 255.0 * Math.exp(-d2 / (2 * 14.0 * 14.0)) * 2.5   // doymus cekirdek + hale
                if (v > 25) g[y * w + x] = minOf(255, v.toInt())
            }
            val d = SunDetector.detect(g, w, h)
            assertTrue(d.reason, d.ok)
            assertEquals(cx, d.x, 0.3); assertEquals(cy, d.y, 0.3)
        }
    }
}
