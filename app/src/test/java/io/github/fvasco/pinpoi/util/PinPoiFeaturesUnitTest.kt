package io.github.fvasco.pinpoi.util

import io.github.fvasco.pinpoi.importer.FileFormatFilter
import io.github.fvasco.pinpoi.model.Placemark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.abs

class PinPoiFeaturesUnitTest {

    @Test
    fun coordinateConverter_chinaRoundTripAndForeignPassThrough() {
        // Beijing Tiananmen WGS-84
        val wgsLat = 39.908722
        val wgsLon = 116.397499
        val (gcjLat, gcjLon) = CoordinateConverter.wgs84ToGcj02(wgsLat, wgsLon)
        assertTrue(abs(gcjLat - wgsLat) > 0.0005)
        assertTrue(abs(gcjLon - wgsLon) > 0.003)

        val (backLat, backLon) = CoordinateConverter.gcj02ToWgs84(gcjLat, gcjLon)
        assertEquals(wgsLat, backLat, 1e-6)
        assertEquals(wgsLon, backLon, 1e-6)

        val (bdLat, bdLon) = CoordinateConverter.wgs84ToBd09(wgsLat, wgsLon)
        assertTrue(abs(bdLat - gcjLat) > 0.003)
        assertTrue(abs(bdLon - gcjLon) > 0.003)

        // Outside China (New York) must pass through unchanged
        val ny = CoordinateConverter.wgs84ToGcj02(40.7128, -74.0060)
        assertEquals(40.7128, ny.first, 1e-9)
        assertEquals(-74.0060, ny.second, 1e-9)
    }

    @Test
    fun bulkTextParser_parsesMixedRealWorldLines() {
        val input = """
            39.9042, 116.4074, 天安门
            西湖露营点 30.2590，120.1486
            104.0665, 30.5728, 成都宽窄巷子
            无效说明行
        """.trimIndent()
        val parsed = BulkTextParser.parse(input, FileFormatFilter.NONE)
        assertEquals(3, parsed.size)
        assertEquals("天安门", parsed[0].name)
        assertEquals(39.9042f, parsed[0].coordinates.latitude, 0.0001f)
        assertEquals("西湖露营点", parsed[1].name)
        assertEquals(30.2590f, parsed[1].coordinates.latitude, 0.0001f)
        assertEquals("成都宽窄巷子", parsed[2].name)
        assertEquals(30.5728f, parsed[2].coordinates.latitude, 0.0001f)
        assertEquals(104.0665f, parsed[2].coordinates.longitude, 0.0001f)
    }

    @Test
    fun placemarkExporter_outputsValidGpxKmlAndCsv() {
        val places = listOf(
            Placemark(
                coordinates = Coordinates(39.9042f, 116.4074f),
                name = "测试点 <A&B>",
                description = "第一行,说明"
            )
        )

        val gpxOut = ByteArrayOutputStream()
        PlacemarkExporter.exportToStream(places, "旅行", ExportFormat.GPX, gpxOut)
        val gpx = gpxOut.toString("UTF-8")
        assertTrue(gpx.contains("<wpt lat=\"39.9042"))
        assertTrue(gpx.contains("lon=\"116.4074"))
        assertTrue(gpx.contains("&lt;A&amp;B&gt;"))

        val kmlOut = ByteArrayOutputStream()
        PlacemarkExporter.exportToStream(places, "旅行", ExportFormat.KML, kmlOut)
        val kml = kmlOut.toString("UTF-8")
        assertTrue(kml.contains("<coordinates>116.4074"))
        assertTrue(kml.contains(",39.9042"))

        val csvOut = ByteArrayOutputStream()
        PlacemarkExporter.exportToStream(places, "旅行", ExportFormat.CSV, csvOut)
        val csvBytes = csvOut.toByteArray()
        assertEquals(0xEF.toByte(), csvBytes[0])
        assertEquals(0xBB.toByte(), csvBytes[1])
        assertEquals(0xBF.toByte(), csvBytes[2])
        val csv = String(csvBytes, 3, csvBytes.size - 3, Charsets.UTF_8)
        assertTrue(csv.contains("\"第一行,说明\""))
    }
}
