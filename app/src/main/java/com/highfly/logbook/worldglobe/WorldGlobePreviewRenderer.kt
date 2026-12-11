package com.highfly.logbook.worldglobe

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.tan

/**
 * Renderer der Dashboard-Preview-Kugel ([WorldGlobePreviewView]).
 *
 * Bewusst leichtgewichtig, damit die Kugel auch auf Mittelklasse-Geräten
 * flüssig dreht und im Stand keine Ressourcen verbrennt:
 * - ein einziges Mesh, eine Textur, ein Draw-Call für die Kugel;
 * - die Ländergrenzen sind in die Textur gebaked (Asset siehe
 *   [WorldGlobePreviewView.TEXTURE_ASSET]) - Freiräume zwischen Ländern sind
 *   damit konstruktiv ausgeschlossen;
 * - Routen und Flughafenpunkte liegen als fertige GL-Puffer vor, pro Bild
 *   nur zwei weitere Draw-Calls (GL_LINES, GL_POINTS);
 * - kein MSAA (weicher Rand im Fragment-Shader);
 * - die Bildwiederholung plant die View selbst gedrosselt: nach jedem
 *   gezeichneten Bild wird [scheduleNextFrame] mit der Restzeit bis zum
 *   nächsten 20-fps-Takt aufgerufen.
 *
 * Modellmatrix: RotX(TILT) · RotY(spin) · RotX(-90°) - die Polachse (z) zeigt
 * nach oben auf dem Bildschirm, die Kugel ist um TILT_DEG gekippt, sodass
 * Europa mittig sichtbar ist, und dreht sich um die Polachse. Bei spin =
 * 90° − lon steht der geografische Längengrad lon in der Bildmitte (die Textur
 * liegt um 180° versetzt, siehe [WorldGlobeMesh]).
 */
