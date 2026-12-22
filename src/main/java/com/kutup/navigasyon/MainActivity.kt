package com.kutup.navigasyon

import android.Manifest
import android.app.Dialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.pow

@kotlin.OptIn(ExperimentalCamera2Interop::class)
class MainActivity : AppCompatActivity() {

    enum class Hemisphere { NORTH, SOUTH }
    enum class CaptureSource { CAMERA, GALLERY }
    data class OrientationCalibration(
        val pitchDeg: Float,
        val rollDeg: Float,
        val azimuthDeg: Float?,
        val note: String
    )
    data class SouthPointerRefinement(
        val refinedPole: Pair<Float, Float>,
        val pointerA: Star,
        val pointerB: Star,
        val score: Float
    )
    data class PolarStation(
        val name: String,
        val latitude: Double,
        val longitude: Double
    )

    companion object {
        private const val TAG = "KutupNav"
        private const val MIN_TILT_QUALITY = 0.15f
        private const val TARGET_EXPOSURE_NS = 3_000_000_000L
        private const val TARGET_ISO = 1600
        private const val MAX_DECODE_PX = 2600
        private const val MIN_USEFUL_EXPOSURE_NS = 500_000_000L
        private const val BURST_MAX_SPREAD_DEG = 0.6f
        private const val TRIPOD_SPREAD_DEG = 0.04f
        private const val SENSOR_WARMUP_MS = 120_000L
        const val SHAKY_TILT_SPREAD_DEG = 1.0f
        private const val REQUEST_CODE_PERMISSIONS = 10
        private const val REQUEST_CODE_LOCATION = 11
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
    }

    private lateinit var previewView: PreviewView
    private lateinit var controlPanel: ViewGroup
    private lateinit var togglePanelButton: Button
    private lateinit var captureButton: Button
    private lateinit var galleryButton: Button
    private lateinit var calculateButton: Button
    private lateinit var modeButton: Button
    private lateinit var showMapButton: Button
    private lateinit var compassStatusTextView: TextView
    private lateinit var infoTextView: TextView
    private lateinit var resultTextView: TextView
    private lateinit var dateModeToday: RadioButton
    private lateinit var dateModeManual: RadioButton
    private lateinit var manualDateInput: EditText
    private lateinit var manualTimeInput: EditText
    private lateinit var manualPitchInput: EditText
    private lateinit var manualAzimuthInput: EditText
    private lateinit var manualHorizonPercentInput: EditText
    private lateinit var manualRollInput: EditText
    private lateinit var horizonPickButton: Button
    private lateinit var offlinePlateSwitch: SwitchCompat

    private lateinit var compass: CompassSensor
    private lateinit var tiltSensor: TiltSensor
    private lateinit var aimGuideView: AimGuideView
    private val aimGuide = AimGuide()
    private val aimHandler = Handler(Looper.getMainLooper())
    private val aimTick = object : Runnable {
        override fun run() {
            if (::tiltSensor.isInitialized && ::aimGuideView.isInitialized) {
                val tilt = tiltSensor.estimateForCapture(previewView.display?.rotation ?: android.view.Surface.ROTATION_0, 1.0)
                val aimState = aimGuide.evaluate(tilt, android.os.SystemClock.elapsedRealtime())
                aimGuideView.update(aimState)
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (burstWaiting && !isProcessing && imageCapture != null && aimState.ready) {
                    val turned = angleDiffDeg(compass.getAzimuth().toDouble(), burstLastCompassAz) >= 60.0
                    if (turned || nowMs - burstWaitStartMs > 20000L) {
                        burstWaiting = false
                        aimGuide.reset()
                        takePhotoForSelection()
                    }
                } else if (!burstActive && aimState.ready && autoShutterSwitch.isChecked && !isProcessing && imageCapture != null && nowMs - lastAutoShotMs > 6000L) {
                    lastAutoShotMs = nowMs
                    aimGuide.reset()
                    startCaptureSequence()
                }
            }
            aimHandler.postDelayed(this, 100L)
        }
    }
    private var selectedTiltLabel: String? = null
    private var selectedTiltSpreadDeg: Float? = null
    private var selectedDisplayRotationDeg: Int = 0
    private var selectedUpMeasured: DoubleArray? = null
    /** Optik merkezin goruntu merkezinden kaymasi (bitmap pikseli); kamera bildirmiyorsa null. */
    private var selectedPpOffset: DoubleArray? = null
    private var intrinsics: OpticalCenter.Intrinsics? = null
    private var tiltCalibration = TiltCalibration()
    private lateinit var calibrateButton: Button
    private lateinit var autoShutterSwitch: SwitchCompat
    private lateinit var burstSwitch: SwitchCompat
    private var lastAutoShotMs = 0L
    private var selectedCaptureEpochMs: Long? = null
    @Volatile private var zenithLocator: ZenithLocator? = null
    private lateinit var starDetector: StarDetector
    private lateinit var polarisFinder: PolarisFinder
    private lateinit var southernCrossFinder: SouthernCrossFinder
    private lateinit var latitudeSolver: LatitudeSolver
    private lateinit var skyPatternMatcher: SkyPatternMatcher
    private lateinit var starCatalogMatcher: StarCatalogMatcher

