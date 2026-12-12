package com.highfly.logbook.worldglobe

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reine Geometrie der neuen Weltkugel (Paket `worldglobe`) - ohne jede
 * Android-Abhängigkeit, damit die Mathe in normalen Unit-Tests läuft.
 *
 * Konvention: Punkte auf der Kugel sind Einheitsvektoren
 * x = cos(lat)·cos(lon), y = cos(lat)·sin(lon), z = sin(lat)
 * (Polachse = Z), verflacht als x, y, z, x, y, z, … Ein Frame braucht dadurch
 * nur Skalarprodukte ([Camera]), keine Trigonometrie pro Punkt.
 */
object GlobeGeometry {

    /** Mittlerer Erdradius in Metern (für Maßstäbe). */
    const val EARTH_RADIUS_M = 6371000.0

    /**
     * Maßstab der orthografischen Kugel in Metern pro Pixel am Scheibenmittelpunkt:
     * Dort entspricht 1 px genau 1/radiusPx rad Bogenlänge (x = r·sin θ, Ableitung
     * bei θ=0 ist r). Am Kugelrand dehnt die Projektion stärker - für das Maßband
     * zählt der Mittelpunkt.
     */
    fun metersPerPixel(radiusPx: Float): Double =
        if (radiusPx <= 0f) 0.0 else EARTH_RADIUS_M / radiusPx.toDouble()

    /**
     * Sonnenstand: Einheitsvektor zur Sonne (subsolarer Punkt) zur gegebenen
     * Zeit (Millisekunden, UTC). Deklination über den Tag des Jahres
     * (Sonnenwenden ±23,44°), Länge aus der UTC-Uhrzeit (12:00 UTC -> 0°).
     */
    fun sunUnitVector(timeMillis: Long): DoubleArray {
        val cal = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = timeMillis
        val doy = cal.get(java.util.Calendar.DAY_OF_YEAR)
        val hourUtc = cal.get(java.util.Calendar.HOUR_OF_DAY) +
            cal.get(java.util.Calendar.MINUTE) / 60.0 +
            cal.get(java.util.Calendar.SECOND) / 3600.0
        val declDeg = -23.44 * cos(2.0 * Math.PI / 365.0 * (doy + 10.0))
        val lonDeg = 15.0 * (12.0 - hourUtc)
        return unitFromLatLon(declDeg, lonDeg)
    }

    /**
     * Nacht-Fläche auf der sichtbaren Scheibe als einfaches Polygon in der
     * Einheitskreis-Bildebene (sx, sy), polar um das Scheibenzentrum gefegt:
     * Pro Winkel θ gibt es genau einen Randpunkt - das Polygon ist immer einfach
     * (kein Zusammensetzen von Bögen, keine Selbstschnitte/Spikes).
     *
     * Rechnung: entlang eines Sehstrahls p(ρ) = ρ·u(θ) + √(1−ρ²)·c mit
     * u = Limbus-Richtung, c = Blickrichtung, a = u·sun, b = c·sun wechselt
     * dot(p, sun) höchstens einmal das Vorzeichen, bei ρ* = |b|/√(a²+b²).
     * Ist a·b > 0, kreuzt der Strahl den Terminator nicht (ganzer Strahl eine
     * Seite, ρ = 1). Die Region, die das Zentrum enthält, ist bei b < 0 die
     * Nacht, bei b ≥ 0 der Tag; [NightShape.subtractFromDisc] sagt, ob das
     * Polygon die abzuziehende Kappe ist (dann Kreis + Polygon mit EVEN_ODD
     * füllen) oder die Nacht direkt.
     */
    class NightShape(
        /** true: Polygon ist die abzuziehende Kappe (Tag bei nächtigem Zentrum). */
        val subtractFromDisc: Boolean,
        /** geordnete Polygon-Punkte (sx, sy) im Einheitskreis. */
        val points: List<Pair<Double, Double>>
    )

