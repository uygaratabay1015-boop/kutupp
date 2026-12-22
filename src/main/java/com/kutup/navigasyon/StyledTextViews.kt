package com.kutup.navigasyon

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.ScrollingMovementMethod
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.StyleSpan
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat

/** Metni Turkce harflerle gosteren yazi alani (icerik ve hesap degismez). */
open class TurkishTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {
    override fun setText(text: CharSequence?, type: BufferType?) {
        super.setText(text?.let { TurkishText.display(it.toString()) }, type)
    }
}

/**
 * Sonuc karti: "KONUMUNUZ…" ile baslayan sonuclarda basligi kucuk, koordinatlari buyuk gosterir; diger mesajlar duz yazilir.
 * Uzun sonuclar kart icinde kaydirilir.
 */
class ResultTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = android.R.attr.textViewStyle
) : AppCompatTextView(context, attrs, defStyleAttr) {

    init { movementMethod = ScrollingMovementMethod() }

    override fun setText(text: CharSequence?, type: BufferType?) {
        super.setText(text?.let { styled(TurkishText.display(it.toString())) }, type)
        scrollTo(0, 0)
    }

    private fun styled(s: String): CharSequence {
        if (!s.startsWith("KONUMUNUZ")) return s
        val titleEnd = s.indexOf('\n'); if (titleEnd < 0) return s
        val posEnd = s.indexOf('\n', titleEnd + 1).let { if (it < 0) s.length else it }
        val out = SpannableString(s)
        fun span(what: Any, from: Int, to: Int) = out.setSpan(what, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        span(ForegroundColorSpan(ContextCompat.getColor(context, R.color.brass)), 0, titleEnd)
        span(StyleSpan(Typeface.BOLD), 0, titleEnd)
        span(AbsoluteSizeSpan(13, true), 0, titleEnd)
        span(AbsoluteSizeSpan(24, true), titleEnd + 1, posEnd)
        ResourcesCompat.getFont(context, R.font.b612_bold)?.let { span(FontSpan(it), titleEnd + 1, posEnd) }
        if (posEnd < s.length) {
            span(ForegroundColorSpan(ContextCompat.getColor(context, R.color.mist)), posEnd, s.length)
            span(AbsoluteSizeSpan(14, true), posEnd, s.length)
        }
        return out
    }

    private class FontSpan(private val font: Typeface) : MetricAffectingSpan() {
        override fun updateMeasureState(p: TextPaint) { p.typeface = font; p.letterSpacing = 0.03f }
        override fun updateDrawState(p: TextPaint) { p.typeface = font; p.letterSpacing = 0.03f }
    }
}
