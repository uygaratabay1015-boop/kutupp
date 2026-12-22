package com.kutup.navigasyon

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

data class ZenithOutcome(
    val ok: Boolean,
    val latitudeDeg: Double = 0.0,
    val longitudeDeg: Double = 0.0,
    /** Tahmini 68% yaricap hatasi (km). */
    val errorKm68: Double = 0.0,
    val errorKm95: Double = 0.0,
    val message: String = "",
    val plate: PlateSolution? = null,
    val boresightAltitudeDeg: Double = 0.0
)

/**
 * Gece gokyuzu karesi + telefon egimi + saat -> enlem/boylam (tamamen cihaz ici).
 * Plaka cozumu kamera->ICRS matrisini verir; ZenithFix zenit yonunden konumu cikarir.
 */
class ZenithLocator(private val solver: StarPlateSolver) {

    /** Cekim anindaki parlak gezegenleri cozucuye ver (alacakaranlikta en parlak noktalar cogu zaman gezegendir). */
    /** Test/karsilastirma icin kapatilabilir. */
    var planetsEnabled = true

    private fun usePlanets(epochMillis: Long) {
        if (!planetsEnabled) { solver.setExtraBodies(emptyList(), emptyList()); return }
        try {
            val ps = PlanetCatalog.at(epochMillis)
            solver.setExtraBodies(ps.map { it.vec }, ps.map { it.mag })
        } catch (e: Throwable) { solver.setExtraBodies(emptyList(), emptyList()) }
    }

    /**
     * @param pitchDeg kamera ufuk ustu yuksekligi, @param rollDeg + = saat yonu (TiltEstimator ile ayni)
     * @param tiltSigmaDeg egim sensoru hatasi (1 sigma, derece)
     * @param timeSigmaSec saat hatasi (1 sigma, saniye)
     */
    fun locate(
        stars: List<Star>, widthPx: Int, heightPx: Int, longSideFovDeg: Double,
        pitchDeg: Double, rollDeg: Double, epochMillis: Long,
        tiltSigmaDeg: Double, timeSigmaSec: Double, maxSolveMillis: Long = 10_000L, wideFovSearch: Boolean = false
    ): ZenithOutcome = locate(
        stars, widthPx, heightPx, longSideFovDeg, ZenithFix.upFromTilt(pitchDeg, rollDeg),
        epochMillis, tiltSigmaDeg, timeSigmaSec, maxSolveMillis, wideFovSearch = wideFovSearch
    )

    /** Dogrudan zenit yonu (kamera ekseninde, kalibrasyon uygulanmis olabilir). */
    fun locate(
        stars: List<Star>, widthPx: Int, heightPx: Int, longSideFovDeg: Double,
        upCam: DoubleArray, epochMillis: Long,
        tiltSigmaDeg: Double, timeSigmaSec: Double, maxSolveMillis: Long = 10_000L,
        correctRefraction: Boolean = true,
        /** Galeri fotografi: gorus acisi bilinmiyor, genis tarama (yavas, siki kabul). */
        wideFovSearch: Boolean = false
    ): ZenithOutcome {
        if (stars.size < 8) return ZenithOutcome(false, message = "Yeterli yildiz yok (${stars.size}); en az ~8 gerekir")
        usePlanets(epochMillis)
        val plate = solvePlate(stars, widthPx, heightPx, longSideFovDeg, maxSolveMillis, wideFovSearch = wideFovSearch)
            ?: return ZenithOutcome(false, message = "Yildizlar katalogla eslestirilemedi (bulut/isik kirliligi/yanlis gorus acisi?)")
        val alt = ZenithFix.boresightAltitudeDeg(upCam)
        if (alt < 5.0) return ZenithOutcome(false, message = "Egim verisi tutarsiz (kamera yuksekligi ${"%.0f".format(alt)}°)", plate = plate)
        // kirilma + aberasyon: donme VE odak birlikte (alt yildizlarin fazla kirilmasi gorus alanini dikeyde basar)
        val plateFinal = if (correctRefraction) solver.refineWithRefraction(stars, widthPx, heightPx, plate, upCam, epochMillis) else plate
        val fix = ZenithFix.solvePosition(plateFinal.celFromCam, upCam, epochMillis)
        val (e68, e95) = estimateErrorKm(fix.latitudeDeg, tiltSigmaDeg, timeSigmaSec, plate.rmsDeg)
        return ZenithOutcome(true, fix.latitudeDeg, fix.longitudeDeg, e68, e95, "Zenit yontemi", plateFinal, alt)
    }

