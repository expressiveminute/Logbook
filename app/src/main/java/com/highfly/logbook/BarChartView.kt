package com.highfly.logbook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.google.android.material.color.MaterialColors

class BarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /**
     * @param countLabel Zahl, die statt [count] neben dem Balken steht, wenn der
     *   Balken nicht eine Anzahl, sondern einen anderen Messwert darstellt
     *   (z. B. eine Flugdauer in Minuten).
     * @param rank Rang des Balkens, fest vorgegeben - der Rang in der
     *   ungefilterten Liste, damit die Suche nicht die Positionen der
     *   Suchergebnisse als Rang anzeigt. Ohne Angabe (null) wird der Rang aus
     *   dem Wert gerechnet, siehe [rankFor].
     */
    data class Item(
        val label: String,
        val count: Int,
        val subLabel: String? = null,
        val countLabel: String? = null,
        val rank: Int? = null
    )

    private val items = mutableListOf<Item>()

    private var onItemClickListener: ((Int) -> Unit)? = null

    private val density get() = resources.displayMetrics.density

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val countPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val flagPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var barColor = 0
    private var labelColor = 0
    private var countColor = 0
    private var backgroundColor = 0

    /**
     * Farbe des Balkens im zweizeiligen Layout: die Primärfarbe mit der
     * Deckkraft der Hintergrundbalken in den Listen (Länder, Airlines,
     * Reisebuddies - siehe VisitedCountryBarView), damit der Balken dort
     * genauso dezent wirkt wie die Balken auf diesen Seiten.
     */
    private var stackedBarColor = 0

    /**
     * Textfarbe im Balken (zweizeiliges Layout): im Dark Mode weiß, sonst die
     * Oberflächen-Textfarbe - auf dem translucenten Balken in beiden Modi
     * lesbar.
     */
    private var inBarTextColor = 0

    private var topPadding = 0f
    private var rowHeight = 0f
    private var stackedRowHeight = 0f
    private var gap = 0f
    private var bottomPadding = 0f
    private var sidePadding = 0f
    private var rankGap = 0f
    private var barGap = 0f
    private var countGap = 0f
    private var subGap = 0f
    private var flagGap = 0f
    private var medalRadius = 0f
    private var barInset = 0f
    private var showRanks = true
    private var showMedals = true
    private var barFraction = 1f
    private var labelReferences: List<String> = emptyList()
    private var valueInsideBar = false
    private var valueRightAligned = false

    /** Übergang beim animierten Neuordnen: Label -> (alter Index, alter Wert). */
    private var animFrom: Map<String, Pair<Int, Int>>? = null
    private var animFromSize = 0
    private var animStartMs = 0L
    private var itemAnimator: ValueAnimator? = null

    /**
     * Zweizeiliges Layout im Aufbau der Airlines-Zeilen: ein Balken über die
     * volle Zeilenhöhe in der translucenten Primärfarbe der Listenbalken (wie
     * auf der Länder-Seite), dessen Länge sich rein nach dem Wert richtet.
     * Die Beschriftung mit zwei Zeilen - oben der fette Dreilettercode,
     * darunter die Unterbeschriftung ("Zuletzt: …") - liegt an fester Position
     * links im Balken und läuft bei kurzem Balken über dessen rechten Rand
     * hinaus; direkt dahinter steht die Zahl. Gedacht für die Layover-Kachel.
     */
    private var stackedLabel = false

    init {
        // Immer die aktive Akzentfarbe des Schemas (bei Airlines die Marken-Akzentfarbe).
        barColor = AirlineSchemes.chartColor(context)
        labelColor = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurface
        )
        countColor = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        backgroundColor = MaterialColors.getColor(
            this, android.R.attr.colorBackground
        )
        // Balken im zweizeiligen Layout: Primärfarbe translucent wie die
        // Hintergrundbalken der Listen (Länder, Airlines, Reisebuddies).
        stackedBarColor = Color.argb(
            STACKED_BAR_ALPHA,
            Color.red(barColor), Color.green(barColor), Color.blue(barColor)
        )
        // Text im Balken: im Dark Mode weiß, sonst die Textfarbe der
        // Oberfläche (auf dem translucenten Balken in beiden Modi lesbar).
        inBarTextColor =
            if (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            ) Color.WHITE else labelColor

        topPadding = dp(8)
        rowHeight = dp(44)
        // Zwei Textzeilen brauchen etwas mehr Höhe als die 44dp der
        // Standardzeile (Flüge), aber weniger als die früheren 56dp.
        stackedRowHeight = dp(48)
        gap = dp(10)
        bottomPadding = dp(8)
        sidePadding = dp(16)
        rankGap = dp(10)
        barGap = dp(10)
        countGap = dp(8)
        subGap = dp(8)
        flagGap = dp(8)
        medalRadius = dp(11)
        barInset = dp(10)

        labelPaint.textSize = sp(14)
        labelPaint.isFakeBoldText = true
        countPaint.textSize = sp(12)
        countPaint.isFakeBoldText = true
        flagPaint.textSize = sp(14)
        flagPaint.isFakeBoldText = true
        flagPaint.color = labelColor
        flagPaint.textAlign = Paint.Align.CENTER

        subPaint.textSize = sp(11)
        subPaint.textAlign = Paint.Align.LEFT
    }

    fun setItems(data: List<Item>, animate: Boolean = false) {
        if (animate && items.isNotEmpty() && animationsEnabled()) {
            // alten Stand merken: Label -> (alter Index, alter Wert)
            animFrom = items.mapIndexed { index, item -> item.label to (index to item.count) }
                .toMap()
            animFromSize = items.size
            animStartMs = SystemClock.uptimeMillis()
            itemAnimator?.cancel()
            itemAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ITEM_ANIMATION_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener { invalidate() }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        animFrom = null
                        invalidate()
                    }
                })
                start()
            }
        } else {
            itemAnimator?.cancel()
            itemAnimator = null
            animFrom = null
        }
        items.clear()
        items.addAll(data)
        requestLayout()
        invalidate()
    }

    /**
     * Fortschritt der Neuordnungs-Animation (0..1) oder null, wenn keine
     * läuft. Balken, deren Label schon im alten Stand vorkam, gleiten von
     * ihrer alten Position zur neuen; neue Balken schieben von unten nach.
     */
    private fun animProgress(): Float? {
        if (animFrom == null) return null
        val t = (SystemClock.uptimeMillis() - animStartMs) / ITEM_ANIMATION_MS.toFloat()
        if (t >= 1f) {
            animFrom = null
            return null
        }
        return t.coerceIn(0f, 1f)
    }

    /** Ob Systemanimationen laufen dürfen (Einstellung "Animationsdauer"). */
    private fun animationsEnabled(): Boolean =
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f

    override fun onDetachedFromWindow() {
        itemAnimator?.cancel()
        itemAnimator = null
        animFrom = null
        super.onDetachedFromWindow()
    }

    /**
     * Setzt die Balkenfarbe abweichend von der Primärfarbe des aktiven
     * Schemas (z. B. Schema-Vorgabe auf der Flüge-Seite); die translucenten
     * gestapelten Balken folgen mit.
     */
    fun setBarColor(color: Int) {
        barColor = color
        stackedBarColor = Color.argb(
            STACKED_BAR_ALPHA,
            Color.red(color), Color.green(color), Color.blue(color)
        )
        invalidate()
    }

    /**
     * Schaltet Rangzeichen (Medaillen und Platznummern) ab. Ohne sie startet
     * das Label am linken Rand und der Balken wird entsprechend länger.
     */
    fun setShowRanks(show: Boolean) {
        if (showRanks == show) return
        showRanks = show
        requestLayout()
        invalidate()
    }

    /**
     * Blendet die Medaillen aus und zeigt stattdessen die Platznummer als
     * Rang. Gedacht für die Suche (Layover, Flughäfen, Hangar): Ein
     * Suchergebnis trägt keine Medaille. Sein Rang kommt dann über
     * [Item.rank] aus der ungefilterten Liste und bleibt erhalten, statt der
     * Position im Suchergebnis zu folgen; ein nie angeflogener Flughafen mit
     * dem Wert 0 trägt keinen Rang.
     */
    fun setShowMedals(show: Boolean) {
        if (showMedals == show) return
        showMedals = show
        requestLayout()
        invalidate()
    }

    /**
     * Anteil der verfügbaren Breite, den der längste Balken einnimmt (Standard
     * 1). Kürzere Balken werden anteilig skaliert, damit die Werte direkt
     * vergleichbar sind. Unter [MIN_BAR_FRACTION] wird der Balken verbreitert,
     * damit sehr kurze Werte sichtbar bleiben.
     */
    fun setBarFraction(fraction: Float) {        val value = fraction.coerceIn(MIN_BAR_FRACTION, 1f)
        if (barFraction == value) return
        barFraction = value
        invalidate()
    }

    /**
     * Wert im Balken, Unterbeschriftung fest am rechten Rand: der Messwert
     * (die Zahl der Layover oder die Dauer als "3,5 Tage") wird in den Balken
     * geschrieben, sobald er hineinpasst, und steht sonst direkt rechts neben
     * dem Balken. Die Unterbeschriftung ("Zuletzt: …") erscheint dagegen in
     * jeder Zeile am rechten Rand, damit alle Datumsworte auf einer Linie
     * enden. Die Balkenlaenge richtet sich danach, dass Wert und
     * Unterbeschriftung rechts nebeneinander Platz brauchen, siehe
     * [maxBarWidth] und [subReserve].
     */
    fun setValueInsideBar(inside: Boolean) {
        if (valueInsideBar == inside) return
        valueInsideBar = inside
        // Im neuen Layout steht die Unterbeschriftung immer fett, deshalb auch
        // bei der Messung fett gemessen - sonst passt der reservierte Platz nicht.
        subPaint.isFakeBoldText = inside
        invalidate()
    }

    /**
     * Stellt den Wert des Balkens an den rechten Rand des Diagramms, alle Zeilen
     * auf einer Linie. Ohne das steht er direkt rechts neben dem jeweiligen
     * Balken und wandert mit dessen Laenge mit (siehe die Flugrouten-Kachel, wo
     * die Zahl sonst an jeder Balkenspitze haengt). Der Wert bleibt je Zeile
     * senkrecht mittig. Im Balken liegende Werte sind davon nicht betroffen.
     * Im zweizeiligen Layout (Layover) stehen die Zahlen so rechtsbündig am
     * Diagramm-Rand, der zugleich der rechte Rand der Kachel darüber ist
     * ("Ältestes Layover") - die Zahlen buendeln damit mit der Kachel.
     */
    fun setValueRightAligned(rightAligned: Boolean) {
        if (valueRightAligned == rightAligned) return
        valueRightAligned = rightAligned
        invalidate()
    }

    /**
     * Labels, die nur für die Breite der Beschriftungsspalte zählen. Übergibt
     * man denselben Satz an mehrere Diagramme, beginnen deren Balken exakt an
     * derselben Stelle, auch wenn die eigenen Labels unterschiedlich lang sind.
     */
    fun setLabelReferences(labels: List<String>) {
        if (labelReferences == labels) return
        labelReferences = labels.toList()
        invalidate()
    }

    /**
     * Zweizeiliges Layout für die Layover-Kachel, aufgebaut wie die Zeilen
     * der Airlines-Liste: Der Balken über die volle Zeilenhöhe (Primärfarbe
     * mit der Deckkraft der Listenbalken, wie auf der Länder-Seite) skaliert
     * rein über den Wert; die Beschriftung mit zwei Zeilen - oben der fette
     * Dreilettercode, darunter die Unterbeschriftung ("Zuletzt: …") - liegt
     * an fester Position innen links und läuft bei kurzem Balken über dessen
     * rechten Rand hinaus; direkt dahinter steht die Zahl. Die Zeile wird
     * dafür etwas höher als die Standardzeile.
     */
    fun setStackedLabel(stacked: Boolean) {
        if (stackedLabel == stacked) return
        stackedLabel = stacked
        requestLayout()
        invalidate()
    }

    fun setOnItemClickListener(listener: (Int) -> Unit) {
        onItemClickListener = listener
        isClickable = listener != null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (onItemClickListener == null) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                val index = indexAt(event.y)
                if (index != null) {
                    performClick()
                    onItemClickListener?.invoke(index)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun indexAt(y: Float): Int? {
        val rh = currentRowHeight()
        for (index in items.indices) {
            val top = topPadding + index * (rh + gap)
            if (y >= top && y <= top + rh) return index
        }
        return null
    }

    private fun currentRowHeight(): Float = if (stackedLabel) stackedRowHeight else rowHeight

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            suggestedMinimumWidth
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val rh = currentRowHeight()
        val height = if (items.isEmpty()) {
            topPadding.toInt()
        } else {
            (topPadding +
                items.size * rh +
                (items.size - 1) * gap +
                bottomPadding).toInt()
        }
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        if (items.isEmpty()) return

        if (stackedLabel) {
            drawStacked(canvas)
            return
        }

        val width = width.toFloat()
        // mindestens 1: bei null (z. B. "0 h" als größter Wert) würde die
        // Teilung durch die Summe sonst einen Bruch statt einer Balkenlänge liefern.
        val maxCount = items.maxOf { it.count }.coerceAtLeast(1)
        val pill = rowHeight / 2f

        val rankOffset = if (showRanks) items.indices.maxOf { rankWidth(it) } + rankGap else 0f
        val maxCountWidth = items.maxOf { countPaint.measureText(countText(it)) }

        var maxCodeWidth = 0f
        var maxFlagWidth = 0f
        val measured = ArrayList<Pair<String, String>>(items.size + labelReferences.size)
        items.forEach { item -> measured += splitLabelFlag(item.label) }
        labelReferences.forEach { measured += splitLabelFlag(it) }
        measured.forEach { (text, flag) ->
            maxCodeWidth = maxOf(maxCodeWidth, labelPaint.measureText(text))
            if (flag.isNotEmpty()) {
                maxFlagWidth = maxOf(maxFlagWidth, flagPaint.measureText(flag))
            }
        }
        val labelReserve = (maxCodeWidth + flagGap + maxFlagWidth).coerceAtMost(width * 0.6f)
        val labelLeft = sidePadding + rankOffset
        val flagLeft = labelLeft + maxCodeWidth + flagGap
        val flagCenterX = flagLeft + maxFlagWidth / 2f
        val barLeft = labelLeft + labelReserve + barGap
        // Rechte Grenze fuer die Balken: die Unterbeschriftung am rechten Rand
        // und der Wert, der neben dem Balken steht, brauchen dort ihren Platz.
        val barLimit = width - sidePadding - subReserve()
        val usableBarWidth = maxBarWidth(barLeft, barLimit, maxCountWidth)

        val barRect = RectF()

        val animT = animProgress()
        items.forEachIndexed { index, item ->
            val baseTop = topPadding + index * (rowHeight + gap)
            var barTop = baseTop
            var countF = item.count.toFloat()
            if (animT != null) {
                val src = animFrom?.get(item.label)
                // Unbekannte Balken starten unterhalb des alten Endes.
                val srcIndex = src?.first ?: animFromSize
                val srcCount = src?.second?.toFloat() ?: 0f
                barTop = baseTop + (srcIndex - index) * (rowHeight + gap) * (1f - animT)
                countF = srcCount + (item.count - srcCount) * animT
            }
            val barBottom = barTop + rowHeight
            val barWidth = usableBarWidth * barFraction * countF / maxCount.toFloat()
            val barRight = barLeft + barWidth

            drawRank(canvas, index, barTop, barBottom)

            val (text, flag) = splitLabelFlag(item.label)

            labelPaint.color = labelColor
            val label = if (labelPaint.measureText(text) > labelReserve) {
                TextUtils.ellipsize(
                    text, labelPaint, labelReserve, TextUtils.TruncateAt.END
                ).toString()
            } else {
                text
            }
            canvas.drawText(
                label,
                labelLeft,
                centeredBaseline(barTop, barBottom, labelPaint),
                labelPaint
            )

            if (flag.isNotEmpty()) {
                canvas.drawText(
                    flag,
                    flagCenterX,
                    flagBaseline(barTop, barBottom),
                    flagPaint
                )
            }

            barRect.set(barLeft, barTop, barRight, barBottom)
            barPaint.color = barColor
            canvas.drawRoundRect(barRect, pill, pill, barPaint)

            val valueText = countText(item)
            val valueWidth = countPaint.measureText(valueText)
            val valueBaseline = centeredBaseline(barTop, barBottom, countPaint)
            if (valueInsideBar && barWidth - 2 * barInset >= valueWidth) {
                // Der Wert passt in den Balken: innen links mit dem ueblichen
                // Rand, sonst direkt rechts neben dem Balken.
                countPaint.color = backgroundColor
                canvas.drawText(valueText, barLeft + barInset, valueBaseline, countPaint)
            } else {
                countPaint.color = countColor
                if (valueRightAligned) {
                    // Fest am rechten Rand: alle Werte stehen auf einer Linie,
                    // unabhaengig davon, wie lang ihr Balken ist.
                    countPaint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(valueText, width - sidePadding, valueBaseline, countPaint)
                    countPaint.textAlign = Paint.Align.LEFT
                } else {
                    canvas.drawText(valueText, barRight + countGap, valueBaseline, countPaint)
                }
            }

            item.subLabel?.takeIf { it.isNotEmpty() }?.let { subLabel ->
                val subBaseline = centeredBaseline(barTop, barBottom, subPaint)
                if (valueInsideBar) {
                    // Fest am rechten Rand: alle Zeilen enden auf derselben
                    // Linie, unabhängig davon, wie lang der Balken ist.
                    subPaint.textAlign = Paint.Align.RIGHT
                    subPaint.color = labelColor
                    canvas.drawText(subLabel, width - sidePadding, subBaseline, subPaint)
                } else if (barWidth - 2 * barInset >= subPaint.measureText(subLabel)) {
                    subPaint.textAlign = Paint.Align.LEFT
                    subPaint.color = backgroundColor
                    canvas.drawText(
                        subLabel,
                        barLeft + barInset,
                        subBaseline,
                        subPaint
                    )
                } else {
                    subPaint.textAlign = Paint.Align.RIGHT
                    subPaint.color = labelColor
                    subPaint.isFakeBoldText = true
                    canvas.drawText(subLabel, width - sidePadding, subBaseline, subPaint)
                    subPaint.isFakeBoldText = false
                }
            }
        }
    }

    /**
     * Zweizeiliges Layout für die Layover-Kachel, aufgebaut wie die Zeilen
     * der Airlines-Liste: ein Balken über die volle Zeilenhöhe in der
     * Primärfarbe mit der Deckkraft der Listenbalken (wie die
     * Hintergrundbalken der Länder-, Airlines- und Reisebuddy-Listen), dessen
     * Länge sich rein nach dem Wert richtet - ohne Mindestbreite, damit die
     * Abstufung zwischen den Balken sichtbar bleibt. Die Beschriftung liegt
     * an fester Position links im Balken - oben der fette Dreilettercode,
     * darunter die Unterbeschriftung ("Zuletzt: …"), beide zusammen zentriert
     * und in [inBarTextColor] (im Dark Mode weiß). Ist der Balken kürzer als
     * die Beschriftung, läuft sie über seinen rechten Rand hinaus, wie der
     * Name in den Airlines-Zeilen über dem Balken; die Zahl steht dann hinter
     * der Beschriftung, sonst direkt hinter dem Balken. Mit
     * [setValueRightAligned] steht die Zahl dagegen rechtsbündig am rechten
     * Rand des Diagramms, alle Zeilen auf einer Linie - dort endet auch die
     * Kachel darüber ("Ältestes Layover"), mit der die Zahlen bündig stehen.
     * Rangzeichen stehen wie üblich links daneben.
     */
    private fun drawStacked(canvas: Canvas) {
        val width = width.toFloat()
        val maxCount = items.maxOf { it.count }.coerceAtLeast(1)
        val rh = stackedRowHeight
        val maxCountWidth = items.maxOf { countPaint.measureText(countText(it)) }

        val rankOffset = if (showRanks) items.indices.maxOf { rankWidth(it) } + rankGap else 0f
        val barLeft = sidePadding + rankOffset

        // Rechte Grenze: Platz für die Zahl. Bei rechtsbündigen Zahlen rücken
        // die Balken bis kurz vor die Zahlenspalte am rechten Rand vor.
        val barLimit = if (valueRightAligned) {
            width - maxCountWidth - countGap
        } else {
            width - sidePadding - maxCountWidth - countGap
        }
        val usableBarWidth = (barLimit - barLeft).coerceAtLeast(0f)

        val pill = rh / 2f
        val lineGap = dp(2)

        val barRect = RectF()

        items.forEachIndexed { index, item ->
            val rowTop = topPadding + index * (rh + gap)
            val rowBottom = rowTop + rh

            drawRank(canvas, index, rowTop, rowBottom)

            // Balken über die volle Zeilenhöhe, in der Primärfarbe mit der
            // Deckkraft der Listenbalken (Länder, Airlines, Reisebuddies).
            // Wie in den Airlines-Zeilen skaliert er rein über den Wert.
            val barWidth =
                usableBarWidth * barFraction * item.count / maxCount.toFloat()
            val barRight = barLeft + barWidth
            barRect.set(barLeft, rowTop, barRight, rowBottom)
            barPaint.color = stackedBarColor
            canvas.drawRoundRect(barRect, pill, pill, barPaint)

            // Beschriftung an fester Position links im Balken: Dreilettercode
            // fett oben, darunter die Unterbeschriftung; beide Zeilen zusammen
            // zentriert, in der Balken-Textfarbe (im Dark Mode weiß). Reicht
            // der Balken nicht, läuft die Beschriftung über seinen rechten Rand
            // hinaus.
            val (text, _) = splitLabelFlag(item.label)
            val subLabel = item.subLabel?.takeIf { it.isNotEmpty() }
            val labelLine = labelPaint.descent() - labelPaint.ascent()
            val subLine = subPaint.descent() - subPaint.ascent()
            val blockHeight =
                if (subLabel != null) labelLine + lineGap + subLine else labelLine
            val blockTop = rowTop + (rh - blockHeight) / 2f
            val textLeft = barLeft + barInset
            labelPaint.color = inBarTextColor
            canvas.drawText(text, textLeft, blockTop - labelPaint.ascent(), labelPaint)
            var textRight = textLeft + labelPaint.measureText(text)
            if (subLabel != null) {
                subPaint.color = inBarTextColor
                subPaint.isFakeBoldText = false
                canvas.drawText(
                    subLabel, textLeft,
                    blockTop + labelLine + lineGap - subPaint.ascent(), subPaint
                )
                textRight = maxOf(textRight, textLeft + subPaint.measureText(subLabel))
            }

            // Zahl: rechtsbündig am rechten Rand des Diagramms, alle Zeilen auf
            // einer Linie und gebündelt mit der Kachel darüber - sonst direkt
            // hinter dem Balken bzw. hinter der Beschriftung, wenn der Balken
            // kürzer ist als sie, damit sie sich nicht decken.
            val valueText = countText(item)
            countPaint.color = countColor
            val valueBaseline = centeredBaseline(rowTop, rowBottom, countPaint)
            if (valueRightAligned) {
                countPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(valueText, width, valueBaseline, countPaint)
                countPaint.textAlign = Paint.Align.LEFT
            } else {
                canvas.drawText(
                    valueText, maxOf(barRight, textRight) + countGap, valueBaseline, countPaint
                )
            }
        }
    }

    private fun countText(item: Item): String =
        item.countLabel ?: item.count.toString()

    /**
     * Platz, den die fest am rechten Rand stehende Unterbeschriftung
     * beansprucht, damit der Wert daneben nicht hineinlaeuft. Im
     * Standardlayout entfaellt die Reserve, weil dort die Unterbeschriftung
     * selbst im Balken steht.
     */
    private fun subReserve(): Float {
        if (!valueInsideBar) return 0f
        val widest = items.maxOf { subWidth(it) }
        return if (widest <= 0f) 0f else widest + subGap
    }

    private fun subWidth(item: Item): Float =
        item.subLabel?.takeIf { it.isNotEmpty() }?.let { subPaint.measureText(it) } ?: 0f

    /**
     * Breite, die dem laengsten Balken verbleibt. Rechts vom Balken steht der
     * Wert (Zahl oder Tage), wenn er nicht hineinpasst, und dahinter liegt
     * immer die Unterbeschriftung am rechten Rand. Passt der Wert in den
     * Balken, darf dieser bis an die Unterbeschriftung heranreichen. Kuerzere
     * Balken dagegen werden so weit gekuerzt, dass auch der laengste von ihnen
     * mit seinem Wert daneben noch vor der Unterbeschriftung endet.
     */
    private fun maxBarWidth(barLeft: Float, barLimit: Float, maxCountWidth: Float): Float {
        // Platz fuer den Wert neben dem Balken, gerechnet ab dessen rechtem Rand.
        val besideRoom = barLimit - barLeft - maxCountWidth - countGap
        // Ab dieser Balkenbreite passt der Wert inklusive Rand in den Balken.
        val insideAt = maxCountWidth + 2 * barInset
        val room = if (valueInsideBar && besideRoom >= insideAt) {
            barLimit - barLeft
        } else {
            besideRoom
        }
        return room.coerceAtLeast(0f)
    }

    /**
     * Rang eines Balkens: 1 für den größten Wert, dann absteigend, geteilt bei
     * Gleichstand. Balken mit dem Wert 0 tragen keinen Rang (0), weil sie nur
     * gefundene, aber nie angeflogene Flughäfen der Suche sind - eine Medaille
     * für "nichts geflogen" wäre irreführend. Ein über [Item.rank] fest
     * vorgegebener Rang (der Rang in der ungefilterten Liste) gilt immer, in
     * der Suche ebenso wie ohne Suche.
     */
    private fun rankFor(index: Int): Int {
        items[index].rank?.let { return it }
        val value = items[index].count
        if (value <= 0) return 0
        return items.map { it.count }.distinct().count { it > value } + 1
    }

    private fun rankWidth(index: Int): Float {
        val rank = rankFor(index)
        if (rank <= 0) return 0f
        return when {
            rank <= 3 -> medalRadius * 2f
            rank <= 10 -> countPaint.measureText("$rank.")
            else -> 0f
        }
    }

    private fun drawRank(canvas: Canvas, index: Int, barTop: Float, barBottom: Float) {
        if (!showRanks) return
        val rank = rankFor(index)
        if (rank <= 0) return
        if (rank <= 3 && showMedals) {
            val (color, rim) = when (rank) {
                1 -> MEDAL_GOLD to MEDAL_GOLD_RIM
                2 -> MEDAL_SILVER to MEDAL_SILVER_RIM
                else -> MEDAL_BRONZE to MEDAL_BRONZE_RIM
            }
            drawMedal(
                canvas, sidePadding, (barTop + barBottom) / 2f, medalRadius,
                color, rim
            )
        } else if (rank <= 10 && isFirstOfRankGroup(index)) {
            countPaint.color = countColor
            val text = "$rank."
            val centerX = sidePadding + medalRadius
            canvas.drawText(
                text,
                centerX - countPaint.measureText(text) / 2f,
                centeredBaseline(barTop, barBottom, countPaint),
                countPaint
            )
        }
    }

    private fun isFirstOfRankGroup(index: Int): Boolean =
        index == 0 || rankFor(index - 1) != rankFor(index)

    private fun drawMedal(
        canvas: Canvas,
        left: Float,
        verticalCenter: Float,
        radius: Float,
        color: Int,
        rim: Int
    ) {
        val cx = left + radius
        val cy = verticalCenter + radius * 0.14f

        ribbonPaint.color = rim
        val ribbon = Path().apply {
            moveTo(cx - radius * 0.16f, cy - radius * 0.60f)
            lineTo(cx - radius * 0.66f, cy - radius * 1.12f)
            lineTo(cx - radius * 0.38f, cy - radius * 1.04f)
            close()
            moveTo(cx + radius * 0.16f, cy - radius * 0.60f)
            lineTo(cx + radius * 0.66f, cy - radius * 1.12f)
            lineTo(cx + radius * 0.38f, cy - radius * 1.04f)
            close()
        }
        canvas.drawPath(ribbon, ribbonPaint)

        barPaint.color = color
        canvas.drawCircle(cx, cy, radius, barPaint)

        ringPaint.color = android.graphics.Color.WHITE
        ringPaint.strokeWidth = radius * 0.14f
        canvas.drawCircle(cx, cy, radius * 0.68f, ringPaint)
    }

    private fun centeredBaseline(top: Float, bottom: Float, paint: TextPaint): Float =
        top + (bottom - top - (paint.descent() - paint.ascent())) / 2f - paint.ascent()

    /**
     * Zeichnet die Flagge (Farb-Emoji) vertikal in der Reihe zentriert. Das
     * Emoji-Glyph erstreckt sich ausgehend von der Baseline nach oben, daher
     * wird die Baseline leicht nach unten korrigiert.
     */
    private fun flagBaseline(top: Float, bottom: Float): Float =
        centeredBaseline(top, bottom, flagPaint) + flagPaint.textSize * 0.20f

    /**
     * Trennt ein Label wie "DE 🇩🇪" in Ländercode und Flagge. Der Code wird als
     * normaler Text gezeichnet, die Flagge separat, damit Abstand und vertikale
     * Ausrichtung kontrollierbar sind.
     */
    private fun splitLabelFlag(label: String): Pair<String, String> {
        if (label.isEmpty()) return "" to ""
        var idx = label.length
        val parts = mutableListOf<Int>()
        while (idx > 0 && parts.size < 2) {
            val cp = label.codePointBefore(idx)
            parts.add(cp)
            idx -= Character.charCount(cp)
        }
        if (parts.size == 2 &&
            parts.all { it in REGIONAL_INDICATOR_START..REGIONAL_INDICATOR_END }
        ) {
            return label.substring(0, idx) to String(parts.reversed().toIntArray(), 0, 2)
        }
        return label to ""
    }

    private fun dp(value: Int): Float = value * density

    private fun sp(value: Int): Float =
        value * density * resources.configuration.fontScale.coerceAtMost(MAX_CHART_FONT_SCALE)

    private companion object {
        /** Obergrenze fuer die Systemschrift in Diagrammen. */
        const val MAX_CHART_FONT_SCALE = 1.3f

        /** Mindestanteil der Balkenbreite, damit sehr kurze Werte sichtbar bleiben. */
        const val MIN_BAR_FRACTION = 0.06f

        /** Dauer der Animation, mit der sich die Balken nach einer neuen Sortierung neu formieren. */
        const val ITEM_ANIMATION_MS = 320L

        /**
         * Deckkraft des Balkens im zweizeiligen Layout (Layover): dieselbe wie
         * die Hintergrundbalken der Länder-/Airlines-/Reisebuddy-Listen
         * (VisitedCountryBarView malt die aktive Primärfarbe mit dieser Deckkraft).
         */
        const val STACKED_BAR_ALPHA = 45

        const val REGIONAL_INDICATOR_START = 0x1F1E6
        const val REGIONAL_INDICATOR_END = 0x1F1FF

        val MEDAL_GOLD = 0xFFD9A800.toInt()
        val MEDAL_GOLD_RIM = 0xFFB98A00.toInt()
        val MEDAL_SILVER = 0xFFC4C4C4.toInt()
        val MEDAL_SILVER_RIM = 0xFFA0A0A0.toInt()
        val MEDAL_BRONZE = 0xFFCD7F32.toInt()
        val MEDAL_BRONZE_RIM = 0xFFA4682A.toInt()
    }
}