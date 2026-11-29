package com.kutup.navigasyon

import kotlin.math.*

/** Gorunur, yer merkezli Gunes konumu (gercek ekinoks; nutasyon+aberasyon dahil). NREL SPA, ~0.0003° dogruluk. */
data class SunPosition(val raDeg: Double, val decDeg: Double, val gastDeg: Double)

object SunEphemeris {
    private const val D2R = PI / 180.0
    private const val R2D = 180.0 / PI

    fun position(epochMillis: Long): SunPosition {
        val a = SunSpa.apparent(ZenithFix.julianDateUt1(epochMillis), ZenithFix.julianDateTt(epochMillis))
        return SunPosition(a.raDeg, a.decDeg, a.gastDeg)
    }

    /** Eski dusuk hassasiyetli formul (Meeus bol.25, ~0.01°); yalnizca karsilastirma/test icin. */
    fun positionMeeus(epochMillis: Long): SunPosition {
        val jd = ZenithFix.julianDateUtc(epochMillis)
        // Gunes teorisi Yer Zamani (TT) ister: TT - UTC ~ 69.2 s (2026). Yildiz zamani UT ile kalir.
        val t = (jd + 69.2 / 86400.0 - 2451545.0) / 36525.0
        val l0 = 280.46646 + 36000.76983 * t + 0.0003032 * t * t
        val m = (357.52911 + 35999.05029 * t - 0.0001537 * t * t) * D2R
        val c = (1.914602 - 0.004817 * t - 0.000014 * t * t) * sin(m) +
            (0.019993 - 0.000101 * t) * sin(2 * m) + 0.000289 * sin(3 * m)
        val trueLon = l0 + c
        val omega = (125.04 - 1934.136 * t) * D2R
        val lambda = (trueLon - 0.00569 - 0.00478 * sin(omega)) * D2R
        val eps = (23.439291 - 0.0130042 * t + 0.00256 * cos(omega)) * D2R
        val ra = atan2(cos(eps) * sin(lambda), cos(lambda)) * R2D
        val dec = asin(sin(eps) * sin(lambda)) * R2D
        val gast = ZenithFix.greenwichApparentSiderealTime(jd) * R2D
        return SunPosition((ra + 360.0) % 360.0, dec, gast)
    }

    /** Gunes'in tam altindaki nokta (enlem, boylam; dogu +). */
    fun subSolarPoint(epochMillis: Long): Pair<Double, Double> {
        val p = position(epochMillis)
        var lon = p.raDeg - p.gastDeg
        lon = ((lon + 540.0) % 360.0) - 180.0
        return p.decDeg to lon
    }

    /** Gozlemcinin (enlem, boylam) icin Gunes'in geometrik zenit uzakligi (derece). */
    fun zenithDistanceDeg(latDeg: Double, lonDeg: Double, p: SunPosition): Double {
        val phi = latDeg * D2R
        val dec = p.decDeg * D2R
        val h = (p.gastDeg + lonDeg - p.raDeg) * D2R
        val x = sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h)
        val y = hypot(cos(dec) * sin(h), cos(phi) * sin(dec) - sin(phi) * cos(dec) * cos(h))
        return atan2(y, x) * R2D
    }

    /** Gunes azimutu (kuzeyden saat yonunde, derece). */
    fun azimuthDeg(latDeg: Double, lonDeg: Double, p: SunPosition): Double {
        val phi = latDeg * D2R
        val dec = p.decDeg * D2R
        val h = (p.gastDeg + lonDeg - p.raDeg) * D2R
        val az = atan2(sin(h), cos(h) * sin(phi) - tan(dec) * cos(phi)) * R2D
        return (az + 180.0 + 360.0) % 360.0
    }

    /** Yerel hava basinci (hPa): telefonun barometresinden; kirilma bununla orantili olceklenir. Varsayilan 1010. */
    @Volatile var pressureHpa: Double = 1010.0
        set(v) { field = v.coerceIn(500.0, 1090.0) }

    /** Hava sicakligi (C): kullanici girerse; kirilma 283/(273+T) ile olceklenir. Varsayilan 10. */
    @Volatile var temperatureC: Double = 10.0
        set(v) { field = v.coerceIn(-50.0, 55.0) }

    /** Basinc/sicaklik olcegi (standart 1010 hPa, 10 C). */
    fun weatherScale(): Double = (pressureHpa / 1010.0) * (283.0 / (273.0 + temperatureC))

    /**
     * Gorunen yukseklikten kirilma (derece): Bennett formulu + Meeus duzeltmesi (~0.015 yay-dakikasi, h > 5 derece),
     * yerel basinc/sicaklikla olceklenir.
     */
    fun refractionDeg(apparentAltDeg: Double): Double {
        val h = apparentAltDeg.coerceAtLeast(-1.0)
        val r0 = 1.0 / tan((h + 7.31 / (h + 4.4)) * D2R)
        val r = r0 - 0.06 * sin((14.7 * r0 + 13.0) * D2R)
        return r / 60.0 * weatherScale()
    }

    /** Olculen (gorunen) zenit uzakligindan geometrik, geosentrik zenit uzakligi (kirilma + paralaks). */
    fun trueZenithDistanceDeg(apparentZenithDeg: Double): Double {
        val alt = 90.0 - apparentZenithDeg
        val z = apparentZenithDeg + refractionDeg(alt)
        return z - (8.794 / 3600.0) * sin(z * D2R)
    }
}
