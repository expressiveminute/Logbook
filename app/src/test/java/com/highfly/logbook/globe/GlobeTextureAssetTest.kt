package com.highfly.logbook.globe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Prüft die von `tools/build_globe_texture.py` erzeugte Kugeltextur:
 * PNG-Signatur, genau 2048×1024 (aus dem IHDR gelesen, BitmapFactory steht in
 * den JVM-Unit-Tests nur als Stub) und eine vernünftige Dateigröße.
 */
class GlobeTextureAssetTest {

    private val file = File("src/main/assets/globe/earth_2048.png")

    @Test
    fun `Textur existiert und ist ein PNG`() {
        assertTrue("earth_2048.png fehlt - tools/build_globe_texture.py laufen lassen", file.exists())
        val bytes = file.readBytes()
        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals(pngMagic.size, 8)
        for (i in pngMagic.indices) {
            assertEquals("kein PNG an Byte $i", pngMagic[i], bytes[i])
        }
    }

    @Test
    fun `Aufloesung ist genau 2048x1024`() {
        val bytes = file.readBytes()
        // IHDR beginnt an Byte 8 (Laenge) + 4 (Typ) + 4 (CRC-Platzhalter) = Byte 16:
        // Breite und Hoehe als big-endian uint32.
        val width = ((bytes[16].toInt() and 0xFF) shl 24) or
            ((bytes[17].toInt() and 0xFF) shl 16) or
            ((bytes[18].toInt() and 0xFF) shl 8) or
            (bytes[19].toInt() and 0xFF)
        val height = ((bytes[20].toInt() and 0xFF) shl 24) or
            ((bytes[21].toInt() and 0xFF) shl 16) or
            ((bytes[22].toInt() and 0xFF) shl 8) or
            (bytes[23].toInt() and 0xFF)
        assertEquals(2048, width)
        assertEquals(1024, height)
    }

    @Test
    fun `Dateigroesse bleibt klein genug fuers Asset`() {
        val size = file.length()
        assertTrue("Textur zu groß: $size Bytes", size in 1..3_000_000)
    }

    @Test
    fun `borderlose Detail-Textur existiert mit gleicher Aufloesung`() {
        val plain = File("src/main/assets/globe/earth_2048_plain.png")
        assertTrue("earth_2048_plain.png fehlt - tools/build_globe_texture.py laufen lassen", plain.exists())
        val bytes = plain.readBytes()
        val width = ((bytes[16].toInt() and 0xFF) shl 24) or
            ((bytes[17].toInt() and 0xFF) shl 16) or
            ((bytes[18].toInt() and 0xFF) shl 8) or
            (bytes[19].toInt() and 0xFF)
        val height = ((bytes[20].toInt() and 0xFF) shl 24) or
            ((bytes[21].toInt() and 0xFF) shl 16) or
            ((bytes[22].toInt() and 0xFF) shl 8) or
            (bytes[23].toInt() and 0xFF)
        assertEquals(2048, width)
        assertEquals(1024, height)
    }
}
