package com.highfly.logbook

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View

/**
 * Sankey-artige Darstellung der beiden Richtungen einer Strecke als
 * harmonischer Fluss: zwei Balken, deren Beschriftung (Strecke, z. B.
 * "FRA – JFK", plus Anzahl mit x in einem voll mit Akzentfarbe gefüllten
 * Kreis, z. B. "12x") INNERHALB des Balkens steht. Die Balken fließen hinten
 * über Arme in ein großes Summenfeld rechts (ca. 1/4 der Breite, volle Höhe)
 * zusammen, das die Gesamtanzahl mit x in einem akzentfarbenen Kreis trägt
 * ("15x").
 * Zwischen Balken und
 * Summenfeld liegt eine Arm-Zone ([ARM_GAP_DP]), in der die Arme sichtbar
 * geschwungen fließen. Die Balken sind proportional zu den Anzahlen breit;
 * ihre Beschriftung steht immer innerhalb des Balkens. Wurde nur eine Richtung
 * geflogen, gibt es nur eine mittige Zeile statt einer leeren Hälfte.
 *
 * Sauberer Fluss ohne sichtbare Kanten: Arme und Balken haben dieselbe volle
 * Farbe; die Arme werden zuerst gezeichnet und reichen unter die Balken
 * hinein. Die linken Balken sind nur zum Bildrand hin gerundet, ihre rechte
 * Kante ist gerade - dort schließt der Arm mit voller Balkenhöhe nahtlos an,
 * ohne Ecke.
 *
 * Farben: Balken und Arme in der Primärfarbe des aktiven Schemas
 * ([AirlineSchemes.primaryColor]: bei LH das dunkle Blau), die Beschriftung
 * (Strecke) darauf in der Kontrastfarbe. Jede Flugzahl (Hinflug, Rückflug,
 * Gesamt) steht in einem voll mit der Akzentfarbe des Schemas gefüllten
 * Kreis ([AirlineSchemes.accentColor]: bei LH #FF996800) mit weisser Schrift
 * innen.
 */
class RouteDirectionSankeyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var forwardLabel = ""
    private var forward = 0
    private var backwardLabel = ""
    private var backward = 0

    private val density get() = resources.displayMetrics.density

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }
    private val countPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val bandPath = Path()
    private val barPath = Path()
    private val barRect = RectF()

    init {
        // Primärfarbe des aktiven Farbschemas (bei LH das dunkle Blau) für
        // Balken und Arme, Streckenbeschriftung darauf in der Kontrastfarbe
        // wie auf der Bordkarte. Die Flugzahlen sitzen in voll akzentfarbenen
        // Kreisen (bei LH #FF996800) mit weisser Schrift innen.
        val schemeKey = Settings.getAccentColor(context)
        val primary = AirlineSchemes.primaryColor(context)
        val accent = AirlineSchemes.accentColor(context)
        val onPrimary = BoardingPassLogic.textColorFor(schemeKey, primary)
        barPaint.color = primary
        // Arme in derselben vollen Farbe wie die Balken - mit Deckkraft gäbe es
        // an den Kanten sichtbare Ränder.
        bandPaint.color = primary
        labelPaint.color = onPrimary
        circlePaint.color = accent
        countPaint.color = Color.WHITE
        labelPaint.textSize = sp(13)
        // Gesamtzahl im großen Summenfeld rechts deutlich größer als die
        // Zeilenbeschriftung.
        countPaint.textSize = sp(20)
    }

    /** Setzt die beiden Richtungen mit ihren Flugzahlen. */
    fun setData(forwardLabel: String, forward: Int, backwardLabel: String, backward: Int) {
        this.forwardLabel = forwardLabel
        this.forward = forward.coerceAtLeast(0)
        this.backwardLabel = backwardLabel
        this.backward = backward.coerceAtLeast(0)
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, dp(HEIGHT_DP).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val total = forward + backward

        val padTop = dp(2)
        val barH = dp(44)
        val rowGap = dp(12)
        val row1Top = padTop
        val row2Top = padTop + barH + rowGap

        // Balken beginnen am linken Rand; die Beschriftung (Strecke, z. B.
        // "FRA – JFK") steht INNERHALB des Balkens, die Anzahl mit x ("12x")
        // in einem voll akzentfarbenen Kreis daneben.
        val count1 = "${forward}x"
        val count2 = "${backward}x"

        val span = (row2Top + barH) - row1Top

        // Summenfeld rechts: großes Feld über die ganze Höhe, etwa 1/4 der
        // Seitenbreite.
        val totalBarW = width * TOTAL_BAR_WIDTH_FRACTION
        val totalBarX = width - totalBarW
        // Arm-Zone: die Balken enden so weit vor dem Summenfeld, dass die
        // Arme sichtbar geschwungen fließen können.
        val contentRight = totalBarX - dp(ARM_GAP_DP)
        val avail = contentRight.coerceAtLeast(0f)
        val (w1, w2) = widths(forward, backward, avail)
        val totalBarY = row1Top
        val totalBarH = span

        // Nur eine Richtung geflogen (z. B. FRA – BER nur als BER – FRA): eine
        // einzelne Zeile mittig zeichnen - sonst bliebe die andere Hälfte leer
        // und der Arm stiege unsauber aus einer Ecke in das Summenfeld.
        val single = singleRow(forward, backward)
        val singleTop = row1Top + (span - barH) / 2f
        val singleW = if (forward > 0) w1 else w2
        val singleLabel = if (forward > 0) forwardLabel else backwardLabel
        val singleCount = if (forward > 0) count1 else count2

        // 1. Arme zuerst (vom Balken-Ende zum passenden Stück des Summenfelds).
        if (total > 0) {
            if (single) {
                band(singleW, singleTop, barH, totalBarX, totalBarY, totalBarH, 0f, 1f, canvas)
            } else {
                val f1 = forward.toFloat() / total
                band(w1, row1Top, barH, totalBarX, totalBarY, totalBarH, 0f, f1, canvas)
                band(w2, row2Top, barH, totalBarX, totalBarY, totalBarH, f1, 1f, canvas)
            }
        }

        // 2. Balken darüber: nur LINKS gerundet (zum Bildrand hin), rechts
        // gerade - dort fließt der Sankey-Arm mit voller Balkenhöhe nahtlos
        // weiter; bei voller Rundung entstünde an der rechten Kante eine
        // sichtbare Ecke. Die Arme reichen unter die Balken hinein.
        if (single) {
            if (singleW > 0f) {
                barRect.set(0f, singleTop, singleW, singleTop + barH)
                drawLeftRoundedBar(canvas, barRect, barH / 2f)
            }
        } else {
            if (w1 > 0f) {
                barRect.set(0f, row1Top, w1, row1Top + barH)
                drawLeftRoundedBar(canvas, barRect, barH / 2f)
            }
            if (w2 > 0f) {
                barRect.set(0f, row2Top, w2, row2Top + barH)
                drawLeftRoundedBar(canvas, barRect, barH / 2f)
            }
        }

        // 3. Summenfeld rechts: voll akzentfarbener Kreis, darin die
        // Gesamtanzahl mit x in Weiss, mittig im Feld.
        barRect.set(totalBarX, totalBarY, width.toFloat(), totalBarY + totalBarH)
        canvas.drawRoundRect(barRect, dp(8), dp(8), barPaint)
        countPaint.textAlign = Paint.Align.CENTER
        // Große Schrift, aber so verkleinert, dass der Kreis samt Zahl in das
        // Feld hineinpasst (bei vierstelligen Zahlen z. B. "1250x").
        val totalText = "${total}x"
        var totalSize = sp(20)
        var totalR = circleRadius(totalText, totalSize)
        val maxR = minOf(totalBarW, totalBarH) / 2f - dp(6)
        while (totalR > maxR && totalSize > sp(10)) {
            totalSize *= 0.9f
            totalR = circleRadius(totalText, totalSize)
        }
        val totalCx = totalBarX + totalBarW / 2f
        val totalCy = totalBarY + totalBarH / 2f
        canvas.drawCircle(totalCx, totalCy, totalR, circlePaint)
        canvas.drawText(
            totalText,
            totalCx,
            baseline(totalBarY, totalBarH, countPaint),
            countPaint
        )

        // 4. Zeilenbeschriftung innerhalb des Balkens: Strecke in der
        // Kontrastfarbe, Anzahl mit x im akzentfarbenen Kreis daneben; passt beides
        // nicht hinein (schmaler Balken), wird die Schrift verkleinert - nie
        // über den Balken hinaus in die Arm-Zone.
        if (single) {
            drawRowText(canvas, singleLabel, singleCount, singleW, singleTop, barH)
        } else {
            drawRowText(canvas, forwardLabel, count1, w1, row1Top, barH)
            drawRowText(canvas, backwardLabel, count2, w2, row2Top, barH)
        }
    }

    /**
     * Strecke [label] und Anzahl [count] INNERHALB des Balkens der Breite [w]:
     * die Strecke in der Kontrastfarbe links, die Anzahl in einem voll
     * akzentfarbenen Kreis rechts daneben. Passt beides nicht hinein, wird die Schrift
     * verkleinert - sie darf nie über den Balken hinaus in die Arm-Zone vor
     * dem Summenfeld laufen.
     */
    private fun drawRowText(
        canvas: Canvas,
        label: String,
        count: String,
        w: Float,
        barTop: Float,
        barH: Float
    ) {
        labelPaint.textAlign = Paint.Align.LEFT
        countPaint.textAlign = Paint.Align.CENTER
        val gap = dp(6)
        var size = sp(13)
        var labelW = 0f
        var circleR = 0f
        fun layout(s: Float) {
            labelPaint.textSize = s
            countPaint.textSize = s
            labelW = labelPaint.measureText(label)
            circleR = circleRadius(count, s)
        }
        layout(size)
        while (labelW + gap + circleR * 2f > w - dp(16) && size > sp(9)) {
            size *= 0.9f
            layout(size)
        }
        canvas.drawText(label, dp(8), baseline(barTop, barH, labelPaint), labelPaint)
        val cx = dp(8) + labelW + gap + circleR
        val cy = barTop + barH / 2f
        canvas.drawCircle(cx, cy, circleR, circlePaint)
        canvas.drawText(count, cx, baseline(barTop, barH, countPaint), countPaint)
    }

    /**
     * Radius des akzentfarbenen Kreises um [text] bei Schriftgröße [size]: so
     * gross wie der Text plus Polster, damit die weisse Zahl mittig im Kreis steht.
     */
    private fun circleRadius(text: String, size: Float): Float {
        countPaint.textSize = size
        val textW = countPaint.measureText(text)
        val textH = countPaint.descent() - countPaint.ascent()
        return maxOf(textW / 2f, textH / 2f) + dp(4)
    }

    /**
     * Balken mit nur links gerundeten Ecken (Radius [r]): Die rechte Kante
     * bleibt gerade, damit der Sankey-Arm dort mit voller Balkenhöhe nahtlos
     * anschließt - bei voller Rundung sähe man an der Kante eine Ecke.
     */
    private fun drawLeftRoundedBar(canvas: Canvas, rect: RectF, r: Float) {
        barPath.reset()
        barPath.addRoundRect(
            rect,
            floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r),
            Path.Direction.CW
        )
        canvas.drawPath(barPath, barPaint)
    }

    /** Ein Sankey-Arm vom Balken (Breite [w] ab 0) zum Gesamtbalken. */
    private fun band(
        w: Float, barTop: Float, barH: Float,
        totalBarX: Float, totalBarY: Float, totalBarH: Float,
        frac0: Float, frac1: Float,
        canvas: Canvas
    ) {
        if (w <= 0f || frac1 <= frac0) return
        // Arm unter den Balken hineinziehen (gleiche Farbe); die linken
        // Balken sind rechts gerade, der Arm schließt dort nahtlos an.
        val x1 = w - dp(4)
        val x2 = totalBarX + dp(8)
        val bandTop = totalBarY + frac0 * totalBarH
        val bandBottom = totalBarY + frac1 * totalBarH
        // Beide Kontrollpunkte sitzen in der Mitte der Arm-Zone: Die Kanten
        // schließen an beiden Enden waagerecht an (Balken-Höhe links, Anteil
        // am Summenfeld rechts) und der Arm weitet sich so gleichmäßig über
        // die ganze Zone auf - statt balkenbreit zu bleiben und erst kurz vor
        // dem Summenfeld aufzuspringen.
        val mid = (x1 + x2) / 2f
        bandPath.reset()
        bandPath.moveTo(x1, barTop)
        bandPath.cubicTo(mid, barTop, mid, bandTop, x2, bandTop)
        bandPath.lineTo(x2, bandBottom)
        bandPath.cubicTo(mid, bandBottom, mid, barTop + barH, x1, barTop + barH)
        bandPath.close()
        canvas.drawPath(bandPath, bandPaint)
    }

    /** Text-Basislinie für einen [h] hohen Streifen ab [top]. */
    private fun baseline(top: Float, h: Float, paint: Paint): Float =
        top + h / 2f - (paint.ascent() + paint.descent()) / 2f

    private fun dp(value: Int): Float = value * density

    private fun sp(value: Int): Float =
        value * density * resources.configuration.fontScale.coerceAtMost(1.3f)

    companion object {
        private const val HEIGHT_DP = 104

        /** Breite des Summenfelds rechts als Anteil der View-Breite (ca. 1/4). */
        const val TOTAL_BAR_WIDTH_FRACTION = 0.25f

        /**
         * Freier Streifen zwischen Balkenende und Summenfeld: die Sankey-Arme
         * brauchen diesen Platz, um sichtbar geschwungen zu fließen - bei nur
         * wenigen dp kippt die Kurve kurz vor dem Feld hart um.
         */
        const val ARM_GAP_DP = 40

        /**
         * Ob nur eine der beiden Richtungen geflogen wurde (die andere 0):
         * Dann wird nur eine Zeile mittig gezeichnet, statt eine leere
         * Hälfte stehen zu lassen (z. B. FRA – BER nur als BER – FRA).
         * Ohne Android, damit im Test prüfbar.
         */
        @JvmStatic
        fun singleRow(forward: Int, backward: Int): Boolean =
            (forward <= 0) != (backward <= 0)

        /**
         * Balkenbreiten proportional zu den Anzahlen, zusammen [maxWidth] breit.
         * Beide 0 -> beide 0. Ohne Android, damit im Test prüfbar.
         */
        fun widths(forward: Int, backward: Int, maxWidth: Float): Pair<Float, Float> {
            val total = forward + backward
            if (total <= 0 || maxWidth <= 0f) return 0f to 0f
            return maxWidth * forward / total to maxWidth * backward / total
        }
    }
}
