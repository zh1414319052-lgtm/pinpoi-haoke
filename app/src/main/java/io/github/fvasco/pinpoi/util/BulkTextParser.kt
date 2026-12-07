package io.github.fvasco.pinpoi.util

import io.github.fvasco.pinpoi.importer.FileFormatFilter
import io.github.fvasco.pinpoi.model.Placemark

/**
 * Parses multi-line pasted text into POIs, supporting common real-world formats shared in chats/notes:
 * - `39.9042, 116.4074, Tiananmen` (or Chinese comma `，`, semicolon `;`, tab)
 * - `116.4074, 39.9042, Tiananmen` (auto-detected when lon > 90 or user selects CSV_LON_LAT)
 * - `Tiananmen: 39.9042, 116.4074` / `Tiananmen 39.9042,116.4074`
 */
object BulkTextParser {

    private val COORDS_FIRST_REGEX =
        """^\s*"?([+-]?\d+(?:\.\d+)?)"?\s*[,，;\t\s]\s*"?([+-]?\d+(?:\.\d+)?)"?\s*[,，;\t\s]\s*"?(.+?)"?\s*$""".toRegex()

    private val NAME_FIRST_REGEX =
        """^\s*(.+?)[\s:：(\[【]+([+-]?\d+(?:\.\d+)?)\s*[,，\s]\s*([+-]?\d+(?:\.\d+)?)[)\]】\s]*$""".toRegex()

    fun parse(rawText: String, filter: FileFormatFilter = FileFormatFilter.NONE): List<Placemark> {
        val result = mutableListOf<Placemark>()
        val preferLonLat = filter == FileFormatFilter.CSV_LON_LAT
        val preferLatLon = filter == FileFormatFilter.CSV_LAT_LON

        rawText.lineSequence()
            .map { it.removePrefix("\uFEFF").trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                parseLine(line, preferLatLon, preferLonLat)?.let { result.add(it) }
            }
        return result
    }

    private fun parseLine(
        line: String,
        preferLatLon: Boolean,
        preferLonLat: Boolean
    ): Placemark? {
        COORDS_FIRST_REGEX.matchEntire(line)?.let { m ->
            val n1 = m.groupValues[1].toFloatOrNull() ?: return null
            val n2 = m.groupValues[2].toFloatOrNull() ?: return null
            val rawName = m.groupValues[3].replace("\"\"", "\"").trim()
            if (rawName.isBlank()) return null
            val coords = resolveLatLon(n1, n2, preferLatLon, preferLonLat) ?: return null
            return Placemark(name = rawName, coordinates = coords)
        }

        NAME_FIRST_REGEX.matchEntire(line)?.let { m ->
            val rawName = m.groupValues[1].trim().trimEnd(',', '，', ';', ':', '：', '-', '—')
            val n1 = m.groupValues[2].toFloatOrNull() ?: return null
            val n2 = m.groupValues[3].toFloatOrNull() ?: return null
            if (rawName.isBlank()) return null
            val coords = resolveLatLon(n1, n2, preferLatLon, preferLonLat) ?: return null
            return Placemark(name = rawName, coordinates = coords)
        }

        return null
    }

    private fun resolveLatLon(
        first: Float,
        second: Float,
        preferLatLon: Boolean,
        preferLonLat: Boolean
    ): Coordinates? {
        if (preferLonLat) {
            return if (second in -90f..90f && first in -180f..180f) {
                Coordinates(latitude = second, longitude = first)
            } else null
        }
        if (preferLatLon) {
            return if (first in -90f..90f && second in -180f..180f) {
                Coordinates(latitude = first, longitude = second)
            } else null
        }
        // Smart auto-detection: if first exceeds latitude bounds [-90, 90] and second is valid latitude -> lon,lat
        if ((first < -90f || first > 90f) && second in -90f..90f && first in -180f..180f) {
            return Coordinates(latitude = second, longitude = first)
        }
        if (first in -90f..90f && second in -180f..180f) {
            return Coordinates(latitude = first, longitude = second)
        }
        return null
    }
}
