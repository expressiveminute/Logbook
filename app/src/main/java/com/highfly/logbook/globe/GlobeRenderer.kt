package com.highfly.logbook.globe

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
import com.highfly.logbook.GlobeRoutes

/**
 * Renderer der Preview-Kugel ([GlobePreviewView]): eine texturierte Sphäre
 * ([GlobeSphere.sphereMesh]), die um ihre Polachse rotiert.
 *
 * Bewusst leichtgewichtig (Dashboard-Kachel, Mittelklasse-Geräte):
 * - ein einziges Mesh, eine Textur, ein Draw-Call pro Bild,
 * - kein MSAA (weicher Rand im Shader, siehe [GlobeShaders]),
 * - Mipmaps für die Textur, damit die Minifizierung nicht flackert,
 * - die Bildwiederholung plant die View gedrosselt ([scheduleNextFrame] wird
 *   nach jedem gezeichneten Bild aufgerufen, nur solange [rotating] gesetzt ist).
 *
 * Drehung: Modell = Kippung um X · Eigendrehung um Y · Polachse nach oben
 * (RotX -90°, damit z = sin(lat) zur Bildschirm-Y-Achse wird). Damit landet
 * bei Drehwinkel `spin` der Längengrad `90° - spin` in der Bildmitte.
 */
