package com.kutup.navigasyon

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Kamera ekseninde (yukseklik, roll) tahmini; roll + = saat yonu (sag taraf asagi). */
data class CameraTilt(
    val pitchDeg: Float,
    val rollDeg: Float,
    val spreadDeg: Float,
    val quality: Float,
    val usedGyro: Boolean
)

/**
 * Ivmeolcer + jiroskop (internetsiz, yalnizca cihaz sensorleri) ile cekim eğimi.
 * Hesap [TiltEstimator] icindedir; bu sinif yalnizca sensor olaylarini ona iletir.
 *
 * Sensorler kamera onizlemesi acikken surekli calistirilir: jiroskop sapmasi (bias) ve
 * zenit yonu cekimden once oturur. 100 Hz (10 ms) HIGH_SAMPLING_RATE_SENSORS izni gerektirmez.
 */
class TiltSensor(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val estimator = TiltEstimator()
    private val lock = Any()

    // Masa kalibrasyonu icin ham ivme kaydi (ortalama + standart sapma)
    private var recording = false
    private var recN = 0
    private val recSum = DoubleArray(3)
    private val recSq = DoubleArray(3)

    fun startRawRecording() = synchronized(lock) { recN = 0; recSum.fill(0.0); recSq.fill(0.0); recording = true }

    /** @return (ortalama, standart sapma) ya da yeterli ornek yoksa null. */
    fun stopRawRecording(): Pair<DoubleArray, DoubleArray>? = synchronized(lock) {
        recording = false
        if (recN < 50) return@synchronized null
        val m = DoubleArray(3) { recSum[it] / recN }
        val sd = DoubleArray(3) { Math.sqrt(Math.max(0.0, recSq[it] / recN - m[it] * m[it])) }
        m to sd
    }

    @Volatile
    var isListening = false
        private set

    val hasGyroscope: Boolean get() = gyroscope != null
    val isAvailable: Boolean get() = accelerometer != null

    fun startListening() {
        if (isListening || accelerometer == null) return
        synchronized(lock) { estimator.reset() }
        sensorManager.registerListener(this, accelerometer, SAMPLING_PERIOD_US)
        gyroscope?.let { sensorManager.registerListener(this, it, SAMPLING_PERIOD_US) }
        isListening = true
    }

    fun stopListening() {
        if (!isListening) return
        sensorManager.unregisterListener(this)
        isListening = false
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val v = event.values
        if (v.size < 3) return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> synchronized(lock) {
                estimator.addAccelerometer(event.timestamp, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
                if (recording) { recN++; for (k in 0 until 3) { val x = v[k].toDouble(); recSum[k] += x; recSq[k] += x * x } }
            }
            Sensor.TYPE_GYROSCOPE -> synchronized(lock) {
                estimator.addGyroscope(event.timestamp, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /**
     * Son [windowSeconds] saniyenin agirlikli ortalama eğimi (pozlama penceresi).
     * @param surfaceRotation goruntunun dik gorunmesi icin kullanilan Surface.ROTATION_* degeri
     *        (ImageCapture.targetRotation). Yeterli sensor verisi yoksa null.
     */
    fun estimateForCapture(surfaceRotation: Int, windowSeconds: Double = 1.0): CameraTilt? {
        val est = synchronized(lock) { estimator.estimateLatest(windowSeconds) } ?: return null
        return toCameraTilt(est, surfaceRotation)
    }

    /**
     * Pozlama penceresinin (SensorEvent ile ayni zaman tabani: elapsedRealtimeNanos) agirlikli ortalamasi.
     * [startNs]..[endNs] = pozlamanin baslangic/bitis zamani.
     */
    fun estimateForWindow(surfaceRotation: Int, startNs: Long, endNs: Long): CameraTilt? {
        val seconds = ((endNs - startNs) / 1e9).coerceIn(0.2, 14.0)
        val est = synchronized(lock) { estimator.estimate(endNs, seconds) } ?: return null
        return toCameraTilt(est, surfaceRotation)
    }

    private fun toCameraTilt(est: TiltEstimate, surfaceRotation: Int): CameraTilt {
        val upCam = TiltEstimator.upInCamera(est.upDevice, TiltEstimator.surfaceRotationToDegrees(surfaceRotation))
        val (pitch, roll) = TiltEstimator.pitchRollFromCameraUp(upCam)
        return CameraTilt(
            pitchDeg = pitch.toFloat(),
            rollDeg = roll.toFloat(),
            spreadDeg = est.spreadDeg.toFloat(),
            quality = est.quality.toFloat(),
            usedGyro = est.usedGyro
        )
    }

    private companion object {
        const val SAMPLING_PERIOD_US = 10_000
    }
}
