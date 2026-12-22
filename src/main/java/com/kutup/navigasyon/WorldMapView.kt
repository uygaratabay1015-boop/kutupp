package com.kutup.navigasyon

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import java.io.DataInputStream
import kotlin.math.*

/** Haritada nokta (sonuc, birlesik sonuc, GPS). */
data class MapPoint(val lat: Double, val lon: Double, val color: Int, val label: String)

/** Haritada cember: hata cemberi ya da Gunes konum cemberi (merkez = Gunes'in tam altindaki nokta). */
data class MapCircle(val lat: Double, val lon: Double, val radiusKm: Double, val color: Int, val label: String, val dashed: Boolean = false)

/**
 * Cevrimdisi dunya haritasi: Natural Earth 1:50m kara poligonlari (kamu mali), esdikdortgen izdusum,
 * iki parmakla yakinlastirma ve kaydirma. Konum cemberleri buyuk daire geometrisiyle cizilir.
 */
class WorldMapView(context: Context) : View(context) {
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }   // cok buyuk olcekte yol cizimi donanimda kirpilabilir
    private val d = resources.displayMetrics.density
    private val ocean = Paint().apply { color = Color.rgb(11, 18, 36) }
    private val land = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 60, 94); style = Paint.Style.FILL }
    private val coast = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 140, 184); style = Paint.Style.STROKE }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 163, 175, 203); style = Paint.Style.STROKE }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13f * d; setShadowLayer(3f * d, 0f, 0f, Color.BLACK) }

    private val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.mist); textSize = 12f * d; setShadowLayer(3f * d, 0f, 0f, Color.BLACK) }
    private val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.scrim) }

    private var points: List<MapPoint> = emptyList()
    private var circles: List<MapCircle> = emptyList()
    private var footer = ""

    // dunya koordinati: x = boylam (derece), y = -enlem (derece). Ekran = scale * dunya + offset
    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private val m = Matrix()

    fun setData(points: List<MapPoint>, circles: List<MapCircle>, footer: String) {
        this.points = points; this.circles = circles; this.footer = footer
        circlePaths = null
        invalidate()
    }

    /** Ilk gorunum: verilen merkez, yaklasik [spanKm] genisliginde. */
    fun focus(lat: Double, lon: Double, spanKm: Double) {
        post {
            val spanDeg = (spanKm / 111.195).coerceIn(0.05, 360.0)
            scale = (width / spanDeg).toFloat().coerceIn(minScale(), MAX_SCALE * d)
            offX = (width / 2f - scale * lon.toFloat())
            offY = (height / 2f - scale * (-lat.toFloat()))
            clampOffsets(); invalidate()
        }
    }

    private fun minScale() = if (width > 0) width / 360f else 1f

    private fun clampOffsets() {
        val worldH = 180f * scale
        offY = if (worldH <= height) (height - worldH) / 2f + 90f * scale else offY.coerceIn(height - 90f * scale, 90f * scale)
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(det: ScaleGestureDetector): Boolean {
            val ns = (scale * det.scaleFactor).coerceIn(minScale(), MAX_SCALE * d)
            val k = ns / scale
            offX = det.focusX - k * (det.focusX - offX); offY = det.focusY - k * (det.focusY - offY)
            scale = ns; clampOffsets(); invalidate(); return true
        }
    })
    private var lastX = 0f; private var lastY = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y }
            MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress && e.pointerCount == 1) {
                offX += e.x - lastX; offY += e.y - lastY; lastX = e.x; lastY = e.y; clampOffsets(); invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> { val i = if (e.actionIndex == 0) 1 else 0; lastX = e.getX(i); lastY = e.getY(i) }
        }
        return true
    }

    private var circlePaths: List<Pair<MapCircle, Path>>? = null

    /** Buyuk daire uzerinde merkezden r km uzaktaki noktalar; boylam sicramasinda (antimeridyen) cizgi kesilir. */
    private fun circlePath(c: MapCircle): Path {
        val p = Path()
        val la1 = Math.toRadians(c.lat); val lo1 = Math.toRadians(c.lon)
        val dr = (c.radiusKm / ZenithFix.EARTH_RADIUS_KM).coerceIn(1e-6, PI - 1e-6)
        var prevLon = Double.NaN
        val n = 720
        for (k in 0..n) {
            val brg = 2 * PI * k / n
            val la2 = asin(sin(la1) * cos(dr) + cos(la1) * sin(dr) * cos(brg))
            val lo2 = lo1 + atan2(sin(brg) * sin(dr) * cos(la1), cos(dr) - sin(la1) * sin(la2))
            val lon = ((Math.toDegrees(lo2) + 540.0) % 360.0) - 180.0
            val x = lon.toFloat(); val y = -Math.toDegrees(la2).toFloat()
            if (k == 0 || abs(lon - prevLon) > 180.0) p.moveTo(x, y) else p.lineTo(x, y)
            prevLon = lon
        }
        return p
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), ocean)
        if (scale < minScale()) { scale = minScale(); clampOffsets() }
        // dunyayi yatayda tekrarla (kaydirinca bosluk kalmasin)
        val worldW = 360f * scale
        var start = offX
        while (start - 180f * scale > 0) start -= worldW
        while (start + 180f * scale < 0) start += worldW
        val paths = circlePaths ?: circles.map { it to circlePath(it) }.also { circlePaths = it }
        var x0 = start
        while (x0 - 180f * scale < width) {
            m.reset(); m.setScale(scale, scale); m.postTranslate(x0, offY)
            canvas.save(); canvas.concat(m)
            landPath(context)?.let { canvas.drawPath(it, land); coast.strokeWidth = 0.8f * d / scale; canvas.drawPath(it, coast) }
            grid.strokeWidth = 1f * d / scale
            val step = gridStep()
            var g = -180f; while (g <= 180f) { canvas.drawLine(g, -90f, g, 90f, grid); g += step }
            g = -90f; while (g <= 90f) { canvas.drawLine(-180f, g, 180f, g, grid); g += step }
            for ((c, p) in paths) {
                stroke.color = c.color; stroke.strokeWidth = (if (c.dashed) 1.6f else 2.4f) * d / scale
                stroke.pathEffect = if (c.dashed) DashPathEffect(floatArrayOf(8f * d / scale, 6f * d / scale), 0f) else null
                canvas.drawPath(p, stroke)
            }
            stroke.pathEffect = null
            canvas.restore()
            // noktalar ekran olceginde; ust uste binen etiketler asagi kaydirilir
            val placed = ArrayList<RectF>()
            for (pt in points) {
                val sx = x0 + scale * pt.lon.toFloat(); val sy = offY + scale * (-pt.lat.toFloat())
                if (sx < -50 || sx > width + 50) continue
                fill.color = Color.BLACK; canvas.drawCircle(sx, sy, 7f * d, fill)
                fill.color = pt.color; canvas.drawCircle(sx, sy, 5.5f * d, fill)
                val label = TurkishText.display(pt.label)
                val lx = sx + 9f * d; val lw = text.measureText(label)
                val box = RectF(lx, sy - 18f * d, lx + lw, sy - 2f * d)
                while (placed.any { RectF.intersects(it, box) }) box.offset(0f, 17f * d)
                placed.add(box)
                canvas.drawText(label, lx, box.bottom - 4f * d, text)
            }
            x0 += worldW
        }
        // olcek cubugu + aciklama
        val kmPerPx = 111.195 / scale
        val nice = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0)
        val barKm = nice.lastOrNull { it / kmPerPx < width * 0.3 } ?: 1.0
        val barPx = (barKm / kmPerPx).toFloat()
        stroke.color = Color.WHITE; stroke.strokeWidth = 3f * d
        val foot = footerLayout()
        val by = height - 34f * d - foot.height
        canvas.drawLine(16f * d, by, 16f * d + barPx, by, stroke)
        canvas.drawText("%.0f km (ekvatorda)".format(barKm), 16f * d, by - 8f * d, text)
        // Renk aciklamasi: sol ustte koyu kutu
        val legend = circles.distinctBy { it.label }.map { it.color to TurkishText.display(it.label) }
        if (legend.isNotEmpty()) {
            val boxW = legend.maxOf { text.measureText(it.second) } + 46f * d
            canvas.drawRoundRect(12f * d, 12f * d, 12f * d + boxW, 24f * d + legend.size * 22f * d, 14f * d, 14f * d, scrim)
            var ty = 34f * d
            for ((color, label) in legend) {
                fill.color = color; canvas.drawCircle(27f * d, ty - 4.5f * d, 5f * d, fill)
                canvas.drawText(label, 40f * d, ty, text); ty += 22f * d
            }
        }
        canvas.save()
        canvas.translate(16f * d, height - 20f * d - foot.height)
        foot.draw(canvas)
        canvas.restore()
    }

    /** Alt aciklama, "Dunya" dugmesine yer birakacak genislikte satirlara bolunur. */
    private fun footerLayout(): StaticLayout {
        val t = TurkishText.display(footer)
        return StaticLayout.Builder.obtain(t, 0, t.length, footerPaint, (width - 150f * d).toInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
    }

    private fun gridStep(): Float {
        val degPerScreen = width / scale
        return listOf(0.1f, 0.5f, 1f, 5f, 10f, 30f).firstOrNull { degPerScreen / it <= 12f } ?: 30f
    }

    companion object {
        private const val MAX_SCALE = 3000f   // px(dp) / derece: ~1 px = 40 m
        @Volatile private var cachedLand: Path? = null

        /** Natural Earth 1:50m kara (assets/world_land_50m.bin): int32 halka sayisi; her halka int32 n + n x (int16 boylam*100, int16 enlem*100). */
        fun landPath(ctx: Context): Path? {
            cachedLand?.let { return it }
            return try {
                val p = Path().apply { fillType = Path.FillType.EVEN_ODD }
                DataInputStream(ctx.assets.open("world_land_50m.bin").buffered()).use { s ->
                    val rings = s.readInt()
                    repeat(rings) {
                        val n = s.readInt()
                        for (k in 0 until n) {
                            val x = s.readShort() / 100f; val y = -s.readShort() / 100f
                            if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
                        }
                        p.close()
                    }
                }
                cachedLand = p; p
            } catch (e: Exception) { null }
        }

        fun show(ctx: Context, points: List<MapPoint>, circles: List<MapCircle>, footer: String, focusLat: Double, focusLon: Double, spanKm: Double) {
            val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            val root = FrameLayout(ctx)
            val map = WorldMapView(ctx)
            map.setData(points, circles, footer)
            root.addView(map, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            root.addView(mapButton(ctx, "Kapat") { dialog.dismiss() }, buttonParams(ctx, Gravity.TOP or Gravity.END))
            root.addView(mapButton(ctx, "Dünya") { map.focus(focusLat, focusLon, 40000.0) }, buttonParams(ctx, Gravity.BOTTOM or Gravity.END))
            dialog.setContentView(root)
            dialog.show()
            map.focus(focusLat, focusLon, spanKm)
        }

        private fun mapButton(ctx: Context, label: String, onClick: () -> Unit): Button {
            val dp = ctx.resources.displayMetrics.density
            return Button(ctx).apply {
                text = label; isAllCaps = false; textSize = 14f; stateListAnimator = null
                setTextColor(ContextCompat.getColor(ctx, R.color.starlight))
                setBackgroundResource(R.drawable.map_button_background)
                minHeight = 0; minimumHeight = (44 * dp).toInt()
                setPadding((20 * dp).toInt(), 0, (20 * dp).toInt(), 0)
                setOnClickListener { onClick() }
            }
        }

        private fun buttonParams(ctx: Context, gravity: Int): FrameLayout.LayoutParams {
            val m = (12 * ctx.resources.displayMetrics.density).toInt()
            return FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, gravity).apply { setMargins(m, m, m, m) }
        }
    }
}