    private lateinit var cameraExecutor: ExecutorService
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    private var hemisphereMode = Hemisphere.NORTH
    private var verticalFov = 60f
    private var horizontalFov = 70f
    private var selectedBitmap: Bitmap? = null
    private var selectedSource: CaptureSource? = null
    private var selectedCameraPitchDeg: Float = 0f
    private var selectedCameraRollDeg: Float = 0f
    private var selectedCameraAzimuthDeg: Float? = null
    private var selectedCaptureDateTime: LocalDateTime? = null
    private var selectedExifDateTime: LocalDateTime? = null
    private var selectedExifAzimuthDeg: Float? = null
    private var latestAnnotatedBitmap: Bitmap? = null
    private var polarStations: List<PolarStation> = emptyList()
    private var lastEstimatedLatitude: Double? = null
    private var lastEstimatedErrKm: Double = 0.0
    private var lastEstimatedLongitude: Double? = null
    private var isProcessing = false

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) {
            Toast.makeText(this, "Görsel seçilmedi", Toast.LENGTH_SHORT).show()
            setProcessingState(false)
            return@registerForActivityResult
        }

        cameraExecutor.execute {
            try {
                val exifMeta = readExifMetadata(uri)
                val bitmap = decodeBitmapFromUri(uri)
                if (bitmap == null) {
                    runOnUiThread {
                        Toast.makeText(this, "Görsel okunamadı", Toast.LENGTH_SHORT).show()
                        setProcessingState(false)
                    }
                    return@execute
                }
                runOnUiThread {
                    selectedExifDateTime = exifMeta.first
                    selectedExifAzimuthDeg = exifMeta.second
                    setSelectedPhoto(
                        bitmap = bitmap,
                        source = CaptureSource.GALLERY,
                        capturePitchDeg = null,
                        captureAzimuthDeg = selectedExifAzimuthDeg,
                        captureDateTime = selectedExifDateTime ?: nowMinutePrecision()
                    )
                    setProcessingState(false)
                    val hasExifTime = selectedExifDateTime != null
                    val msg = "Galeri fotoğrafı: telefon eğim sensörü verisi yok, bu yüzden doğruluk düşük olur. " +
                        "Pitch/Roll değerlerini elle girin" + (if (hasExifTime) "." else " ve çekim saatini kontrol edin (EXIF'te yok).") +
                        " En iyi sonuç için uygulamanın kamerasıyla çekin."
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Galeri isleme hatasi", e)
                runOnUiThread {
                    Toast.makeText(this, "Galeri fotoğrafı işlenemedi", Toast.LENGTH_SHORT).show()
                    setProcessingState(false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        skyPatternMatcher = loadSkyPatternMatcher()
        starCatalogMatcher = loadStarCatalogMatcher()
        polarStations = loadPolarStations()

        initializeUI()
        initializeModules()

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS)
        }

        compass.startListening()
        tiltSensor.startListening()
        updateModeText()
        warnIfClockNotAutomatic()
    }

    /** Konum saate cok baglidir (1 sn ~ 0,35 km): otomatik (ag) saat kapaliysa uyar. */
    private fun warnIfClockNotAutomatic() {
        try {
            val auto = android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.AUTO_TIME, 1) == 1
            if (!auto) Toast.makeText(this, "Uyarı: Ayarlar > Tarih ve saat > Otomatik tarih ve saat'i açın. Saat hatası konum hatası demektir (1 sn ~ 0,35 km).", Toast.LENGTH_LONG).show()
        } catch (e: Exception) { Log.w(TAG, "Saat ayari okunamadi", e) }
    }

    // Sensorler arka planda calismaya devam edip bataryayi tuketmesin diye
    // yalnizca on plandayken dinlenir (startListening/stopListening idempotent).
    // Barometre (cihaz ici): kirilma duzeltmesini yerel basinca gore olcekler (yuksek rakimda ~%20-40 fark).
    private val pressureListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) { if (e.values.isNotEmpty()) SunEphemeris.pressureHpa = e.values[0].toDouble() }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }
    private fun startPressure() {
        try {
            val sm = getSystemService(SENSOR_SERVICE) as android.hardware.SensorManager
            sm.getDefaultSensor(android.hardware.Sensor.TYPE_PRESSURE)?.let { sm.registerListener(pressureListener, it, android.hardware.SensorManager.SENSOR_DELAY_NORMAL) }
        } catch (e: Exception) { Log.w(TAG, "Barometre yok", e) }
    }
    private fun stopPressure() {
        try { (getSystemService(SENSOR_SERVICE) as android.hardware.SensorManager).unregisterListener(pressureListener) } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        startPressure()
        startGps()
        if (::compass.isInitialized) compass.startListening()
        if (::tiltSensor.isInitialized) tiltSensor.startListening()
        aimGuide.reset()
        aimHandler.post(aimTick)
    }

    override fun onPause() {
        stopPressure()
        stopGps()
        aimHandler.removeCallbacks(aimTick)
        if (::compass.isInitialized) compass.stopListening()
        if (::tiltSensor.isInitialized) tiltSensor.stopListening()
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        selectedBitmap?.recycle()
        latestAnnotatedBitmap?.recycle()
        compass.stopListening()
        if (::tiltSensor.isInitialized) tiltSensor.stopListening()
        cameraExecutor.shutdown()
        solveExecutor.shutdown()
    }

    private fun initializeUI() {
        previewView = findViewById(R.id.previewView)
        aimGuideView = findViewById(R.id.aimGuideView)
        calibrateButton = findViewById(R.id.calibrateButton)
        autoShutterSwitch = findViewById(R.id.autoShutterSwitch)
        burstSwitch = findViewById(R.id.burstSwitch)
        calibrateButton.setOnClickListener { onCalibratePressed() }
        calibrateButton.setOnLongClickListener {
            tiltCalibration.clear(); saveTiltCalibration()
            Toast.makeText(this, "Sensör kalibrasyonu sıfırlandı", Toast.LENGTH_SHORT).show()
            true
        }
        aimGuideView.setGuide(aimGuide)
        nightTab = findViewById(R.id.nightTab)
        dayTab = findViewById(R.id.dayTab)
        updateModeTabs()
        sunResetButton = findViewById(R.id.sunResetButton)
        fun selectMode(day: Boolean) {
            if (day == dayMode) return
            if (burstActive || sunBurstActive) { Toast.makeText(this, "Çekim sürerken mod değiştirilemez", Toast.LENGTH_SHORT).show() }
            else { dayMode = day; applyDayNightUi() }
        }
        nightTab.setOnClickListener { selectMode(false) }
        dayTab.setOnClickListener { selectMode(true) }
        sunResetButton.setOnClickListener {
            sunSightings.clear(); saveSunSightings()
            fixHistory.clear(); getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().remove("fix_hist").apply()
            if (dayMode) resultTextView.text = "Gunes olcumleri silindi. Yeni olcum icin Güneşi ölç'e basin."
            Toast.makeText(this, "Güneş ölçümleri ve birleşik sonuç sıfırlandı", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.sunCalButton).setOnClickListener { onSunCalibratePressed() }
        findViewById<Button>(R.id.flipCalButton).setOnClickListener { startFlipCalibration() }
        findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.ahSwitch).apply {
            useAH = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getBoolean("use_ah", false)
            isChecked = useAH
            setOnCheckedChangeListener { _, on ->
                useAH = on
                getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().putBoolean("use_ah", on).apply()
                aimGuide.setArtificialHorizon(on)
            }
            aimGuide.setArtificialHorizon(useAH)
        }
        findViewById<Button>(R.id.exportLogButton).setOnClickListener { exportLogLauncher.launch("kutup_sonuclar.csv") }
        findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.gpsCheckSwitch).apply {
            gpsCheckOn = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getBoolean("gps_check", false)
            isChecked = gpsCheckOn
            setOnCheckedChangeListener { _, on ->
                gpsCheckOn = on
                getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().putBoolean("gps_check", on).apply()
                if (on) {
                    if (hasLocationPermission()) startGps()
                    else ActivityCompat.requestPermissions(this@MainActivity, arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST_CODE_LOCATION)
                } else stopGps()
            }
        }
        findViewById<EditText>(R.id.temperatureInput).apply {
            val prefsT = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
            val saved = prefsT.getString("air_temp_c", "") ?: ""
            setText(saved)
            saved.replace(',', '.').toDoubleOrNull()?.let { SunEphemeris.temperatureC = it }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    val t = e?.toString() ?: ""
                    SunEphemeris.temperatureC = t.replace(',', '.').toDoubleOrNull() ?: 10.0
                    prefsT.edit().putString("air_temp_c", t).apply()
                }
            })
        }
        findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.horizonSwitch).apply {
            isChecked = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getBoolean("use_horizon", false)
            useHorizon = isChecked
            setOnCheckedChangeListener { _, on -> useHorizon = on; getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().putBoolean("use_horizon", on).apply(); aimGuide.setTwilightMode(!dayMode && on) }
        }
        loadSunSightings()
        fixHistory = FixCombiner.deserialize(getSharedPreferences("kutup_prefs", MODE_PRIVATE).getString("fix_hist", null))
        showHowToShootOnce()
        controlPanel = findViewById(R.id.controlPanel)
        togglePanelButton = findViewById(R.id.togglePanelButton)
        captureButton = findViewById(R.id.captureButton)
        galleryButton = findViewById(R.id.galleryButton)
        calculateButton = findViewById(R.id.calculateButton)
        modeButton = findViewById(R.id.modeButton)
        showMapButton = findViewById(R.id.showMapButton)
        compassStatusTextView = findViewById(R.id.compassStatus)
        infoTextView = findViewById(R.id.azimutuResult)
        resultTextView = findViewById(R.id.latitudeResult)
        dateModeToday = findViewById(R.id.dateModeToday)
        dateModeManual = findViewById(R.id.dateModeManual)
        manualDateInput = findViewById(R.id.manualDateInput)
        manualTimeInput = findViewById(R.id.manualTimeInput)
        manualPitchInput = findViewById(R.id.manualPitchInput)
        manualAzimuthInput = findViewById(R.id.manualAzimuthInput)
        manualHorizonPercentInput = findViewById(R.id.manualHorizonPercentInput)
        manualRollInput = findViewById(R.id.manualRollInput)
        horizonPickButton = findViewById(R.id.horizonPickButton)
        offlinePlateSwitch = findViewById(R.id.offlinePlateSwitch)

        val now = LocalDateTime.now()
        manualDateInput.setText(now.toLocalDate().toString())
        manualTimeInput.setText(String.format(Locale.US, "%02d:%02d", now.hour, now.minute))
        manualPitchInput.setText("")
        manualAzimuthInput.setText("")
        manualHorizonPercentInput.setText("")
        manualRollInput.setText("")
        manualDateInput.isEnabled = false
        manualTimeInput.isEnabled = false

        dateModeToday.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                manualDateInput.isEnabled = false
                manualTimeInput.isEnabled = false
            }
        }
        dateModeManual.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                manualDateInput.isEnabled = true
                manualTimeInput.isEnabled = true
            }
        }

        captureButton.isEnabled = false
        calculateButton.isEnabled = false
        showMapButton.isEnabled = false

        captureButton.setOnClickListener { startCaptureSequence() }
        galleryButton.setOnClickListener {
            setProcessingState(true)
            pickImageLauncher.launch("image/*")
        }
        horizonPickButton.setOnClickListener {
            val bmp = selectedBitmap
            if (bmp == null) {
                Toast.makeText(this, "Önce fotoğraf seç veya çek", Toast.LENGTH_SHORT).show()
            } else {
                showHorizonPickerDialog(bmp)
            }
        }
        togglePanelButton.setOnClickListener { toggleControlPanel() }
        val advancedPanel = findViewById<View>(R.id.advancedPanel)
        val advancedToggle = findViewById<Button>(R.id.advancedToggleButton)
        advancedToggle.setOnClickListener {
            val show = advancedPanel.visibility != View.VISIBLE
            advancedPanel.visibility = if (show) View.VISIBLE else View.GONE
            advancedToggle.text = if (show) "Gelişmiş ayarlar  ▴" else "Gelişmiş ayarlar  ▾"
        }
        calculateButton.setOnClickListener { onCalculatePressed() }
        showMapButton.setOnClickListener { showEstimatedLocationOnMap() }
        modeButton.setOnClickListener {
            hemisphereMode = if (hemisphereMode == Hemisphere.NORTH) Hemisphere.SOUTH else Hemisphere.NORTH
            updateModeText()
        }

        cameraExecutor = Executors.newSingleThreadExecutor()
    }

    private fun toggleControlPanel() {
        val isVisible = controlPanel.visibility == View.VISIBLE
        controlPanel.visibility = if (isVisible) View.GONE else View.VISIBLE
        togglePanelButton.text = if (isVisible) "Paneli göster" else "Paneli gizle"
    }

    private fun initializeModules() {
        compass = CompassSensor(this)
        tiltSensor = TiltSensor(this)
        starDetector = StarDetector()
        tiltCalibration = TiltCalibration.deserialize(getSharedPreferences("kutup_prefs", MODE_PRIVATE).getString("tilt_cal", null))
        // Yildiz katalogu + plaka cozucu: tamamen cihaz ici (assets), arka planda hazirlanir.
        Thread {
            try {
                val catalog = assets.open("star_catalog_j2000.bin").use { StarCatalog.load(it) }
                zenithLocator = ZenithLocator(StarPlateSolver(catalog))
            } catch (e: Exception) {
                Log.e(TAG, "Yildiz katalogu yuklenemedi", e)
            }
        }.apply { name = "star-catalog-loader"; isDaemon = true; start() }
        polarisFinder = PolarisFinder()
        southernCrossFinder = SouthernCrossFinder()
        latitudeSolver = LatitudeSolver()

        compass.onAzimuthChanged = { azimuth ->
            runOnUiThread {
                val direction = compass.getCardinalDirection()
                compassStatusTextView.text = String.format(
                    Locale.US,
                    "Pusula: %s %.0f° | Pitch %.1f° | Roll %.1f°",
                    direction,
                    azimuth,
                    compass.getPitchDegrees(),
                    compass.getRollDegrees()
                )
            }
        }
    }

    private fun updateModeText() {
        modeButton.text = if (hemisphereMode == Hemisphere.NORTH) "Yarım küre: Kuzey" else "Yarım küre: Güney"
    }

    private fun allPermissionsGranted(): Boolean {
        return REQUIRED_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_LOCATION) {
            if (hasLocationPermission()) startGps() else {
                Toast.makeText(this, "Konum izni verilmedi: GPS doğrulama kapalı", Toast.LENGTH_SHORT).show()
                gpsCheckOn = false; findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.gpsCheckSwitch).isChecked = false
            }
            return
        }
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                Toast.makeText(this, "Kamera izni gerekli", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    // --- gece cekimi: telefonun otomatik (kisa pozlu, gurultu azaltmali, dusuk cozunurluklu) cekimi yildizlari yok eder.
    private var nightExposureNs: Long = 0L          // 0: manuel pozlama uygulanmadi
    private var nightIso: Int = 0
    private var cameraTimestampRealtime = false

    private var nightOptions: CaptureRequestOptions? = null

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setTargetResolution(Size(4032, 3024))
                .setJpegQuality(100)
                .build()

            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                updateVerticalFovFromCamera(camera)
                // Manuel pozlama YALNIZCA cekim aninda uygulanir (onizleme otomatik kalir; yoksa gunduz/gece onizleme bozulur).
                nightOptions = camera?.let { buildNightOptions(it) }
                sunOptions = camera?.let { buildSunOptions(it) }
                sunOptionsAH = camera?.let { buildSunOptions(it, 5) }
                captureButton.isEnabled = true
                updateCalculateButton()
            } catch (exc: Exception) {
                Log.e(TAG, "Kamera baslatma hatasi", exc)
                captureButton.isEnabled = false
                Toast.makeText(this, "Kamera başlatılamadı", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /**
     * Yildiz icin cekim ayarlari: manuel poz (<= ~3 sn: yildiz izi ~1 piksel), orta ISO, sonsuza odak,
     * minimum gurultu azaltma/keskinlestirme, OIS kapali. Telefon bunlari desteklemiyorsa null.
     */
    private fun buildNightOptions(cam: Camera): CaptureRequestOptions? {
        return try {
            val c2 = Camera2CameraInfo.from(cam.cameraInfo)
            val expRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val isoRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val tsSource = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
            cameraTimestampRealtime = tsSource == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
            if (expRange == null || isoRange == null) return null
            val exposure = TARGET_EXPOSURE_NS.coerceIn(expRange.lower, expRange.upper)
            val iso = TARGET_ISO.coerceIn(isoRange.lower, isoRange.upper)
            nightExposureNs = exposure
            nightIso = iso
            if (exposure < MIN_USEFUL_EXPOSURE_NS) {
                Toast.makeText(this, "Bu telefon uzun pozlamayı desteklemiyor (en fazla %.2f sn): az yıldız görünebilir".format(exposure / 1e9), Toast.LENGTH_LONG).show()
            }
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
                .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
                .setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)
                .setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "Gece cekim ayarlari uygulanamadi, varsayilan kullaniliyor", e)
            nightExposureNs = 0L
            null
        }
    }

    /** Cekim bitince onizlemeyi otomatik pozlamaya geri al. */
    private fun restoreAutoExposure() {
        if (nightOptions == null && sunOptions == null) return
        try {
            camera?.let {
                val c2 = Camera2CameraControl.from(it.cameraControl)
                c2.clearCaptureRequestOptions()
                // Bazi telefonlarda clear yetmiyor: otomatik pozlamayi acikca yaz.
                c2.setCaptureRequestOptions(
                    CaptureRequestOptions.Builder()
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        .build()
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Otomatik pozlamaya donulemedi", e)
        }
    }

    /** Manuel pozlama sonrasi onizleme beyaz kalmasin diye kamera oturumunu temiz yeniden kurar. */
    private fun resetCameraSession() {
        if (nightOptions == null && sunOptions == null) return
        restoreAutoExposure()
        aimHandler.postDelayed({ if (!isDestroyed && !burstActive && !sunBurstActive) startCamera() }, 400L)
    }

    /** Camera2 icsel kalibrasyonu: optik merkez kaymasi ve fx'ten gercek gorus acisi (destekleyen telefonlarda). */
    private fun readIntrinsics(c2: Camera2CameraInfo) {
        try {
            val intr = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
            val active = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            val pre = if (android.os.Build.VERSION.SDK_INT >= 28) c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE) else null
            if (active != null) {
                intrinsics = OpticalCenter.fromCamera2(intr, pre?.left ?: 0, pre?.top ?: 0, active.left, active.top, active.width(), active.height(), pre != null)
            }
            intrinsics?.let {
                if (Math.abs(it.longSideFovDeg - horizontalFov) <= 0.15 * horizontalFov) {
                    horizontalFov = it.longSideFovDeg.toFloat(); aimGuide.setFov(horizontalFov)
                }
                Log.i(TAG, "Optik merkez kaymasi: %.1f, %.1f px (aktif dizi), FOV %.2f".format(it.dxActive, it.dyActive, it.longSideFovDeg))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Icsel kalibrasyon okunamadi", e)
        }
        migrateCameraFrame()
    }

    /**
     * Kamera cercevesi tanimi degisti (yarim piksel merkez duzeltmesi + optik merkez). Eski kalibrasyonlar bu cerceveye
     * gore yanlis olur; bir kez sifirlanir ve kullaniciya soylenir.
     */
    private fun migrateCameraFrame() {
        val prefs = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
        if (prefs.getInt("cam_frame_v", 1) >= 2) return
        val hadCal = !prefs.getString("tilt_cal", null).isNullOrBlank()
        prefs.edit().putInt("cam_frame_v", 2).apply()
        if (hadCal) {
            tiltCalibration.clear(); saveTiltCalibration()
            sunSightings.clear(); saveSunSightings()
            Toast.makeText(this, "Kamera merkezi düzeltmesi eklendi: eski sensör kalibrasyonu sıfırlandı, lütfen yeniden kalibre edin.", Toast.LENGTH_LONG).show()
        }
    }

    private fun updateVerticalFovFromCamera(cam: Camera?) {
        if (cam == null) return
        try {
            val c2 = Camera2CameraInfo.from(cam.cameraInfo)
            val sensorSize = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val focalLengths = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val sensorHeightMm = sensorSize?.height
            val sensorWidthMm = sensorSize?.width
            val focalMm = focalLengths?.firstOrNull()
            if (sensorHeightMm != null && focalMm != null && sensorHeightMm > 0f && focalMm > 0f) {
                val fovRad = 2.0 * atan((sensorHeightMm / (2.0 * focalMm)).toDouble())
                verticalFov = Math.toDegrees(fovRad).toFloat().coerceIn(25f, 100f)
            }
            if (sensorWidthMm != null && focalMm != null && sensorWidthMm > 0f && focalMm > 0f) {
                val hFovRad = 2.0 * atan((sensorWidthMm / (2.0 * focalMm)).toDouble())
                horizontalFov = Math.toDegrees(hFovRad).toFloat().coerceIn(35f, 120f)
                aimGuide.setFov(horizontalFov)
            }
            readIntrinsics(c2)
        } catch (e: Exception) {
            Log.w(TAG, "Kamera FOV metadata okunamadi, varsayilan 60 derece kullaniliyor", e)
        }
    }

    // ------------------------------------------------------------------ gunduz (Gunes) modu
    private lateinit var nightTab: View
    private lateinit var dayTab: View
    private lateinit var sunResetButton: Button
    private var dayMode = false
    private var sunOptions: CaptureRequestOptions? = null
    /** Yapay ufuk: sudaki yansima (~%2-5) gorunsun diye 5 kat uzun poz. */
    private var sunOptionsAH: CaptureRequestOptions? = null
    private var sunExposureNs = 0L
    private val sunSightings = ArrayList<SunSighting>()

    /** Gunes icin cok kisa pozlama + en dusuk ISO: doymus cekirdek net, hale kucuk. Desteklenmezse null. */
    private fun buildSunOptions(cam: Camera, factor: Int = 1): CaptureRequestOptions? {
        return try {
            val c2 = Camera2CameraInfo.from(cam.cameraInfo)
            val expRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val isoRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val tsSource = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
            cameraTimestampRealtime = tsSource == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
            if (expRange == null || isoRange == null) return null
            val exposure = (40_000L * factor).coerceIn(expRange.lower, expRange.upper)
            if (factor == 1) sunExposureNs = exposure
            CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
                .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, isoRange.lower)
                .setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)
                .setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "Gunes cekim ayarlari uygulanamadi", e)
            sunExposureNs = 0L
            null
        }
    }

    private fun updateModeTabs() {
        nightTab.isSelected = !dayMode
        dayTab.isSelected = dayMode
    }

    private fun applyDayNightUi() {
        aimGuide.setSunMode(dayMode)
        aimGuide.setTwilightMode(!dayMode && useHorizon)
        updateModeTabs()
        if (dayMode) {
            captureButton.text = "Güneşi ölç"
            resultTextView.text = if (sunSightings.isEmpty())
                "GUNDUZ MODU\nGunese dogrultun, Gunes ekranin ortasinda olsun, sabit tutup olcum alin. En az 2 olcum gerekir: aralarinda 1-3 saat olursa en iyi sonuc."
            else sunResultText("")
        } else {
            captureButton.text = "Konumu bul"
            resultTextView.text = "Gece modu: acik gokyuzune dogrultup Konumu bul'a basin."
        }
    }

    /** Yildiz cozumunden bulunan GERCEK uzun kenar gorus acisi (metadatadan daha dogru): Gunes yonu icin saklanir. */
    private fun rememberMeasuredFov(longSideFovDeg: Double, matches: Int, k1: Double = 0.0) {
        if (matches < 12 || longSideFovDeg !in 25.0..120.0) return
        if (Math.abs(longSideFovDeg - horizontalFov) > 0.15 * horizontalFov) return
        val prefs = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
        if (k1 in -0.3..0.3) {
            val ok1 = prefs.getFloat("meas_k1", Float.NaN)
            prefs.edit().putFloat("meas_k1", if (ok1.isNaN()) k1.toFloat() else (0.8f * ok1 + 0.2f * k1.toFloat())).apply()
        }
        val old = prefs.getFloat("meas_fov_long", 0f)
        val nv = if (old > 0f) (0.8f * old + 0.2f * longSideFovDeg.toFloat()) else longSideFovDeg.toFloat()
        prefs.edit().putFloat("meas_fov_long", nv).apply()
    }

    private fun fovForSun(): Double {
        val m = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getFloat("meas_fov_long", 0f)
        return if (m > 0f && Math.abs(m - horizontalFov) <= 0.15 * horizontalFov) m.toDouble() else horizontalFov.toDouble()
    }

    private fun saveSunSightings() {
        val s = sunSightings.joinToString("\n") {
            val u = it.upCam; val v = it.vCam
            "${it.epochMs},${it.zenithDeg},${it.sigmaDeg},${it.azimuthHintDeg ?: Double.NaN}" +
                if (u == null && it.scaleArmDeg > 0.0) ",AH,${it.scaleArmDeg}" else if (u != null && v != null) ",${u[0]},${u[1]},${u[2]},${v[0]},${v[1]},${v[2]},${it.noiseSigmaDeg ?: it.sigmaDeg},${it.rotDeg}" else ""
        }
        getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().putString("sun_sightings", s).apply()
    }

    private fun loadSunSightings() {
        sunSightings.clear()
        val raw = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getString("sun_sightings", "") ?: ""
        val now = System.currentTimeMillis()
        for (line in raw.lines()) {
            val p = line.split(",")
            if (p.size < 4) continue
            try {
                val t = p[0].toLong()
                if (now - t > 24L * 3600_000L) continue
                val az = p[3].toDouble().takeIf { !it.isNaN() }
                if (p.size >= 11) sunSightings.add(SunSighting(t, p[1].toDouble(), p[2].toDouble(), az,
                    doubleArrayOf(p[4].toDouble(), p[5].toDouble(), p[6].toDouble()), doubleArrayOf(p[7].toDouble(), p[8].toDouble(), p[9].toDouble()), p[10].toDouble(),
                    if (p.size >= 12) p[11].toInt() else -1))
                else if (p.size >= 6 && p[4] == "AH") sunSightings.add(SunSighting(t, p[1].toDouble(), p[2].toDouble(), az, scaleArmDeg = p[5].toDouble()))
                else sunSightings.add(SunSighting(t, p[1].toDouble(), p[2].toDouble(), az))
            } catch (e: Exception) { /* bozuk satiri atla */ }
        }
    }

    // ------------------------------------------------------------------ GPS ile dogrulama (yalnizca test; varsayilan kapali)
    private var lastGps: android.location.Location? = null
    private var gpsCheckOn = false
    private val gpsListener = object : android.location.LocationListener {
        override fun onLocationChanged(l: android.location.Location) { lastGps = l }
        @Deprecated("eski API") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    @android.annotation.SuppressLint("MissingPermission")
    private fun startGps() {
        if (!gpsCheckOn || !hasLocationPermission()) return
        try {
            val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
            lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)?.let { lastGps = it }
            lm.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 2000L, 0f, gpsListener, mainLooper)
        } catch (e: Exception) { Log.w(TAG, "GPS baslatilamadi", e) }
    }

    private fun stopGps() {
        try { (getSystemService(LOCATION_SERVICE) as android.location.LocationManager).removeUpdates(gpsListener) } catch (_: Exception) {}
    }

    /** Taze (<5 dk, <100 m) GPS konumu varsa. */
    private fun freshGps(): android.location.Location? {
        val g = lastGps ?: return null
        val ageMs = (android.os.SystemClock.elapsedRealtimeNanos() - g.elapsedRealtimeNanos) / 1_000_000L
        return if (ageMs in 0..300_000L && g.accuracy in 0f..100f) g else null
    }

    private fun gpsLine(lat: Double, lon: Double): String {
        if (!gpsCheckOn) return ""
        val g = freshGps() ?: return "\nGPS dogrulama: GPS konumu yok (acik alanda bekleyin)"
        val d = ZenithFix.greatCircleKm(lat, lon, g.latitude, g.longitude)
        return String.format(Locale.US, "\nGPS'E GORE GERCEK HATA: %.2f km (GPS ±%.0f m)", d, g.accuracy)
    }

    /** Sonuc gunlugu (CSV satirlari, en fazla 500). GPS aciksa gercek hata da yazilir. */
    private fun logResult(kind: String, lat: Double, lon: Double, err68: Double) {
        val prefs = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
        val g = if (gpsCheckOn) freshGps() else null
        val trueErr = g?.let { ZenithFix.greatCircleKm(lat, lon, it.latitude, it.longitude) }
        val line = String.format(Locale.US, "%s,%s,%.6f,%.6f,%.2f,%s,%s,%s,%s,%s,%.1f,%s",
            java.time.Instant.now().toString(), kind, lat, lon, err68,
            g?.let { "%.6f".format(Locale.US, it.latitude) } ?: "", g?.let { "%.6f".format(Locale.US, it.longitude) } ?: "",
            g?.let { "%.0f".format(Locale.US, it.accuracy) } ?: "", trueErr?.let { "%.3f".format(Locale.US, it) } ?: "",
            if (tiltCalibration.isCalibrated(selectedDisplayRotationDeg)) "kalibreli" else "kalibresiz",
            SunEphemeris.pressureHpa, if (useHorizon) "ufuk" else "")
        val old = prefs.getString("result_log", "") ?: ""
        val lines = (old.lines().filter { it.isNotBlank() } + line).takeLast(500)
        prefs.edit().putString("result_log", lines.joinToString("\n")).apply()
    }

    private val exportLogLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val body = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getString("result_log", "") ?: ""
            contentResolver.openOutputStream(uri)?.use {
                it.write(("zaman_utc,yontem,enlem,boylam,tahmini_hata68_km,gps_enlem,gps_boylam,gps_dogruluk_m,gercek_hata_km,kalibrasyon,basinc_hpa,ufuk\n" + body + "\n").toByteArray())
            }
            Toast.makeText(this, "Sonuç günlüğü kaydedildi", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(this, "Kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    /** Kalibrasyon diyaloglari icin: taze GPS varsa onu, yoksa son girilen degeri onerir. */
    private fun calDefault(key: String, isLat: Boolean): String {
        val g = if (gpsCheckOn) freshGps() else null
        if (g != null && g.accuracy <= 30f) return "%.6f".format(Locale.US, if (isLat) g.latitude else g.longitude)
        return getSharedPreferences("kutup_prefs", MODE_PRIVATE).getString(key, "") ?: ""
    }

    // ------------------------------------------------------------------ birlesik sonuc (ayni yerden bagimsiz sonuclar)
    private var fixHistory: MutableList<FixRecord> = ArrayList()

    /** Sonucu gecmise ekler ve birlesik satiri dondurur. Gunes sonucu her yeni olcumde yeniden hesaplandigi icin tek kayit tutulur. */
    private fun recordFix(lat: Double, lon: Double, err68: Double, kind: String): String {
        logResult(kind, lat, lon, err68)
        val gps = gpsLine(lat, lon)
        return gps + recordFixCombined(lat, lon, err68, kind)
    }

    private fun recordFixCombined(lat: Double, lon: Double, err68: Double, kind: String): String {
        if (kind == "gunes") fixHistory.removeAll { it.kind == "gunes" }
        val now = System.currentTimeMillis()
        fixHistory.removeAll { now - it.epochMs > 48L * 3600_000L }
        fixHistory.add(FixRecord(now, lat, lon, err68, kind))
        while (fixHistory.size > 40) fixHistory.removeAt(0)
        getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().putString("fix_hist", FixCombiner.serialize(fixHistory)).apply()
        val c = FixCombiner.combine(fixHistory, now) ?: return ""
        if (c.err68Km >= err68 * 0.95) return ""
        return String.format(Locale.US, "\nBIRLESIK (ayni yerdeyseniz, %d sonuc: %s)\n%.4f°%s  %.4f°%s  ~%.0f km",
            c.count, c.kinds.joinToString("+"), abs(c.latDeg), if (c.latDeg >= 0) "K" else "G", abs(c.lonDeg), if (c.lonDeg >= 0) "D" else "B", c.err68Km)
    }

    private fun sunResultText(note: String): String {
        val n = sunSightings.size
        if (n < 2) return "Gunes olcumu $n/2 kaydedildi. $note\nIkinci olcumu en az ~20 dk, tercihen 1-3 saat sonra alin (Gunesin yonu degismeli)."
        val solveSet: List<SunSighting> = sunSightings
        val ahCount = solveSet.count { it.scaleArmDeg > 0.0 }
        val epsPrior = if (getSharedPreferences("kutup_prefs", MODE_PRIVATE).getFloat("meas_fov_long", 0f) > 0f) 0.001 else if (intrinsics != null) 0.003 else 0.006
        val fix = (if (ahCount >= 4) SunSolver.solveWithScale(solveSet, epsPrior) else if (n >= 4) SunSolver.solveWithBias(solveSet, 0.3) else null)
            ?: SunSolver.solve(solveSet) ?: return "Konum hesaplanamadi"
        lastEstimatedLatitude = fix.latDeg; lastEstimatedLongitude = fix.lonDeg; lastEstimatedErrKm = fix.errorKm68
        if (::showMapButton.isInitialized) showMapButton.isEnabled = true
        val span = (sunSightings.maxOf { it.epochMs } - sunSightings.minOf { it.epochMs }) / 60000L
        val sb = StringBuilder()
        sb.append(String.format(Locale.US, "KONUMUNUZ (GUNES, %d olcum)\n%.4f°%s  %.4f°%s\nTahmini hata: ~%.0f km",
            n, abs(fix.latDeg), if (fix.latDeg >= 0) "K" else "G", abs(fix.lonDeg), if (fix.lonDeg >= 0) "D" else "B", fix.errorKm68))
        if (fix.ambiguous && fix.altLatDeg != null && fix.altLonDeg != null) {
            sb.append(String.format(Locale.US, "\nDIKKAT: iki olasi konum var. Digeri: %.2f°, %.2f°. Hangisi dogruysa onu secin ya da 3. bir olcum alin.", fix.altLatDeg, fix.altLonDeg))
        }
        fix.biasDeg?.let { sb.append(String.format(Locale.US, "\nEgim sapmasi kestirildi ve giderildi: %.2f°", it)) }
        if (span < 20) sb.append("\nOlcumler arasi sure kisa (${span} dk): hata buyuk olabilir, daha sonra bir olcum daha alin.")
        else if (fix.errorKm68 > 100) sb.append("\nGeometri zayif: farkli saatte bir olcum daha alin.")
        val decNow = SunEphemeris.position(sunSightings.last().epochMs).decDeg
        if (abs(fix.latDeg) < 12.0 && abs(decNow) < 4.0)
            sb.append("\nUYARI: ekvator yakini + ekinoks donemi: Gunes geometrisi kuzey/guneyi ayiramiyor, hata buyuk olabilir. Gece (yildiz) modunu kullanin.")
        if (!fix.ambiguous) {
            val nb = SunSolver.bestNextTime(solveSet, fix, System.currentTimeMillis())
            if (nb != null && nb.expectedKm < fix.errorKm68 * 0.85) {
                val hhmm = java.text.SimpleDateFormat("HH:mm", Locale.US).format(java.util.Date(nb.epochMs))
                sb.append(String.format(Locale.US, "\nEn iyi sonraki olcum: ~%s (yerel saat) -> beklenen hata ~%.0f km", hhmm, nb.expectedKm))
            }
        }
        if (note.isNotEmpty()) sb.append("\n").append(note)
        if (!fix.ambiguous && n >= 3) sb.append(recordFix(fix.latDeg, fix.lonDeg, fix.errorKm68, "gunes"))
        else if (n >= 2) sb.append(gpsLine(fix.latDeg, fix.lonDeg))
        return sb.toString()
    }

    /**
     * GUNESLE KALIBRE ET: bilinen konumda (harita koordinati) alinan >=4 Gunes olcumunden sabit egim sapmasini cozer,
     * TiltCalibration'a ekler (gunduz + gece icin gecerli) ve olcumleri temizler.
     */
    private fun onSunCalibratePressed() {
        val usable = sunSightings.filter { it.upCam != null && it.vCam != null && it.rotDeg >= 0 }
        val rot = usable.groupBy { it.rotDeg }.maxByOrNull { it.value.size }?.key
        val set = if (rot == null) emptyList() else usable.filter { it.rotDeg == rot }
        if (set.size < 4 || rot == null) {
            Toast.makeText(this, "Önce GÜNDÜZ modunda, konumunuzu BİLDİĞİNİZ bir yerde en az 4 Güneş ölçümü alın (sabah-öğle-akşam, telefonu biraz döndürerek).", Toast.LENGTH_LONG).show()
            return
        }
        val prefs = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
        val latInput = EditText(this).apply { hint = "Enlem (örnek 41.0082)"; setText(calDefault("cal_lat", true)) }
        val lonInput = EditText(this).apply { hint = "Boylam (örnek 28.9784)"; setText(calDefault("cal_lon", false)) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 16, 48, 0); addView(latInput); addView(lonInput) }
        AlertDialog.Builder(this)
            .setTitle("Ölçümlerin alındığı GERÇEK konum")
            .setMessage("${set.size} Güneş ölçümü kullanılacak. Gerçek enlem/boylamı girin (ondalık derece, doğu +). Tüm ölçümler aynı yerden alınmış olmalı.")
            .setView(box)
            .setNegativeButton("İptal", null)
            .setPositiveButton("Kalibre et") { _, _ ->
                val lat = latInput.text.toString().replace(',', '.').toDoubleOrNull()
                val lon = lonInput.text.toString().replace(',', '.').toDoubleOrNull()
                if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                    Toast.makeText(this, "Geçersiz enlem/boylam", Toast.LENGTH_SHORT).show(); return@setPositiveButton
                }
                prefs.edit().putString("cal_lat", latInput.text.toString()).putString("cal_lon", lonInput.text.toString()).apply()
                val cal = SunSolver.calibrateAtSite(set, lat, lon)
                if (cal == null) { Toast.makeText(this, "Kalibrasyon hesaplanamadı", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                if (cal.rmsDeg > 0.3 || cal.deltaDeg > 2.0) {
                    resultTextView.text = String.format(Locale.US, "Kalibrasyon REDDEDILDI: artik %.2f°, sapma %.2f°. Girilen konum, saat ya da olcumler tutarsiz; eklenmedi.", cal.rmsDeg, cal.deltaDeg)
                    return@setPositiveButton
                }
                tiltCalibration.addExternal(rot, cal.delta, set.size, cal.rmsDeg)
                saveTiltCalibration()
                sunSightings.clear(); saveSunSightings()
                resultTextView.text = String.format(Locale.US,
                    "GUNES KALIBRASYONU TAMAM\nEgim sapmasi %.2f° giderilecek (artik %.2f°, %d olcum).%s\nBundan sonraki gunduz ve gece olcumlerinde otomatik uygulanir. Yeni olcumlere basla.",
                    cal.deltaDeg, cal.rmsDeg, set.size,
                    if (cal.sigmaDeg > 0.3) "\nUYARI: Gunes yonleri/telefon durusu cesitli degildi; sapmanin bir kismi belirlenemedi. Farkli saatlerde ve telefonu yatayda biraz cevirerek tekrar edin." else "")
            }
            .show()
    }

    // ------------------------------------------------------------------ MASA (ters cevirme) kalibrasyonu
    private class FlipStep(val axis: Int, val plus: Boolean, val text: String)
    private val flipSteps = listOf(
        FlipStep(2, true, "1/6  Telefonu düz bir masaya EKRAN YUKARI koyun, dokunmayın."),
        FlipStep(2, false, "2/6  AYNI yere EKRAN AŞAĞI çevirin (kamera tavana bakar), dokunmayın."),
        FlipStep(1, true, "3/6  Telefonu DİK tutun: alt kenarı masada, ekran size dönük, bir kitaba/duvara YASLAYIN."),
        FlipStep(1, false, "4/6  Şimdi BAŞ AŞAĞI: üst kenarı masada, AYNI kitaba AYNI açıyla yaslayın."),
        FlipStep(0, true, "5/6  YAN yatırın: SOL kenarı masada (ekran size dönük), aynı kitaba yaslayın."),
        FlipStep(0, false, "6/6  Diğer yan: SAĞ kenarı masada, aynı şekilde yaslayın.")
    )
    private val flipReadings = HashMap<Int, Array<DoubleArray?>>()

    /** 6 adim (her biri ~4 sn): her eksen +g / -g; destek egimi birbirini goturur. Ivmeolcer sapmasi kalici kaydedilir. */
    private fun startFlipCalibration(step: Int = 0) {
        if (step == 0) flipReadings.clear()
        if (step >= flipSteps.size) { finishFlipCalibration(); return }
        val st = flipSteps[step]
        AlertDialog.Builder(this)
            .setTitle("Masa kalibrasyonu")
            .setMessage(st.text + "\n\nHazır olunca ÖLÇ'e basın ve 4 saniye dokunmayın.")
            .setNegativeButton("İptal", null)
            .setPositiveButton("ÖLÇ") { _, _ ->
                resultTextView.text = "Olculuyor… dokunmayin (${step + 1}/6)"
                tiltSensor.startRawRecording()
                aimHandler.postDelayed({
                    val r = tiltSensor.stopRawRecording()
                    if (r == null || !FlipCalibration.isStill(r.second)) {
                        Toast.makeText(this, "Telefon kıpırdadı ya da veri yok: bu adımı tekrarlayın", Toast.LENGTH_LONG).show()
                        startFlipCalibration(step); return@postDelayed
                    }
                    val arr = flipReadings.getOrPut(st.axis) { arrayOfNulls(2) }
                    arr[if (st.plus) 0 else 1] = r.first
                    startFlipCalibration(step + 1)
                }, 4000L)
            }
            .show()
    }

    private fun finishFlipCalibration() {
        val pairs = HashMap<Int, Pair<DoubleArray, DoubleArray>>()
        for ((axis, arr) in flipReadings) { val a = arr[0]; val b = arr[1]; if (a != null && b != null) pairs[axis] = a to b }
        val res = FlipCalibration.compute(pairs)
        if (res == null) {
            resultTextView.text = "Masa kalibrasyonu BASARISIZ: yonler beklenenden farkli ya da sapma cok buyuk. Adimlari tekrar deneyin."
            return
        }
        // Gok kalibrasyonu olan donuslere dokunma (o, hizasizligi da icerir); digerlerine masa sapmasini yaz.
        val done = ArrayList<Int>()
        for (rot in listOf(0, 90, 180, 270)) {
            if (tiltCalibration.isCalibrated(rot)) continue
            tiltCalibration.addExternal(rot, res.deltaCam(rot), 3, 0.3)   // 0.3 derece: olculemeyen kamera-sensor hizasizligi payi
            done.add(rot)
        }
        saveTiltCalibration()
        val g = 9.80665
        resultTextView.text = String.format(Locale.US,
            "MASA KALIBRASYONU TAMAM\nIvmeolcer sapmasi: x %.2f°, y %.2f°, z %.2f° (gunduz Gunes olcumunde ~%.2f° etki)\n%s",
            Math.toDegrees(res.bias[0] / g), Math.toDegrees(res.bias[1] / g), Math.toDegrees(res.bias[2] / g),
            Math.toDegrees(Math.hypot(res.bias[1], res.bias[2]) / g),
            if (done.isEmpty()) "Tum ekran donusleri zaten gokle kalibreli: masa sonucu eklenmedi (gok kalibrasyonu daha kapsamli)."
            else "Uygulandi. Kamera-sensor hizasizligini olcmez: bir gece seri cekim (12 kare) onu da giderir.")
    }

    // Her Gunes olcumu SUN_BURST_N hizli kareden ortalanir (merkez ve egim gurultusu ~1/sqrt(N)).
    private class SunFrame(val x: Double, val y: Double, val w: Int, val h: Int, val up: DoubleArray, val spread: Float?, val rot: Int, val epochMs: Long, val az: Float, val horizon: HorizonLine? = null, val pp: DoubleArray? = null, val ah: SunPair? = null)
    private val sunFrames = ArrayList<SunFrame>()
    private var sunBurstActive = false
    private var sunBurstAttempts = 0
    private val SUN_BURST_N = 5

    private fun startSunBurst() {
        sunFrames.clear(); sunBurstAttempts = 0; sunBurstActive = true
        resultTextView.text = "Gunes olcumu: $SUN_BURST_N kare cekiliyor, telefonu sabit tutun (0/$SUN_BURST_N)"
        takePhotoForSelection()
    }

    private fun onSunFrame(
        det: SunDetection, w: Int, h: Int, up: DoubleArray?, spreadDeg: Float?, rotDeg: Int,
        epochMs: Long, compassAz: Float, horizon: HorizonLine? = null, pp: DoubleArray? = null, ah: SunPair? = null
    ) {
        val frame = if (det.ok && up != null) SunFrame(det.x, det.y, w, h, up, spreadDeg, rotDeg, epochMs, compassAz, horizon, pp, ah) else null
        sunBurstStep(frame, if (!det.ok) "Gunes olcumu basarisiz: ${det.reason}" else "Egim sensoru yetersiz; telefonu sabit tutup tekrar deneyin")
    }

    /** Bir kare bitti (basarili ya da degil): sonraki kareyi iste ya da olcumu sonlandir. */
    private fun sunBurstStep(frame: SunFrame?, failReason: String) {
        setProcessingState(false)
        if (!sunBurstActive) { resetCameraSession(); return }
        sunBurstAttempts++
        if (frame != null) sunFrames.add(frame)
        if (sunFrames.size < SUN_BURST_N && sunBurstAttempts < SUN_BURST_N + 3) {
            resultTextView.text = "Gunes olcumu: kare ${sunFrames.size}/$SUN_BURST_N - telefonu sabit tutun"
            aimHandler.postDelayed({ if (!isDestroyed && sunBurstActive && dayMode) takePhotoForSelection() }, 250L)
            return
        }
        sunBurstActive = false
        resetCameraSession()
        if (sunFrames.isEmpty()) { resultTextView.text = failReason; return }
        finalizeSunBurst()
    }

    private fun finalizeSunBurst() {
        val rot0 = sunFrames[0].rot
        val same = sunFrames.filter { it.rot == rot0 }
        fun unit3(v: DoubleArray): DoubleArray { val n = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); return doubleArrayOf(v[0] / n, v[1] / n, v[2] / n) }
        fun angDeg(a: DoubleArray, b: DoubleArray) = Math.toDegrees(Math.acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0)))
        val med = unit3(DoubleArray(3) { k -> same.map { it.up[k] }.sorted()[same.size / 2] })
        var good = same.filter { angDeg(unit3(it.up), med) < 0.5 }
        if (good.isEmpty()) good = same
        val n = good.size
        val meanUp = unit3(DoubleArray(3) { k -> good.sumOf { unit3(it.up)[k] } / n })
        val inter = Math.sqrt(good.sumOf { angDeg(unit3(it.up), meanUp).let { a -> a * a } } / n)
        val meanSpread = good.map { (it.spread ?: 0.3f).toDouble() }.average()
        val eff = Math.max(Math.max(meanSpread, inter) / Math.sqrt(Math.max(1.0, n * 0.6)), 0.01)
        val epoch = good.map { it.epochMs }.average().toLong()
        val f0 = good[0]
        val extra = if (same.size < sunFrames.size) " (ekran donusu degisen kareler atildi)" else if (n < same.size) " (${same.size - n} oynak kare atildi)" else ""
        // YAPAY UFUK otomatik: karelerin cogunda Gunes + su yansimasi bulunduysa onu kullan (el titremesi onemsiz: tum kareler)
        val ahFrames = same.count { it.ah != null }
        if (ahFrames >= Math.max(2, Math.ceil(0.6 * same.size).toInt())) {
            if (finalizeArtificialHorizon(same.filter { it.ah != null }, same.filter { it.ah != null }.map { it.epochMs }.average().toLong(), rot0,
                    if (same.size < sunFrames.size) " (ekran donusu degisen kareler atildi)" else "")) return
        }
        val ahFallback = if (useAH) " | Su kabi yansimasi bulunamadi/tutarsiz: normal yonteme gecildi." else ""
        // Ufuk: karelerin cogunda bulunduysa ve birbiriyle tutarliysa ortalama dikey yon
        var hUp: DoubleArray? = null; var hLines = 0
        if (useHorizon) {
            val fp = sunFPx(f0.w, f0.h)
            val dipH = HorizonGeometry.dipDeg(eyeHeightM())
            val ups = good.mapNotNull { fr -> fr.horizon?.let { HorizonGeometry.trueUpFromHorizon(it, fr.w, fr.h, fp, fr.pp?.get(0) ?: 0.0, fr.pp?.get(1) ?: 0.0, dipH) } }
            hLines = ups.size
            if (ups.size >= Math.max(2, Math.ceil(0.6 * n).toInt())) {
                val m = unit3(DoubleArray(3) { k -> ups.sumOf { unit3(it)[k] } / ups.size })
                if (ups.all { angDeg(unit3(it), m) < 0.15 }) hUp = m
            }
        }
        addSunSighting(f0.w, f0.h, good.map { it.x }.average() - (f0.pp?.get(0) ?: 0.0), good.map { it.y }.average() - (f0.pp?.get(1) ?: 0.0), meanUp, eff.toFloat(), rot0, epoch, f0.az, n, extra + ahFallback, hUp, hLines)
    }

    @Volatile private var useHorizon = false
    @Volatile private var useAH = false

    /** Yildiz cozumlerinden olculen radyal bozulma (k1); yoksa 0. Yapay ufukta Gunes/yansima merkezden uzak. */
    private fun measuredK1(): Double = getSharedPreferences("kutup_prefs", MODE_PRIVATE).getFloat("meas_k1", 0f).toDouble()

    /**
     * Yapay ufuk sonucu: her karede gorunen zenit = 90 - (Gunes-yansima acisi)/2 (ivmeolcersiz). Kareler ortalanir;
     * odak olcegi hatasina duyarlilik (kol) kaydedilir, coklu olcumde konumla birlikte kestirilir.
     */
    /** @return true: yapay ufuk olcumu eklendi; false: tutarsiz, normal yonteme donulsun. */
    private fun finalizeArtificialHorizon(good: List<SunFrame>, epoch: Long, rot0: Int, extra: String): Boolean {
        val f0 = good[0]
        val fp = sunFPx(f0.w, f0.h); val k1 = measuredK1()
        val zs = ArrayList<Double>(); var maxDev = 0.0
        for (fr in good) {
            val pr = fr.ah ?: continue
            val ppx = fr.pp?.get(0) ?: 0.0; val ppy = fr.pp?.get(1) ?: 0.0
            val vs = ArtificialHorizon.ray(pr.sunX, pr.sunY, fr.w, fr.h, fp, ppx, ppy, k1)
            val vr = ArtificialHorizon.ray(pr.reflX, pr.reflY, fr.w, fr.h, fp, ppx, ppy, k1)
            val upO = ArtificialHorizon.upFromPair(vs, vr)
            val su = if (tiltCalibration.isCalibrated(fr.rot)) tiltCalibration.correct(fr.rot, fr.up) else fr.up
            maxDev = maxOf(maxDev, ArtificialHorizon.angleDeg(upO, ZenithFix.unit(su)))
            zs.add(ArtificialHorizon.apparentZenithDeg(vs, vr))
        }
        if (zs.size < 2) return false
        if (maxDev > 5.0) return false   // yanlis parlak nokta (lens parlamasi?) -> normal yontem
        val zMean = zs.average()
        val sd = Math.sqrt(zs.sumOf { (it - zMean) * (it - zMean) } / (zs.size - 1))
        if (sd > 0.1) return false       // dalgali su -> normal yontem
        val alt = 90.0 - zMean
        if (alt < 8.0) return false
        val zTrue = SunEphemeris.trueZenithDistanceDeg(zMean)
        val sigma = Math.sqrt(0.012 * 0.012 + (sd / Math.sqrt(zs.size.toDouble())).let { it * it })
        sunSightings.add(SunSighting(epoch, zTrue, sigma, f0.az.toDouble(), null, null, sigma, rot0, scaleArmDeg = alt))
        saveSunSightings()
        val note = "YAPAY UFUK (ivmeolcersiz): ${zs.size} kare, Gunes yuksekligi %.2f° (kareler arasi ±%.3f°)$extra".format(alt, sd) +
            (if (getSharedPreferences("kutup_prefs", MODE_PRIVATE).getFloat("meas_fov_long", 0f) <= 0f) " | Kamera olcegi yildizla olculmedi: bir gece yildiz cekimi hassasiyeti artirir" else "")
        resultTextView.text = sunResultText(note)
        return true
    }
    private fun eyeHeightM(): Double = (findViewById<EditText>(R.id.eyeHeightInput).text.toString().replace(',', '.').toDoubleOrNull() ?: 2.0).coerceIn(0.0, 3000.0)
    private fun sunFPx(w: Int, h: Int) = (maxOf(w, h) / 2.0) / Math.tan(Math.toRadians(fovForSun() / 2.0))

    private fun addSunSighting(
        w: Int, h: Int, cxPx: Double, cyPx: Double, up: DoubleArray, spreadDeg: Float?, rotDeg: Int,
        epochMs: Long, compassAz: Float, frames: Int, extraNote: String, hUp: DoubleArray? = null, hLines: Int = 0
    ) {
        val fPx = sunFPx(w, h)
        val dx = cxPx - (w - 1) / 2.0
        val dy = cyPx - (h - 1) / 2.0
        val vx = dx / fPx; val vy = dy / fPx
        val nrm = Math.sqrt(vx * vx + vy * vy + 1.0)
        val offDeg = Math.toDegrees(Math.atan(Math.hypot(dx, dy) / fPx))
        val calibrated = tiltCalibration.isCalibrated(rotDeg)
        val upSensor = if (calibrated) tiltCalibration.correct(rotDeg, up) else up
        fun zOf(u: DoubleArray) = Math.toDegrees(Math.acos(((u[0] * vx + u[1] * vy + u[2]) / nrm).coerceIn(-1.0, 1.0)))
        var usedHorizon = false
        var horizonNote = if (useHorizon && hUp == null) " Ufuk bulunamadi/tutarsiz (karede net duz ufuk yok): sensor kullanildi." else ""
        val dipDeg = HorizonGeometry.dipDeg(eyeHeightM())
        if (hUp != null) {
            val dev = Math.toDegrees(Math.acos((hUp[0] * upSensor[0] + hUp[1] * upSensor[1] + hUp[2] * upSensor[2]).coerceIn(-1.0, 1.0)))
            if (dev < 3.0) usedHorizon = true
            else horizonNote = " Ufuk sensorle uyusmadi (%.1f° fark; dag/engebe olabilir): sensor kullanildi.".format(dev)
        }
        val upUsed = if (usedHorizon) hUp!! else upSensor
        val zApp = zOf(upUsed)   // ufukta koni modeli cokusu zaten iceriyor
        if (90.0 - zApp < 8.0) {
            resultTextView.text = "Gunes cok alcak (%.0f°): atmosfer kirilmasi hatayi buyutur. Daha yukselince olcun.".format(90.0 - zApp)
            return
        }
        val dirHint = (if (dx > 0) "saga" else "sola") + " ve " + (if (dy > 0) "asagi" else "yukari")
        if (offDeg > 8.0) {
            resultTextView.text = "Gunes ekranin ortasindan cok uzak (%.0f°): telefonu %s cevirip ortalayin, sonra tekrar olcun.".format(offDeg, dirHint)
            return
        }
        val zTrue = SunEphemeris.trueZenithDistanceDeg(zApp)
        val sysSigma = if (usedHorizon) 0.0 else if (calibrated) {
            val r = tiltCalibration.residualDeg(rotDeg).let { if (it.isNaN()) 0.1 else it }
            Math.sqrt(0.05 * 0.05 + r * r / tiltCalibration.frameCount(rotDeg))
        } else 0.3
        val spread = (spreadDeg ?: 0.3f).toDouble()
        val cen2 = Math.max(0.015 * 0.015, 0.03 * 0.03 / frames)
        val sigma = Math.sqrt(sysSigma * sysSigma + spread * spread + (0.03 * offDeg) * (0.03 * offDeg) + cen2)
        val noiseSigma = Math.sqrt(spread * spread + (0.03 * offDeg) * (0.03 * offDeg) + cen2)
        if (usedHorizon) {
            val elev = 90.0 - zApp
            val hs = Math.sqrt(0.04 * 0.04 + (0.002 * elev) * (0.002 * elev) + 0.02 * 0.02 + (0.03 * offDeg) * (0.03 * offDeg) + cen2)
            sunSightings.add(SunSighting(epochMs, zTrue, hs, compassAz.toDouble(), null, null, hs, rotDeg))
        } else {
            sunSightings.add(SunSighting(epochMs, zTrue, sigma, compassAz.toDouble(),
                doubleArrayOf(upUsed[0], upUsed[1], upUsed[2]), doubleArrayOf(vx / nrm, vy / nrm, 1.0 / nrm), noiseSigma, rotDeg))
        }
        saveSunSightings()
        val note = "$frames kare ortalandi$extraNote. " + (if (usedHorizon) "UFUKLA olculdu (ivmeolcersiz, goz yuksekligi %.1f m).".format(eyeHeightM()) else if (calibrated) "Sensor kalibreli." else "Sensor KALIBRE DEGIL: bilinen konumda 'Güneşle kalibre et' ile hata kucultun.") + horizonNote +
            (if (offDeg > 3.0) " Gunes ortada degildi (%.1f°): bir sonrakinde %s cevirip ortalayin.".format(offDeg, dirHint) else "")
        resultTextView.text = sunResultText(note)
        infoTextView.text = String.format(Locale.US, "Gunes: yukseklik %.2f° | merkezden %.1f° | belirsizlik ±%.2f° | titreme ±%.2f°", 90.0 - zApp, offDeg, sigma, spread)
    }

    private fun saveTiltCalibration() {
        getSharedPreferences("kutup_prefs", MODE_PRIVATE).edit().putString("tilt_cal", tiltCalibration.serialize()).apply()
    }

    /**
     * Sensor kalibrasyonu: BILINEN konumda cekilmis, sensor fuzyonlu bir kareyle, telefonun sabit
     * egim sapmasini ogrenir. Ne kadar cok kare (farkli gece/aci), o kadar iyi: en az ~8-10 oneririz.
     */
    private fun onCalibratePressed() {
        val bitmap = selectedBitmap
        val upMeasured = selectedUpMeasured
        val epochMs = selectedCaptureEpochMs
        val locator = zenithLocator
        if (bitmap == null || selectedSource != CaptureSource.CAMERA || upMeasured == null || epochMs == null) {
            Toast.makeText(this, "Önce uygulamanın kamerasıyla (sensör füzyonlu) bir gece fotoğrafı çekin", Toast.LENGTH_LONG).show()
            return
        }
        if (locator == null) {
            Toast.makeText(this, "Yıldız kataloğu hazır değil, biraz bekleyin", Toast.LENGTH_SHORT).show()
            return
        }
        val prefs = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
        val latInput = EditText(this).apply { hint = "Enlem (örnek 41.0082)"; setText(calDefault("cal_lat", true)) }
        val lonInput = EditText(this).apply { hint = "Boylam (örnek 28.9784)"; setText(calDefault("cal_lon", false)) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(latInput); addView(lonInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Bu fotoğrafın çekildiği gerçek konum")
            .setMessage("Telefon sapmasını öğrenmek için gerçek enlem/boylamı girin (ondalık derece, boylam doğu +). Telefon sabitken çekin.")
            .setView(box)
            .setNegativeButton("İptal", null)
            .setPositiveButton("Kalibre et") { _, _ ->
                val lat = latInput.text.toString().replace(',', '.').toDoubleOrNull()
                val lon = lonInput.text.toString().replace(',', '.').toDoubleOrNull()
                if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                    Toast.makeText(this, "Geçersiz enlem/boylam", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                prefs.edit().putString("cal_lat", latInput.text.toString()).putString("cal_lon", lonInput.text.toString()).apply()
                setProcessingState(true)
                val rot = selectedDisplayRotationDeg
                val ppCal = selectedPpOffset
                cameraExecutor.execute {
                    val stars = OpticalCenter.shiftStars(starDetector.detectStars(bitmap), ppCal)
                    val trueUp = locator.trueUpFromKnownSite(
                        stars, bitmap.width, bitmap.height, horizontalFov.toDouble(), lat, lon, epochMs
                    )
                    runOnUiThread {
                        setProcessingState(false)
                        if (trueUp == null) {
                            Toast.makeText(this, "Yıldızlar çözülemedi, kalibrasyon eklenmedi", Toast.LENGTH_LONG).show()
                        } else if (!tiltCalibration.addFrame(rot, upMeasured, trueUp)) {
                            Toast.makeText(this, "Bu kare ortalamadan çok saptı (>1.5°), atlandı. Sabit tutup tekrar çekin.", Toast.LENGTH_LONG).show()
                        } else {
                            saveTiltCalibration()
                            val n = tiltCalibration.frameCount(rot)
                            val res = tiltCalibration.residualDeg(rot)
                            Toast.makeText(
                                this,
                                "Kalibrasyon: $n kare" + (if (res.isNaN()) "" else " | tutarlılık ±%.2f°".format(res)) +
                                    (if (n < 8) " | en az 8-10 kare önerilir" else " | yeterli"),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun showHowToShootOnce() {
        val prefs = getSharedPreferences("kutup_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("howto_seen", false)) return
        AlertDialog.Builder(this)
            .setTitle("Nasıl kullanılır?")
            .setMessage(
                "1) Açık gökyüzüne bakın, telefonu ekrandaki yeşil aralıkta tutun.\n" +
                "2) Çizgi yatay, halka dolu olunca 'Konumu bul' tuşuna basın.\n" +
                "3) Telefonu sabit tutun (tripod ya da bir yere dayayın).\n" +
                "4) Uygulama 12 kare çeker: her karede telefonu aynı eğimle yana ~90° çevirin. Erken bitirmek için Bitir'e basın.\n" +
                "5) Sonuç ekranın altında görünür. Telefon saati otomatik (ağ) olmalı.\n\n" +
                "EN HASSAS (deniz/düz arazi): Gelişmiş ayarlarda 'Ufku kullan'ı açın; gün batımından 20-40 dk sonra ufuk + parlak yıldızlar aynı karede olacak şekilde alçak tutup çekin (ivmeölçer kullanılmaz).\n\n" +
                "GÜNDÜZ için 'Gündüz' sekmesine dokunun: Güneşe doğrultup (ortada olsun) en az 2 ölçüm alın, aralarında 1-3 saat olsun.\n\nİnce ayarlar 'Gelişmiş ayarlar' altındadır."
            )
            .setPositiveButton("Anladım") { _, _ -> prefs.edit().putBoolean("howto_seen", true).apply() }
            .show()
    }

    private val appStartMs = android.os.SystemClock.elapsedRealtime()
    private var warmupNoticeShown = false

    private fun takePhotoForSelection() {
        if (!warmupNoticeShown && android.os.SystemClock.elapsedRealtime() - appStartMs < SENSOR_WARMUP_MS) {
            warmupNoticeShown = true
            Toast.makeText(this, "İpucu: sensörler ilk ~2 dk ısınırken kayar; daha doğru sonuç için uygulamayı biraz açık tutup sonra çekin.", Toast.LENGTH_LONG).show()
        }
        val localImageCapture = imageCapture
        if (localImageCapture == null) {
            Toast.makeText(this, "Kamera hazır değil", Toast.LENGTH_SHORT).show()
            sunBurstActive = false
            return
        }

        setProcessingState(true)
        val opts = if (dayMode) (if (useAH) sunOptionsAH ?: sunOptions else sunOptions) else if (useHorizon) null else nightOptions   // alacakaranlik: otomatik pozlama (gokyuzu doymasin, ufuk gorunsun)
        val cam = camera
        if (opts != null && cam != null) {
            try {
                Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(opts)
                    .addListener({ runTakePicture(localImageCapture) }, ContextCompat.getMainExecutor(this))
                return
            } catch (e: Exception) {
                Log.w(TAG, "Manuel pozlama uygulanamadi, varsayilan cekim", e)
            }
        }
        runTakePicture(localImageCapture)
    }

    private fun runTakePicture(localImageCapture: ImageCapture) {
        localImageCapture.takePicture(
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    restoreAutoExposure()
                    // Sensor penceresi cekim anina ait: once (ana is parcacigi) hesaplanir.
                    // Pozlama penceresi (sensor zaman tabaninda) + ortasindaki gercek saat; yoksa son 1-3 sn ve "simdi".
                    val nowNs = android.os.SystemClock.elapsedRealtimeNanos()
                    val dayCapture = dayMode
                    val expNs = if (dayCapture) sunExposureNs else nightExposureNs
                    val startNs = image.imageInfo.timestamp
                    val timestampOk = expNs > 0L && cameraTimestampRealtime && nowNs - startNs in 0L..30_000_000_000L
                    var tilt: CameraTilt?
                    val captureEpochMs: Long
                    if (timestampOk) {
                        tilt = tiltSensor.estimateForWindow(localImageCapture.targetRotation, startNs, startNs + expNs)
                        // Tripod/sabit: telefon pozlamadan once de hareketsizse ayni yonun ortalamasini uzat (gurultu ~1/sqrt(N)).
                        if (tilt != null && tilt.spreadDeg < TRIPOD_SPREAD_DEG) {
                            for (extraSec in doubleArrayOf(10.0, 6.0, 3.0)) {
                                val t2 = tiltSensor.estimateForWindow(localImageCapture.targetRotation, startNs - (extraSec * 1e9).toLong(), nowNs)
                                if (t2 != null && t2.spreadDeg <= TRIPOD_SPREAD_DEG * 1.5f) { tilt = t2; break }
                            }
                        }
                        captureEpochMs = System.currentTimeMillis() - (nowNs - startNs) / 1_000_000L + expNs / 2_000_000L
                    } else {
                        tilt = tiltSensor.estimateForCapture(localImageCapture.targetRotation, Math.max(1.0, expNs / 1e9))
                        captureEpochMs = System.currentTimeMillis() - (if (expNs > 0L) expNs / 2_000_000L + 300L else 0L)
                    }
                    val useTilt = tilt != null && tilt.quality >= MIN_TILT_QUALITY
                    if (tilt != null && tilt.spreadDeg > SHAKY_TILT_SPREAD_DEG) {
                        Toast.makeText(this@MainActivity, "Telefon titredi (±%.1f°). Sabit tutup tekrar çekin.".format(tilt.spreadDeg), Toast.LENGTH_LONG).show()
                    }
                    val capturePitch = if (useTilt) tilt!!.pitchDeg else compass.getPitchDegrees()
                    val captureRoll = if (useTilt) tilt!!.rollDeg else compass.getRollDegrees()
                    val captureRotationDeg = TiltEstimator.surfaceRotationToDegrees(localImageCapture.targetRotation)
                    val upMeasured = if (useTilt) ZenithFix.upFromTilt(capturePitch.toDouble(), captureRoll.toDouble()) else null
                    val tiltSpread = if (useTilt) tilt!!.spreadDeg else null
                    val tiltLabel = if (useTilt) {
                        "Pitch/Roll: Sensor füzyonu (±%.2f°%s)".format(tilt!!.spreadDeg, if (tilt.usedGyro) ", jiroskop" else "")
                    } else null
                    cameraExecutor.execute {
                        try {
                            val rawBitmap = imageToBitmap(image)
                            val bitmap = rotateBitmap(rawBitmap, image.imageInfo.rotationDegrees)
                            val pp = intrinsics?.let { OpticalCenter.offsetInBitmap(it, image.imageInfo.rotationDegrees, bitmap.width, bitmap.height) }
                            if (dayCapture) {
                                val bw = bitmap.width; val bh = bitmap.height
                                val gray = SunDetector.toGray(bitmap)
                                // YAPAY UFUK: Gunes + su yansimasi ayni karede (yansima sensor ongorusunun yakininda aranir)
                                // Anahtar kapali olsa da her karede aranir: yansima varsa yapay ufuk otomatik secilir.
                                val ahPair = if (upMeasured != null)
                                    ArtificialHorizon.detectPair(gray, bw, bh, sunFPx(bw, bh), pp?.get(0) ?: 0.0, pp?.get(1) ?: 0.0, measuredK1(), upMeasured)
                                else null
                                val det = if (ahPair != null) SunDetection(true, ahPair.sunX, ahPair.sunY, ahPair.sunArea)
                                    else SunDetector.detect(gray, bw, bh)
                                val hLine = if (det.ok && useHorizon && ahPair == null) HorizonDetector.detect(gray, bw, bh, det.x) else null
                                runOnUiThread { onSunFrame(det, bw, bh, upMeasured, tiltSpread, captureRotationDeg, captureEpochMs, compass.getAzimuth(), hLine, pp, ahPair) }
                                return@execute
                            }
                            runOnUiThread {
                                setSelectedPhoto(
                                    bitmap = bitmap,
                                    source = CaptureSource.CAMERA,
                                    capturePitchDeg = capturePitch,
                                    captureRollDeg = captureRoll,
                                    captureAzimuthDeg = compass.getAzimuth(),
                                    captureDateTime = nowMinutePrecision(),
                                    tiltLabel = tiltLabel,
                                    tiltSpreadDeg = tiltSpread,
                                    captureEpochMs = captureEpochMs,
                                    displayRotationDeg = captureRotationDeg,
                                    upMeasured = upMeasured,
                                    ppOffset = pp
                                )
                                if (burstActive) {
                                    onBurstFrameCaptured()
                                } else {
                                    setProcessingState(false)
                                    resetCameraSession()
                                    resultTextView.text = "Fotograf cekildi, konum hesaplaniyor…"
                                    onCalculatePressed()
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Kamera fotografi hazirlama hatasi", e)
                            runOnUiThread {
                                Toast.makeText(this@MainActivity, "Fotoğraf hazırlanamadı", Toast.LENGTH_SHORT).show()
                                if (sunBurstActive) sunBurstStep(null, "Fotograf hazirlanamadi")
                                else if (burstActive) burstFrameDone(null) else setProcessingState(false)
                            }
                        } finally {
                            image.close()
                        }
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    restoreAutoExposure()
                    Log.e(TAG, "Fotograf cekme hatasi", exc)
                    Toast.makeText(this@MainActivity, "Fotoğraf çekilemedi", Toast.LENGTH_SHORT).show()
                    if (sunBurstActive) sunBurstStep(null, "Fotograf cekilemedi")
                    else if (burstActive) burstFrameDone(null) else { setProcessingState(false); resetCameraSession() }
                }
            }
        )
    }

    private fun setSelectedPhoto(
        bitmap: Bitmap,
        source: CaptureSource,
        capturePitchDeg: Float? = null,
        captureRollDeg: Float? = null,
        captureAzimuthDeg: Float? = null,
        captureDateTime: LocalDateTime? = null,
        tiltLabel: String? = null,
        tiltSpreadDeg: Float? = null,
        captureEpochMs: Long? = null,
        displayRotationDeg: Int = 0,
        upMeasured: DoubleArray? = null,
        ppOffset: DoubleArray? = null
    ) {
        if (!burstActive) selectedBitmap?.recycle()
        selectedBitmap = bitmap
        selectedSource = source
        selectedCameraPitchDeg = capturePitchDeg ?: compass.getPitchDegrees()
        selectedCameraRollDeg = captureRollDeg ?: compass.getRollDegrees()
        selectedCameraAzimuthDeg = captureAzimuthDeg ?: compass.getAzimuth()
        selectedTiltLabel = if (source == CaptureSource.CAMERA) tiltLabel else null
        selectedTiltSpreadDeg = if (source == CaptureSource.CAMERA) tiltSpreadDeg else null
        selectedCaptureEpochMs = if (source == CaptureSource.CAMERA) captureEpochMs else null
        selectedDisplayRotationDeg = displayRotationDeg
        selectedUpMeasured = if (source == CaptureSource.CAMERA) upMeasured else null
        selectedPpOffset = if (source == CaptureSource.CAMERA) ppOffset else null
        selectedCaptureDateTime = captureDateTime ?: nowMinutePrecision()
        if (source == CaptureSource.CAMERA) {
            selectedExifDateTime = null
            selectedExifAzimuthDeg = null
        }
        val srcLabel = if (source == CaptureSource.CAMERA) "KAMERA" else "GALERI"
        infoTextView.text = "Secilen kaynak: $srcLabel | Hesapla'ya basın"
        resultTextView.text = "Hazir"
        updateCalculateButton()
    }

    private fun onCalculatePressed() {
        val bitmap = selectedBitmap
        val source = selectedSource
        if (bitmap == null || source == null) {
            Toast.makeText(this, "Önce fotoğraf çek veya galeriden seç", Toast.LENGTH_SHORT).show()
            return
        }

        val observationDateTime = resolveObservationDateTime(source)
        if (observationDateTime == null) {
            Toast.makeText(this, "Format: YYYY-MM-DD ve HH:mm", Toast.LENGTH_SHORT).show()
            return
        }

        val calibration = resolveOrientationCalibration(source, bitmap.height, verticalFov, hemisphereMode)

        setProcessingState(true)
        val useOfflinePlate = offlinePlateSwitch.isChecked
        cameraExecutor.execute {
            // 1) Zenit yontemi (cihaz ici yildiz cozumu + egim + saat). Olmazsa eski yonteme dus.
            val zenith = tryZenithLocate(bitmap, source, observationDateTime, calibration)
            if (zenith.first) return@execute
            processBitmap(
                bitmap = bitmap,
                source = source,
                observationDateTime = observationDateTime,
                pitchForSolve = calibration.pitchDeg,
                rollForSolve = calibration.rollDeg,
                azimuthForSolve = calibration.azimuthDeg,
                calibrationNote = calibration.note + " | Zenit: " + zenith.second,
                useOfflinePlate = useOfflinePlate
            )
        }
    }

    private class ZenithComputation(
        val out: ZenithOutcome,
        val spreadDeg: Double,
        /** Kareler arasi ortak (azalmayan) egim belirsizligi. */
        val systematicSigmaDeg: Double,
        val timeSigmaSec: Double,
        val calNote: String,
        /** Karede kullanilan zenit yonu (kamera ekseninde, kalibrasyon uygulanmis olabilir). */
        val upUsedCam: DoubleArray,
        val epochMs: Long
    ) {
        val tiltSigmaDeg: Double get() = Math.hypot(spreadDeg, systematicSigmaDeg)
    }

    /** Tek kare zenit hesabi (arka is parcacigi). @return (sonuc, basarisizlik nedeni) */
    /** Karenin cekim anindaki olcumleri (arka plan hesabi sonraki kareden etkilenmesin). */
    private class FrameMeta(val epochMs: Long?, val up: DoubleArray?, val rot: Int, val spread: Float?, val pp: DoubleArray? = null)

    private fun currentMeta() = FrameMeta(selectedCaptureEpochMs, selectedUpMeasured, selectedDisplayRotationDeg, selectedTiltSpreadDeg, selectedPpOffset)

    private fun computeZenith(
        bitmap: Bitmap,
        source: CaptureSource,
        observationDateTime: LocalDateTime,
        calibration: OrientationCalibration,
        meta: FrameMeta = currentMeta()
    ): Pair<ZenithComputation?, String> {
        val locator = zenithLocator ?: return Pair(null, "katalog hazir degil")
        if (calibration.note.contains("varsayim", ignoreCase = true)) {
            return Pair(null, "egim verisi yok (Pitch/Roll elle girin)")
        }
        return try {
            val stars = OpticalCenter.shiftStars(starDetector.detectStars(bitmap), if (source == CaptureSource.CAMERA) meta.pp else null)
            val useExactTime = source == CaptureSource.CAMERA && dateModeToday.isChecked && meta.epochMs != null
            val epochMs = if (useExactTime) meta.epochMs!! else
                observationDateTime.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val timeSigma = if (useExactTime) 2.0 else 30.0
            // ALACAKARANLIK / UFUK: karede duz ufuk varsa dikey ufuktan (ivmeolcersiz), yon yildizlardan
            var twilightNote = ""
            if (useHorizon && source == CaptureSource.CAMERA) {
                val line0 = HorizonDetector.detect(SunDetector.toGray(bitmap), bitmap.width, bitmap.height, null)
                if (line0 == null) twilightNote = " | Ufuk bulunamadi: sensor kullanildi"
                else {
                    val pp = meta.pp
                    val line = if (pp == null) line0 else line0.copy(b = line0.b + line0.a * pp[0] - pp[1])
                    val sensorUp = meta.up?.let { if (tiltCalibration.isCalibrated(meta.rot)) tiltCalibration.correct(meta.rot, it) else it }
                    val o = locator.locateWithHorizon(stars, bitmap.width, bitmap.height, horizontalFov.toDouble(), line,
                        HorizonGeometry.dipDeg(eyeHeightM()), epochMs, timeSigma, sensorUp)
                    if (o.ok) {
                        val hs = ((o.errorKm68 / 1.51) / 111.195).coerceAtLeast(0.01)
                        return Pair(ZenithComputation(o, 0.0, hs, timeSigma, "UFUK + YILDIZ (ivmeolcersiz, alacakaranlik)", sensorUp ?: doubleArrayOf(0.0, 0.0, 1.0), epochMs), "ok")
                    }
                    twilightNote = " | Ufuk modu olmadi (${o.message}): sensor kullanildi"
                }
            }
            val fused = source == CaptureSource.CAMERA && meta.up != null && calibration.note.contains("füzyonu")
            val rot = meta.rot
            val calibrated = fused && tiltCalibration.isCalibrated(rot)
            val spread = if (fused) (meta.spread ?: 0.5f).toDouble() else 0.0
            val sysSigma = when {
                calibrated -> {
                    val r = tiltCalibration.residualDeg(rot).let { if (it.isNaN()) 0.1 else it }
                    Math.sqrt(0.05 * 0.05 + r * r / tiltCalibration.frameCount(rot))
                }
                fused -> 0.5
                calibration.note.contains("Manuel") -> 1.0
                calibration.note.contains("Ufuk") -> 1.5
                else -> 2.0
            }
            val tiltSigma = Math.hypot(spread, sysSigma)
            val calNote = (if (calibrated) "Sensor kalibreli (${tiltCalibration.frameCount(rot)} kare)" else "Sensor KALIBRE DEGIL (kalibre etmeniz önerilir)") + twilightNote
            val upUsed = if (calibrated) tiltCalibration.correct(rot, meta.up!!)
                else ZenithFix.upFromTilt(calibration.pitchDeg.toDouble(), calibration.rollDeg.toDouble())
            val out = if (calibrated) {
                locator.locate(
                    stars = stars, widthPx = bitmap.width, heightPx = bitmap.height,
                    longSideFovDeg = horizontalFov.toDouble(),
                    upCam = tiltCalibration.correct(rot, meta.up!!),
                    epochMillis = epochMs, tiltSigmaDeg = tiltSigma, timeSigmaSec = timeSigma
                )
            } else {
                locator.locate(
                    stars = stars, widthPx = bitmap.width, heightPx = bitmap.height,
                    longSideFovDeg = horizontalFov.toDouble(),
                    pitchDeg = calibration.pitchDeg.toDouble(), rollDeg = calibration.rollDeg.toDouble(),
                    epochMillis = epochMs, tiltSigmaDeg = tiltSigma, timeSigmaSec = timeSigma,
                    wideFovSearch = source == CaptureSource.GALLERY
                )
            }
            if (!out.ok) Pair(null, out.message) else Pair(ZenithComputation(out, spread, sysSigma, timeSigma, calNote, upUsed, epochMs), "ok")
        } catch (e: Exception) {
            Log.e(TAG, "Zenit hesabi hatasi", e)
            Pair(null, "hata: ${e.message}")
        }
    }

    /** @return (basarili, aciklama). Basariliysa sonuc ekrana yazilmis ve isleme durumu kapatilmistir. */
    private fun tryZenithLocate(
        bitmap: Bitmap,
        source: CaptureSource,
        observationDateTime: LocalDateTime,
        calibration: OrientationCalibration
    ): Pair<Boolean, String> {
        val (comp, reason) = computeZenith(bitmap, source, observationDateTime, calibration)
        if (comp == null) return Pair(false, reason)
        val out = comp.out
        val plate = out.plate!!
        rememberMeasuredFov(plate.longSideFovDeg, plate.matchedStars, plate.k1)
        runOnUiThread {
            resultTextView.text = String.format(
                Locale.US,
                "KONUMUNUZ\n%.4f°%s  %.4f°%s\nTahmini hata: ~%.0f km (%%95: ~%.0f km)",
                abs(out.latitudeDeg), if (out.latitudeDeg >= 0) "K" else "G",
                abs(out.longitudeDeg), if (out.longitudeDeg >= 0) "D" else "B",
                out.errorKm68, out.errorKm95
            ) + (if (source == CaptureSource.CAMERA) recordFix(out.latitudeDeg, out.longitudeDeg, out.errorKm68, "gece") else "")
            infoTextView.text = String.format(
                Locale.US,
                "Zenit yontemi | Esleşen yildiz %d/%d (rms %.3f°) | Gorus acisi %.1f° | Kamera yuksekligi %.0f° | %s | Egim hatasi ±%.2f° | Saat hatasi ±%.0f sn",
                plate.matchedStars, plate.usedStars, plate.rmsDeg, plate.longSideFovDeg, out.boresightAltitudeDeg,
                calibration.note + " | " + comp.calNote, comp.tiltSigmaDeg, comp.timeSigmaSec
            )
            lastEstimatedLatitude = out.latitudeDeg
            lastEstimatedLongitude = out.longitudeDeg
            lastEstimatedErrKm = out.errorKm68
            showMapButton.isEnabled = true
            setProcessingState(false)
        }
        return Pair(true, "ok")
    }

    // ------------------------------------------------------------ seri cekim (dondurme)
    // Ayni yerden, ayni egimle ama 4 farkli yone bakarak (x2 tur) cekilen karelerde sabit sensor sapmasi
    // her karede dunya cercevesinde farkli yone doner; SwingSolver bunu konum dagilimindan kestirip giderir.

    private var burstActive = false
    private var burstWaiting = false
    private var burstIndex = 0
    private val burstTotal = 12
    private val burstFrames = ArrayList<SwingFrame>()
    private var burstSystematicSigma = 0.5
    private var burstTimeSigma = 2.0
    private var burstPlateRms = 0.02
    private var burstLastNote = ""
    private var burstLastCompassAz = 0.0
    private var burstWaitStartMs = 0L

    private fun angleDiffDeg(a: Double, b: Double): Double {
        val d = Math.abs(a - b) % 360.0
        return if (d > 180.0) 360.0 - d else d
    }

    /** CEK / otomatik cekim girisi: seri mod aciksa 12 kare (4 yon), degilse tek kare. */
    private fun startCaptureSequence() {
        if (dayMode) { burstActive = false; if (!sunBurstActive) startSunBurst(); return }
        if (burstActive) { requestFinishBurst(); return }
        if (::burstSwitch.isInitialized && burstSwitch.isChecked && zenithLocator != null && !useHorizon) {
            burstActive = true; burstWaiting = false; burstIndex = 0; burstFrames.clear()
            burstPending = 0; burstAllCaptured = false; burstFailures = 0
            burstLastNote = ""
            resultTextView.text = "Seri cekim basladi: telefonu sabit tutun (0/$burstTotal)"
        } else {
            burstActive = false
        }
        takePhotoForSelection()
    }

    private var burstPending = 0
    private var burstAllCaptured = false
    private var burstFailures = 0
    private val solveExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /** UI is parcacigi: bir kare cekildi. Yildiz cozumu arka planda yapilir; kullanici beklemeden donmeye devam eder. */
    private fun onBurstFrameCaptured() {
        val bitmap = selectedBitmap
        val dt = resolveObservationDateTime(CaptureSource.CAMERA)
        burstLastCompassAz = selectedCameraAzimuthDeg?.toDouble() ?: 0.0
        if (bitmap == null || dt == null) { burstFrameDone(null); return }
        val shaky = (selectedTiltSpreadDeg ?: 0f) > BURST_MAX_SPREAD_DEG
        if (shaky) {
            // Titreyen kare konumu bozar: sayma, ayni yonde yeniden cek (sabitlenince halka dolunca otomatik).
            burstLastCompassAz = (burstLastCompassAz + 180.0) % 360.0
            burstWaiting = true
            burstWaitStartMs = android.os.SystemClock.elapsedRealtime()
            aimGuide.reset()
            setProcessingState(false)
            captureButton.isEnabled = true
            resultTextView.text = "Kare titredi (±%.1f°), sayilmadi. Telefonu sabitleyin: halka dolunca yeniden cekilecek ($burstIndex/$burstTotal)".format(selectedTiltSpreadDeg ?: 0f)
            return
        }
        val calibration = resolveOrientationCalibration(CaptureSource.CAMERA, bitmap.height, verticalFov, hemisphereMode)
        val meta = currentMeta()
        burstPending++
        solveExecutor.execute {
            val (comp, reason) = computeZenith(bitmap, CaptureSource.CAMERA, dt, calibration, meta)
            runOnUiThread {
                burstPending--
                if (burstActive) {
                    if (comp != null) addBurstResult(comp) else { burstFailures++; burstLastNote = reason }
                    if (burstAllCaptured && burstPending == 0) finishBurst()
                    else if (!burstAllCaptured && burstFailures >= 3 && burstFrames.isEmpty() && burstPending == 0) requestFinishBurst()
                }
            }
        }
        burstAdvance()
    }

    private fun addBurstResult(comp: ZenithComputation) {
        val plate = comp.out.plate!!
        rememberMeasuredFov(plate.longSideFovDeg, plate.matchedStars, plate.k1)
        burstFrames.add(SwingFrame(plate.celFromCam, comp.upUsedCam, comp.epochMs, Math.max(comp.spreadDeg, 0.03)))
        burstSystematicSigma = comp.systematicSigmaDeg
        burstTimeSigma = comp.timeSigmaSec
        burstPlateRms = plate.rmsDeg
        burstLastNote = comp.calNote
    }

    /** Kare alinamadi/hazirlanamadi. */
    private fun burstFrameDone(@Suppress("UNUSED_PARAMETER") comp: ZenithComputation?) {
        burstFailures++
        burstAdvance()
    }

    private fun burstAdvance() {
        burstIndex++
        if (burstIndex < burstTotal) {
            burstWaiting = true
            burstWaitStartMs = android.os.SystemClock.elapsedRealtime()
            aimGuide.reset()
            setProcessingState(false)
            captureButton.isEnabled = true
            captureButton.text = "Bitir ($burstIndex/$burstTotal)"
            resultTextView.text = "Kare $burstIndex/$burstTotal tamam. Telefonu AYNI egimle ~90° yana dondurup sabit tutun (otomatik cekilir; BITIR ile erken bitirin)"
        } else {
            requestFinishBurst()
        }
    }

    private fun requestFinishBurst() {
        burstAllCaptured = true
        burstWaiting = false
        if (burstPending == 0) finishBurst() else {
            setProcessingState(true)
            resultTextView.text = "Son kareler isleniyor…"
        }
    }

    private fun finishBurst() {
        burstActive = false
        burstWaiting = false
        captureButton.text = "Konumu bul"
        setProcessingState(false)
        resetCameraSession()
        val res = SwingSolver.solve(burstFrames)
        if (res == null) {
            resultTextView.text = "Seri cekim: hicbir karede yildiz cozumu yok ($burstLastNote)"
            return
        }
        val tiltSigma = if (res.observable) res.tiltSigmaDeg else Math.hypot(res.tiltSigmaDeg, burstSystematicSigma)
        val (e68, e95) = ZenithLocator.estimateErrorKm(res.latitudeDeg, tiltSigma, burstTimeSigma, burstPlateRms)
        resultTextView.text = String.format(
            Locale.US,
            "KONUMUNUZ\n%.4f°%s  %.4f°%s\nTahmini hata: ~%.0f km (%%95: ~%.0f km)",
            abs(res.latitudeDeg), if (res.latitudeDeg >= 0) "K" else "G",
            abs(res.longitudeDeg), if (res.longitudeDeg >= 0) "D" else "B",
            e68, e95
        ) + recordFix(res.latitudeDeg, res.longitudeDeg, e68, "gece-seri")
        // Gece seri cekimde bulunan sapma KALICI kalibrasyona yazilir: gunduz Gunes olcumleri de duzelir (bilinen konum gerekmez).
        var savedNote = ""
        if (res.observable && res.framesUsed >= 8 && res.offsetDeg < 3.0) {
            val rot = selectedDisplayRotationDeg
            tiltCalibration.addExternal(rot, res.offsetCamRad, Math.max(3, res.framesUsed / 2), 0.15)
            saveTiltCalibration()
            savedNote = ", sapma KAYDEDILDI (gunduz de kullanilir)"
        }
        val swingNote = if (res.observable) {
            String.format(Locale.US, "yon dengesi %.2f, sensor sapmasi giderildi (~%.2f°)%s", res.azimuthBalance, res.offsetDeg, savedNote)
        } else {
            "UYARI: kareler yeterince farkli yone bakmiyor (denge %.2f), sensor sapmasi giderilemedi; telefonu her karede ~90° dondurun".format(Locale.US, res.azimuthBalance)
        }
        infoTextView.text = String.format(
            Locale.US,
            "Zenit yontemi, seri cekim: %d kare | %s | kareler arasi yayilma %.1f → %.1f km | Egim belirsizligi ±%.2f° | %s",
            res.framesUsed, swingNote, res.scatterBeforeKm, res.scatterAfterKm, tiltSigma, burstLastNote
        )
        lastEstimatedLatitude = res.latitudeDeg
        lastEstimatedLongitude = res.longitudeDeg
        lastEstimatedErrKm = e68
        showMapButton.isEnabled = true
    }

    private fun processBitmap(
        bitmap: Bitmap,
        source: CaptureSource,
        observationDateTime: LocalDateTime,
        pitchForSolve: Float,
        rollForSolve: Float,
        azimuthForSolve: Float?,
        calibrationNote: String,
        useOfflinePlate: Boolean
    ) {
        try {
            val stars = starDetector.detectStars(bitmap)
            if (stars.size < 4) {
                runOnUiThread {
                    resultTextView.text = "Yeterli yildiz bulunamadi"
                    setProcessingState(false)
                }
                return
            }

            val dayFraction = (observationDateTime.hour * 60 + observationDateTime.minute).toFloat() / 1440f
            val dayOfYearFloat = observationDateTime.dayOfYear.toFloat() + dayFraction
            val dayOfYearInt = observationDateTime.dayOfYear
            val dateLabel = String.format(
                Locale.US,
                "%s %02d:%02d",
                observationDateTime.toLocalDate().toString(),
                observationDateTime.hour,
                observationDateTime.minute
            )

            val patternResult = skyPatternMatcher.match(
                stars = stars,
                hemisphereMode = if (hemisphereMode == Hemisphere.NORTH) "north" else "south",
                dayOfYear = dayOfYearFloat
            )
            if (!useOfflinePlate && patternResult.confidence < 0.18f) {
                runOnUiThread {
                    resultTextView.text = "Tarih/desen uyumu dusuk, tarih-saati kontrol et"
                    setProcessingState(false)
                }
                return
            }
            if (
                hemisphereMode == Hemisphere.SOUTH &&
                source == CaptureSource.GALLERY &&
                calibrationNote.contains("varsayim", ignoreCase = true)
            ) {
                runOnUiThread {
                    resultTextView.text = "Guney modunda galeriden hesap icin Pitch gir veya ufuk yuzdesi ver"
                    setProcessingState(false)
                }
                return
            }

            var southPointerRefinement: SouthPointerRefinement? = null
            var southPoleCandidatesForOverlay: List<Pair<Float, Float>> = emptyList()

            val (baseCandidatePoints, referenceConfidence, modeNameBase) = if (hemisphereMode == Hemisphere.NORTH) {
                val scored = polarisFinder.scoreStars(stars, bitmap.height, bitmap.width).take(8)
                if (scored.isEmpty()) {
                    Triple(emptyList(), 0f, "Polaris")
                } else {
                    val northHeading = sanitizedHeadingForHemisphere(azimuthForSolve, Hemisphere.NORTH)
                    val rescored = scored.map {
                        val azScore = if (northHeading == null) {
                            0.5f
                        } else {
                            azimuthConsistencyScore(
                                starX = it.star.x,
                                imageWidth = bitmap.width,
                                headingAzimuthDeg = northHeading,
                                targetAzimuthDeg = 0f
                            )
                        }
                        val yNorm = (it.star.y / bitmap.height.toFloat()).coerceIn(0f, 1f)
                        val verticalPenalty = when {
                            yNorm > 0.90f -> 0.20f
                            yNorm > 0.78f -> 0.45f
                            yNorm > 0.65f -> 0.75f
                            else -> 1.0f
                        }
                        val merged = ((0.55f * it.totalScore + 0.45f * azScore) * verticalPenalty).coerceIn(0f, 1f)
                        Triple(it.star.x, it.star.y, merged)
                    }
                    val clustered = clusterNorthCandidates(rescored, bitmap.height)
                    val weighted = clustered.map { Triple(it.first, it.second, (0.15f + it.third).coerceIn(0.15f, 1f)) }
                    val conf = clustered.take(3).map { it.third }.average().toFloat().coerceIn(0f, 1f)
                    Triple(weighted, conf, "Polaris")
                }
            } else {
                val southCandidates = southernCrossFinder.findSouthCelestialPoleCandidates(
                    stars,
                    bitmap.height,
                    bitmap.width,
                    maxCandidates = 8
                )
                southPoleCandidatesForOverlay = southCandidates.take(5).map { Pair(it.pole.x, it.pole.y) }
                if (southCandidates.isEmpty()) {
                    Triple(emptyList(), 0f, "Guney Haci")
                } else {
                    val southHeading = sanitizedHeadingForHemisphere(azimuthForSolve, Hemisphere.SOUTH)
                    val rescored = southCandidates.map {
                        val azScore = if (southHeading == null) {
                            0.5f
                        } else {
                            azimuthConsistencyScore(
                                starX = it.pole.x,
                                imageWidth = bitmap.width,
                                headingAzimuthDeg = southHeading,
                                targetAzimuthDeg = 180f
                            )
                        }
                        val merged = (0.70f * it.score + 0.30f * azScore).coerceIn(0f, 1f)
                        Triple(it.pole.x, it.pole.y, merged)
                    }
                    val clustered = clusterSouthCandidates(rescored, bitmap.height)
                    val weighted = clustered.map { Triple(it.first, it.second, (0.15f + it.third).coerceIn(0.15f, 1f)) }
                    val conf = clustered.take(3).map { it.third }.average().toFloat().coerceIn(0f, 1f)
                    Triple(weighted, conf, "Guney Haci")
                }
            }
            var modeName = modeNameBase

            val plateSolve = starCatalogMatcher.estimatePolePoint(
                stars = stars,
                hemisphereMode = if (hemisphereMode == Hemisphere.NORTH) "north" else "south"
            )
            val plateSolveConfidence = plateSolve?.confidence ?: 0f
            val candidatePoints = baseCandidatePoints.toMutableList()
            if (plateSolve != null) {
                val marginX = bitmap.width * 0.30f
                val marginY = bitmap.height * 0.30f
                val plausible =
                    plateSolve.poleX in (-marginX)..(bitmap.width + marginX) &&
                        plateSolve.poleY in (-marginY)..(bitmap.height + marginY)
                if (plausible) {
                    val plateWeight = (0.35f + 0.65f * plateSolveConfidence).coerceIn(0.22f, 1f)
                    candidatePoints.add(Triple(plateSolve.poleX, plateSolve.poleY, plateWeight))
                }
            }
            val plateSolveOk = plateSolve != null && plateSolveConfidence >= 0.45f
            val preferPlateSolve = useOfflinePlate || hemisphereMode == Hemisphere.SOUTH
            if (preferPlateSolve && plateSolveOk) {
                candidatePoints.clear()
                candidatePoints.add(Triple(plateSolve!!.poleX, plateSolve.poleY, 1.0f))
                modeName = "PlateSolve"
            } else if (useOfflinePlate) {
                modeName = "${modeNameBase} (Fallback)"
            }
            var pointerConfidence = 0f
            if (hemisphereMode == Hemisphere.SOUTH) {
                val initialSouthPole = candidatePoints.maxByOrNull { it.third }?.let { Pair(it.first, it.second) }
                if (initialSouthPole != null) {
                    southPointerRefinement = refineSouthPoleWithPointers(
                        stars = stars,
                        initialSouthPole = initialSouthPole,
                        imageHeight = bitmap.height
                    )
                    if (southPointerRefinement != null) {
                        pointerConfidence = southPointerRefinement!!.score.coerceIn(0f, 1f)
                        val w = (0.28f + 0.72f * pointerConfidence).coerceIn(0.22f, 1f)
                        candidatePoints.add(
                            Triple(
                                southPointerRefinement!!.refinedPole.first,
                                southPointerRefinement!!.refinedPole.second,
                                w
                            )
                        )
                    }
                }
            }

            if (candidatePoints.isEmpty()) {
                runOnUiThread {
                    resultTextView.text = "Referans yildiz bulunamadi"
                    setProcessingState(false)
                }
                return
            }

            val catalogConfidence = starCatalogMatcher.match(
                stars = stars,
                hemisphereMode = if (hemisphereMode == Hemisphere.NORTH) "north" else "south"
            )
            val combinedConfidence =
                if (preferPlateSolve && plateSolveOk) {
                    (0.65f * plateSolveConfidence + 0.35f * catalogConfidence).coerceIn(0f, 1f)
                } else {
                    (
                        if (hemisphereMode == Hemisphere.NORTH) {
                            0.37f * referenceConfidence +
                                0.25f * patternResult.confidence +
                                0.20f * catalogConfidence +
                                0.18f * plateSolveConfidence
                        } else {
                            0.32f * referenceConfidence +
                                0.20f * patternResult.confidence +
                                0.18f * catalogConfidence +
                                0.15f * plateSolveConfidence +
                                0.15f * pointerConfidence
                        }
                        )
                        .coerceIn(0f, 1f)
                }
            if (!useOfflinePlate && hemisphereMode == Hemisphere.NORTH) {
                val p = patternResult.matchedPattern.lowercase(Locale.US)
                val northPatternOk = p.contains("ursa")
                if (!northPatternOk && referenceConfidence < 0.48f) {
                    runOnUiThread {
                        resultTextView.text = "Kuzeyde Polaris/Kucuk Ayi secilemedi, kadraji yeniden ayarla"
                        setProcessingState(false)
                    }
                    return
                }
                if (referenceConfidence < 0.30f) {
                    runOnUiThread {
                        resultTextView.text = "Polaris guveni dusuk, net ve daha karanlik gok fotografi dene"
                        setProcessingState(false)
                    }
                    return
                }
            }
            if (!useOfflinePlate && hemisphereMode == Hemisphere.SOUTH && referenceConfidence < 0.32f) {
                runOnUiThread {
                    resultTextView.text = "Guney Haci geometri guveni dusuk, kalibrasyonu kontrol et"
                    setProcessingState(false)
                }
                return
            }
            val minCombinedConfidence = if (hemisphereMode == Hemisphere.NORTH) 0.28f else 0.22f
            if (!useOfflinePlate && combinedConfidence < minCombinedConfidence) {
                runOnUiThread {
                    resultTextView.text = "Guven dusuk, daha net bir gok fotografi dene"
                    setProcessingState(false)
                }
                return
            }

            val result = latitudeSolver.calculateLatitudeFromCandidatePoints(
                candidatePointsWithWeight = candidatePoints,
                imageWidth = bitmap.width,
                imageHeight = bitmap.height,
                verticalFov = verticalFov,
                horizontalFov = horizontalFov,
                cameraPitchDeg = pitchForSolve,
                cameraRollDeg = rollForSolve,
                southernHemisphere = hemisphereMode == Hemisphere.SOUTH
            )
            val nearPole = kotlin.math.abs(result.latitude) >= 88f
            if (nearPole && !useOfflinePlate && (referenceConfidence < 0.55f || catalogConfidence < 0.45f || plateSolveConfidence < 0.35f)) {
                runOnUiThread {
                    resultTextView.text = "Kutup sonucu guvensiz, kalibrasyon/tarih hatali olabilir"
                    setProcessingState(false)
                }
                return
            }

            runOnUiThread {
                val hemisphereLabel = if (result.latitude >= 0f) "K" else "G"
                val sourceLabel = if (source == CaptureSource.CAMERA) "KAMERA" else "GALERI"
                val estimatedLongitude = estimateLongitudeFromTimeZone(observationDateTime)
                val constellation = constellationLabel(
                    patternName = patternResult.matchedPattern,
                    mode = hemisphereMode,
                    referenceConfidence = referenceConfidence,
                    patternConfidence = patternResult.confidence
                )
            val modeTag = if (preferPlateSolve && plateSolveOk) "PlateSolve" else if (useOfflinePlate) "Offline-Fallback" else "Klasik"
                resultTextView.text = String.format(
                    Locale.US,
                    "%s | Enlem %.4f°%s | Hata +/-%.2f° | Guven %.2f",
                    modeName,
                    abs(result.latitude),
                    hemisphereLabel,
                    result.errorMargin,
                    combinedConfidence
                )
                infoTextView.text = String.format(
                    Locale.US,
                    "Kaynak: %s | %s | Mod: %s | Takimyildiz: %s | Desen: %s | Tarih: %s | Katalog %.2f | Plate %.2f | Gun %d | Yildiz %d",
                    sourceLabel,
                    calibrationNote,
                    modeTag,
                    constellation,
                    patternResult.matchedPattern,
                    dateLabel,
                    catalogConfidence,
                    plateSolveConfidence,
                    dayOfYearInt,
                    stars.size
                )
                lastEstimatedLatitude = result.latitude.toDouble()
                lastEstimatedLongitude = estimatedLongitude
                showMapButton.isEnabled = true
                val overlayStars = selectConstellationOverlayStars(
                    stars = stars,
                    hemisphere = hemisphereMode,
                    candidatePoints = candidatePoints,
                    imageWidth = bitmap.width,
                    pointerRefinement = southPointerRefinement
                )
                val polePoint = if (hemisphereMode == Hemisphere.NORTH) {
                    candidatePoints.maxByOrNull { it.third }?.let { Pair(it.first, it.second) }
                } else {
                    candidatePoints.maxByOrNull { it.third }?.let { Pair(it.first, it.second) }
                }
                val annotated = buildAnnotatedSkyBitmap(
                    sourceBitmap = bitmap,
                    allStars = stars,
                    overlayStars = overlayStars,
                    patternName = constellation,
                    polePoint = polePoint,
                    southPoleCandidates = southPoleCandidatesForOverlay,
                    pointerRefinement = southPointerRefinement
                )
                latestAnnotatedBitmap?.recycle()
                latestAnnotatedBitmap = annotated
                showAnnotatedSkyDialog(annotated)
                setProcessingState(false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Bitmap isleme hatasi", e)
            runOnUiThread {
                resultTextView.text = "Isleme hatasi"
                setProcessingState(false)
            }
        }
    }

    private fun resolveObservationDateTime(source: CaptureSource): LocalDateTime? {
        if (dateModeToday.isChecked) {
            return if (source == CaptureSource.GALLERY) {
                selectedExifDateTime ?: selectedCaptureDateTime ?: nowMinutePrecision()
            } else {
                selectedCaptureDateTime ?: nowMinutePrecision()
            }
        }
        return try {
            val d = LocalDate.parse(manualDateInput.text?.toString().orEmpty().trim())
            val t = LocalTime.parse(manualTimeInput.text?.toString().orEmpty().trim())
            LocalDateTime.of(d, t)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun resolveOrientationCalibration(
        source: CaptureSource,
        imageHeight: Int,
        vFov: Float,
        hemisphereMode: Hemisphere
    ): OrientationCalibration {
        val manualPitch = parseFloatOrNull(manualPitchInput.text?.toString().orEmpty())
        val manualRoll = parseFloatOrNull(manualRollInput.text?.toString().orEmpty())
        val manualAzimuth = parseFloatOrNull(manualAzimuthInput.text?.toString().orEmpty())?.let { normalize360(it) }
        val horizonPercentRaw = parseFloatOrNull(manualHorizonPercentInput.text?.toString().orEmpty())
        val horizonPercent = if (horizonPercentRaw == null &&
            manualPitch == null &&
            hemisphereMode == Hemisphere.SOUTH &&
            source == CaptureSource.GALLERY
        ) {
            estimateHorizonPercent(selectedBitmap) ?: 50f
        } else {
            horizonPercentRaw
        }

        val horizonPitch = horizonPercent?.let {
            if (it in 0f..100f) {
                val horizonY = imageHeight * (it / 100f)
                val centerY = imageHeight / 2f
                val degPerPixel = vFov / imageHeight.toFloat()
                (horizonY - centerY) * degPerPixel
            } else null
        }

        val pitch = when {
            manualPitch != null -> manualPitch
            horizonPitch != null -> horizonPitch
            source == CaptureSource.CAMERA -> selectedCameraPitchDeg
            else -> 0f
        }

        val azimuth = when {
            manualAzimuth != null -> manualAzimuth
            source == CaptureSource.CAMERA -> selectedCameraAzimuthDeg
            else -> selectedExifAzimuthDeg
        }

        val roll = when {
            manualRoll != null -> manualRoll
            source == CaptureSource.CAMERA -> selectedCameraRollDeg
            else -> 0f
        }

        val note = when {
            manualPitch != null && manualRoll != null -> "Pitch/Roll: Manuel"
            manualPitch != null -> "Pitch: Manuel"
            horizonPitch != null && manualRoll != null -> "Pitch: Ufuk, Roll: Manuel"
            horizonPitch != null && horizonPercentRaw == null -> "Pitch: Ufuk (otomatik)"
            horizonPitch != null -> "Pitch: Ufuk"
            source == CaptureSource.CAMERA -> selectedTiltLabel ?: "Pitch/Roll: Sensor"
            else -> "Pitch/Roll: Otomatik varsayim (0/0)"
        }
        return OrientationCalibration(
            pitchDeg = pitch.coerceIn(-85f, 85f),
            rollDeg = roll.coerceIn(-85f, 85f),
            azimuthDeg = azimuth,
            note = note
        )
    }

    private fun parseFloatOrNull(raw: String): Float? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        return try {
            t.replace(',', '.').toFloat()
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun nowMinutePrecision(): LocalDateTime {
        val n = LocalDateTime.now()
        return LocalDateTime.of(n.toLocalDate(), LocalTime.of(n.hour, n.minute))
    }

    private fun constellationLabel(
        patternName: String,
        mode: Hemisphere,
        referenceConfidence: Float,
        patternConfidence: Float
    ): String {
        if (mode == Hemisphere.NORTH && referenceConfidence >= 0.42f) {
            return "Kucuk Ayi (Ursa Minor / Polaris)"
        }
        if (mode == Hemisphere.SOUTH && referenceConfidence >= 0.42f) {
            return "Guney Haci (Crux)"
        }

        val p = patternName.lowercase(Locale.US)
        return when {
            p.contains("ursa") && patternConfidence >= 0.25f -> "Kucuk Ayi (Ursa Minor)"
            p.contains("cassiopeia") && patternConfidence >= 0.25f -> "Cassiopeia"
            p.contains("crux") && patternConfidence >= 0.25f -> "Guney Haci (Crux)"
            else -> if (mode == Hemisphere.NORTH) "Kuzey kutup bolgesi" else "Guney kutup bolgesi"
        }
    }

    private fun setProcessingState(processing: Boolean) {
        isProcessing = processing
        captureButton.isEnabled = !processing && imageCapture != null
        galleryButton.isEnabled = !processing
        if (::calibrateButton.isInitialized) calibrateButton.isEnabled = !processing
        modeButton.isEnabled = !processing
        showMapButton.isEnabled = !processing && lastEstimatedLatitude != null && lastEstimatedLongitude != null
        dateModeToday.isEnabled = !processing
        dateModeManual.isEnabled = !processing
        manualDateInput.isEnabled = !processing && dateModeManual.isChecked
        manualTimeInput.isEnabled = !processing && dateModeManual.isChecked
        manualRollInput.isEnabled = !processing
        horizonPickButton.isEnabled = !processing && selectedBitmap != null
        updateCalculateButton()
    }

    private fun updateCalculateButton() {
        calculateButton.isEnabled = !isProcessing && selectedBitmap != null
    }

    /**
     * Dunya haritasi: tahmini konum + hata cemberi (%68), birlesik sonuc, GPS (dogrulama aciksa) ve
     * her Gunes olcumunun konum cemberi (merkez: Gunes'in tam altindaki nokta, yaricap: zenit uzakligi).
     */
    private fun showEstimatedLocationOnMap() {
        val lat = lastEstimatedLatitude
        val lon = lastEstimatedLongitude
        if (lat == null || lon == null) {
            Toast.makeText(this, "Önce hesaplama yap", Toast.LENGTH_SHORT).show()
            return
        }
        val pts = ArrayList<MapPoint>(); val circ = ArrayList<MapCircle>()
        val err = lastEstimatedErrKm
        pts.add(MapPoint(lat, lon, Color.rgb(255, 82, 82), "Tahmin (~%.0f km)".format(Locale.US, err)))
        if (err > 0) circ.add(MapCircle(lat, lon, err, Color.rgb(255, 82, 82), "Hata cemberi %68"))
        FixCombiner.combine(fixHistory, System.currentTimeMillis())?.let { c ->
            if (c.count >= 2) {
                pts.add(MapPoint(c.latDeg, c.lonDeg, Color.rgb(255, 213, 79), "Birlesik (${c.count})"))
                circ.add(MapCircle(c.latDeg, c.lonDeg, c.err68Km, Color.rgb(255, 213, 79), "Birlesik hata cemberi", dashed = true))
            }
        }
        if (gpsCheckOn) freshGps()?.let { pts.add(MapPoint(it.latitude, it.longitude, Color.rgb(64, 196, 255), "GPS")) }
        var sunCircles = 0
        for (sg in sunSightings) {
            val (sLat, sLon) = SunEphemeris.subSolarPoint(sg.epochMs)
            val t = java.text.SimpleDateFormat("HH:mm", Locale.US).format(java.util.Date(sg.epochMs))
            circ.add(MapCircle(sLat, sLon, sg.zenithDeg * 111.195, Color.rgb(255, 160, 0), "Gunes konum cemberi", dashed = false))
            pts.add(MapPoint(sLat, sLon, Color.rgb(255, 160, 0), "Gunes altı $t"))
            sunCircles++
        }
        val span = maxOf(300.0, err * 12.0)
        val footer = "Iki parmakla yakinlastir/kaydir | Turuncu: Gunes cemberleri ($sunCircles) | Kara: Natural Earth"
        WorldMapView.show(this, pts, circ, footer, lat, lon, span)
    }

    /**
     * Boylam, cihazin saat diliminin STANDART ofsetinden (15 derece / saat) tahmin edilir.
     *
     * Eski kod gun ici saati dogrudan boylama ceviriyordu (ornegin Istanbul'da 22:00 -> 180 derece);
     * ustelik `observationDateTime` UTC degil yerel saattir. Saat dilimi tabanli tahmin
     * yaklasik +/-7.5 derece (yaz saati uygulamasi dikkate alinmaz) dogruluktadir.
     */
    private fun estimateLongitudeFromTimeZone(dateTime: LocalDateTime): Double {
        val zone = java.time.ZoneId.systemDefault()
        val offsetSeconds = zone.rules.getStandardOffset(dateTime.atZone(zone).toInstant()).totalSeconds
        return (offsetSeconds / 3600.0 * 15.0).coerceIn(-180.0, 180.0)
    }

    private fun nearestStation(latitude: Double, longitude: Double): PolarStation? {
        if (polarStations.isEmpty()) return null
        return polarStations.minByOrNull { s ->
            val dLat = latitude - s.latitude
            val dLon = longitude - s.longitude
            dLat.pow(2) + dLon.pow(2)
        }
    }

    private fun loadPolarStations(): List<PolarStation> {
        return try {
            val json = assets.open("polar_stations.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(json)
            val out = mutableListOf<PolarStation>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    PolarStation(
                        name = o.optString("name", "Istasyon"),
                        latitude = o.optDouble("latitude", 0.0),
                        longitude = o.optDouble("longitude", 0.0)
                    )
                )
            }
            out
        } catch (e: Exception) {
            Log.e(TAG, "Polar station verisi okunamadi", e)
            emptyList()
        }
    }

    private fun showHorizonPickerDialog(bitmap: Bitmap) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = FrameLayout(this)
        val imageView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bitmap)
        }

        var selectedY: Float? = null
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 255, 85, 85)
            strokeWidth = 4f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            setShadowLayer(6f, 1f, 1f, Color.BLACK)
        }
        val overlay = object : android.view.View(this) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val y = selectedY ?: return
                canvas.drawLine(0f, y, width.toFloat(), y, linePaint)
                canvas.drawText("Ufuk çizgisi seçildi - Dokunarak güncelle", 26f, 56f, textPaint)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnTouchListener { _, event ->
                if (event.action == android.view.MotionEvent.ACTION_DOWN ||
                    event.action == android.view.MotionEvent.ACTION_MOVE
                ) {
                    selectedY = event.y.coerceIn(0f, height.toFloat())
                    invalidate()
                    true
                } else if (event.action == android.view.MotionEvent.ACTION_UP) {
                    selectedY = event.y.coerceIn(0f, height.toFloat())
                    val horizonPercent = mapTouchYToBitmapPercent(imageView, selectedY!!, bitmap)
                    if (horizonPercent != null) {
                        manualHorizonPercentInput.setText(String.format(Locale.US, "%.1f", horizonPercent))
                        Toast.makeText(
                            this@MainActivity,
                            String.format(Locale.US, "Ufuk: %.1f%% kaydedildi", horizonPercent),
                            Toast.LENGTH_SHORT
                        ).show()
                        dialog.dismiss()
                    } else {
                        Toast.makeText(this@MainActivity, "Görüntü alanına dokun", Toast.LENGTH_SHORT).show()
                    }
                    true
                } else {
                    false
                }
            }
        }

        root.addView(imageView)
        root.addView(overlay)
        dialog.setContentView(root)
        dialog.show()
    }

    private fun mapTouchYToBitmapPercent(
        imageView: ImageView,
        touchY: Float,
        bitmap: Bitmap
    ): Float? {
        val drawable = imageView.drawable ?: return null
        val values = FloatArray(9)
        imageView.imageMatrix.getValues(values)
        val scaleY = values[Matrix.MSCALE_Y]
        val transY = values[Matrix.MTRANS_Y]
        val shownHeight = drawable.intrinsicHeight * scaleY
        if (shownHeight <= 1f) return null
        if (touchY < transY || touchY > transY + shownHeight) return null
        val relY = ((touchY - transY) / shownHeight).coerceIn(0f, 1f)
        return (relY * 100f).coerceIn(0f, 100f)
    }

    private fun estimateHorizonPercent(bitmap: Bitmap?): Float? {
        if (bitmap == null) return null
        val width = bitmap.width
        val height = bitmap.height
        if (width < 16 || height < 16) return null

        val sampleCols = 24
        val sampleRows = 36
        val colStep = maxOf(1, width / sampleCols)
        val rowStep = maxOf(1, height / sampleRows)
        val cols = width / colStep
        val rows = height / rowStep
        if (cols < 4 || rows < 6) return null

        val rowAvg = FloatArray(rows)
        var rowIndex = 0
        var y = 0
        while (y < height && rowIndex < rows) {
            var sum = 0f
            var count = 0
            var x = 0
            while (x < width) {
                val color = bitmap.getPixel(x, y)
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                sum += luma
                count += 1
                x += colStep
            }
            rowAvg[rowIndex] = if (count == 0) 0f else sum / count.toFloat()
            rowIndex += 1
            y += rowStep
        }

        val smooth = FloatArray(rowAvg.size)
        for (i in rowAvg.indices) {
            val a = rowAvg[(i - 1).coerceAtLeast(0)]
            val b = rowAvg[i]
            val c = rowAvg[(i + 1).coerceAtMost(rowAvg.lastIndex)]
            smooth[i] = (a + 2f * b + c) / 4f
        }

        var bestIdx = -1
        var bestGrad = 0f
        for (i in 1 until smooth.size - 1) {
            val g = smooth[i + 1] - smooth[i - 1]
            if (g > bestGrad) {
                bestGrad = g
                bestIdx = i
            }
        }

        if (bestIdx <= 0) return null
        val rel = bestIdx.toFloat() / (smooth.size - 1).toFloat()
        return (rel * 100f).coerceIn(8f, 92f)
    }

    private fun loadSkyPatternMatcher(): SkyPatternMatcher {
        return try {
            val json = assets.open("sky_patterns.json").bufferedReader().use { it.readText() }
            SkyPatternMatcher.fromJson(json)
        } catch (e: Exception) {
            Log.e(TAG, "Sky pattern verisi okunamadi", e)
            SkyPatternMatcher(emptyList())
        }
    }

    private fun loadStarCatalogMatcher(): StarCatalogMatcher {
        return try {
            val json = assets.open("polar_star_catalog.json").bufferedReader().use { it.readText() }
            StarCatalogMatcher.fromJson(json)
        } catch (e: Exception) {
            Log.e(TAG, "Yildiz katalog verisi okunamadi", e)
            StarCatalogMatcher.fromJson("[]")
        }
    }

    private fun clusterNorthCandidates(
        candidates: List<Triple<Float, Float, Float>>,
        imageHeight: Int
    ): List<Triple<Float, Float, Float>> {
        if (candidates.isEmpty()) return emptyList()
        val topHalf = candidates.filter { it.second <= imageHeight * 0.70f }
        val pool = if (topHalf.isNotEmpty()) topHalf else candidates
        val bestY = pool.maxByOrNull { it.third }!!.second
        val band = imageHeight * 0.10f
        val inBand = pool.filter { abs(it.second - bestY) <= band }
        val chosen = if (inBand.size >= 3) inBand else pool.sortedByDescending { it.third }.take(3)
        return chosen.sortedByDescending { it.third }
    }

    private fun clusterSouthCandidates(
        candidates: List<Triple<Float, Float, Float>>,
        imageHeight: Int
    ): List<Triple<Float, Float, Float>> {
        if (candidates.isEmpty()) return emptyList()
        val bestY = candidates.maxByOrNull { it.third }!!.second
        val band = imageHeight * 0.14f
        val inBand = candidates.filter { abs(it.second - bestY) <= band }
        val chosen = if (inBand.size >= 3) inBand else candidates.sortedByDescending { it.third }.take(4)
        return chosen.sortedByDescending { it.third }
    }

    private fun imageToBitmap(image: ImageProxy): Bitmap {
        // ImageCapture.takePicture(OnImageCapturedCallback) varsayilan olarak JPEG dondurur
        // (tek plane, sikistirilmis bayt). Onu YUV Y-duzlemi gibi okumak bozuk goruntu /
        // IndexOutOfBounds uretiyordu; JPEG ise BitmapFactory ile coz.
        if (image.format == ImageFormat.JPEG && image.planes.size == 1) {
            val buffer = image.planes[0].buffer
            buffer.rewind()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (w > MAX_DECODE_PX || h > MAX_DECODE_PX) {
                w /= 2
                h /= 2
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                ?: throw IllegalStateException("JPEG cozulemedi")
        }

        val yPlane = image.planes[0]
        val yBuffer = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride

        val srcWidth = image.width
        val srcHeight = image.height
        val maxDim = 960
        val scale = maxOf(1, maxOf(srcWidth, srcHeight) / maxDim)
        val outWidth = srcWidth / scale
        val outHeight = srcHeight / scale
        val pixels = IntArray(outWidth * outHeight)

        for (y in 0 until outHeight) {
            val srcY = y * scale
            for (x in 0 until outWidth) {
                val srcX = x * scale
                val yIndex = srcY * yRowStride + srcX * yPixelStride
                val luma = yBuffer.get(yIndex).toInt() and 0xFF
                pixels[y * outWidth + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
            }
        }

        return Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888)
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri).use { input ->
            if (input == null) return null
            BitmapFactory.decodeStream(input, null, bounds)
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w > MAX_DECODE_PX || h > MAX_DECODE_PX) {
            w /= 2
            h /= 2
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        contentResolver.openInputStream(uri).use { input: InputStream? ->
            if (input == null) return null
            val decoded = BitmapFactory.decodeStream(input, null, opts) ?: return null
            val rotation = readExifRotation(uri)
            return rotateBitmap(decoded, rotation)
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        return try {
            contentResolver.openInputStream(uri).use { input ->
                if (input == null) return 0
                val exif = ExifInterface(input)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun readExifMetadata(uri: Uri): Pair<LocalDateTime?, Float?> {
        return try {
            contentResolver.openInputStream(uri).use { input ->
                if (input == null) return Pair(null, null)
                val exif = ExifInterface(input)

                val dtRaw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                val dt = parseExifDateTime(dtRaw)

                val az = exif.getAttributeDouble(ExifInterface.TAG_GPS_IMG_DIRECTION, Double.NaN)
                val azimuth = if (az.isNaN()) null else normalize360(az.toFloat())
                Pair(dt, azimuth)
            }
        } catch (_: Exception) {
            Pair(null, null)
        }
    }

    private fun parseExifDateTime(raw: String?): LocalDateTime? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val formatters = listOf(
            DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        )
        for (f in formatters) {
            try {
                return LocalDateTime.parse(text, f)
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return source
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated != source) source.recycle()
        return rotated
    }

    private fun refineSouthPoleWithPointers(
        stars: List<Star>,
        initialSouthPole: Pair<Float, Float>,
        imageHeight: Int
    ): SouthPointerRefinement? {
        if (stars.size < 8 || imageHeight <= 0) return null
        val bright = stars.sortedByDescending { it.brightness }.take(22)
        var bestPair: Pair<Star, Star>? = null
        var bestScore = 0f

        for (i in 0 until bright.size) {
            for (j in i + 1 until bright.size) {
                val a = bright[i]
                val b = bright[j]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val d = kotlin.math.sqrt(dx * dx + dy * dy)
                if (d < imageHeight * 0.04f || d > imageHeight * 0.45f) continue

                val num = kotlin.math.abs((initialSouthPole.second - a.y) * dx - (initialSouthPole.first - a.x) * dy)
                val lineDist = num / d.coerceAtLeast(1e-3f)
                val lineScore = (1f - lineDist / (imageHeight * 0.18f)).coerceIn(0f, 1f)
                val brightnessScore = (((a.brightness + b.brightness) / 2f) / 255f).coerceIn(0f, 1f)
                val score = (0.62f * lineScore + 0.38f * brightnessScore).coerceIn(0f, 1f)

                if (score > bestScore) {
                    bestScore = score
                    bestPair = Pair(a, b)
                }
            }
        }
        val pair = bestPair ?: return null
        if (bestScore < 0.38f) return null

        val a = pair.first
        val b = pair.second
        val dx = b.x - a.x
        val dy = b.y - a.y
        val d = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1e-3f)
        val ux = dx / d
        val uy = dy / d
        val k = 2.8f
        val candA = Pair(a.x + k * d * ux, a.y + k * d * uy)
        val candB = Pair(b.x - k * d * ux, b.y - k * d * uy)
        val da = hypot((candA.first - initialSouthPole.first).toDouble(), (candA.second - initialSouthPole.second).toDouble())
        val db = hypot((candB.first - initialSouthPole.first).toDouble(), (candB.second - initialSouthPole.second).toDouble())
        val pointerTarget = if (da <= db) candA else candB
        val refined = Pair(
            0.68f * initialSouthPole.first + 0.32f * pointerTarget.first,
            0.68f * initialSouthPole.second + 0.32f * pointerTarget.second
        )
        return SouthPointerRefinement(
            refinedPole = refined,
            pointerA = a,
            pointerB = b,
            score = bestScore
        )
    }

    private fun selectConstellationOverlayStars(
        stars: List<Star>,
        hemisphere: Hemisphere,
        candidatePoints: List<Triple<Float, Float, Float>>,
        imageWidth: Int,
        pointerRefinement: SouthPointerRefinement?
    ): List<Star> {
        if (stars.isEmpty()) return emptyList()
        val seed = candidatePoints.maxByOrNull { it.third }?.let { Pair(it.first, it.second) }
            ?: Pair(imageWidth / 2f, stars.minOfOrNull { it.y } ?: 0f)
        val nearest = stars
            .sortedBy { hypot((it.x - seed.first).toDouble(), (it.y - seed.second).toDouble()) }
            .take(if (hemisphere == Hemisphere.NORTH) 7 else 6)
            .toMutableList()
        if (hemisphere == Hemisphere.SOUTH && pointerRefinement != null) {
            nearest.add(pointerRefinement.pointerA)
            nearest.add(pointerRefinement.pointerB)
        }
        return nearest.distinctBy { "${it.x.toInt()}_${it.y.toInt()}" }
    }

    private fun buildAnnotatedSkyBitmap(
        sourceBitmap: Bitmap,
        allStars: List<Star>,
        overlayStars: List<Star>,
        patternName: String,
        polePoint: Pair<Float, Float>?,
        southPoleCandidates: List<Pair<Float, Float>>,
        pointerRefinement: SouthPointerRefinement?
    ): Bitmap {
        val mutable = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(mutable)

        val allStarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 180, 180, 180)
            style = Paint.Style.FILL
        }
        val overlayStarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 255, 214, 10)
            style = Paint.Style.FILL
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 255, 214, 10)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        val polePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(245, 255, 64, 64)
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        val candidatePolePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 255, 124, 0)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (mutable.width * 0.032f).coerceIn(26f, 44f)
            setShadowLayer(6f, 1f, 1f, Color.BLACK)
        }

        for (s in allStars.take(120)) {
            val r = (1.3f + (s.brightness / 255f) * 2.1f).coerceIn(1.2f, 4.0f)
            canvas.drawCircle(s.x, s.y, r, allStarPaint)
        }

        val orderedOverlay = overlayStars.sortedBy { it.y }
        for (i in orderedOverlay.indices) {
            val s = orderedOverlay[i]
            canvas.drawCircle(s.x, s.y, 5.2f, overlayStarPaint)
            if (i > 0) {
                val p = orderedOverlay[i - 1]
                canvas.drawLine(p.x, p.y, s.x, s.y, linePaint)
            }
        }
        for (c in southPoleCandidates) {
            canvas.drawCircle(c.first, c.second, 9f, candidatePolePaint)
        }
        if (pointerRefinement != null) {
            val a = pointerRefinement.pointerA
            val b = pointerRefinement.pointerB
            canvas.drawLine(a.x, a.y, b.x, b.y, linePaint)
        }

        if (polePoint != null) {
            val px = polePoint.first
            val py = polePoint.second
            canvas.drawCircle(px, py, 18f, polePaint)
            canvas.drawLine(px - 24f, py, px + 24f, py, polePaint)
            canvas.drawLine(px, py - 24f, px, py + 24f, polePaint)
            canvas.drawText("SCP / Kutup", px + 24f, py - 16f, labelPaint)
        }

        val top = (mutable.height * 0.06f).coerceAtLeast(40f)
        canvas.drawText("Takimyildiz bolgesi: $patternName", 24f, top, labelPaint)
        return mutable
    }

    private fun showAnnotatedSkyDialog(annotatedBitmap: Bitmap) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val imageView = ImageView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(annotatedBitmap)
            setOnClickListener { dialog.dismiss() }
        }
        dialog.setContentView(imageView)
        dialog.show()
    }

    private fun azimuthConsistencyScore(
        starX: Float,
        imageWidth: Int,
        headingAzimuthDeg: Float,
        targetAzimuthDeg: Float
    ): Float {
        if (imageWidth <= 0) return 0.5f
        if (starX < -0.25f * imageWidth || starX > 1.25f * imageWidth) return 0.5f
        val centerX = imageWidth / 2f
        val deltaPx = starX - centerX
        val degPerPixel = horizontalFov / imageWidth.toFloat()
        val candidateAz = normalize360(headingAzimuthDeg + deltaPx * degPerPixel)
        val diff = angularDistance(candidateAz, targetAzimuthDeg)
        return (1f - (diff / 90f)).coerceIn(0f, 1f)
    }

    private fun normalize360(deg: Float): Float {
        var d = deg
        while (d < 0f) d += 360f
        while (d >= 360f) d -= 360f
        return d
    }

    private fun angularDistance(a: Float, b: Float): Float {
        var d = abs(a - b)
        if (d > 180f) d = 360f - d
        return d
    }

    private fun sanitizedHeadingForHemisphere(heading: Float?, mode: Hemisphere): Float? {
        if (heading == null) return null
        val target = if (mode == Hemisphere.NORTH) 0f else 180f
        val diff = angularDistance(heading, target)
        // Mod ile cok celisen manuel azimutu cezalandirmak yerine yok say.
        return if (diff <= 70f) heading else null
    }
}



