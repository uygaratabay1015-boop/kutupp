package com.kutup.navigasyon

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.*

class StarPlateSolverTest {
    companion object {
        val catalog: StarCatalog by lazy { StarCatalog.load(File("src/main/assets/star_catalog_j2000.bin").inputStream()) }
        val solver: StarPlateSolver by lazy { StarPlateSolver(catalog) }
    }

    private fun randomRotation(rng: Random): Array<DoubleArray> {
        // rastgele birim kuaterniyon
        var q = DoubleArray(4) { rng.nextGaussian() }
        val n = sqrt(q.sumOf { it * it }); q = DoubleArray(4) { q[it] / n }
        val (x, y, z, w) = q.toList()
        return arrayOf(
            doubleArrayOf(1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)),
            doubleArrayOf(2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)),
            doubleArrayOf(2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y))
        )
    }

    /** Sentetik kare: gercek R, gercek fov. Tespit siniri, dusme ve yalanci yildiz. */
    private fun synth(rng: Random, r: Array<DoubleArray>, fovDeg: Double, w: Int, h: Int, detMag: Float,
                      noisePx: Double, dropFrac: Double, falseCount: Int, k1: Double = 0.0): List<Star> {
        val f = (max(w, h) / 2.0) / tan(Math.toRadians(fovDeg) / 2)
        val out = ArrayList<Star>()
        for (i in 0 until catalog.size) {
            if (catalog.mag[i] > detMag || rng.nextDouble() < dropFrac) continue
            val v = doubleArrayOf(catalog.vec[3 * i], catalog.vec[3 * i + 1], catalog.vec[3 * i + 2])
            // cam = R^T cel
            val cam = DoubleArray(3) { k -> r[0][k] * v[0] + r[1][k] * v[1] + r[2][k] * v[2] }
            if (cam[2] <= 0.05) continue
            val au = cam[0] / cam[2]; val bu = cam[1] / cam[2]
            var ad = au; var bd = bu
            if (k1 != 0.0) repeat(30) { val sc = 1.0 + k1 * (ad * ad + bd * bd); ad = au / sc; bd = bu / sc }
            val x = (w - 1) / 2.0 + f * ad + rng.nextGaussian() * noisePx
            val y = (h - 1) / 2.0 + f * bd + rng.nextGaussian() * noisePx
            if (x < 0 || y < 0 || x >= w || y >= h) continue
            out.add(Star(x.toFloat(), y.toFloat(), (10.0.pow(-0.4 * catalog.mag[i])).toFloat()))
        }
        repeat(falseCount) { out.add(Star((rng.nextDouble() * w).toFloat(), (rng.nextDouble() * h).toFloat(), (rng.nextDouble() * 0.05).toFloat())) }
        return out
    }

    private fun angleDeg(a: Array<DoubleArray>, b: Array<DoubleArray>): Double {
        // iki donusum arasindaki aci
        var tr = 0.0
        for (i in 0 until 3) for (j in 0 until 3) tr += a[i][j] * b[i][j]
        return Math.toDegrees(acos(((tr - 1) / 2).coerceIn(-1.0, 1.0)))
    }

    @Test fun catalogLoads() {
        assertTrue(catalog.size > 2500)
        assertEquals(-1.44, catalog.mag[0].toDouble(), 0.01) // Sirius
    }

    @Test fun solvesRandomSkiesWithFovError() {
        val rng = Random(42)
        val times = ArrayList<Double>(); var ok = 0; var total = 0; var worst = 0.0; val rms = ArrayList<Double>()
        for (trial in 0 until 16) {
            val r = randomRotation(rng)
            val fov = 50.0 + rng.nextDouble() * 30.0
            val w = 4000; val h = 3000
            val stars = synth(rng, r, fov, w, h, detMag = 4.8f, noisePx = 0.5, dropFrac = 0.2, falseCount = 6)
            if (stars.count { it.brightness > 0.06f } < 6) continue // bos gokyuzu bolgesi: test disi
            total++
            val guess = fov * (1.0 + (rng.nextDouble() - 0.5) * 0.08) // +-%4
            val t0 = System.nanoTime()
            val sol = solver.solve(stars, w, h, guess)
            times.add((System.nanoTime() - t0) / 1e6)
            if (sol != null) {
                val err = angleDeg(sol.celFromCam, r)
                if (err < 0.1) ok++
                worst = max(worst, err); rms.add(sol.rmsDeg)
                assertEquals(fov, sol.longSideFovDeg, fov * 0.01)
            }
        }
        println("sure ms: medyan ${times.sorted()[times.size/2].toInt()}, maks ${times.max().toInt()}")
        println("COZUM: $ok/$total basarili, en kotu aci hatasi ${"%.4f".format(worst)} derece, medyan rms ${"%.4f".format(rms.sorted()[rms.size / 2])}")
        assertTrue("basari orani dusuk: $ok/$total", ok >= total * 0.9)
        assertTrue("yanlis cozum", worst < 0.15)
    }

    @Test fun distortionIsEstimated() {
        val rng = Random(99)
        val errNo = ArrayList<Double>(); val errYes = ArrayList<Double>(); val ks = ArrayList<Double>()
        for (trial in 0 until 10) {
            val r = randomRotation(rng); val fov = 70.0
            val w = 4000; val h = 3000
            val stars = synth(rng, r, fov, w, h, detMag = 5.2f, noisePx = 0.3, dropFrac = 0.1, falseCount = 4, k1 = -0.04)
            if (stars.count { it.brightness > 0.06f } < 8) continue
            val sol = solver.solve(stars, w, h, fov * 1.02) ?: continue
            errYes.add(angleDeg(sol.celFromCam, r)); ks.add(sol.k1)
            println("k1 tahmini %.4f (gercek -0.04), aci hatasi %.4f derece, rms %.4f".format(sol.k1, errYes.last(), sol.rmsDeg))
        }
        assertTrue("cozum yok", errYes.size >= 5)
        assertTrue("distorsiyonlu karede hata buyuk: ${errYes.max()}", errYes.max() < 0.08)
    }

    @Test fun rejectsRandomNoise() {
        val rng = Random(7)
        val w = 4000; val h = 3000
        var wrong = 0
        repeat(3) {
            val stars = List(25) { Star((rng.nextDouble() * w).toFloat(), (rng.nextDouble() * h).toFloat(), rng.nextFloat()) }
            val t0 = System.nanoTime(); if (solver.solve(stars, w, h, 65.0, maxMillis = 6000) != null) wrong++
            println("gurultu cozumu ms: ${(System.nanoTime() - t0) / 1e6}")
        }
        assertEquals("gurultu yanlis cozulmemeli", 0, wrong)
    }

    /** Zor kosullar: az yildiz, yuksek centroid gurultusu, cok yalanci yildiz, FOV hatasi. Yanlis cozum olmamali. */
    @Test fun harshConditionsNeverWrong() {
        val rng = Random(2026)
        data class Case(val detMag: Float, val noise: Double, val drop: Double, val falseN: Int, val fovErr: Double)
        val cases = listOf(Case(4.2f, 0.5, 0.3, 5, 0.04), Case(4.0f, 1.5, 0.3, 15, 0.05), Case(3.8f, 1.0, 0.2, 10, 0.05), Case(5.2f, 1.0, 0.4, 30, 0.04))
        for (c in cases) {
            var ok = 0; var wrong = 0; var none = 0; var n = 0
            for (trial in 0 until 12) {
                val r = randomRotation(rng); val fov = 55.0 + rng.nextDouble() * 20
                val stars = synth(rng, r, fov, 4000, 3000, c.detMag, c.noise, c.drop, c.falseN)
                n++
                val sol = solver.solve(stars, 4000, 3000, fov * (1 + (rng.nextDouble() - 0.5) * 2 * c.fovErr), maxMillis = 4000)
                if (sol == null) none++ else if (angleDeg(sol.celFromCam, r) < 0.1) ok++ else wrong++
            }
            println("ZOR $c -> dogru $ok, yanlis $wrong, cozumsuz $none / $n")
            assertEquals("yanlis cozum: $c", 0, wrong)
        }
    }

    /** Uctan uca: bilinen konum+saat -> kamera yonelimi -> sentetik yildizlar -> cozucu -> ZenithFix -> konum. */
    @Test fun endToEndLocation() {
        val rng = Random(99)
        val locator = ZenithLocator(solver)
        var worst = 0.0; var n = 0
        repeat(12) {
            val r = randomRotation(rng)
            val pitch = 50.0 + rng.nextDouble() * 25; val roll = (rng.nextDouble() - 0.5) * 6
            val up = ZenithFix.upFromTilt(pitch, roll)
            val epoch = 1_795_000_000_000L + (rng.nextDouble() * 3e7).toLong()
            val truth = ZenithFix.solvePosition(r, up, epoch)
            val fov = 62.0 + rng.nextDouble() * 10
            val stars = synth(rng, r, fov, 4000, 3000, 4.6f, 0.6, 0.25, 8)
            if (stars.count { it.brightness > 0.06f } < 9) return@repeat
            val out = locator.locate(stars, 4000, 3000, fov * 1.03, pitch, roll, epoch, 0.3, 1.0)
            n++
            assertTrue(out.message, out.ok)
            val km = ZenithFix.greatCircleKm(truth.latitudeDeg, truth.longitudeDeg, out.latitudeDeg, out.longitudeDeg)
            worst = max(worst, km)
        }
        println("UCTAN UCA: $n kare, en kotu konum hatasi ${"%.2f".format(worst)} km (sensor hatasi hariç)")
        assertTrue(n >= 6); assertTrue("fazla hata $worst km", worst < 3.0)
    }

    @Test fun errorEstimateMatchesBudget() {
        val (e68, e95) = ZenithLocator.estimateErrorKm(41.0, 0.3, 1.0, 0.02)
        assertTrue("e68=$e68", e68 in 40.0..70.0)
        assertTrue(e95 > e68)
    }

    /** Dunya capinda gece: rastgele enlem/boylam/saat/yon -> gercek konumdan kamera yonelimi -> yildizlar -> konum. */
    @Test fun worldwideNightSweep() {
        val rng = Random(1234)
        val locator = ZenithLocator(solver)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
        fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }
        data class Scenario(val name: String, val tiltSigma: Double)
        for (sc in listOf(Scenario("tripod 0.05°", 0.05), Scenario("dikkatli el 0.15°", 0.15), Scenario("normal el 0.4°", 0.4))) {
            val errs = ArrayList<Double>(); var failed = 0; var total = 0
            for (trial in 0 until 150) {
                val lat = Math.toDegrees(asin(rng.nextDouble() * 2 - 1))
                val lon = rng.nextDouble() * 360 - 180
                val day0 = 1_795_000_000_000L + (rng.nextDouble() * 365 * 86400e3).toLong()
                val localHour = 21.0 + rng.nextDouble() * 6.0
                val epoch = day0 - day0 % 86_400_000L + ((localHour - lon / 15.0) * 3_600_000.0).toLong()
                val pitch = 55.0 + rng.nextDouble() * 20; val roll = (rng.nextDouble() - 0.5) * 6
                val az = rng.nextDouble() * 2 * PI
                val jd = ZenithFix.julianDateUtc(epoch)
                val lst = Math.toRadians(lon) + ZenithFix.greenwichApparentSiderealTime(jd)
                val la = Math.toRadians(lat)
                val east = doubleArrayOf(-sin(lst), cos(lst), 0.0)
                val north = doubleArrayOf(-sin(la) * cos(lst), -sin(la) * sin(lst), cos(la))
                val upW = doubleArrayOf(cos(la) * cos(lst), cos(la) * sin(lst), sin(la))
                val p = Math.toRadians(pitch); val rr = Math.toRadians(roll)
                val b = DoubleArray(3) { cos(p) * (sin(az) * east[it] + cos(az) * north[it]) + sin(p) * upW[it] }
                val w = unit(DoubleArray(3) { (upW[it] - sin(p) * b[it]) / cos(p) })
                val q = cross(b, w)
                val x = DoubleArray(3) { -sin(rr) * w[it] + cos(rr) * q[it] }
                val y = DoubleArray(3) { -cos(rr) * w[it] - sin(rr) * q[it] }
                val pn = ZenithFix.precessionNutationMatrix(jd) // td = P * icrs  -> icrs = P^T td
                fun toIcrs(v: DoubleArray) = DoubleArray(3) { i -> pn[0][i] * v[0] + pn[1][i] * v[1] + pn[2][i] * v[2] }
                val xi = toIcrs(x); val yi = toIcrs(y); val zi = toIcrs(b)
                val r = Array(3) { i -> doubleArrayOf(xi[i], yi[i], zi[i]) }
                val fov = 60.0 + rng.nextDouble() * 15
                val stars = synth(rng, r, fov, 4000, 3000, 4.6f, 0.7, 0.25, 8)
                // sensor egim hatasi: rastgele 2B
                val ang = rng.nextDouble() * 2 * PI; val mag = abs(rng.nextGaussian()) * sc.tiltSigma
                val dp = pitch + mag * cos(ang)
                val dr = roll + mag * sin(ang)
                total++
                val out = locator.locate(stars, 4000, 3000, fov * (1 + (rng.nextDouble() - .5) * .08), dp, dr,
                    epoch + (rng.nextGaussian() * 1000).toLong(), sc.tiltSigma, 1.0, maxSolveMillis = 5000)
                if (!out.ok) { failed++; continue }
                errs.add(ZenithFix.greatCircleKm(lat, lon, out.latitudeDeg, out.longitudeDeg))
            }
            errs.sort()
            fun pc(q: Double) = errs[min(errs.size - 1, (q * errs.size).toInt())]
            println("DUNYA ${sc.name}: ${total - failed}/$total cozuldu | medyan %.1f km, %%68 %.1f km, %%95 %.1f km, maks %.1f km".format(pc(.5), pc(.68), pc(.95), errs.last()))
        }
    }

    @Test fun tenSitesNightReport() {
        val rng = Random(777)
        val locator = ZenithLocator(solver)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
        fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }
        val sites = listOf("Istanbul" to (41.0 to 29.0), "Ankara" to (39.9 to 32.8), "Londra" to (51.5 to -0.1), "New York" to (40.7 to -74.0),
            "Sydney" to (-33.9 to 151.2), "Cape Town" to (-33.9 to 18.4), "Quito" to (-0.2 to -78.5), "Singapur" to (1.35 to 103.8),
            "Reykjavik" to (64.1 to -21.9), "Tokyo" to (35.7 to 139.7))
        val sigmas = listOf(0.05, 0.15, 0.4)
        println("GECE (konum | tripod+kalibre 0.05 | dikkatli el 0.15 | normal el 0.4)  [medyan km, cozulen/deneme]")
        val all = Array(3) { ArrayList<Double>() }
        for ((name, ll) in sites) {
            val cols = ArrayList<String>()
            for ((si, sg) in sigmas.withIndex()) {
                val errs = ArrayList<Double>(); var total = 0
                for (trial in 0 until 12) {
                    val lat = ll.first; val lon = ll.second
                    val day0 = 1_795_000_000_000L + (rng.nextDouble() * 365 * 86400e3).toLong()
                    val localHour = 21.0 + rng.nextDouble() * 6.0
                    val epoch = day0 - day0 % 86_400_000L + ((localHour - lon / 15.0) * 3_600_000.0).toLong()
                    val pitch = 55.0 + rng.nextDouble() * 20; val roll = (rng.nextDouble() - 0.5) * 6
                    val az = rng.nextDouble() * 2 * PI
                    val jd = ZenithFix.julianDateUtc(epoch)
                    val lst = Math.toRadians(lon) + ZenithFix.greenwichApparentSiderealTime(jd)
                    val la = Math.toRadians(lat)
                    val east = doubleArrayOf(-sin(lst), cos(lst), 0.0)
                    val north = doubleArrayOf(-sin(la) * cos(lst), -sin(la) * sin(lst), cos(la))
                    val upW = doubleArrayOf(cos(la) * cos(lst), cos(la) * sin(lst), sin(la))
                    val p = Math.toRadians(pitch); val rr = Math.toRadians(roll)
                    val b = DoubleArray(3) { cos(p) * (sin(az) * east[it] + cos(az) * north[it]) + sin(p) * upW[it] }
                    val w = unit(DoubleArray(3) { (upW[it] - sin(p) * b[it]) / cos(p) })
                    val q = cross(b, w)
                    val x = DoubleArray(3) { -sin(rr) * w[it] + cos(rr) * q[it] }
                    val y = DoubleArray(3) { -cos(rr) * w[it] - sin(rr) * q[it] }
                    val pn = ZenithFix.precessionNutationMatrix(jd)
                    fun toIcrs(v: DoubleArray) = DoubleArray(3) { i -> pn[0][i] * v[0] + pn[1][i] * v[1] + pn[2][i] * v[2] }
                    val xi = toIcrs(x); val yi = toIcrs(y); val zi = toIcrs(b)
                    val r = Array(3) { i -> doubleArrayOf(xi[i], yi[i], zi[i]) }
                    val fov = 60.0 + rng.nextDouble() * 15
                    val stars = synth(rng, r, fov, 4000, 3000, 4.6f, 0.7, 0.25, 8)
                    val ang = rng.nextDouble() * 2 * PI; val mag = abs(rng.nextGaussian()) * sg
                    total++
                    val out = locator.locate(stars, 4000, 3000, fov * (1 + (rng.nextDouble() - .5) * .08), pitch + mag * cos(ang), roll + mag * sin(ang),
                        epoch + (rng.nextGaussian() * 1000).toLong(), sg, 1.0, maxSolveMillis = 5000)
                    if (out.ok) errs.add(ZenithFix.greatCircleKm(lat, lon, out.latitudeDeg, out.longitudeDeg))
                }
                errs.sort(); all[si].addAll(errs)
                cols.add(if (errs.isEmpty()) "yok" else "%6.1f km (%d/%d)".format(errs[errs.size / 2], errs.size, total))
            }
            println("  %-10s | %s".format(name, cols.joinToString(" | ")))
        }
        println("  TUMU       | " + all.joinToString(" | ") { val l = it.sorted(); "%6.1f km (p90 %.1f)".format(l[l.size / 2], l[(l.size * 0.9).toInt()]) })
    }

    /** Optik merkez kaymasi (ana nokta) duzeltilmezse kamera cercevesinde sabit hata; kaydirma ile gider. */
    @Test fun principalPointCorrection() {
        val rng = Random(99)
        val locator = ZenithLocator(solver)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
        fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }
        val off = doubleArrayOf(25.0, -18.0)
        val raw = ArrayList<Double>(); val fixed = ArrayList<Double>()
        for (trial in 0 until 10) {
            val lat = 41.0; val lon = 29.0
            val day0 = 1_795_000_000_000L + (rng.nextDouble() * 365 * 86400e3).toLong()
            val epoch = day0 - day0 % 86_400_000L + ((23.0 - lon / 15.0) * 3_600_000.0).toLong()
            val pitch = 60.0; val roll = 1.0; val az = rng.nextDouble() * 2 * PI
            val jd = ZenithFix.julianDateUtc(epoch)
            val lst = Math.toRadians(lon) + ZenithFix.greenwichApparentSiderealTime(jd)
            val la = Math.toRadians(lat)
            val east = doubleArrayOf(-sin(lst), cos(lst), 0.0)
            val north = doubleArrayOf(-sin(la) * cos(lst), -sin(la) * sin(lst), cos(la))
            val upW = doubleArrayOf(cos(la) * cos(lst), cos(la) * sin(lst), sin(la))
            val p = Math.toRadians(pitch); val rr = Math.toRadians(roll)
            val b = DoubleArray(3) { cos(p) * (sin(az) * east[it] + cos(az) * north[it]) + sin(p) * upW[it] }
            val w = unit(DoubleArray(3) { (upW[it] - sin(p) * b[it]) / cos(p) })
            val q = cross(b, w)
            val x = DoubleArray(3) { -sin(rr) * w[it] + cos(rr) * q[it] }
            val y = DoubleArray(3) { -cos(rr) * w[it] - sin(rr) * q[it] }
            val pn = ZenithFix.precessionNutationMatrix(jd)
            fun toIcrs(v: DoubleArray) = DoubleArray(3) { i -> pn[0][i] * v[0] + pn[1][i] * v[1] + pn[2][i] * v[2] }
            val xi = toIcrs(x); val yi = toIcrs(y); val zi = toIcrs(b)
            val r = Array(3) { i -> doubleArrayOf(xi[i], yi[i], zi[i]) }
            // gercek kamera: optik merkez goruntu merkezinden 'off' kadar kayik
            val stars = synth(rng, r, 66.0, 4000, 3000, 4.6f, 0.3, 0.2, 5).map { Star((it.x + off[0]).toFloat(), (it.y + off[1]).toFloat(), it.brightness) }
            for ((list, st) in listOf(raw to stars, fixed to OpticalCenter.shiftStars(stars, off))) {
                val out = locator.locate(st, 4000, 3000, 66.0, pitch, roll, epoch, 0.05, 1.0, maxSolveMillis = 5000)
                if (out.ok) list.add(ZenithFix.greatCircleKm(lat, lon, out.latitudeDeg, out.longitudeDeg))
            }
        }
        raw.sort(); fixed.sort()
        println("OPTIK MERKEZ (25,-18 px): duzeltmesiz medyan %.1f km, duzeltmeli medyan %.1f km".format(raw[raw.size / 2], fixed[fixed.size / 2]))
        assertTrue(fixed[fixed.size / 2] < raw[raw.size / 2] / 3)
    }

    /** Gercekci gorunur yildizlar: yillik aberasyon + atmosfer kirilmasi uygulanmis, ufkun ustundekiler. */
    private fun apparentStars(rng: Random, r: Array<DoubleArray>, zI: DoubleArray, epoch: Long, fovDeg: Double, w: Int, h: Int,
                              detMag: Float, noisePx: Double, minAltDeg: Double, withPlanets: Boolean = false): List<Star> {
        val f = (max(w, h) / 2.0) / tan(Math.toRadians(fovDeg) / 2)
        val jd = epoch / 86_400_000.0 + 2440587.5; val n = jd - 2451545.0
        val g = Math.toRadians(357.528 + 0.9856003 * n)
        val lam = Math.toRadians(280.460 + 0.9856474 * n + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val eps = Math.toRadians(23.4393); val bb = 29.78 / 299_792.458
        val beta = doubleArrayOf(bb * sin(lam), -bb * cos(lam) * cos(eps), -bb * cos(lam) * sin(eps))
        val out = ArrayList<Star>()
        val pls = if (withPlanets) PlanetCatalog.at(epoch, detMag.toDouble()) else emptyList()
        for (i in 0 until catalog.size + pls.size) {
            val isPl = i >= catalog.size
            val magI = if (isPl) pls[i - catalog.size].mag else catalog.mag[i]
            if (magI > detMag) continue
            var v = if (isPl) pls[i - catalog.size].vec.copyOf() else doubleArrayOf(catalog.vec[3 * i], catalog.vec[3 * i + 1], catalog.vec[3 * i + 2])
            val d = v[0] * beta[0] + v[1] * beta[1] + v[2] * beta[2]
            v = doubleArrayOf(v[0] + beta[0] - d * v[0], v[1] + beta[1] - d * v[1], v[2] + beta[2] - d * v[2]).let { q -> val l = sqrt(q.sumOf { it * it }); DoubleArray(3) { q[it] / l } }
            val sa = v[0] * zI[0] + v[1] * zI[1] + v[2] * zI[2]
            val alt = Math.toDegrees(asin(sa.coerceIn(-1.0, 1.0)))
            if (alt < minAltDeg) continue
            val rho = Math.toRadians(1.02 / tan(Math.toRadians(alt + 10.3 / (alt + 5.11))) / 60.0 * SunEphemeris.weatherScale())
            val t = DoubleArray(3) { zI[it] - sa * v[it] }; val tn = sqrt(t.sumOf { it * it })
            val va = DoubleArray(3) { v[it] * cos(rho) + sin(rho) * t[it] / tn }
            val cam = DoubleArray(3) { k -> r[0][k] * va[0] + r[1][k] * va[1] + r[2][k] * va[2] }
            if (cam[2] <= 0.05) continue
            val x = (w - 1) / 2.0 + f * cam[0] / cam[2] + rng.nextGaussian() * noisePx
            val y = (h - 1) / 2.0 + f * cam[1] / cam[2] + rng.nextGaussian() * noisePx
            if (x < 0 || y < 0 || x >= w || y >= h) continue
            out.add(Star(x.toFloat(), y.toFloat(), (10.0.pow(-0.4 * magI)).toFloat()))
        }
        return out
    }

    /** Alacakaranlik: parlak yildizlar (<= kadir 3) + ufuk ayni karede; ivmeolcer yok. Sensor (el 0.15 derece) ile kiyas. */
    @Test fun twilightHorizonStarFix() {
        val rng = Random(2024)
        val locator = ZenithLocator(solver)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
        fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }
        val sites = listOf(41.0 to 29.0, 51.5 to -0.1, -33.9 to 18.4, 1.35 to 103.8, 64.1 to -21.9, 35.7 to 139.7, 40.7 to -74.0, -33.9 to 151.2)
        val hz = ArrayList<Double>(); val sens = ArrayList<Double>(); var tried = 0; var solved = 0
        val w = 4000; val h = 3000
        for ((lat, lon) in sites) for (trial in 0 until 6) {
            val day0 = 1_795_000_000_000L + (rng.nextDouble() * 365 * 86400e3).toLong()
            val epoch = day0 - day0 % 86_400_000L + ((19.0 + rng.nextDouble() - lon / 15.0) * 3_600_000.0).toLong()
            val pitch = 10.0 + rng.nextDouble() * 8; val roll = (rng.nextDouble() - 0.5) * 6
            val az = rng.nextDouble() * 2 * PI
            val jd = ZenithFix.julianDateUt1(epoch)
            val lst = Math.toRadians(lon) + ZenithFix.greenwichApparentSiderealTime(jd)
            val la = Math.toRadians(lat)
            val east = doubleArrayOf(-sin(lst), cos(lst), 0.0)
            val north = doubleArrayOf(-sin(la) * cos(lst), -sin(la) * sin(lst), cos(la))
            val upW = doubleArrayOf(cos(la) * cos(lst), cos(la) * sin(lst), sin(la))
            val p = Math.toRadians(pitch); val rr = Math.toRadians(roll)
            val b = DoubleArray(3) { cos(p) * (sin(az) * east[it] + cos(az) * north[it]) + sin(p) * upW[it] }
            val ww = unit(DoubleArray(3) { (upW[it] - sin(p) * b[it]) / cos(p) })
            val q = cross(b, ww)
            val x = DoubleArray(3) { -sin(rr) * ww[it] + cos(rr) * q[it] }
            val y = DoubleArray(3) { -cos(rr) * ww[it] - sin(rr) * q[it] }
            val pn = ZenithFix.precessionNutationMatrix(ZenithFix.julianDateTt(epoch))
            fun toIcrs(v: DoubleArray) = DoubleArray(3) { i -> pn[0][i] * v[0] + pn[1][i] * v[1] + pn[2][i] * v[2] }
            val xi = toIcrs(x); val yi = toIcrs(y); val zi = toIcrs(b); val zI = toIcrs(upW)
            val r = Array(3) { i -> doubleArrayOf(xi[i], yi[i], zi[i]) }
            val fov = 66.0
            val stars = apparentStars(rng, r, zI, epoch, fov, w, h, 3.0f, 0.5, 3.0) +
                List(4) { Star((rng.nextDouble() * w).toFloat(), (rng.nextDouble() * h * 0.5).toFloat(), 0.01f) }
            // gercek ufuk (cokus 2 m) piksel dogrusu: up.ray = -sin(dip)
            val upCam = doubleArrayOf(upW.indices.sumOf { upW[it] * x[it] }, upW.indices.sumOf { upW[it] * y[it] }, upW.indices.sumOf { upW[it] * b[it] })
            val dip = HorizonGeometry.dipDeg(2.0); val sd = sin(Math.toRadians(dip))
            val f = (w / 2.0) / tan(Math.toRadians(fov / 2))
            fun yAt(px: Double): Double {
                var lo = 0.0; var hi = h - 1.0
                fun g(py: Double): Double { val v = unit(doubleArrayOf((px - (w - 1) / 2.0) / f, (py - (h - 1) / 2.0) / f, 1.0)); return v[0] * upCam[0] + v[1] * upCam[1] + v[2] * upCam[2] + sd }
                repeat(60) { val m = (lo + hi) / 2; if (g(lo) * g(m) <= 0) hi = m else lo = m }
                return (lo + hi) / 2 + rng.nextGaussian() * 0.3
            }
            val x1 = w * 0.1; val x2 = w * 0.9; val y1 = yAt(x1); val y2 = yAt(x2)
            val a = (y2 - y1) / (x2 - x1)
            val line = HorizonLine(a, y1 - a * x1, 0.5, 60, 70, 0.8)
            tried++
            val o = locator.locateWithHorizon(stars, w, h, fov * 1.03, line, dip, epoch, 1.0, maxSolveMillis = 5000)
            if (o.ok) { solved++; hz.add(ZenithFix.greatCircleKm(lat, lon, o.latitudeDeg, o.longitudeDeg)) }
            if (o.ok && System.getenv("TWDBG") != null) println("  dbg km=%.2f matched=%d used=%d rms=%.4f k1=%.4f fov=%.3f (gercek %.1f) stars=%d pitch=%.1f".format(ZenithFix.greatCircleKm(lat, lon, o.latitudeDeg, o.longitudeDeg), o.plate!!.matchedStars, o.plate!!.usedStars, o.plate!!.rmsDeg, o.plate!!.k1, o.plate!!.longSideFovDeg, fov, stars.size, pitch))
            val ang = rng.nextDouble() * 2 * PI; val mag = abs(rng.nextGaussian()) * 0.15
            val so = locator.locate(stars, w, h, fov * 1.03, pitch + mag * cos(ang), roll + mag * sin(ang), epoch, 0.15, 1.0, maxSolveMillis = 5000)
            if (so.ok) sens.add(ZenithFix.greatCircleKm(lat, lon, so.latitudeDeg, so.longitudeDeg))
        }
        hz.sort(); sens.sort()
        println("ALACAKARANLIK (kadir<=3, pitch 10-18): ufuk+yildiz %d/%d cozuldu, medyan %.2f km, p90 %.2f km | ayni karede el sensoru (0.15) medyan %.1f km".format(
            solved, tried, hz[hz.size / 2], hz[(hz.size * 0.9).toInt()], sens[sens.size / 2]))
        assertTrue(solved >= tried / 2)
        assertTrue(hz[hz.size / 2] < 3.0)
    }

    /** Cok az yildiz (kadir <= 2.3) + gercek gezegenler karede: gezegen bilgisiyle cozum orani. */
    @Test fun twilightPlanetsHelpSparseFields() {
        val rng = Random(77)
        val locator = ZenithLocator(solver)
        fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])
        fun unit(a: DoubleArray): DoubleArray { val n = sqrt(a.sumOf { it * it }); return DoubleArray(3) { a[it] / n } }
        var withP = 0; var withoutP = 0; var tried = 0
        val errsP = ArrayList<Double>()
        val w = 4000; val h = 3000
        for (trial in 0 until 400) {
            val lat = 41.0; val lon = 29.0
            val day0 = 1_795_000_000_000L + (rng.nextDouble() * 365 * 86400e3).toLong()
            val epoch = day0 - day0 % 86_400_000L + ((19.0 + rng.nextDouble() - lon / 15.0) * 3_600_000.0).toLong()
            // gezegen yonune bak (gercekte de en parlak noktaya dogrultulur)
            val pl = PlanetCatalog.at(epoch, 1.0)
            if (pl.isEmpty()) continue
            val jd = ZenithFix.julianDateUt1(epoch)
            val lst = Math.toRadians(lon) + ZenithFix.greenwichApparentSiderealTime(jd)
            val la = Math.toRadians(lat)
            val east = doubleArrayOf(-sin(lst), cos(lst), 0.0)
            val north = doubleArrayOf(-sin(la) * cos(lst), -sin(la) * sin(lst), cos(la))
            val upW = doubleArrayOf(cos(la) * cos(lst), cos(la) * sin(lst), sin(la))
            val pnm = ZenithFix.precessionNutationMatrix(ZenithFix.julianDateTt(epoch))
            // gezegenin tarih ekvatorundaki yonu -> azimut/yukseklik
            val pv = pl[0].vec; val pt = DoubleArray(3) { i -> pnm[i][0] * pv[0] + pnm[i][1] * pv[1] + pnm[i][2] * pv[2] }
            val altP = Math.toDegrees(asin(pt.indices.sumOf { pt[it] * upW[it] }))
            if (altP !in 8.0..22.0) continue
            val azP = atan2(pt.indices.sumOf { pt[it] * east[it] }, pt.indices.sumOf { pt[it] * north[it] })
            val pitch = 12.0; val p = Math.toRadians(pitch)
            val az = azP + (rng.nextDouble() - 0.5) * 0.5
            val b = DoubleArray(3) { cos(p) * (sin(az) * east[it] + cos(az) * north[it]) + sin(p) * upW[it] }
            val ww = unit(DoubleArray(3) { (upW[it] - sin(p) * b[it]) / cos(p) })
            val q = cross(b, ww)
            val x = DoubleArray(3) { q[it] }; val y = DoubleArray(3) { -ww[it] }
            fun toIcrs(v: DoubleArray) = DoubleArray(3) { i -> pnm[0][i] * v[0] + pnm[1][i] * v[1] + pnm[2][i] * v[2] }
            val xi = toIcrs(x); val yi = toIcrs(y); val zi = toIcrs(b); val zI = toIcrs(upW)
            val r = Array(3) { i -> doubleArrayOf(xi[i], yi[i], zi[i]) }
            val stars = apparentStars(rng, r, zI, epoch, 66.0, w, h, 2.3f, 0.5, 3.0, withPlanets = true)
            if (stars.size < 6) continue
            tried++
            locator.planetsEnabled = false
            if (locator.locate(stars, w, h, 66.0 * 1.02, pitch, 0.0, epoch, 0.1, 1.0, maxSolveMillis = 3000).ok) withoutP++
            locator.planetsEnabled = true
            val o = locator.locate(stars, w, h, 66.0 * 1.02, pitch, 0.0, epoch, 0.1, 1.0, maxSolveMillis = 3000)
            if (o.ok) { withP++; errsP.add(ZenithFix.greatCircleKm(lat, lon, o.latitudeDeg, o.longitudeDeg)) }
            if (tried >= 25) break
        }
        println("GEZEGENLER (kadir<=2.3, gezegen karede): gezegensiz %d/%d cozuldu, gezegenli %d/%d".format(withoutP, tried, withP, tried))
        assertTrue(withP >= withoutP)
    }
}
