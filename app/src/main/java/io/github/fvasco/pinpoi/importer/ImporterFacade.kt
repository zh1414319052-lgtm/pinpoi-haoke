package io.github.fvasco.pinpoi.importer

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import io.github.fvasco.pinpoi.R
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.dao.PlacemarkDao
import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.model.PlacemarkCollection
import io.github.fvasco.pinpoi.util.DEBUG
import io.github.fvasco.pinpoi.util.ProgressDialog
import io.github.fvasco.pinpoi.util.doAsync
import io.github.fvasco.pinpoi.util.isUri
import io.github.fvasco.pinpoi.util.makeURL
import io.github.fvasco.pinpoi.util.resolveDisplayName
import io.github.fvasco.pinpoi.util.runOnUiThread
import io.github.fvasco.pinpoi.util.tryDismiss
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.SortedSet
import java.util.concurrent.ArrayBlockingQueue

enum class ImportMode {
    REPLACE,
    APPEND
}

data class ImportPreviewResult(
    val formatLabel: String,
    val totalCount: Int,
    val samplePlacemarks: List<Placemark>,
    val stagedFile: File?,
    val resourceHint: String,
    val mimeType: String?
)

/**
 * Import [Placemark] and update [PlacemarkCollectionDao].
 * Supports previewing parsed results and Replace vs Append (deduplicated) modes.
 *
 * @author Francesco Vasco
 */
class ImporterFacade(context: Context) {

    private val placemarkDao: PlacemarkDao = PlacemarkDao(context)
    private val placemarkCollectionDao: PlacemarkCollectionDao = PlacemarkCollectionDao(context)
    private var progressDialog: ProgressDialog? = null
    private var progressDialogMessageFormat: String? = null
    var fileFormatFilter: FileFormatFilter = FileFormatFilter.NONE

    fun setProgressDialog(progressDialog: ProgressDialog) {
        this.progressDialog = progressDialog
    }

    fun setProgressDialogMessageFormat(progressDialogMessageFormat: String) {
        this.progressDialogMessageFormat = progressDialogMessageFormat
    }

