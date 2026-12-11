package com.highfly.logbook.globe

import android.app.ActivityManager
import android.content.Context
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.util.Log
import android.view.View
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/**
 * Leichtgewichtige 3D-Weltkugel als Dashboard-Preview (Kachel „Globe“).
 *
 * OpenGL ES 2.0, bewusst anspruchslos, damit sie auch auf Mittelklasse-Geräten
 * flüssig läuft und im Stand keine CPU/GPU verbrennt:
 * - Textur-Sphäre (2048×1024, Grenzen in die Textur gebaked - keine Lücken möglich),
 * - EGL-Config ohne MSAA (der Shader zeichnet den Rand weich),
 * - [GLSurfaceView.RENDERMODE_WHEN_DIRTY]: es wird nur gezeichnet, wenn
 *   [requestRender] aufgerufen wird - im Stand ohne Drehung null Rendering,
 * - Framerate auf ~20 fps gedeckelt ([GlobeRenderer.FRAME_INTERVAL_MS]),
 * - transluzente Surface: die Kachelfarbe scheint an den Ecken durch.
 *
 * Lebenszyklus: Die View pausiert den GL-Thread selbst, wenn sie nicht mehr
 * sichtbar ist (detach, View GONE, Fenster nicht sichtbar); der Host
 * (Dashboard-Fragment) leitet zusätzlich [hostPause]/[hostResume] aus seinem
 * eigenen onPause/onResume weiter. [preserveEGLContextOnPause] hält Context
 * und Textur über Pausen hinweg, damit das Wiederaufwachen nicht neu lädt.
 *
 * Anbindung ans Dashboard über [tapListener]: Tippen auf die Kugel meldet
 * sich dort (öffnet die Detailansicht).
 */
class GlobePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    /** Interface ans Dashboard: Tippen auf die Kugel. */
    fun interface TapListener {
        fun onGlobeTapped()
    }

    /**
     * Wird gesetzt, wenn Tippen auf die Kugel eine Aktion auslösen soll.
     * Macht die View dadurch clickable (verbraucht den Touch vor der Kachel).
     */
    var tapListener: TapListener? = null
        set(value) {
            field = value
            if (value != null) {
                // Erst mit Listener wird die View clickable und verbraucht den
                // Touch vor der Kachel; ohne Listener geht der Tap an die Kachel.
                isClickable = true
                setOnClickListener { value.onGlobeTapped() }
            } else {
                setOnClickListener(null)
                isClickable = false
            }
        }

    /** Langsame Eigendrehung (Dashboard-Preview). Default an. */
    var autoRotate = true
        set(value) {
            field = value
            renderer?.rotating = value
            if (value) requestFrame()
        }

    /** OpenGL ES 2.0 auf dem Gerät verfügbar? Sonst bleibt die View leer (Fallback: Icon). */
    val glSupported: Boolean = run {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val version = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
        version >= 0x00020000
    }

    private var renderer: GlobeRenderer? = null

    private val frameRunnable = Runnable { requestRender() }

    // Pausierungs-Zustände: der GL-Thread läuft nur, wenn alles "aktiv" ist.
    private var attached = false
    private var hostResumed = true
    private var windowVisible = true
    private var glPaused = false

    init {
        // Kein eigener Hintergrund: nur die Kugel zeichnet, der Rest der View
        // bleibt durchsichtig (Flugzeuge/Dashboard scheinen durch).
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        setZOrderOnTop(false)
        if (glSupported) {
            setEGLConfigChooser(NoMsaaChooser())
            setEGLContextClientVersion(2)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            setPreserveEGLContextOnPause(true)
            val r = GlobeRenderer(context.applicationContext, TEXTURE_ASSET) { delay ->
                scheduleFrame(delay)
            }
            r.rotating = autoRotate
            renderer = r
            setRenderer(r)
            renderMode = RENDERMODE_WHEN_DIRTY
        } else {
            Log.w(TAG, "OpenGL ES 2.0 nicht verfügbar - Kugel-Preview bleibt leer")
        }
    }

    /**
     * Routen und Flughäfen über der Preview-Kugel (wie früher auf der Canvas-Kugel):
     * Routen als Linien in [accentColor], Airports als weisse Punkte.
     */
    fun setFlightData(
        routes: List<com.highfly.logbook.GlobeRoutes.Arc>,
        airports: List<com.highfly.logbook.GlobeRoutes.Airport>,
        accentColor: Int
    ) {
        renderer?.setFlightData(routes, airports, accentColor)
        requestRender()
    }

    /**
     * Richtet die Anfangsdrehung auf einen Längengrad aus (z. B. die Homebase),
     * der dann in der Bildmitte steht.
     */
    fun setFocusLongitude(lonDeg: Double) {
        renderer?.setFocusLongitudeDeg(lonDeg)
        requestRender()
    }

    /** Tint der Kugeltextur (z. B. Schema-Farbe), ARGB; Alpha wird ignoriert. */
    fun setTintColor(argb: Int) {
        renderer?.tint = floatArrayOf(
            ((argb shr 16) and 0xFF) / 255f,
            ((argb shr 8) and 0xFF) / 255f,
            (argb and 0xFF) / 255f
        )
        requestRender()
    }

    /** Vom Host (Fragment) in dessen onPause weiterzuleiten. */
    fun hostPause() {
        hostResumed = false
        applyPause()
    }

    /** Vom Host (Fragment) in dessen onResume weiterzuleiten. */
    fun hostResume() {
        hostResumed = true
        applyPause()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        applyPause()
    }

    override fun onDetachedFromWindow() {
        attached = false
        applyPause()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        windowVisible = visibility == VISIBLE
        applyPause()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            requestFrame()
        } else {
            // Kachel ausgeblendet (z. B. andere Kachel in der Zeile): Kette stoppen.
            removeCallbacks(frameRunnable)
        }
    }

    /** Startet die Render-Kette mit einem sofortigen requestRender. */
    private fun requestFrame() {
        if (!glSupported || !autoRotate) return
        removeCallbacks(frameRunnable)
        requestRender()
    }

    /** Plant das nächste requestRender - vom GL-Thread nach jedem gezeichneten Bild. */
    private fun scheduleFrame(delayMs: Long) {
        removeCallbacks(frameRunnable)
        if (delayMs > 0) postDelayed(frameRunnable, delayMs) else post(frameRunnable)
    }

    /** Pausiert/resumt den GL-Thread, sobald einer der Zustände kippt. */
    private fun applyPause() {
        val shouldPause = !glSupported || !(attached && hostResumed && windowVisible)
        if (shouldPause == glPaused) return
        glPaused = shouldPause
        if (shouldPause) {
            onPause()
        } else {
            onResume()
            requestFrame()
        }
    }

    /**
     * EGL-Config ohne Multisampling: MSAA kostet auf Mittelklasse-GPUs spürbar
     * Fillrate, und der Kugelrand wird ohnehin weich im Shader gezeichnet.
     * Nimmt das erste Config mit EGL_SAMPLES = 0, sonst das erste verfügbare.
     */
    private class NoMsaaChooser : GLSurfaceView.EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig? {
            val attribs = intArrayOf(
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(128)
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, attribs, configs, configs.size, count)) {
                return null
            }
            var fallback: EGLConfig? = null
            for (i in 0 until count[0]) {
                val config = configs[i] ?: continue
                if (fallback == null) fallback = config
                val samples = IntArray(1)
                if (egl.eglGetConfigAttrib(display, config, EGL10.EGL_SAMPLES, samples) && samples[0] == 0) {
                    return config
                }
            }
            return fallback
        }

        companion object {
            private const val EGL_OPENGL_ES2_BIT = 4
        }
    }

    companion object {
        private const val TAG = "GlobePreviewView"

        /** Textur der Kugel, erzeugt von `tools/build_globe_texture.py`. */
        const val TEXTURE_ASSET = "globe/earth_2048.png"
    }
}