class WorldGlobePreviewRenderer(
    private val context: Context,
    private val textureAsset: String,
    /** Plant das nächste Bild; wird nach jedem gezeichneten Frame aufgerufen, solange gedreht wird. */
    private val scheduleNextFrame: (delayMs: Long) -> Unit
) : GLSurfaceView.Renderer {

    /** Läuft die Eigendrehung? Nur dann wird das nächste Bild geplant. */
    @Volatile
    var rotating = false

    /** Drehwinkel um die Polachse in Radiant (Anfangsausrichtung, siehe [setFocusLongitudeDeg]). */
    @Volatile
    var spinRad = Math.toRadians(SPIN_HOME_DEG)

    /** Drehgeschwindigkeit in Radiant pro Millisekunde (eine Umdrehung in 60 s). */
    var spinSpeedRadPerMs = 2.0 * Math.PI / ROTATION_PERIOD_MS

    /** Multiplikativer Tint der Textur (Default weiß = unverändert). */
    var tint = floatArrayOf(1f, 1f, 1f)

    // ---------------------------------------------------------------- GL-Zustand

    private var sphereProgram = 0
    private var flatProgram = 0
    private var textureHandle = 0
    private var posBuffer = 0
    private var uvBuffer = 0
    private var idxBuffer = 0
    private var indexCount = 0
    private var lineBuffer = 0
    private var pointBuffer = 0
    private var lineVertexCount = 0
    private var pointVertexCount = 0
    private var lineWidth = 2f
    private var pointSize = 8f
    /** Overlay-Dichte, abhängig von der Bogenanzahl (viele Routen -> dezenter). */
    private var overlayLineAlpha = 0.9f
    private var overlayLineWidth = 2f
    private var overlayPointSize = 8f

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)

    private var lastFrameMs = 0L

    // ---------------------------------------------------------------- Flugdaten

    private data class Overlay(
        val scene: GlobeScene,
        val accentColor: Int
    )

    @Volatile
    private var overlay: Overlay? = null
    private var overlayVersion = 0
    private var builtOverlayVersion = -1

    /** Setzt Routen und Flughäfen der Preview (Linien in Akzentfarbe, weisse Punkte). */
    fun setFlightData(scene: GlobeScene, accentColor: Int) {
        overlay = Overlay(scene, accentColor)
        overlayVersion++
    }

    /** Richtet den Anfangs-Spin so aus, dass [lonDeg] in der Bildmitte steht. */
    fun setFocusLongitudeDeg(lonDeg: Double) {
        spinRad = Math.toRadians(90.0 - lonDeg)
    }

    // ---------------------------------------------------------------- Lebenszyklus

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Bei Context-Verlust (onSurfaceCreated läuft erneut) werden alle
        // Handles des zerstörten Contexts verworfen und neu aufgebaut.
        deleteAll()
        GLES20.glClearColor(0f, 0f, 0f, 0f) // transparent - die Kachel scheint durch
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        // Premultiplied Alpha (der Shader schreibt rgb·alpha) für die
        // transluzente Surface, ohne dunklen Saum am Kugelrand.
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        sphereProgram = linkProgram(WorldGlobeShaders.TEXTURED_VERTEX, WorldGlobeShaders.TEXTURED_FRAGMENT)
        flatProgram = linkProgram(WorldGlobeShaders.FLAT_VERTEX, WorldGlobeShaders.FLAT_FRAGMENT)

        // Vom Gerät unterstützte Linien-/Punktbreiten abfragen (viele GPUs
        // erlauben nur 1.0 - die Overlay-Linien zeichnen dann dünn).
        val range = IntArray(2)
        GLES20.glGetIntegerv(GLES20.GL_ALIASED_LINE_WIDTH_RANGE, range, 0)
        lineWidth = 10f.coerceIn(range[0].toFloat(), range[1].coerceAtLeast(1).toFloat())
        GLES20.glGetIntegerv(GLES20.GL_ALIASED_POINT_SIZE_RANGE, range, 0)
        pointSize = 11f.coerceIn(1f, range[1].coerceAtLeast(1).toFloat())

        val mesh = WorldGlobeMesh.sphere()
        val buffers = IntArray(3)
        GLES20.glGenBuffers(3, buffers, 0)
        posBuffer = buffers[0]
        uvBuffer = buffers[1]
        idxBuffer = buffers[2]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posBuffer)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.positions.size * 4, floatBuffer(mesh.positions), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvBuffer)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.uvs.size * 4, floatBuffer(mesh.uvs), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, idxBuffer)
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 2, shortBuffer(mesh.indices), GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        indexCount = mesh.indexCount

        textureHandle = loadTexture()
        lastFrameMs = SystemClock.uptimeMillis()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val aspect = if (height > 0) width.toFloat() / height else 1f
        val top = (CAMERA_NEAR * tan(Math.toRadians(FOV_DEG / 2.0))).toFloat()
        Matrix.frustumM(proj, 0, -top * aspect, top * aspect, -top, top, CAMERA_NEAR, CAMERA_FAR)
        // Kamera auf +Z, blickt Richtung −Z auf die Kugel im Ursprung.
        Matrix.setIdentityM(view, 0)
        Matrix.translateM(view, 0, 0f, 0f, -CAMERA_DIST)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastFrameMs).coerceAtLeast(0L)
        lastFrameMs = now
        if (rotating) {
            // Gegen den Uhrzeigersinn (von oben gesehen).
            spinRad = (spinRad - spinSpeedRadPerMs * dt) % (2.0 * Math.PI)
            if (spinRad < 0) spinRad += 2.0 * Math.PI
        }

        // Modell: Polachse nach oben kippen, um die Polachse drehen, Kugel
        // um TILT_DEG zur Kamera neigen.
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, TILT_DEG, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, Math.toDegrees(spinRad).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(model, 0, -90f, 1f, 0f, 0f)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
        val mvpWithModel = FloatArray(16)
        Matrix.multiplyMM(mvpWithModel, 0, mvp, 0, model, 0)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        if (sphereProgram != 0 && indexCount > 0 && textureHandle != 0) {
            GLES20.glUseProgram(sphereProgram)
            val aPos = GLES20.glGetAttribLocation(sphereProgram, "aPos")
            val aTex = GLES20.glGetAttribLocation(sphereProgram, "aTex")
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(sphereProgram, "uMvp"), 1, false, mvpWithModel, 0)
            // uModel = reine Drehung: Normale = gedrehte Position (Welt-Raum,
            // Kamera steht auf +Z). uModelView käme mit der Kamera-Translation
            // und würde die Normale um −CAMERA_DIST in z verfälschen.
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(sphereProgram, "uModel"), 1, false, model, 0)
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(sphereProgram, "uTint"), 1, tint, 0)
            // Licht von vorn-oben-rechts im Welt-Raum (Kamera auf +Z, blickt nach −Z).
            GLES20.glUniform3f(GLES20.glGetUniformLocation(sphereProgram, "uLight"), 0.4f, 0.5f, 0.77f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(sphereProgram, "uAmbient"), AMBIENT)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureHandle)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(sphereProgram, "uSampler"), 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posBuffer)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvBuffer)
            GLES20.glEnableVertexAttribArray(aTex)
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, idxBuffer)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aTex)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        }

        // Overlay (Routen/Punkte) - Puffer einmalig pro Datenstand bauen.
        val ov = overlay
        if (ov != null && builtOverlayVersion != overlayVersion) {
            buildOverlayBuffers(ov)
            builtOverlayVersion = overlayVersion
        }
        if (flatProgram != 0 && (lineVertexCount > 0 || pointVertexCount > 0)) {
            GLES20.glUseProgram(flatProgram)
            val aPos = GLES20.glGetAttribLocation(flatProgram, "aPos")
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(flatProgram, "uMvp"), 1, false, mvpWithModel, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(flatProgram, "uPointSize"), overlayPointSize)
            val uColor = GLES20.glGetUniformLocation(flatProgram, "uColor")
            if (lineVertexCount > 0 && ov != null) {
                val c = ov.accentColor
                // Premultiplied: BlendFunc ist (ONE, ONE_MINUS_SRC_ALPHA).
                GLES20.glUniform4f(
                    uColor,
                    ((c shr 16) and 0xFF) / 255f * overlayLineAlpha,
                    ((c shr 8) and 0xFF) / 255f * overlayLineAlpha,
                    (c and 0xFF) / 255f * overlayLineAlpha,
                    overlayLineAlpha
                )
                GLES20.glLineWidth(overlayLineWidth)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, lineBuffer)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, lineVertexCount)
            }
            if (pointVertexCount > 0) {
                GLES20.glUniform4f(uColor, 1f, 1f, 1f, 1f)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, pointBuffer)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pointVertexCount)
            }
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }

        if (rotating) {
            val rest = FRAME_INTERVAL_MS - dt
            scheduleNextFrame(if (rest > 0) rest else 0L)
        }
    }

    /**
     * Baut die GL-Puffer für Routen (GL_LINES: je Bogenstrecke beide Endpunkte)
     * und Flughafenpunkte (GL_POINTS). Die Punkte liegen im Mesh-System der
     * Textur ([WorldGlobeMesh.overlayUnit]) und werden leicht nach außen
     * gehoben, damit sie nicht im Kugelmaterial versinken (Z-Fighting).
     */
    private fun buildOverlayBuffers(ov: Overlay) {
        deleteOverlayBuffers()
        // Bei vielen Routen (Demo-Datenbank: Hunderte) werden Linien alpha und
        // dünner, Punkte kleiner - sonst wäre die Preview-Kugel voll Striche.
        // Referenzwert 48 Bögen (kleine Kachel): darüber sqrt-förmig abgeblendet.
        val arcCount = ov.scene.arcs.size
        overlayLineAlpha = GlobeScene.routeAlpha(arcCount, 48.0)
        overlayLineWidth = lineWidth * GlobeScene.routeWidthScale(arcCount, 48.0)
        overlayPointSize = pointSize * GlobeScene.routeWidthScale(arcCount, 48.0)
        val lineFloats = ArrayList<Float>()
        for (arc in ov.scene.arcs) {
            val n = arc.points.size / 3
            // Bogenpunkte liegen als geografische Einheitsvektoren vor; ins
            // Mesh-System der Textur gehört eine Drehung um 180° um die
            // Polachse, also x und y negieren (siehe WorldGlobeMesh).
            for (i in 0 until n - 1) {
                for (j in intArrayOf(i, i + 1)) {
                    val r = OVERLAY_RADIUS * RouteBuilder.pointLength(arc.points, j)
                    lineFloats.add((-arc.points[j * 3] * r))
                    lineFloats.add((-arc.points[j * 3 + 1] * r))
                    lineFloats.add((arc.points[j * 3 + 2] * r))
                }
            }
        }
        val pointFloats = FloatArray(ov.scene.airports.size * 3)
        var p = 0
        for (airport in ov.scene.airports) {
            val u = WorldGlobeMesh.overlayUnit(airport.coord.lat, airport.coord.lon)
            pointFloats[p++] = (u[0] * OVERLAY_RADIUS).toFloat()
            pointFloats[p++] = (u[1] * OVERLAY_RADIUS).toFloat()
            pointFloats[p++] = (u[2] * OVERLAY_RADIUS).toFloat()
        }
        val buffers = IntArray(2)
        GLES20.glGenBuffers(2, buffers, 0)
        lineBuffer = buffers[0]
        pointBuffer = buffers[1]
        if (lineFloats.isNotEmpty()) {
            val arr = FloatArray(lineFloats.size)
            for (i in arr.indices) arr[i] = lineFloats[i]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, lineBuffer)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, arr.size * 4, floatBuffer(arr), GLES20.GL_STATIC_DRAW)
            lineVertexCount = arr.size / 3
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, pointBuffer)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, pointFloats.size * 4, floatBuffer(pointFloats), GLES20.GL_STATIC_DRAW)
        pointVertexCount = pointFloats.size / 3
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun deleteOverlayBuffers() {
        if (lineBuffer != 0 || pointBuffer != 0) {
            GLES20.glDeleteBuffers(2, intArrayOf(lineBuffer, pointBuffer), 0)
            lineBuffer = 0
            pointBuffer = 0
        }
        lineVertexCount = 0
        pointVertexCount = 0
        builtOverlayVersion = -1
    }

    private fun deleteAll() {
        if (sphereProgram != 0) {
            GLES20.glDeleteProgram(sphereProgram)
            sphereProgram = 0
        }
        if (flatProgram != 0) {
            GLES20.glDeleteProgram(flatProgram)
            flatProgram = 0
        }
        if (textureHandle != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureHandle), 0)
            textureHandle = 0
        }
        deleteOverlayBuffers()
        if (posBuffer != 0 || uvBuffer != 0 || idxBuffer != 0) {
            GLES20.glDeleteBuffers(3, intArrayOf(posBuffer, uvBuffer, idxBuffer), 0)
            posBuffer = 0
            uvBuffer = 0
            idxBuffer = 0
        }
        indexCount = 0
    }

    /** Lädt die Kugeltextur aus den Assets; bei Fehler ein 1×1-Ozeanblau als Fallback. */
    private fun loadTexture(): Int {
        val handles = IntArray(1)
        GLES20.glGenTextures(1, handles, 0)
        val tex = handles[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val bitmap = try {
            context.assets.open(textureAsset).use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Kugeltextur '$textureAsset' nicht ladbar", e)
            null
        }
        if (bitmap != null) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            bitmap.recycle()
        } else {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            px.put(byteArrayOf(0x1B.toByte(), 0x33.toByte(), 0x58.toByte(), 0xFF.toByte()))
            px.rewind()
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        }
        return tex
    }

    private fun linkProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) return 0
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Program-Link fehlgeschlagen: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return 0
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun compile(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader-Compile fehlgeschlagen: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun floatBuffer(arr: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(arr.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(arr); position(0) }

    private fun shortBuffer(arr: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(arr.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply { put(arr); position(0) }

    companion object {
        private const val TAG = "WorldGlobePreviewRenderer"

        /** Zielframerate der Preview: 20 fps (Anforderung 15-24 fps). */
        const val FRAME_INTERVAL_MS = 50L

        /** Eine volle Umdrehung in 60 s. */
        const val ROTATION_PERIOD_MS = 60_000L

        /** Anfangs-Spin: geografischer Längengrad 15° (Europa) in der Bildmitte. */
        const val SPIN_HOME_DEG = 75.0

        /** Kippung der Kugel: 45° stellt Europa mittig dar (Bildmitte ≈ 45° N, 15° O). */
        const val TILT_DEG = 45f

        /** Perspektive: Sichtfeld, Kameranear/-far und -abstand. */
        private const val FOV_DEG = 40f
        private const val CAMERA_NEAR = 0.1f
        private const val CAMERA_FAR = 10f
        private const val CAMERA_DIST = 2.9f

        /** Restlicht auf der abgewandten Seite. */
        private const val AMBIENT = 0.35f

        /** Overlay (Routen/Punkte) liegt leicht über der Kugeloberfläche (Radius 1). */
        private const val OVERLAY_RADIUS = 1.004f
    }
}