    /**
     * Stage a SAF/content URI into a temporary file, detect format, and preview count + first 3 samples.
     * Caller owns deleting [ImportPreviewResult.stagedFile] if cancelled.
     */
    @Throws(IOException::class)
    fun previewFromUri(
        collectionId: Long,
        uri: Uri,
        context: Context
    ): ImportPreviewResult {
        val displayName = context.resolveDisplayName(uri) ?: uri.toString()
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val tempFile = File.createTempFile("pinpoi_preview_", ".tmp", context.cacheDir)
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot open selected file: $displayName")
            inputStream.use { stream ->
                tempFile.outputStream().buffered(8 * 1024).use(stream::copyTo)
            }
            val importer = detectImporterForFile(tempFile, displayName, mimeType, fileFormatFilter)
                ?: throw IOException(
                    context.getString(
                        R.string.error_import_unsupported_mime,
                        mimeType ?: displayName
                    )
                )
            importer.fileFormatFilter = fileFormatFilter
            importer.collectionId = collectionId.coerceAtLeast(1L)

            val samples = ArrayList<Placemark>(3)
            var count = 0
            importer.consumer = { p ->
                count++
                if (samples.size < 3) {
                    samples.add(p)
                }
            }
            tempFile.inputStream().buffered().use { fs ->
                importer.importPlacemarks(fs)
            }

            return ImportPreviewResult(
                formatLabel = describeImporter(context, importer, fileFormatFilter),
                totalCount = count,
                samplePlacemarks = samples,
                stagedFile = tempFile,
                resourceHint = displayName,
                mimeType = mimeType
            )
        } catch (e: Exception) {
            tempFile.delete()
            if (e is IOException) throw e
            throw IOException(e.message ?: "Preview failed", e)
        }
    }

    /**
     * Commit a previously staged preview file in [ImportMode.REPLACE] or [ImportMode.APPEND] mode.
     * Returns (addedOrImportedCount, newCollectionTotalCount).
     */
    @Throws(IOException::class)
    fun importStagedFile(
        placemarkCollection: PlacemarkCollection,
        stagedFile: File,
        resourceHint: String,
        mimeType: String?,
        mode: ImportMode,
        context: Context
    ): Pair<Int, Int> {
        return try {
            val importer = detectImporterForFile(stagedFile, resourceHint, mimeType, fileFormatFilter)
                ?: throw IOException("Cannot detect file format for $resourceHint ($mimeType)")
            importer.fileFormatFilter = fileFormatFilter
            importFromLocalFile(placemarkCollection, stagedFile, importer, mode)
        } finally {
            stagedFile.delete()
        }
    }

    /**
     * Import an in-memory list of placemarks (e.g. from pasted bulk text) in REPLACE or APPEND mode.
     * Returns (addedCount, newCollectionTotalCount).
     */
    @Throws(IOException::class)
    fun importPlacemarkList(
        placemarkCollection: PlacemarkCollection,
        placemarks: List<Placemark>,
        mode: ImportMode
    ): Pair<Int, Int> {
        placemarkCollectionDao.open()
        placemarkDao.open()
        val db = placemarkDao.database!!
        db.beginTransaction()
        try {
            if (mode == ImportMode.REPLACE) {
                placemarkDao.deleteByCollectionId(placemarkCollection.id)
            }
            var inserted = 0
            for (raw in placemarks) {
                val (lat, lon) = raw.coordinates
                if (lat in -90f..90f && lon in -180f..180f && raw.name.isNotBlank()) {
                    val p = Placemark(
                        coordinates = raw.coordinates,
                        name = raw.name.trim(),
                        description = raw.description.trim(),
                        collectionId = placemarkCollection.id
                    )
                    if (placemarkDao.insert(p, SQLiteDatabase.CONFLICT_IGNORE)) {
                        inserted++
                    }
                }
            }
            val totalAfter = placemarkDao.countByCollectionId(placemarkCollection.id)
            if (inserted > 0 || (mode == ImportMode.APPEND && totalAfter > 0)) {
                placemarkCollection.lastUpdate = System.currentTimeMillis()
                placemarkCollection.poiCount = totalAfter
                placemarkCollectionDao.update(placemarkCollection)
                db.setTransactionSuccessful()
            }
            return inserted to totalAfter
        } catch (e: Exception) {
            throw IOException(e.message ?: "Error importing placemarks", e)
        } finally {
            db.endTransaction()
            placemarkDao.close()
            placemarkCollectionDao.close()
        }
    }

    @Throws(IOException::class)
    fun importPlacemarks(
        placemarkCollection: PlacemarkCollection,
        context: Context,
        mode: ImportMode = ImportMode.REPLACE
    ): Int {
        val resource = placemarkCollection.source.trim()
        if (resource.isEmpty()) {
            throw IOException("Empty source")
        }
        if (resource.startsWith("content://", ignoreCase = true)) {
            val uri = Uri.parse(resource)
            return importPlacemarksFromUri(placemarkCollection, uri, context, mode)
        }
        val (mimeType, inputStream) = openInputStream(resource)
        return inputStream.use { stream ->
            importPlacemarksFromStream(
                placemarkCollection = placemarkCollection,
                inputStream = stream,
                resourceHint = resource,
                mimeType = mimeType,
                explicitImporter = null,
                mode = mode,
                context = context
            )
        }
    }

    /**
     * Legacy overload preserved for test compatibility.
     */
    @Throws(IOException::class)
    fun importPlacemarks(placemarkCollection: PlacemarkCollection, context: Context): Int =
        importPlacemarks(placemarkCollection, context, ImportMode.REPLACE)

    @Throws(IOException::class)
    fun importPlacemarksFromUri(
        placemarkCollection: PlacemarkCollection,
        uri: Uri,
        context: Context,
        mode: ImportMode = ImportMode.REPLACE
    ): Int {
        val displayName = context.resolveDisplayName(uri) ?: uri.toString()
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open selected file: $displayName")
        return inputStream.use { stream ->
            importPlacemarksFromStream(
                placemarkCollection = placemarkCollection,
                inputStream = stream,
                resourceHint = displayName,
                mimeType = mimeType,
                explicitImporter = null,
                mode = mode,
                context = context
            )
        }
    }

    fun importPlacemarks(
        placemarkCollection: PlacemarkCollection,
        importer: AbstractImporter,
        inputStream: InputStream,
        context: Context
    ): Int {
        importer.fileFormatFilter = fileFormatFilter
        return inputStream.use { stream ->
            importPlacemarksFromStream(
                placemarkCollection = placemarkCollection,
                inputStream = stream,
                resourceHint = placemarkCollection.source,
                mimeType = null,
                explicitImporter = importer,
                mode = ImportMode.REPLACE,
                context = context
            )
        }
    }

    private fun importPlacemarksFromStream(
        placemarkCollection: PlacemarkCollection,
        inputStream: InputStream,
        resourceHint: String,
        mimeType: String?,
        explicitImporter: AbstractImporter?,
        mode: ImportMode,
        context: Context
    ): Int {
        val tempFile = File.createTempFile("pinpoi_import_", ".tmp", context.cacheDir)
        try {
            runOnUiThread { progressDialog?.show() }
            tempFile.outputStream().buffered(8 * 1024).use(inputStream::copyTo)

            val resolvedImporter = explicitImporter
                ?: detectImporterForFile(tempFile, resourceHint, mimeType, fileFormatFilter)
                ?: throw IOException("Cannot detect file format for $resourceHint ($mimeType)")
            resolvedImporter.fileFormatFilter = fileFormatFilter

            return importFromLocalFile(placemarkCollection, tempFile, resolvedImporter, mode).first
        } finally {
            tempFile.delete()
            runOnUiThread { progressDialog?.tryDismiss() }
        }
    }

    private fun importFromLocalFile(
        placemarkCollection: PlacemarkCollection,
        tempFile: File,
        resolvedImporter: AbstractImporter,
        mode: ImportMode
    ): Pair<Int, Int> {
        placemarkCollectionDao.open()
        val placemarkQueue = ArrayBlockingQueue<PlacemarkEvent>(64)
        try {
            val importFuture = doAsync {
                try {
                    tempFile.inputStream().buffered().use { fileStream ->
                        try {
                            resolvedImporter.collectionId = placemarkCollection.id
                            resolvedImporter.consumer =
                                { placemarkQueue.put(PlacemarkEvent.NewPlacemark(it)) }
                            resolvedImporter.importPlacemarks(fileStream)
                        } catch (e: Exception) {
                            placemarkQueue.put(PlacemarkEvent.ParseError(e))
                        }
                    }
                } finally {
                    placemarkQueue.put(PlacemarkEvent.End)
                }
            }

            var insertedCount = 0
            placemarkDao.open()
            val placemarkDaoDatabase = placemarkDao.database!!
            placemarkDaoDatabase.beginTransaction()
            try {
                if (mode == ImportMode.REPLACE) {
                    placemarkDao.deleteByCollectionId(placemarkCollection.id)
                }
                var placemarkEvent = placemarkQueue.take()
                while (placemarkEvent is PlacemarkEvent.NewPlacemark) {
                    val placemark = placemarkEvent.placemark
                    if (placemarkDao.insert(placemark, SQLiteDatabase.CONFLICT_IGNORE)) {
                        ++insertedCount
                    } else if (DEBUG) {
                        Log.d(
                            ImporterFacade::class.java.simpleName,
                            "Placemark discarded $placemark"
                        )
                    }
                    placemarkEvent = placemarkQueue.take()
                }
                if (placemarkEvent is PlacemarkEvent.ParseError) throw placemarkEvent.throwable
                importFuture.get()
                val totalAfter = placemarkDao.countByCollectionId(placemarkCollection.id)
                if (insertedCount > 0 || (mode == ImportMode.APPEND && totalAfter > 0)) {
                    placemarkCollection.lastUpdate = System.currentTimeMillis()
                    placemarkCollection.poiCount = totalAfter
                    placemarkCollectionDao.update(placemarkCollection)
                    placemarkDaoDatabase.setTransactionSuccessful()
                }
                return insertedCount to totalAfter
            } catch (e: Exception) {
                if (e is IOException) throw e
                throw IOException(e.message ?: "Error importing placemarks", e)
            } finally {
                importFuture.cancel(true)
                placemarkDaoDatabase.endTransaction()
                placemarkDao.close()
            }
        } finally {
            placemarkCollectionDao.close()
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        private val supportedMimeType: SortedSet<String> =
            FileFormatFilter.values().flatMap { it.validMimeTypes }
                .plus("application/vnd.google-earth.kmz")
                .plus("application/zip").plus("application/x-zip")
                .toSortedSet()

        fun describeImporter(
            context: Context,
            importer: AbstractImporter,
            filter: FileFormatFilter
        ): String = when (importer) {
            is KmlImporter -> context.getString(R.string.format_kml)
            is GpxImporter -> context.getString(R.string.format_gpx)
            is GeoJsonImporter -> context.getString(R.string.format_geojson)
            is GeoRssImporter -> context.getString(R.string.format_rss)
            is Ov2Importer -> context.getString(R.string.format_ov2)
            is ZipImporter -> "KMZ / ZIP"
            is TextImporter -> if (filter == FileFormatFilter.CSV_LON_LAT) {
                context.getString(R.string.format_csv_lon_lat)
            } else {
                context.getString(R.string.format_csv_lat_lon)
            }
            else -> importer.javaClass.simpleName
        }

        internal fun detectImporterForFile(
            file: File,
            resourceHint: String,
            mimeType: String?,
            fileFormatFilter: FileFormatFilter
        ): AbstractImporter? {
            val isZip = BufferedInputStream(FileInputStream(file)).use { ZipImporter.isZipInputStream(it) }
            if (isZip) {
                return ZipImporter().apply { this.fileFormatFilter = fileFormatFilter }
            }

            if (fileFormatFilter != FileFormatFilter.NONE) {
                return fileFormatFilter.toAbstractImporter()?.apply {
                    this.fileFormatFilter = fileFormatFilter
                }
            }

            createImporterFromExtension(resourceHint, fileFormatFilter)?.let {
                it.fileFormatFilter = fileFormatFilter
                return it
            }

            sniffImporterFromFileContent(file)?.let {
                it.fileFormatFilter = fileFormatFilter
                return it
            }

            if (!mimeType.isNullOrBlank()) {
                createImporterFromMimeType(mimeType, fileFormatFilter)?.let {
                    it.fileFormatFilter = fileFormatFilter
                    return it
                }
            }

            return null
        }

        internal fun sniffImporterFromFileContent(file: File): AbstractImporter? {
            val buffer = ByteArray(4096)
            val bytesRead = FileInputStream(file).use { it.read(buffer) }
            if (bytesRead <= 0) return null

            if (bytesRead >= 4 &&
                buffer[0] == 0x50.toByte() &&
                buffer[1] == 0x4B.toByte() &&
                buffer[2] == 0x03.toByte() &&
                buffer[3] == 0x04.toByte()
            ) {
                return ZipImporter()
            }

            val head = String(buffer, 0, bytesRead, Charsets.UTF_8)
                .removePrefix("\uFEFF")
                .trimStart()
            val lowerHead = head.lowercase()

            return when {
                lowerHead.contains("<kml") -> KmlImporter()
                lowerHead.contains("<gpx") -> GpxImporter()
                lowerHead.contains("<rss") || lowerHead.contains("<feed") -> GeoRssImporter()
                head.startsWith("{") &&
                    (lowerHead.contains("\"featurecollection\"") || lowerHead.contains("\"feature\"")) ->
                    GeoJsonImporter()
                looksLikeCoordinateText(head) -> TextImporter()
                else -> null
            }
        }

        private fun looksLikeCoordinateText(head: String): Boolean {
            val lines = head.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(10)
            return lines.any { line -> TextImporter.matchesLine(line) }
        }

        internal fun createImporter(
            resource: String,
            mimeType: String?,
            fileFormatFilter: FileFormatFilter
        ): AbstractImporter? {
            var res: AbstractImporter? = createImporterFromExtension(resource, fileFormatFilter)

            if (res == null && mimeType != null) {
                res = createImporterFromMimeType(mimeType, fileFormatFilter)
            }

            if (res == null) {
                res = fileFormatFilter.toAbstractImporter()
            }

            res?.fileFormatFilter = fileFormatFilter
            Log.d(
                ImporterFacade::class.java.simpleName,
                "Importer for $resource ($mimeType) is ${res?.javaClass?.simpleName}"
            )
            return res
        }

        internal fun createImporterFromExtension(
            resource: String,
            fileFormatFilter: FileFormatFilter
        ): AbstractImporter? {
            val path = try {
                if (resource.isUri()) Uri.parse(resource).pathSegments.lastOrNull() ?: resource
                else resource
            } catch (_: Exception) {
                resource
            }.substringBefore('?').substringBefore('#')

            if (!path.contains('.')) return null
            val ext = path.substringAfterLast('.').lowercase()

            return when (ext) {
                in FileFormatFilter.KML.validExtensions ->
                    if (fileFormatFilter == FileFormatFilter.NONE || fileFormatFilter == FileFormatFilter.KML) KmlImporter() else null

                "kmz", "zip" -> ZipImporter()

                in FileFormatFilter.GPX.validExtensions ->
                    if (fileFormatFilter == FileFormatFilter.NONE || fileFormatFilter == FileFormatFilter.GPX) GpxImporter() else null

                in FileFormatFilter.GEOJSON.validExtensions ->
                    if (fileFormatFilter == FileFormatFilter.NONE || fileFormatFilter == FileFormatFilter.GEOJSON) GeoJsonImporter() else null

                "rss" ->
                    if (fileFormatFilter == FileFormatFilter.NONE || fileFormatFilter == FileFormatFilter.RSS) GeoRssImporter() else null

                "xml" ->
                    if (fileFormatFilter == FileFormatFilter.RSS) GeoRssImporter() else null

                in FileFormatFilter.OV2.validExtensions ->
                    if (fileFormatFilter == FileFormatFilter.NONE || fileFormatFilter == FileFormatFilter.OV2) Ov2Importer() else null

                in FileFormatFilter.CSV_LAT_LON.validExtensions ->
                    if (fileFormatFilter == FileFormatFilter.NONE ||
                        fileFormatFilter == FileFormatFilter.CSV_LAT_LON ||
                        fileFormatFilter == FileFormatFilter.CSV_LON_LAT
                    ) TextImporter() else null

                else -> null
            }
        }

        fun createImporterFromMimeType(
            mimeType: String,
            fileFormatFilter: FileFormatFilter
        ): AbstractImporter? {
            val baseMime = mimeType.substringBefore(';').trim().lowercase()
            if (fileFormatFilter != FileFormatFilter.NONE) {
                val primarySubtype =
                    baseMime.substringAfterLast('/').substringAfterLast('.').substringBefore('+')
                if (primarySubtype in setOf("kmz", "zip", "zip-compressed", "x-zip-compressed")) {
                    return ZipImporter().apply { this.fileFormatFilter = fileFormatFilter }
                }
                return fileFormatFilter.toAbstractImporter()?.apply {
                    this.fileFormatFilter = fileFormatFilter
                }
            }

            when (baseMime) {
                "application/json", "application/geo+json" -> return GeoJsonImporter()
                "application/vnd.google-earth.kml+xml" -> return KmlImporter()
                "application/gpx", "application/gpx+xml" -> return GpxImporter()
                "application/rss+xml", "application/atom+xml" -> return GeoRssImporter()
                "application/vnd.google-earth.kmz",
                "application/zip",
                "application/x-zip",
                "application/x-zip-compressed" -> return ZipImporter()
                "text/csv", "application/csv", "text/comma-separated-values" ->
                    return TextImporter()
                "application/octet-stream", "text/xml", "application/xml" ->
                    return null
            }

            if (baseMime == "text/plain") {
                return TextImporter()
            }

            val primarySubtype =
                baseMime.substringAfterLast('/').substringAfterLast('.').substringBefore('+')
            when (primarySubtype) {
                "kmz", "zip", "zip-compressed", "x-zip-compressed" -> return ZipImporter()
                "rss", "atom" -> return GeoRssImporter()
            }

            return FileFormatFilter.values()
                .find { primarySubtype in it.validExtensions }
                ?.toAbstractImporter()
        }

        internal fun FileFormatFilter.toAbstractImporter(): AbstractImporter? =
            when (this) {
                FileFormatFilter.NONE -> null
                FileFormatFilter.CSV_LAT_LON, FileFormatFilter.CSV_LON_LAT -> TextImporter()
                FileFormatFilter.GEOJSON -> GeoJsonImporter()
                FileFormatFilter.GPX -> GpxImporter()
                FileFormatFilter.KML -> KmlImporter()
                FileFormatFilter.OV2 -> Ov2Importer()
                FileFormatFilter.RSS -> GeoRssImporter()
            }

        private fun openInputStream(resource: String): Source {
            val connection = makeURL(resource).openConnection()
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            if (connection is HttpURLConnection) {
                connection.instanceFollowRedirects = true
            }
            connection.addRequestProperty(
                "Accept", supportedMimeType.joinToString(postfix = ", */*;q=0.1")
            )
            connection.connect()
            val mimeType: String? = connection.getHeaderField("Content-Type")
            val inputStream: InputStream = connection.getInputStream().buffered()
            return Source(mimeType, inputStream)
        }

        private data class Source(val mimeType: String?, val inputStream: InputStream)

        private sealed class PlacemarkEvent {
            class NewPlacemark(val placemark: Placemark) : PlacemarkEvent()
            object End : PlacemarkEvent()
            class ParseError(val throwable: Throwable) : PlacemarkEvent()
        }
    }
}
