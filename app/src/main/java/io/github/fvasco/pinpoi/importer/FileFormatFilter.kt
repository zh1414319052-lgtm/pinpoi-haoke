package io.github.fvasco.pinpoi.importer

import androidx.annotation.StringRes
import io.github.fvasco.pinpoi.R

/**
 * Filter preference for file import
 */
enum class FileFormatFilter(
    val validExtensions: Set<String>,
    val validMimeTypes: Set<String>,
    @StringRes val labelRes: Int
) {
    NONE(setOf(), setOf(), R.string.format_auto),
    CSV_LAT_LON(setOf("asc", "csv", "txt"), setOf("text/csv"), R.string.format_csv_lat_lon),
    CSV_LON_LAT(setOf("asc", "csv", "txt"), setOf("text/csv"), R.string.format_csv_lon_lat),
    GEOJSON(
        setOf("json", "geojson"),
        setOf("application/geo+json", "application/json"),
        R.string.format_geojson
    ),
    GPX(setOf("gpx"), setOf("application/gpx+xml", "application/gpx"), R.string.format_gpx),
    KML(setOf("kml"), setOf("application/vnd.google-earth.kml+xml"), R.string.format_kml),
    OV2(setOf("ov2"), setOf(), R.string.format_ov2),
    RSS(setOf("rss", "xml"), setOf("application/rss+xml", "application/atom+xml"), R.string.format_rss)
}
