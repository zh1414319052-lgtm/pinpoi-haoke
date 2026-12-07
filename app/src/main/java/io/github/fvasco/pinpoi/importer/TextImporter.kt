package io.github.fvasco.pinpoi.importer

import android.util.Log
import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.util.Coordinates
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.regex.Pattern

/**
 * Import ASCII/UTF-8 file in format:
 *  * ASC: `latitude longitude "POI name"` (or lon lat with CSV_LON_LAT)
 *  * CSV: `latitude, longitude, "POI name"`
 *
 * @author Francesco Vasco
 */
class TextImporter : AbstractImporter() {

    private val buffer = ByteArray(8 * 1024)

    @Throws(IOException::class)
    private fun readLine(inputStream: InputStream): String? {
        var pos = 0
        var b: Int = inputStream.read()
        while (b >= 0) {
            if (b.toChar() == '\n' || b.toChar() == '\r') {
                if (pos > 0) {
                    return toString(buffer, 0, pos)
                }
            } else {
                if (pos == buffer.size) {
                    throw IOException("Line too long")
                }
                buffer[pos] = b.toByte()
                ++pos
            }
            b = inputStream.read()
        }
        return if (b < 0 && pos == 0) null else toString(buffer, 0, pos)
    }

    @Throws(IOException::class)
    override fun importImpl(inputStream: InputStream) {
        var firstLine = true
        var line: String? = readLine(inputStream)
        while (line != null) {
            val cleaned = if (firstLine) {
                firstLine = false
                line.removePrefix("\uFEFF")
            } else {
                line
            }
            val matcher = LINE_PATTERN.matcher(cleaned)
            if (matcher.matches()) {
                try {
                    val placemark = Placemark(
                        // remove double double-quotes
                        name = matcher.group(7)!!.replace("\"\"", "\""),
                        coordinates = Coordinates(
                            matcher.group(if (fileFormatFilter == FileFormatFilter.CSV_LON_LAT) 5 else 2)!!
                                .toFloat(),
                            matcher.group(if (fileFormatFilter == FileFormatFilter.CSV_LON_LAT) 2 else 5)!!
                                .toFloat()
                        )
                    )
                    importPlacemark(placemark)
                } catch (nfe: NumberFormatException) {
                    Log.d(TextImporter::class.java.simpleName, "Skip line: $cleaned", nfe)
                }
            } else {
                Log.d(TextImporter::class.java.simpleName, "Skip line: $cleaned")
            }
            line = readLine(inputStream)
        }
    }

    companion object {
        private val LINE_PATTERN =
            Pattern.compile("\\s*(\"?)([+-]?\\d+(?:\\.\\d+)?)\\s*\\1([,;\\t\\s])\\s*(\"?)([+-]?\\d+(?:\\.\\d+)?)\\4\\s*\\3\\s*(\"?)(.*)\\6\\s*")

        fun matchesLine(line: String): Boolean = LINE_PATTERN.matcher(line).matches()

        /**
         * Decode text, if UTF-8 fails then use ISO-8859-1.
         * Uses fresh decoders so concurrent imports never share mutable CharsetDecoder state.
         */
        fun toString(byteBuffer: ByteArray, start: Int, len: Int): String =
            try {
                val utf8Decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                utf8Decoder.decode(ByteBuffer.wrap(byteBuffer, start, len)).toString()
            } catch (_: CharacterCodingException) {
                Charsets.ISO_8859_1.newDecoder()
                    .decode(ByteBuffer.wrap(byteBuffer, start, len)).toString()
            }
    }
}
