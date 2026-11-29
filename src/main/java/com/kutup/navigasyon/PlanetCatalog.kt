package com.kutup.navigasyon

import io.github.cosinekitty.astronomy.Aberration
import io.github.cosinekitty.astronomy.Body
import io.github.cosinekitty.astronomy.Time
import io.github.cosinekitty.astronomy.geoVector
import io.github.cosinekitty.astronomy.illumination
import kotlin.math.sqrt

/**
 * Parlak gezegenlerin cekim anindaki yonleri (Astronomy Engine, MIT; VSOP87 tabanli, ~1 yay-dakikasindan cok daha iyi).
 * Yer merkezli, astrometrik J2000 (isik-zamani duzeltmeli, aberasyonsuz: cozucu aberasyonu yildizlarla ayni sekilde uygular).
 * Gezegen paralaksi (Venus en yakinken ~30") ihmal edilir. Alacakaranlikta Venus/Jupiter cogu zaman en parlak noktadir;
 * katalogda olmazlarsa yanlis yildiz sayilirlar.
 */
object PlanetCatalog {
    class Planet(val name: String, val vec: DoubleArray, val mag: Float)

    private val bodies = listOf(Body.Mercury, Body.Venus, Body.Mars, Body.Jupiter, Body.Saturn)
    @Volatile private var cacheMinute = Long.MIN_VALUE
    @Volatile private var cache: List<Planet> = emptyList()

    /** Kadir <= [maxMag] gezegenler. Dakikada bir yeniden hesaplanir (gezegenler dakikada <1" kayar). */
    fun at(epochMillis: Long, maxMag: Double = 3.0): List<Planet> {
        val minute = epochMillis / 60_000L
        if (minute != cacheMinute) {
            val t = Time.fromMillisecondsSince1970(epochMillis)
            cache = bodies.mapNotNull { b ->
                try {
                    val v = geoVector(b, t, Aberration.None)
                    val n = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
                    Planet(b.name, doubleArrayOf(v.x / n, v.y / n, v.z / n), illumination(b, t).mag.toFloat())
                } catch (e: Exception) { null }
            }
            cacheMinute = minute
        }
        return cache.filter { it.mag <= maxMag }
    }
}