    fun nightShape(sun: DoubleArray, cam: Camera, samples: Int = 256): NightShape {
        val b = cam.depth(sun, 0) // c·sun: Zentrum Tag (b>0) oder Nacht (b<0)
        val pts = ArrayList<Pair<Double, Double>>(samples)
        for (i in 0 until samples) {
            val th = 2.0 * Math.PI * i / samples
            val u = cam.limb(th)
            val a = u[0] * sun[0] + u[1] * sun[1] + u[2] * sun[2] // dot(limb, sun)
            val rho = when {
                // Terminator kreuzt den Strahl (a und b verschiedene Vorzeichen)
                a * b < 0.0 -> kotlin.math.abs(b) / kotlin.math.sqrt(a * a + b * b + 1e-18)
                // b == 0: Terminator geht durchs Zentrum -> gerade Durchmessser-Grenze
                kotlin.math.abs(b) < 1e-12 -> if (a > 0.0) 1.0 else 0.0
                // kein Kreuzung: ganzer Strahl gehört zur Region
                else -> 1.0
            }
            pts.add(rho * kotlin.math.cos(th) to rho * kotlin.math.sin(th))
        }
        return NightShape(subtractFromDisc = b >= 0.0, points = pts)
    }

    /** Einheitsvektor zu geografischen Koordinaten (Grad). */
    fun unitFromLatLon(latDeg: Double, lonDeg: Double): DoubleArray {
        val phi = Math.toRadians(latDeg)
        val lambda = Math.toRadians(lonDeg)
        val c = cos(phi)
        return doubleArrayOf(c * cos(lambda), c * sin(lambda), sin(phi))
    }

