package com.highfly.logbook.worldglobe

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.highfly.logbook.ScaleBar
import com.highfly.logbook.Settings

/**
 * Dynamisches Maßband unten links auf der Detailkugel (auf Höhe des untersten
 * Zoom-Knopfes rechts): eine Linie mit
 * Endstrichen und einer runden Entfernung (1/2,5/5 × 10^n Meter, siehe
 * [ScaleBar]), deren Länge sich mit dem Zoom der Kugel ändert. Die Meter-pro-
 * Pixel-Skala kommt über [WorldGlobeView.onScaleChanged] (orthografisch am
 * Scheibenmittelpunkt: 1 px = 1/radiusPx rad, siehe [GlobeGeometry.metersPerPixel]).
 */
class GlobeScaleBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val locale = Settings.language(context)
    private var metersPerPixel = 0.0

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * density
        color = Color.rgb(226, 232, 240)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeCap = Paint.Cap.ROUND
        color = textPaint.color
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 18, 22, 26)
    }
    private val scratch = RectF()

    /** Setzt den aktuellen Maßstab (Meter pro Pixel); zeichnet bei Änderung neu. */
    fun setMetersPerPixel(value: Double) {
        if (value == metersPerPixel) return
        metersPerPixel = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val mpp = metersPerPixel
        if (mpp <= 0.0 || !mpp.isFinite() || width <= 0 || height <= 0) return
        val distance = ScaleBar.niceDistance(MAX_BAR_DP * density * mpp)
        if (distance <= 0.0) return
        val pad = PAD_DP * density
        val barPx = (distance / mpp).toFloat().coerceAtMost(width - 2 * pad)
        val label = ScaleBar.distanceText(distance, locale)
        val tw = textPaint.measureText(label)
        val fm = textPaint.fontMetrics
        // rechts unten im View ausrichten, Text über der Linie
        val right = width - pad
        val barY = height - pad - 3f * density
        val baseline = barY - 6f * density - fm.descent
        val left = right - maxOf(barPx, tw)
        scratch.set(left - pad, baseline + fm.ascent - 4f * density, right + pad, barY + 5f * density)
        canvas.drawRoundRect(scratch, 8f * density, 8f * density, bgPaint)
        canvas.drawText(label, right - tw, baseline, textPaint)
        val x0 = right - barPx
        canvas.drawLine(x0, barY, right, barY, barPaint)
        canvas.drawLine(x0, barY - 4f * density, x0, barY + 4f * density, barPaint)
        canvas.drawLine(right, barY - 4f * density, right, barY + 4f * density, barPaint)
    }

    private companion object {
        /** Maximale Balkenlänge in dp. */
        const val MAX_BAR_DP = 110f
        const val PAD_DP = 10f
    }
}
