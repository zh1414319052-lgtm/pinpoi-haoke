package io.github.fvasco.pinpoi.util

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import io.github.fvasco.pinpoi.R
import io.github.fvasco.pinpoi.model.Placemark
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.Locale

enum class ExportFormat(
    val extension: String,
    val mimeType: String,
    @StringRes val labelRes: Int
) {
    GPX("gpx", "application/gpx+xml", R.string.export_format_gpx),
    KML("kml", "application/vnd.google-earth.kml+xml", R.string.export_format_kml),
    CSV("csv", "text/csv", R.string.export_format_csv)
}

/**
 * Exports POIs to standard GPX 1.1, KML 2.2, or UTF-8 BOM CSV files for sharing or local saving.
 */
object PlacemarkExporter {

    fun exportToStream(
        placemarks: List<Placemark>,
        collectionTitle: String,
        format: ExportFormat,
        outputStream: OutputStream
    ) {
        when (format) {
            ExportFormat.GPX -> writeGpx(placemarks, collectionTitle, outputStream)
            ExportFormat.KML -> writeKml(placemarks, collectionTitle, outputStream)
            ExportFormat.CSV -> writeCsv(placemarks, outputStream)
        }
    }

    fun exportAndShare(
        context: Context,
        placemarks: List<Placemark>,
        collectionTitle: String,
        format: ExportFormat
    ) {
        val exportsDir = File(context.cacheDir, "exports")
        if (!exportsDir.exists()) exportsDir.mkdirs()
        // Clean stale temporary export files
        exportsDir.listFiles()?.forEach { file ->
            if (System.currentTimeMillis() - file.lastModified() > 24 * 60 * 60 * 1000L) {
                file.delete()
            }
        }

        val safeBase = sanitizeFileName(collectionTitle).ifBlank { "pinpoi_export" }
        val outFile = File(exportsDir, "$safeBase.${format.extension}")
        FileOutputStream(outFile).use { fos ->
            exportToStream(placemarks, collectionTitle, format, fos)
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$safeBase.${format.extension}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, context.getString(R.string.share))
        context.startActivity(chooser)
    }

    fun sanitizeFileName(raw: String): String =
        raw.trim().replace(Regex("[\\\\/:*?\"<>|]+"), "_").take(64)

    private fun writeGpx(
        placemarks: List<Placemark>,
        collectionTitle: String,
        outputStream: OutputStream
    ) {
        BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8)).use { w ->
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            w.write("<gpx version=\"1.1\" creator=\"PinPoi\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            w.write("  <metadata><name>${escapeXml(collectionTitle)}</name></metadata>\n")
            for (p in placemarks) {
                val lat = String.format(Locale.US, "%.6f", p.coordinates.latitude)
                val lon = String.format(Locale.US, "%.6f", p.coordinates.longitude)
                w.write("  <wpt lat=\"$lat\" lon=\"$lon\">\n")
                w.write("    <name>${escapeXml(p.name)}</name>\n")
                if (p.description.isNotBlank()) {
                    w.write("    <desc>${escapeXml(p.description)}</desc>\n")
                }
                w.write("  </wpt>\n")
            }
            w.write("</gpx>\n")
        }
    }

    private fun writeKml(
        placemarks: List<Placemark>,
        collectionTitle: String,
        outputStream: OutputStream
    ) {
        BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8)).use { w ->
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            w.write("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n")
            w.write("  <Document>\n")
            w.write("    <name>${escapeXml(collectionTitle)}</name>\n")
            for (p in placemarks) {
                val lat = String.format(Locale.US, "%.6f", p.coordinates.latitude)
                val lon = String.format(Locale.US, "%.6f", p.coordinates.longitude)
                w.write("    <Placemark>\n")
                w.write("      <name>${escapeXml(p.name)}</name>\n")
                if (p.description.isNotBlank()) {
                    w.write("      <description>${escapeXml(p.description)}</description>\n")
                }
                w.write("      <Point><coordinates>$lon,$lat,0</coordinates></Point>\n")
                w.write("    </Placemark>\n")
            }
            w.write("  </Document>\n")
            w.write("</kml>\n")
        }
    }

    private fun writeCsv(placemarks: List<Placemark>, outputStream: OutputStream) {
        // UTF-8 BOM ensures Excel opens Chinese characters cleanly without garbling
        outputStream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8)).use { w ->
            w.write("latitude,longitude,name,description\n")
            for (p in placemarks) {
                val lat = String.format(Locale.US, "%.6f", p.coordinates.latitude)
                val lon = String.format(Locale.US, "%.6f", p.coordinates.longitude)
                w.write("$lat,$lon,${escapeCsv(p.name)},${escapeCsv(p.description)}\n")
            }
        }
    }

    internal fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    internal fun escapeCsv(input: String): String {
        val clean = input.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        return if (clean.contains(',') || clean.contains('"') || clean.contains(';')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }
}
