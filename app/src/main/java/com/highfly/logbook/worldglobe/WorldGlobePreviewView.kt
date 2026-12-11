package com.highfly.logbook.worldglobe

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
 * Neue Dashboard-Preview-Kugel (Kachel „Globe“): texturierte 3D-Kugel, die
 * sich langsam dreht, mit den Flugrouten als Linien und den Flughäfen als
 * Punkten darüber.
 *
 * gekapselte Komponente - die Dashboard-Logik kennt nur diese API:
 * [tapListener], [autoRotate], [glSupported], [setFlightData],
 * [setFocusLongitude], [setTintColor], [hostPause]/[hostResume].
 *
 * Ressourcen-schonend (Mittelklasse-Geräte, Anforderung 15-24 fps):
 * - OpenGL ES 2.0 ohne MSAA (EGL-Config mit SAMPLES = 0, weicher Rand im Shader),
 * - [GLSurfaceView.RENDERMODE_WHEN_DIRTY]: gerendert wird nur nach
 *   [requestRender] - im Stand ohne Drehung wird gar nicht gezeichnet;
 * - Framerate auf 20 fps gedeckelt ([WorldGlobePreviewRenderer.FRAME_INTERVAL_MS]),
 *   das nächste Bild wird erst nach dem vorherigen geplant;
 * - die Ländergrenzen sind in die Textur gebaked - keine Lücken zwischen
 *   Ländern möglich;
 * - transluzente Surface: nur die Kugel zeichnet, der Rest der Kachel bleibt
 *   durchsichtig.
 *
 * Pausieren: Der GL-Thread läuft nur, solange die View attached, das Fenster
 * sichtbar und der Host nicht pausiert ist (detach / GONE / Fenster weg /
 * [hostPause] aus dem Fragment-Lebenszyklus). [preserveEGLContextOnPause]
 * hält Context und Textur über Pausen, damit das Aufwachen nicht neu lädt.
 */
class WorldGlobePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    /** Tap auf die Kugel ans Dashboard melden (öffnet die Detailseite). */
    fun interface TapListener {
        fun onGlobeTapped()
    }

    /**
     * Wird gesetzt, wenn Tippen auf die Kugel eine Aktion auslösen soll;
     * macht die View dadurch clickable (verbraucht den Touch vor der Kachel).
     */
    var tapListener: TapListener? = null
        set(value) {
            field = value
            if (value != null) {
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

    private var renderer: WorldGlobePreviewRenderer? = null

    private val frameRunnable = Runnable { requestRender() }

    // Pausierungs-Zustände: der GL-Thread läuft nur, wenn alles „aktiv“ ist.
    private var attached = false
    private var hostResumed = true
    private var windowVisible = true
    private var glPaused = false

    init {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        setZOrderOnTop(false)
        if (glSupported) {
            setEGLConfigChooser(NoMsaaChooser())
            setEGLContextClientVersion(2)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            setPreserveEGLContextOnPause(true)
            val r = WorldGlobePreviewRenderer(context.applicationContext, TEXTURE_ASSET) { delay ->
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

    /** Routen und Flughäfen über der Preview-Kugel (Linien in [accentColor], Airports als weisse Punkte). */
    fun setFlightData(scene: GlobeScene, accentColor: Int) {
        renderer?.setFlightData(scene, accentColor)
        requestRender()
    }

    /** Richtet die Anfangsdrehung auf einen Längengrad aus (z. B. Homebase), der dann mittig steht. */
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
            // Kachel ausgeblendet: Render-Kette stoppen.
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
     * EGL-Config ohne Multisampling: MSAA kostet auf Mittelklasse-GPUs
     * spürbar Fillrate, und der Kugelrand wird ohnehin weich im Shader
     * gezeichnet. Nimmt die erste Config mit EGL_SAMPLES = 0, sonst die erste
     * verfügbare.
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
        private const val TAG = "WorldGlobePreviewView"

        /**
         * Textur der Kugel (Land + Ländergrenzen gebaked, erzeugt von
         * `tools/build_globe_texture.py` aus `country_shapes.bin` /
         * Natural Earth, Public Domain).
         */
        const val TEXTURE_ASSET = "globe/earth_2048.png"
    }
}
