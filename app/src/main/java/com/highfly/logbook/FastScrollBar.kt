package com.highfly.logbook

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.roundToInt

/**
 * Vertikale Scrollleiste am rechten Rand: nur ein runder Thumb, keine
 * Schiene/Linie dahinter. Der Thumb spiegelt die Scroll-Position 1:1 wider
 * (ganz oben = Listenanfang, ganz unten = Listenende) und bewegt sich bei
 * jedem Scrollen der Liste (Touch, Rad, Tasten) live mit.
 *
 * Der Thumb ist nur sichtbar, solange gescrollt wird: Beim Scrollen schiebt
 * er sich von rechts aus dem Bildschirmrand herein; nach einer kurzen Pause
 * ohne Scrollen faehrt er per translateX wieder nach rechts hinaus. Während
 * des Ziehens bleibt er eingeblendet.
 *
 * Der Thumb lässt sich per Touch ziehen; währenddessen scrollt die Liste
 * proportional mit (Thumb auf 40 % der Höhe = 40 % der scrollbaren Strecke).
 * Beim Loslassen bleibt die Seite exakt an der erreichten Position stehen.
 * Der Zug beginnt an der aktuellen Position des Thumbs, damit nichts springt,
 * und der Thumb folgt dem Finger 1:1.
 *
 * Touch in Daumennaehe des eingeblendeten Thumbs wird voll konsumiert - die
 * Liste darunter scrollt nicht mit und es gibt keine Textauswahl
 * (Android-Gegenstück zu pointer capture + touch-action: none). Auf nicht
 * scrollbaren Listen bleibt die Leiste ausgeblendet; Inhalts- und
 * Layout-Aenderungen werden über Daten-Observer und Layout-Listener
 * nachberechnet.
 */
class FastScrollBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val thumb: View

    private var recycler: RecyclerView? = null

    /** true, während der Thumb gezogen wird. */
    private var dragging = false

    /** true, während der Thumb eingeblendet ist. */
    private var thumbShown = false

    /** Finger-Offset innerhalb des Thumbs beim Zugbeginn. */
    private var dragOffsetY = 0f

    /** Blendet den Thumb nach einer Scroll-Pause wieder aus. */
    private val hideRunnable = Runnable { hideThumb() }

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
            updateThumbPosition()
            showThumb()
        }
    }

    private val dataObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = scheduleUpdate()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = scheduleUpdate()
        override fun onItemRangeChanged(
            positionStart: Int,
            itemCount: Int,
            payload: Any?
        ) = scheduleUpdate()

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = scheduleUpdate()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = scheduleUpdate()
        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) =
            scheduleUpdate()
    }

    init {
        val density = resources.displayMetrics.density
        // Der Thumb zeichnet beim Ausblenden über die rechte Kante hinaus bis
        // an den Bildschirmrand.
        clipChildren = false
        clipToPadding = false
        thumb = View(context).apply {
            layoutParams = LayoutParams(
                (THUMB_WIDTH_DP * density).toInt(),
                (THUMB_HEIGHT_DP * density).toInt(),
                Gravity.CENTER_HORIZONTAL or Gravity.TOP
            )
            setBackgroundResource(R.drawable.bg_fast_scroll_thumb)
            contentDescription = context.getString(R.string.entries_fast_scroll_desc)
        }
        addView(thumb)

        // Nur ein Griff in Daumennaehe des eingeblendeten Thumbs wird gezogen;
        // sonst geht der Touch an die Liste darunter durch (return false).
        var moved = false
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val slop = THUMB_GRAB_DP * density
                    val top = thumb.translationY - slop
                    val bottom = thumb.translationY + thumb.height + slop
                    if (thumbShown && event.y in top..bottom) {
                        dragging = true
                        moved = false
                        dragOffsetY = event.y - thumb.translationY
                        showThumb()
                        thumb.animate().scaleX(1.25f).scaleY(1.25f).setDuration(100).start()
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        moved = true
                        dragThumbTo(event.rawY)
                    }
                    dragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        thumb.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                        if (!moved) thumb.performClick()
                        postDelayed(hideRunnable, THUMB_HIDE_DELAY_MS)
                    }
                    dragging
                }
                else -> dragging
            }
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideRunnable)
        super.onDetachedFromWindow()
    }

    /**
     * Blendet den Thumb ein, wenn er es noch nicht ist (von rechts aus dem
     * Bildschirmrand herein) und startet den Ausblend-Timer neu.
     */
    private fun showThumb() {
        removeCallbacks(hideRunnable)
        if (!thumbShown) {
            thumbShown = true
            // Von der aktuellen Position (evtl. mitten in der Ausblend-Animation)
            // hereinlaufen, nicht hart springen.
            thumb.animate().cancel()
            thumb.animate().translationX(0f).setDuration(THUMB_ANIM_MS).start()
        }
        postDelayed(hideRunnable, THUMB_HIDE_DELAY_MS)
    }

    /** Blendet den Thumb per translateX nach rechts aus dem Bild hinaus aus. */
    private fun hideThumb() {
        if (!thumbShown) return
        thumbShown = false
        thumb.animate().cancel()
        thumb.animate().translationX(hideOffsetX()).setDuration(THUMB_ANIM_MS).start()
    }

    /** X-Verschiebung, bei der der Thumb komplett rechts aus dem Bild ist. */
    private fun hideOffsetX(): Float {
        val marginEnd = (layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0
        return width.toFloat() + marginEnd.toFloat()
    }

    /**
     * Hängt die Leiste an die Liste: Scroll-Events, Inhaltsaenderungen und
     * Layout-Paesse (dynamische Hoehen) aktualisieren Leiste und Thumb.
     */
    fun bind(recyclerView: RecyclerView) {
        recycler = recyclerView
        recyclerView.addOnScrollListener(scrollListener)
        recyclerView.adapter?.registerAdapterDataObserver(dataObserver)
        recyclerView.doOnLayout { scheduleUpdate() }
        doOnLayout { scheduleUpdate() }
        scheduleUpdate()
    }

    private fun scheduleUpdate() {
        post { updateAll() }
    }

    private fun updateAll() {
        val rv = recycler ?: return
        val range = rv.computeVerticalScrollRange()
        val extent = rv.computeVerticalScrollExtent()
        val scrollable = range > extent + 1
        // Auf nicht scrollbaren Seiten bleibt die Leiste weg.
        visibility = if (scrollable) VISIBLE else GONE
        if (scrollable) {
            // Ohne Scrollen steht der Thumb rechts außerhalb des Bildes.
            if (!thumbShown) thumb.translationX = hideOffsetX()
            if (!dragging) updateThumbPosition()
        }
    }

    /** Setzt den Thumb auf die aktuelle Scroll-Position (0 oben, 1 unten). */
    private fun updateThumbPosition() {
        val rv = recycler ?: return
        val range = rv.computeVerticalScrollRange()
        val extent = rv.computeVerticalScrollExtent()
        val track = trackLength()
        if (range <= extent || track <= 0f) return
        val fraction = rv.computeVerticalScrollOffset().toFloat() / (range - extent)
        thumb.translationY = fraction.coerceIn(0f, 1f) * track
    }

    /** Scrollt die Liste proportional zur Fingerposition des Thumbs. */
    private fun dragThumbTo(rawY: Float) {
        val rv = recycler ?: return
        val track = trackLength()
        if (track <= 0f) return
        val location = IntArray(2)
        getLocationOnScreen(location)
        val y = (rawY - location[1] - paddingTop - dragOffsetY).coerceIn(0f, track)
        thumb.translationY = y
        val range = rv.computeVerticalScrollRange()
        val extent = rv.computeVerticalScrollExtent()
        if (range > extent) {
            val target = (y / track) * (range - extent)
            rv.scrollBy(0, target.roundToInt() - rv.computeVerticalScrollOffset())
        }
    }

    /** Scrollbare Strecke des Tracks (Höhe abzüglich Daumenhöhe). */
    private fun trackLength(): Float =
        (height - paddingTop - paddingBottom - thumb.height).toFloat()

    companion object {
        private const val THUMB_WIDTH_DP = 14f
        private const val THUMB_HEIGHT_DP = 44f
        private const val THUMB_GRAB_DP = 16f

        /** Dauer der Ein-/Ausblend-Animation des Thumbs. */
        private const val THUMB_ANIM_MS = 250L

        /** Pause ohne Scrollen, nach der der Thumb wieder ausblendet. */
        private const val THUMB_HIDE_DELAY_MS = 1500L
    }
}