    /**
     * Once verilen gorus acisi tahmini; olmazsa (galeri fotografi, baska kamera, yanlis metadata) 20-120 derece arasini
     * tahmine yakindan uzaga dogru tarar (cozucu tahminin ~%5 cevresinde calisir).
     */
    fun solvePlate(stars: List<Star>, widthPx: Int, heightPx: Int, longSideFovDeg: Double, maxSolveMillis: Long = 10_000L, minMatches: Int = 8,
                   wideFovSearch: Boolean = false): PlateSolution? {
        solver.solve(stars, widthPx, heightPx, longSideFovDeg, maxMillis = maxSolveMillis, minMatches = minMatches)?.let { return it }
        if (!wideFovSearch) return null
        val deadline = System.currentTimeMillis() + maxOf(maxSolveMillis * 3, 20_000L)
        val guesses = ArrayList<Double>()
        var k = 1
        while (true) {
            val up = longSideFovDeg * Math.pow(1.08, k.toDouble()); val dn = longSideFovDeg / Math.pow(1.08, k.toDouble())
            if (up > 120.0 && dn < 20.0) break
            if (up <= 120.0) guesses.add(up); if (dn >= 20.0) guesses.add(dn)
            k++
        }
        for (g in guesses) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) break
            // gorus acisi bilinmiyor: daha siki kabul (cok daha fazla eslesme, dusuk artik)
            solver.solve(stars, widthPx, heightPx, g, maxMillis = minOf(left, 3_000L), minMatches = maxOf(minMatches, 10),
                minMatchFrac = 0.4, maxRmsDeg = 0.04)?.let { return it }
        }
        return null
    }

    /**
     * ALACAKARANLIK / UFUK modu: ayni karede yildizlar (kamera yonu) + deniz/duz ufuk (gercek dikey).
     * Ivmeolcer kullanilmaz; ikisi ayni pozlamada oldugu icin titreme de etkisizdir (gemicilerin alacakaranlik olcumu).
     * @param horizon ufuk dogrusu, yildizlarla AYNI piksel cercevesinde (optik merkez kaydirmasi uygulanmis)
     * @param sensorUp varsa tutarlilik denetimi (>3 derece fark: ufuk yanlis, reddet)
     */
    fun locateWithHorizon(
        stars: List<Star>, widthPx: Int, heightPx: Int, longSideFovDeg: Double,
        horizon: HorizonLine, dipDeg: Double, epochMillis: Long, timeSigmaSec: Double,
        sensorUp: DoubleArray? = null, maxSolveMillis: Long = 10_000L
    ): ZenithOutcome {
        if (stars.size < 6) return ZenithOutcome(false, message = "Ufuk modu: yeterli yildiz yok (${stars.size})")
        usePlanets(epochMillis)
        val plate = solvePlate(stars, widthPx, heightPx, longSideFovDeg, maxSolveMillis, minMatches = 6)
            ?: return ZenithOutcome(false, message = "Ufuk modu: yildizlar eslestirilemedi")
        val cx = (widthPx - 1) / 2.0; val cy = (heightPx - 1) / 2.0
        fun upFor(p: PlateSolution): DoubleArray? {
            val f = (maxOf(widthPx, heightPx) / 2.0) / Math.tan(Math.toRadians(p.longSideFovDeg) / 2.0)
            // ufuk uclarini cozucunun distorsiyon modeliyle duzelt (camVec ile ayni: a *= 1 + k1 r^2)
            fun und(x: Double): DoubleArray {
                val y = horizon.a * x + horizon.b
                var a = (x - cx) / f; var b = (y - cy) / f
                val sc = 1.0 + p.k1 * (a * a + b * b); a *= sc; b *= sc
                return doubleArrayOf(cx + a * f, cy + b * f)
            }
            val p1 = und(widthPx * 0.1); val p2 = und(widthPx * 0.9)
            val la = (p2[1] - p1[1]) / (p2[0] - p1[0])
            val line = HorizonLine(la, p1[1] - la * p1[0], horizon.rmsPx, horizon.inliers, horizon.candidates, horizon.spanFrac)
            return HorizonGeometry.trueUpFromHorizon(line, widthPx, heightPx, f, dipDeg = dipDeg)
        }
        // ufuk dikeyi <-> kirilmali (odak dahil) plaka cozumu: karsilikli iki tur
        var pl = plate
        var up = upFor(pl) ?: return ZenithOutcome(false, message = "Ufuk modu: ufuk geometrisi gecersiz")
        repeat(2) {
            pl = solver.refineWithRefraction(stars, widthPx, heightPx, pl, up, epochMillis)
            up = upFor(pl) ?: return ZenithOutcome(false, message = "Ufuk modu: ufuk geometrisi gecersiz")
        }
        val f = (maxOf(widthPx, heightPx) / 2.0) / Math.tan(Math.toRadians(pl.longSideFovDeg) / 2.0)
        if (sensorUp != null) {
            val su = ZenithFix.unit(sensorUp)
            val dev = Math.toDegrees(Math.acos((up[0] * su[0] + up[1] * su[1] + up[2] * su[2]).coerceIn(-1.0, 1.0)))
            if (dev > 3.0) return ZenithOutcome(false, message = "Ufuk sensorle uyusmuyor (%.1f°): ufuk duz degil ya da yanlis cizgi".format(dev))
        }
        val alt = ZenithFix.boresightAltitudeDeg(up)
        if (alt < -2.0) return ZenithOutcome(false, message = "Ufuk modu: kamera ufkun altina bakiyor")
        val plateFinal = pl
        val fix = ZenithFix.solvePosition(plateFinal.celFromCam, up, epochMillis)
        // ufuk belirsizligi: cizgi gurultusu + cokus/kirilma degiskenligi (~%20 cokus) + taban
        val lineDeg = Math.toDegrees(horizon.rmsPx / f) / Math.sqrt(maxOf(1, horizon.inliers).toDouble()) * 2.0
        val hSigma = Math.sqrt(0.015 * 0.015 + lineDeg * lineDeg + (0.2 * dipDeg) * (0.2 * dipDeg))
        val (e68, e95) = estimateErrorKm(fix.latitudeDeg, hSigma, timeSigmaSec, plate.rmsDeg)
        return ZenithOutcome(true, fix.latitudeDeg, fix.longitudeDeg, e68, e95, "Ufuk + yildiz (ivmeolcersiz)", plateFinal, alt)
    }

    /**
     * Kalibrasyon karesi: bilinen konum/saat + yildiz cozumu -> gercek zenit yonu (kamera ekseninde).
     * @return null: yildizlar cozulemedi.
     */
    fun trueUpFromKnownSite(
        stars: List<Star>, widthPx: Int, heightPx: Int, longSideFovDeg: Double,
        knownLatDeg: Double, knownLonDeg: Double, epochMillis: Long, maxSolveMillis: Long = 10_000L
    ): DoubleArray? {
        usePlanets(epochMillis)
        val plate0 = solvePlate(stars, widthPx, heightPx, longSideFovDeg, maxSolveMillis) ?: return null
        val z = ZenithFix.zenithIcrs(knownLatDeg, knownLonDeg, epochMillis)
        fun camUp(r: Array<DoubleArray>) = DoubleArray(3) { k -> r[0][k] * z[0] + r[1][k] * z[1] + r[2][k] * z[2] } // cam = R^T cel
        val plate = solver.refineWithRefraction(stars, widthPx, heightPx, plate0, camUp(plate0.celFromCam), epochMillis)
        return camUp(plate.celFromCam)
    }

    companion object {
        /** Basit hata modeli: egim + plaka cozum belirsizligi her eksende, saat boylamda. 2B Gauss: 68% ~ 1.51 sigma, 95% ~ 2.45 sigma. */
        fun estimateErrorKm(latDeg: Double, tiltSigmaDeg: Double, timeSigmaSec: Double, plateRmsDeg: Double): Pair<Double, Double> {
            val kmPerDeg = 111.195
            val base = hypot(tiltSigmaDeg, maxOf(plateRmsDeg, 0.02)) * kmPerDeg
            val timeKm = timeSigmaSec * (15.0 / 3600.0) * cos(Math.toRadians(latDeg)) * kmPerDeg
            val sigma = sqrt((base * base + (base * base + timeKm * timeKm)) / 2.0)
            return Pair(1.51 * sigma, 2.45 * sigma)
        }
    }
}