    /** Geografische Koordinaten (lat, lon) eines Vektors. */
    fun latLonOf(u: DoubleArray): Pair<Double, Double> {
        val n = sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2])
        val len = if (n < 1e-12) 1.0 else n
        val lat = Math.toDegrees(asin((u[2] / len).coerceIn(-1.0, 1.0)))
        val lon = Math.toDegrees(atan2(u[1], u[0]))
        return lat to lon
    }

    /**
     * Zentralwinkel zwischen zwei Vektoren in Radiant. atan2-Form über das
     * Kreuzprodukt: genau nahe 0 und nahe π.
     */
    fun centralAngle(a: DoubleArray, b: DoubleArray): Double {
        val dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        val cx = a[1] * b[2] - a[2] * b[1]
        val cy = a[2] * b[0] - a[0] * b[2]
        val cz = a[0] * b[1] - a[1] * b[0]
        return atan2(sqrt(cx * cx + cy * cy + cz * cz), dot)
    }

    /** Lineare Interpolation zweier Punkte, auf die Kugeloberfläche normalisiert. */
    fun blendUnit(a: DoubleArray, b: DoubleArray, t: Double): DoubleArray {
        val x = a[0] + (b[0] - a[0]) * t
        val y = a[1] + (b[1] - a[1]) * t
        val z = a[2] + (b[2] - a[2]) * t
        val n = sqrt(x * x + y * y + z * z)
        if (n < 1e-12) return doubleArrayOf(a[0], a[1], a[2])
        return doubleArrayOf(x / n, y / n, z / n)
    }

    /** Beliebiger Einheitsvektor senkrecht zu [a]. */
    private fun perpendicularOf(a: DoubleArray): DoubleArray {
        val axis = if (abs(a[2]) < 0.9) doubleArrayOf(0.0, 0.0, 1.0) else doubleArrayOf(1.0, 0.0, 0.0)
        val x = a[1] * axis[2] - a[2] * axis[1]
        val y = a[2] * axis[0] - a[0] * axis[2]
        val z = a[0] * axis[1] - a[1] * axis[0]
        val n = sqrt(x * x + y * y + z * z)
        return doubleArrayOf(x / n, y / n, z / n)
    }

    /**
     * Großkreisbogen von [a] nach [b] per Slerp, etwa alle [stepDeg] ein Punkt.
     * Der Bogen wird um bis zu [maxLiftFrac]·(omega/π) über die Oberfläche
     * gehoben (Maximum in der Bogenmitte), damit Routen als 3D-Bögen lesbar sind.
     * Ergebnis: xyz verflacht, Länge 3·(steps+1).
     *
     * Gegenüberliegende Punkte (sin omega ≈ 0, omega > π/2) haben keinen
     * eindeutigen Großkreis - dann wird [a] um omega in Richtung einer
     * beliebigen Senkrechten gedreht. Gleiche/benachbarte Punkte fallen auf
     * die lineare Interpolation zurück.
     */
    fun greatCircleArc(
        a: DoubleArray,
        b: DoubleArray,
        stepDeg: Double = 2.0,
        maxLiftFrac: Double = 0.05
    ): FloatArray {
        val omega = centralAngle(a, b)
        val steps = max(1, ceil(Math.toDegrees(omega) / stepDeg).toInt())
        val lift = maxLiftFrac * omega / PI
        val sinO = sin(omega)
        val aux = if (sinO < 1e-9 && omega > PI / 2) perpendicularOf(a) else null
        val out = FloatArray((steps + 1) * 3)
        for (i in 0..steps) {
            val t = i.toDouble() / steps
            val p: DoubleArray = when {
                aux != null -> DoubleArray(3) { k -> cos(t * omega) * a[k] + sin(t * omega) * aux[k] }
                sinO < 1e-9 -> DoubleArray(3) { k -> (1.0 - t) * a[k] + t * b[k] }
                else -> {
                    val wa = sin((1.0 - t) * omega) / sinO
                    val wb = sin(t * omega) / sinO
                    DoubleArray(3) { k -> wa * a[k] + wb * b[k] }
                }
            }
            val r = 1.0 + lift * sin(PI * t)
            out[i * 3] = (p[0] * r).toFloat()
            out[i * 3 + 1] = (p[1] * r).toFloat()
            out[i * 3 + 2] = (p[2] * r).toFloat()
        }
        return out
    }

    /**
     * Orthografische Kamera, die von außen auf (centerLat, centerLon) blickt.
     * Lokales Achsensystem: [e] = Osten, [n] = Norden, [c] = Richtung zum
     * Betrachter. Projektion in den Einheitskreis: sx = dot(p, e), sy = dot(p, n);
     * Bildkoordinaten mit Radius r und Mittelpunkt (cx, cy) sind
     * x = cx + sx·r, y = cy − sy·r. [depth] > 0 heißt „vorne“ (sichtbar).
     */
    class Camera(centerLatDeg: Double, centerLonDeg: Double) {
        private val lon = Math.toRadians(centerLonDeg)
        private val lat = Math.toRadians(centerLatDeg)
        private val e = doubleArrayOf(-sin(lon), cos(lon), 0.0)
        private val n = doubleArrayOf(-sin(lat) * cos(lon), -sin(lat) * sin(lon), cos(lat))
        private val c = doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))

        fun sx(p: DoubleArray, i: Int): Double = p[i] * e[0] + p[i + 1] * e[1] + p[i + 2] * e[2]
        fun sy(p: DoubleArray, i: Int): Double = p[i] * n[0] + p[i + 1] * n[1] + p[i + 2] * n[2]
        fun depth(p: DoubleArray, i: Int): Double = p[i] * c[0] + p[i + 1] * c[1] + p[i + 2] * c[2]

        fun sx(p: FloatArray, i: Int): Float = p[i] * e[0].toFloat() + p[i + 1] * e[1].toFloat() + p[i + 2] * e[2].toFloat()
        fun sy(p: FloatArray, i: Int): Float = p[i] * n[0].toFloat() + p[i + 1] * n[1].toFloat() + p[i + 2] * n[2].toFloat()
        fun depth(p: FloatArray, i: Int): Float = p[i] * c[0].toFloat() + p[i + 1] * c[1].toFloat() + p[i + 2] * c[2].toFloat()

        /** Punkt liegt auf der vorderen Hemisphäre. */
        fun visible(p: DoubleArray, i: Int): Boolean = depth(p, i) >= 0.0

        /**
         * Punkt auf dem Kugelrand (Limbus, depth = 0) zum Winkel [phiRad] in der
         * Bildebene: phi = 0 zeigt nach Osten ([e]), wächst gegen Norden ([n]).
         */
        fun limb(phiRad: Double): DoubleArray {
            val c = kotlin.math.cos(phiRad)
            val s = kotlin.math.sin(phiRad)
            return doubleArrayOf(
                c * e[0] + s * n[0],
                c * e[1] + s * n[1],
                c * e[2] + s * n[2]
            )
        }
        fun visible(p: FloatArray, i: Int): Boolean = depth(p, i) >= 0f
    }

    /** Punktart im [DiscBuffer]: sichtbarer Ringpunkt. */
    const val KIND_INTERIOR = 0.toByte()
    /** Punktart im [DiscBuffer]: Bogenstück auf dem Horizont (Kugelrand). */
    const val KIND_LIMB = 1.toByte()
    /** Punktart im [DiscBuffer]: interpolierter Schnittpunkt Ring/Horizont. */
    const val KIND_CROSSING = 2.toByte()

    /**
     * Wachsender Puffer für einen gegen die sichtbare Hemisphäre geclippten
     * Ring, in Einheitskreis-Koordinaten (x, y) mit Punktart ([kind]) pro Punkt.
     */
    class DiscBuffer {
        var xy = FloatArray(2048)
        var kind = ByteArray(1024)
        var count = 0
            private set

        fun clear() {
            count = 0
        }

        fun add(x: Float, y: Float, pointKind: Byte) {
            if (count == kind.size) {
                kind = kind.copyOf(kind.size * 2)
                xy = xy.copyOf(xy.size * 2)
            }
            xy[count * 2] = x
            xy[count * 2 + 1] = y
            kind[count] = pointKind
            count++
        }

        fun x(k: Int): Float = xy[k * 2]
        fun y(k: Int): Float = xy[k * 2 + 1]
        fun kind(k: Int): Byte = kind[k]
    }

    /**
     * Clippt einen Ring (xyz-Einheitsvektoren, zyklisch, erster Punkt braucht
     * nicht wiederholt zu sein) gegen die sichtbare Hemisphäre der [cam] und
     * dezimiert das Ergebnis im selben Durchgang.
     *
     * Sichtbare Punkte landen direkt im Puffer. Wo der Ring den Horizont
     * kreuzt, wird der Schnittpunkt interpoliert (liegt exakt auf dem
     * Einheitskreis, Punktart [KIND_CROSSING]). Die verborgene Strecke
     * dazwischen wird durch einen Bogen auf dem Einheitskreis ersetzt
     * (Punktart [KIND_LIMB], Schrittweite höchstens [maxStepRad]) - dadurch
     * füllt die Landfläche lückenlos bis zum Kugelrand.
     *
     * Dezimierung: sichtbare Punkte näher als [minStep] (im Einheitskreis;
     * der Aufrufer rechnet minStepPx / radius) am zuletzt behaltenen Punkt
     * werden fallengelassen - außer Punkte, deren [keepMask] true ist. Das
     * Asset markiert damit die Punkte, die in mindestens zwei Ländern
     * vorkommen (gemeinsame Grenze): Beide Länder behalten auf der geteilten
     * Kante dieselben Punkte, projizieren sie identisch und zeichnen
     * deshalb dieselben Sehnen - keine Freiräume zwischen den Ländern.
     * Horizont- und Schnittpunkte werden immer behalten.
     *
     * Rückgabe false, wenn kein Punkt sichtbar ist (Ring ganz hinten).
     */
    class DiscClipper {
        val out = DiscBuffer()
        private var chained = false
        private var chainAngle = 0.0
        private var started = false
        private var lastX = 0.0
        private var lastY = 0.0
        private var minStep2 = 0.0

        fun clip(
            ring: DoubleArray,
            cam: Camera,
            maxStepRad: Double,
            keepMask: BooleanArray? = null,
            minStep: Double = 0.0
        ): Boolean {
            out.clear()
            val n = ring.size / 3
            if (n == 0) return false
            var anyVisible = false
            for (i in 0 until n) {
                if (cam.depth(ring, i * 3) >= 0.0) {
                    anyVisible = true
                    break
                }
            }
            if (!anyVisible) return false

            chained = false
            started = false
            minStep2 = minStep * minStep
            var prevD = cam.depth(ring, (n - 1) * 3)
            var prevP = doubleArrayOf(ring[(n - 1) * 3], ring[(n - 1) * 3 + 1], ring[(n - 1) * 3 + 2])
            for (i in 0 until n) {
                val curP = doubleArrayOf(ring[i * 3], ring[i * 3 + 1], ring[i * 3 + 2])
                val d = cam.depth(ring, i * 3)
                if ((prevD >= 0.0) != (d >= 0.0)) {
                    val t = prevD / (prevD - d)
                    val cross = blendUnit(prevP, curP, t)
                    addLimb(cam.sx(cross, 0), cam.sy(cross, 0), maxStepRad, KIND_CROSSING)
                }
                if (d >= 0.0) {
                    val x = cam.sx(ring, i * 3)
                    val y = cam.sy(ring, i * 3)
                    val force = keepMask != null && i < keepMask.size && keepMask[i]
                    if (!started || force || (x - lastX) * (x - lastX) + (y - lastY) * (y - lastY) >= minStep2) {
                        out.add(x.toFloat(), y.toFloat(), KIND_INTERIOR)
                        lastX = x
                        lastY = y
                        started = true
                    }
                    chained = false
                } else {
                    addLimb(cam.sx(ring, i * 3), cam.sy(ring, i * 3), maxStepRad, KIND_LIMB)
                }
                prevD = d
                prevP = curP
            }
            return out.count > 0
        }

        /** Punkt auf dem Horizont, per Bogen mit dem letzten Horizontpunkt verbunden. */
        private fun addLimb(x: Double, y: Double, maxStepRad: Double, pointKind: Byte) {
            val len = sqrt(x * x + y * y)
            if (len < 1e-9) return // exakt Gegenpunkt der Kamera: keine Richtung
            val angle = atan2(y, x)
            if (chained) {
                var delta = angle - chainAngle
                if (delta > PI) delta -= 2.0 * PI
                else if (delta < -PI) delta += 2.0 * PI
                val steps = ceil(abs(delta) / maxStepRad).toInt()
                for (s in 1 until steps) {
                    val a = chainAngle + delta * s / steps
                    out.add(cos(a).toFloat(), sin(a).toFloat(), KIND_LIMB)
                }
            }
            out.add((x / len).toFloat(), (y / len).toFloat(), pointKind)
            chained = true
            chainAngle = angle
        }
    }

    /** Kugelradius als Anteil der kleineren (sichtbaren) Seite bei Zoom 1. */
    const val RADIUS_FACTOR = 0.46f

    /** Anteil der View-Höhe, um den die Kugel bei geöffneter Seite nach oben rutscht. */
    const val PAGE_OPEN_UP_FRACTION = 0.02f

    /** Zweiter Deckel des Aufwärtsversatzes als Anteil der verdeckten Höhe. */
    const val PAGE_OPEN_COVER_FRACTION = 0.25f

    /**
     * Aufwärtsversatz der Kugelmitte bei unten verdecktem Bereich ([coverPx] >
     * 0, halbhohe Seite auf der Rubbelkarte): Die Kugel soll in der Mitte des
     * sichtbaren Streifens stehen und rutscht davon noch etwas nach oben, damit
     * sie unten nicht in die Seite hineinragt.
     */
    fun coverUpShift(viewH: Float, coverPx: Int): Float {
        if (coverPx <= 0 || viewH <= 0f) return 0f
        val cover = coverPx.toFloat()
        return minOf(viewH * PAGE_OPEN_UP_FRACTION, cover * PAGE_OPEN_COVER_FRACTION)
    }

    /**
     * Zoom-Anpassung bei geöffneter Seite unten ([coverPx] > 0): Die Kugelmitte
     * sitzt in der Mitte des sichtbaren Streifens, drum herum steht nur dessen
     * halbe Höhe an Platz. Der Zoom wird daher um maxExtent/base kleiner skaliert,
     * wenn der sichtbare Streifen schmaler ist als der Kugelradius - sonst
     * verschwindet ein Teil der angefahrenen Region hinter der Seite.
     */
    fun zoomForCover(zoom: Float, viewW: Int, viewH: Int, coverPx: Int): Float {
        if (coverPx <= 0 || viewW <= 0 || viewH <= 0) return zoom
        val hEff = (viewH - coverPx).coerceAtLeast(0)
        val base = min(viewW, hEff) * RADIUS_FACTOR
        if (base <= 0f) return zoom
        val stripHalf = hEff / 2f - coverUpShift(viewH.toFloat(), coverPx)
        val maxExtent = minOf(stripHalf, viewW / 2f)
        if (maxExtent >= base) return zoom
        return zoom * (maxExtent / base)
    }
}