class GlobeRenderer(
    private val context: Context,
    private val textureAsset: String,
    /** Plant das nächste Bild: wird nach jedem gezeichneten Frame aufgerufen, wenn weitergedreht wird. */
    private val scheduleNextFrame: (delayMs: Long) -> Unit
) : GLSurfaceView.Renderer {

    /** Läuft die Eigendrehung? Nur dann wird das nächste Bild geplant. */
    @Volatile
    var rotating = false

    /** Drehgeschwindigkeit in Radiant pro Millisekunde (Default: eine Umdrehung in 60 s). */
    var rotationSpeedRadPerMs = DEFAULT_ROTATION_SPEED_RAD_PER_MS

    /** Multiplikativer Farb-Tint der Textur (Default weiß = unverändert). */
    var tint = floatArrayOf(1f, 1f, 1f)

    /**
     * Flugverbindungen und Flughäfen über der Kugel (Dashboard-Preview).
     * Wird auf dem Aufrufer-Thread gesetzt; der GL-Thread baut die Puffer neu,
     * sobald sich [flightDataVersion] geändert hat.
     */
    private data class FlightData(
        val routes: List<GlobeRoutes.Arc>,
        val airports: List<GlobeRoutes.Airport>,
        val accentColor: Int
    )

    @Volatile
    private var flightData: FlightData? = null
    private var flightDataVersion = 0
    private var builtFlightDataVersion = -1

    private var program = 0
    private var flatProgram = 0
    private var textureHandle = 0
    private var positionBufferHandle = 0
    private var uvBufferHandle = 0
    private var indexBufferHandle = 0
    private var indexCount = 0
    private var lineBufferHandle = 0
    private var pointBufferHandle = 0
    private var lineVertexCount = 0
    private var pointVertexCount = 0
    private var lineWidth = 2f
    private var pointSize = 8f

    private var positionBuffer: FloatBuffer? = null
    private var uvBuffer: FloatBuffer? = null
    private var indexBuffer: ShortBuffer? = null

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val modelView = FloatArray(16)
    private val mvp = FloatArray(16)

    @Volatile
    private var rotationRad = INITIAL_ROTATION_RAD
    private var lastFrameMs = 0L

    /**
     * Setzt Routen und Flughäfen für die Preview (wie früher auf der Canvas-Kugel:
     * Routen in der Akzentfarbe, Airports als weisse Punkte).
     */
    fun setFlightData(
        routes: List<GlobeRoutes.Arc>,
        airports: List<GlobeRoutes.Airport>,
        accentColor: Int
    ) {
        flightData = FlightData(routes, airports, accentColor)
        flightDataVersion++
    }

    /**
     * Richtet die Anfangsdrehung so aus, dass der Längengrad [lonDeg] in der
     * Bildmitte steht (z. B. die Homebase): Drehwinkel spin = 90° - lon.
     */
    fun setFocusLongitudeDeg(lonDeg: Double) {
        rotationRad = Math.toRadians(90.0 - lonDeg)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Bei Context-Verlust kommen wir hier erneut herein: alte Handles gehören
        // zum zerstörten Context und werden neu aufgebaut.
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        if (flatProgram != 0) {
            GLES20.glDeleteProgram(flatProgram)
            flatProgram = 0
        }
        if (textureHandle != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureHandle), 0)
            textureHandle = 0
        }
        deleteFlightBuffers()
        if (positionBufferHandle != 0 || uvBufferHandle != 0 || indexBufferHandle != 0) {
            GLES20.glDeleteBuffers(
                3,
                intArrayOf(positionBufferHandle, uvBufferHandle, indexBufferHandle),
                0
            )
            positionBufferHandle = 0
            uvBufferHandle = 0
            indexBufferHandle = 0
        }

        GLES20.glClearColor(0f, 0f, 0f, 0f) // transparent - die Kachel scheint durch
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        // Premultiplied Alpha (der Shader schreibt color * alpha) - korrekt für
        // die transluzente Surface, damit der Hintergrund durchscheint.
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        program = createProgram(GlobeShaders.VERTEX, GlobeShaders.FRAGMENT)
        flatProgram = createProgram(GlobeShaders.FLAT_VERTEX, GlobeShaders.FLAT_FRAGMENT)

        // Maximale Linien-/Punktbreiten des Geräts abfragen (viele GPUs liefern
        // hier nur 1.0 - dann zeichnet glLineWidth/gl_PointSize entsprechend dünn).
        val range = IntArray(2)
        GLES20.glGetIntegerv(GLES20.GL_ALIASED_LINE_WIDTH_RANGE, range, 0)
        lineWidth = 2.6f.coerceIn(range[0].toFloat(), range[1].coerceAtLeast(1).toFloat())
        GLES20.glGetIntegerv(GLES20.GL_ALIASED_POINT_SIZE_RANGE, range, 0)
        pointSize = 8f.coerceIn(1f, range[1].coerceAtLeast(1).toFloat())

        val mesh = GlobeSphere.sphereMesh()
        positionBuffer = floatBuffer(mesh.positions)
        uvBuffer = floatBuffer(mesh.uvs)
        indexBuffer = shortBuffer(mesh.indices)
        indexCount = mesh.indices.size
        val buffers = IntArray(3)
        GLES20.glGenBuffers(3, buffers, 0)
        positionBufferHandle = buffers[0]
        uvBufferHandle = buffers[1]
        indexBufferHandle = buffers[2]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, positionBufferHandle)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.positions.size * 4, positionBuffer, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvBufferHandle)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.uvs.size * 4, uvBuffer, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexBufferHandle)
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 2, indexBuffer, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

        textureHandle = loadTexture()
        lastFrameMs = SystemClock.uptimeMillis()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val aspect = if (height > 0) width.toFloat() / height else 1f
        val near = 0.1f
        val far = 10f
        val top = near * tan(Math.toRadians(FOV_DEG.toDouble() / 2.0)).toFloat()
        // Seit SDK 37 heisst es frustumM (ohne "set").
        Matrix.frustumM(
            proj, 0,
            -top * aspect, top * aspect, -top, top, near, far
        )
        // Kamera auf der Z-Achse, blickt Richtung -Z auf die Kugel im Ursprung.
        Matrix.setIdentityM(view, 0)
        Matrix.translateM(view, 0, 0f, 0f, -CAMERA_DISTANCE)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastFrameMs).coerceAtLeast(0L)
        lastFrameMs = now
        if (rotating) {
            // Andere Drehrichtung als bisher: gegen den Uhrzeigersinn (von oben gesehen).
            rotationRad = ((rotationRad - rotationSpeedRadPerMs * dt) % (2.0 * Math.PI) + 2.0 * Math.PI) % (2.0 * Math.PI)
        }

        // Modell: Polachse (z) nach oben kippen, dann um die Polachse drehen,
        // dann Kippung um X (TILT_DEG kippt Europa zur Kamera, 0 = Äquator mittig).
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, Math.toDegrees(TILT_RAD).toFloat(), 1f, 0f, 0f)
        Matrix.rotateM(model, 0, Math.toDegrees(rotationRad).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(model, 0, -90f, 1f, 0f, 0f)
        Matrix.multiplyMM(modelView, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, modelView, 0)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (program != 0 && indexCount > 0 && textureHandle != 0) {
            GLES20.glUseProgram(program)
            val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            val aUv = GLES20.glGetAttribLocation(program, "aUv")
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uModelView"), 1, false, modelView, 0)
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(program, "uTint"), 1, tint, 0)
            // Licht von vorn-oben-links (View-Space, Kamera blickt Richtung -Z).
            GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uLightDir"), 0.35f, 0.55f, -0.74f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAmbient"), AMBIENT)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureHandle)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, positionBufferHandle)
            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvBufferHandle)
            GLES20.glEnableVertexAttribArray(aUv)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexBufferHandle)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aUv)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        }

        // Routen und Flughafen-Punkte über der Kugel (einmalig pro Datenstand
        // Puffer aufbauen, dann pro Bild nur noch zwei Draw-Calls).
        val fd = flightData
        if (fd != null && builtFlightDataVersion != flightDataVersion) {
            buildFlightBuffers(fd)
            builtFlightDataVersion = flightDataVersion
        }
        if (flatProgram != 0 && (lineVertexCount > 0 || pointVertexCount > 0)) {
            GLES20.glUseProgram(flatProgram)
            val aPos = GLES20.glGetAttribLocation(flatProgram, "aPosition")
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(flatProgram, "uMvp"), 1, false, mvp, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(flatProgram, "uPointSize"), pointSize)
            val uColor = GLES20.glGetUniformLocation(flatProgram, "uColor")
            if (lineVertexCount > 0 && fd != null) {
                val c = fd.accentColor
                GLES20.glUniform4f(
                    uColor,
                    ((c shr 16) and 0xFF) / 255f,
                    ((c shr 8) and 0xFF) / 255f,
                    (c and 0xFF) / 255f,
                    ((c shr 24) and 0xFF) / 255f
                )
                GLES20.glLineWidth(lineWidth)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, lineBufferHandle)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, lineVertexCount)
            }
            if (pointVertexCount > 0) {
                // Airports als weisse Punkte.
                GLES20.glUniform4f(uColor, 1f, 1f, 1f, 1f)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, pointBufferHandle)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pointVertexCount)
            }
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }

        // Nächstes Bild nur planen, solange gedreht wird und die View das will.
        if (rotating) {
            val rest = FRAME_INTERVAL_MS - dt
            scheduleNextFrame(if (rest > 0) rest else 0L)
        }
    }

    /**
     * Baut die Puffer für Routen (GL_LINES: jede Bogenstrecke doppelt) und
     * Flughafen-Punkte (GL_POINTS). Punkte liegen als Einheitsvektoren vor und
     * werden leicht nach aussen gehoben, damit sie nicht im Kugelmaterial
     * versinken (Z-Fighting).
     */
    private fun buildFlightBuffers(fd: FlightData) {
        deleteFlightBuffers()
        // Routen und Punkte kommen aus geografischen Koordinaten; die Textur der
        // Kugel liegt um 180° in der Länge versetzt (u = meshLon/360, u = 0 = -180°),
        // deshalb werden x/y hier negiert (siehe GlobeSphere.offsetLon180) - sonst
        // erscheinen die Linien auf der gegenüberliegenden Erdhälfte.
        val lines = ArrayList<Float>()
        for (arc in fd.routes) {
            val u = GlobeSphere.offsetLon180(arc.units)
            val n = u.size / 3
            for (i in 0 until n - 1) {
                for (j in intArrayOf(i, i + 1)) {
                    lines.add((u[j * 3] * OVERLAY_RADIUS).toFloat())
                    lines.add((u[j * 3 + 1] * OVERLAY_RADIUS).toFloat())
                    lines.add((u[j * 3 + 2] * OVERLAY_RADIUS).toFloat())
                }
            }
        }
        val points = FloatArray(fd.airports.size * 3)
        var p = 0
        for (airport in fd.airports) {
            val u = GlobeSphere.airportUnit(airport.lat, airport.lon)
            points[p++] = (u[0] * OVERLAY_RADIUS).toFloat()
            points[p++] = (u[1] * OVERLAY_RADIUS).toFloat()
            points[p++] = (u[2] * OVERLAY_RADIUS).toFloat()
        }
        val buffers = IntArray(2)
        GLES20.glGenBuffers(2, buffers, 0)
        lineBufferHandle = buffers[0]
        pointBufferHandle = buffers[1]
        if (lines.isNotEmpty()) {
            val arr = FloatArray(lines.size)
            for (i in arr.indices) arr[i] = lines[i]
            val buf = floatBuffer(arr)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, lineBufferHandle)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, arr.size * 4, buf, GLES20.GL_STATIC_DRAW)
            lineVertexCount = arr.size / 3
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, pointBufferHandle)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, points.size * 4, floatBuffer(points), GLES20.GL_STATIC_DRAW)
        pointVertexCount = points.size / 3
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun deleteFlightBuffers() {
        if (lineBufferHandle != 0 || pointBufferHandle != 0) {
            GLES20.glDeleteBuffers(2, intArrayOf(lineBufferHandle, pointBufferHandle), 0)
            lineBufferHandle = 0
            pointBufferHandle = 0
        }
        lineVertexCount = 0
        pointVertexCount = 0
        builtFlightDataVersion = -1
    }

    /** Lädt die Textur aus den Assets; bei Fehler 1×1-Ozeanblau als Fallback. */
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
            Log.e(TAG, "Kugeltextur '$textureAsset' konnte nicht geladen werden", e)
            null
        }
        if (bitmap != null) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            bitmap.recycle()
        } else {
            val pixel = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            pixel.put(byteArrayOf(0x12.toByte(), 0x2A.toByte(), 0x46.toByte(), 0xFF.toByte()))
            pixel.rewind()
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel)
        }
        return tex
    }

    private fun createProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vertex = compile(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vertex == 0 || fragment == 0) return 0
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Program-Link fehlgeschlagen: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return 0
        }
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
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
        private const val TAG = "GlobeRenderer"

        /** Zielframerate der Preview: 20 fps reichen für eine langsam drehende Kugel. */
        const val FRAME_INTERVAL_MS = 50L

        /** Eine Umdrehung in 60 s - wie die bisherige Canvas-Preview. */
        const val DEFAULT_ROTATION_SPEED_RAD_PER_MS = (2.0 * Math.PI / 60000.0)

        /** Persepktive: Sichtfeld und Kamerabstand, so dass die Kugel die Kachel fast füllt. */
        private const val FOV_DEG = 40f
        private const val CAMERA_DISTANCE = 2.9f

        /** Anfangsdrehung: Längengrad 15° (Europa) in der Bildmitte. */
        private const val INITIAL_ROTATION_RAD = 1.3089969 // 75° = 90° - 15°

        /**
         * Kippung um die Bildschirm-X-Achse: positiv kippt die Nordhalbkugel
         * zur Kamera. 45° stellt Europa mittig dar (Bildmitte ≈ 45° N, 15° O)
         * (0 = Äquator steht mittig, die Kugel ist nicht geneigt).
         */
        const val TILT_DEG = 45f
        private val TILT_RAD = Math.toRadians(TILT_DEG.toDouble())

        /** Restlicht auf der Nachtseite. */
        private const val AMBIENT = 0.35f

        /** Routen/Punkte liegen leicht über der Kugeloberfläche (Radius 1). */
        private const val OVERLAY_RADIUS = 1.004
    }
}
