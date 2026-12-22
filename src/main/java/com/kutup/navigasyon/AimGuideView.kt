package com.kutup.navigasyon

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/** Kamera onizlemesinin ustunde: seviye cizgisi, aci olcegi ve "hazir" halkasi. */
class AimGuideView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var state: AimState? = null
    private var guide: AimGuide = AimGuide()
    private val d = resources.displayMetrics.density

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3f * d; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 5f * d; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14f * d; textAlign = Paint.Align.CENTER; setShadowLayer(4f * d, 0f, 0f, Color.BLACK) }
    private val arc = RectF()
    private val okColor = ContextCompat.getColor(context, R.color.ready)
    private val waitColor = ContextCompat.getColor(context, R.color.brass)
    private val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.scrim) }
    private val messagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.starlight); textSize = 15f * d }
    private val statPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.mist); textSize = 12f * d }

    // Mesaj saniyede cok kez gelir; yazi yerlesimi yalnizca metin ya da genislik degisince kurulur.
    private var layoutText = ""
    private var layoutWidth = 0
    private var messageLayout: StaticLayout? = null

    private fun messageLayout(message: String, width: Int): StaticLayout {
        messageLayout?.let { if (message == layoutText && width == layoutWidth) return it }
        val t = TurkishText.display(message)
        return StaticLayout.Builder.obtain(t, 0, t.length, messagePaint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            .also { messageLayout = it; layoutText = message; layoutWidth = width }
    }

    fun setGuide(g: AimGuide) { guide = g }

    fun update(s: AimState?) { state = s; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val s = state ?: return
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        // Kamera alani darsa (kucuk ekran ya da ayarlar acik) mesaj kutusu "Paneli gizle" dugmesinin soluna sigdirilir
        val compact = h < 300f * d
        val pad = 14f * d
        val maxText = (if (compact) w - 188f * d else w - 64f * d - 2 * pad).toInt().coerceIn(1, (360f * d).toInt())
        val layout = messageLayout(s.message, maxText)
        val stats = "Eğim %d°   Yatay %d°   Titreme %.2f°".format(s.pitchDeg.toInt(), s.rollDeg.toInt(), s.spreadDeg)
        var textW = if (compact) 0f else statPaint.measureText(stats)
        for (i in 0 until layout.lineCount) textW = maxOf(textW, layout.getLineWidth(i))
        val boxTop = (if (compact) 12f else 60f) * d
        val boxBottom = boxTop + layout.height + (if (compact) 18f else 38f) * d
        val boxCx = if (compact) 12f * d + pad + textW / 2 else cx
        if (h >= 180f * d) drawGuides(canvas, s, w, h, cx, cy, boxBottom)
        canvas.drawRoundRect(boxCx - textW / 2 - pad, boxTop, boxCx + textW / 2 + pad, boxBottom, 16f * d, 16f * d, bubble)
        canvas.save()
        canvas.translate(boxCx - layout.width / 2f, boxTop + 9f * d)
        layout.draw(canvas)
        canvas.restore()
        if (!compact) canvas.drawText(stats, cx - statPaint.measureText(stats) / 2, boxBottom - 11f * d, statPaint)
    }

    private fun drawGuides(canvas: Canvas, s: AimState, w: Float, h: Float, cx: Float, cy: Float, boxBottom: Float) {
        val good = if (s.ready) okColor else waitColor
        val rollColor = if (s.rollOk) okColor else waitColor

        // Sabit hedef cizgisi (beyaz, iki yan kisa cizgi)
        line.color = Color.argb(200, 255, 255, 255)
        val half = 90f * d
        canvas.drawLine(cx - 150f * d, cy, cx - half - 20f * d, cy, line)
        canvas.drawLine(cx + half + 20f * d, cy, cx + 150f * d, cy, line)

        // Hareketli seviye cizgisi: cihaz saat yonunde r donunce ufuk ekranda -r doner
        canvas.save()
        canvas.rotate(-s.rollDeg, cx, cy)
        line.color = rollColor
        canvas.drawLine(cx - half, cy, cx + half, cy, line)
        canvas.restore()

        // Hazir halkasi
        ring.color = Color.argb(90, 255, 255, 255)
        val r = (if (h < 300f * d) 26f else 38f) * d
        // Halka mesaj kutusunun altinda kalir; dar alanda panelin ustune tasmaz
        val ringY = maxOf(cy - 70f * d, boxBottom + r + 10f * d).coerceAtMost(h - 34f * d - r)
        arc.set(cx - r, ringY - r, cx + r, ringY + r)
        canvas.drawArc(arc, 0f, 360f, false, ring)
        ring.color = good
        canvas.drawArc(arc, -90f, 360f * s.holdProgress, false, ring)

        // Yukseklik olcegi (sag kenar): 0..90 derece, yesil bant hedef araligi
        val barX = w - 28f * d
        val top = h * 0.2f; val bottom = h * 0.8f
        fun yOf(deg: Float) = bottom - (deg.coerceIn(0f, 90f) / 90f) * (bottom - top)
        line.color = Color.argb(120, 255, 255, 255)
        canvas.drawLine(barX, top, barX, bottom, line)
        line.color = okColor
        line.strokeWidth = 8f * d
        canvas.drawLine(barX, yOf(guide.maxPitchDeg), barX, yOf(guide.minPitchDeg), line)
        line.strokeWidth = 3f * d
        fill.color = if (s.pitchOk) okColor else waitColor
        canvas.drawCircle(barX - 14f * d, yOf(s.pitchDeg), 7f * d, fill)
        text.textSize = 12f * d
        canvas.drawText("%d°".format(s.pitchDeg.toInt()), barX - 14f * d, yOf(s.pitchDeg) - 12f * d, text)
    }
}
