package com.kutup.navigasyon

import kotlin.math.abs

/** Ekranda gosterilecek hedefleme durumu. */
data class AimState(
    val pitchDeg: Float,
    val rollDeg: Float,
    val pitchOk: Boolean,
    val rollOk: Boolean,
    val steadyOk: Boolean,
    /** 0..1: hepsi dogruyken sabit kalma ilerlemesi. */
    val holdProgress: Float,
    val ready: Boolean,
    val message: String,
    val spreadDeg: Float = 0f
)

/**
 * "Telefonu su aciyla tut" rehberi (iPhone kamera su terazisi mantigi). Saf mantik, Android'siz.
 *
 * Hedef aralik gorus acisina gore secilir: karenin en alt kenari ufuktan en az [EDGE_MARGIN_DEG]
 * derece yukarida kalmali (ufka yakin yildizlarda atmosfer kirilmasi/sis plaka cozumunu bozar).
 * Ustte 80 dereceyi gecmeyiz: dike yakinken roll tanimsizlasir ve elde tutmak zorlasir.
 * Egim sensoru hatasi pitch'ten bagimsiz (1° ~ 111 km), bu yuzden pitch secimi ikincil;
 * asil olan titremesizlik ([steadySpreadDeg]).
 */
class AimGuide(
    minPitchDeg: Float = 50f,
    maxPitchDeg: Float = 80f,
    val rollTolDeg: Float = 6f,
    val steadySpreadDeg: Float = 0.35f,
    val holdMs: Long = 1000L,
    val graceMs: Long = 400L
) {
    var minPitchDeg: Float = minPitchDeg
        private set
    var maxPitchDeg: Float = maxPitchDeg
        private set

    /** Uzun kenar gorus acisina (derece) gore hedef araligi ayarlar. */
    private var lastFov = 70f
    var sunMode = false
        private set

    /** Gunduz (Gunes) modu: yukseklik 8-88 arasi, roll onemsiz (egim vektoru tam kullanilir). */
    fun setSunMode(on: Boolean) {
        sunMode = on
        reset()
        if (on) applySunRange() else setFov(lastFov)
    }

    /** Yapay ufuk (su kabi): Gunes ustte, yansimasi altta ayni karede -> kamera yaklasik yatay. */
    var artificialHorizon = false
        private set

    fun setArtificialHorizon(on: Boolean) {
        artificialHorizon = on
        reset()
        if (sunMode) applySunRange()
    }

    private fun applySunRange() {
        if (artificialHorizon) { minPitchDeg = -20f; maxPitchDeg = 20f } else { minPitchDeg = 8f; maxPitchDeg = 88f }
    }

    var twilightMode = false
        private set

    /**
     * Alacakaranlik/ufuk modu (gece): ufuk karenin alt kisminda gorunmeli, yildizlar ustte. Kisa kenar yarim acisindan
     * birkac derece asagi: 6 .. (kisa yari aci - 4) derece.
     */
    fun setTwilightMode(on: Boolean) {
        twilightMode = on
        reset()
        setFov(lastFov)
    }

    fun setFov(longSideFovDeg: Float) {
        lastFov = longSideFovDeg
        if (sunMode) return
        if (twilightMode) {
            val shortHalf = Math.toDegrees(kotlin.math.atan(kotlin.math.tan(Math.toRadians(longSideFovDeg / 2.0)) * 0.75)).toFloat()
            minPitchDeg = 6f
            maxPitchDeg = (shortHalf - 4f).coerceAtLeast(10f)
            return
        }
        val lo = (longSideFovDeg / 2f + EDGE_MARGIN_DEG).coerceIn(45f, 65f)
        minPitchDeg = lo
        maxPitchDeg = 85f
    }

    private var okSinceMs: Long = -1L
    private var lastOkMs: Long = -1L

    fun reset() { okSinceMs = -1L; lastOkMs = -1L }

    companion object { const val EDGE_MARGIN_DEG = 22f }

    fun evaluate(tilt: CameraTilt?, nowMs: Long): AimState {
        if (tilt == null) {
            okSinceMs = -1L; lastOkMs = -1L
            return AimState(0f, 0f, false, false, false, 0f, false, "Sensorler hazirlaniyor… telefonu yavasca tutun")
        }
        val pitchOk = tilt.pitchDeg in minPitchDeg..maxPitchDeg
        val rollOk = sunMode || twilightMode || abs(tilt.rollDeg) <= rollTolDeg
        val steadyOk = tilt.spreadDeg <= steadySpreadDeg
        val allOk = pitchOk && rollOk && steadyOk
        if (allOk) {
            if (okSinceMs < 0) okSinceMs = nowMs
            lastOkMs = nowMs
        } else if (lastOkMs >= 0 && nowMs - lastOkMs > graceMs) {
            // Kisa bir sapmada ilerleme sifirlanmaz (el dogal titremesi)
            okSinceMs = -1L; lastOkMs = -1L
        }
        val progress = if (okSinceMs < 0) 0f else ((nowMs - okSinceMs).toFloat() / holdMs).coerceIn(0f, 1f)
        val ready = allOk && progress >= 1f
        val message = if (sunMode && artificialHorizon) when {
            tilt.pitchDeg < minPitchDeg -> "Biraz yukari: Gunes ustte, sudaki yansimasi altta gorunsun"
            tilt.pitchDeg > maxPitchDeg -> "Biraz asagi: su kabi (yansima) karenin altinda gorunmeli"
            !steadyOk -> "Sabit tutun (yapay ufuk titremeye dayanikli, ama kare net olsun)"
            !ready -> "Gunes + sudaki yansimasi karede; Gunesi biraz YANA alin (lens parlamasi karismasin)"
            else -> "Hazir! Cekin (yapay ufuk)"
        } else if (sunMode) when {
            tilt.pitchDeg < minPitchDeg -> "Gunes cok alcak (ufka yakin): kirilma hatasi buyur, daha yuksekken olcun"
            !steadyOk -> "Titriyor: sabitleyin (tripod veya bir yere dayayin)"
            !ready -> "Telefonu Gunese dogrultun, Gunes ekranin ORTASINDA olsun; sabit tutun…"
            else -> "Hazir! Gunes ortadaysa cekin"
        } else if (twilightMode) when {
            tilt.pitchDeg < minPitchDeg -> "Biraz yukari: ufuk karenin ALTINDA, yildizlar ustte gorunsun"
            tilt.pitchDeg > maxPitchDeg -> "Biraz asagi: ufuk karede gorunmeli (%d° - %d° arasi)".format(minPitchDeg.toInt(), maxPitchDeg.toInt())
            !steadyOk -> "Titriyor: kisa sabit tutun (ufuk modu titremeye dayanikli)"
            !ready -> "Ufuk + yildizlar karede, sabit tutun…"
            else -> "Hazir! Simdi cekin (alacakaranlik / ufuk)"
        } else when {
            tilt.pitchDeg < minPitchDeg -> "Telefonu gokyuzune dogru kaldirin (%d° - %d° arasi)".format(minPitchDeg.toInt(), maxPitchDeg.toInt())
            tilt.pitchDeg > maxPitchDeg -> "Biraz asagi indirin (%d° - %d° arasi)".format(minPitchDeg.toInt(), maxPitchDeg.toInt())
            !rollOk -> if (tilt.rollDeg > 0) "Telefonu sola yatirin: cizgiyi yatay yapin" else "Telefonu saga yatirin: cizgiyi yatay yapin"
            !steadyOk -> "Titriyor: sabitleyin (tripod veya bir yere dayayin)"
            !ready -> "Sabit tutun…"
            else -> "Hazir! Simdi cekin"
        }
        return AimState(tilt.pitchDeg, tilt.rollDeg, pitchOk, rollOk, steadyOk, progress, ready, message, tilt.spreadDeg)
    }
}
