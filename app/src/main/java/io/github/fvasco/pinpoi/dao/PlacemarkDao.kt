package io.github.fvasco.pinpoi.dao

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.model.PlacemarkAnnotation
import io.github.fvasco.pinpoi.model.PlacemarkBase
import io.github.fvasco.pinpoi.model.PlacemarkSearchResult
import io.github.fvasco.pinpoi.util.Coordinates
import io.github.fvasco.pinpoi.util.PlacemarkDistanceComparator
import io.github.fvasco.pinpoi.util.distanceTo
import java.util.SortedSet
import java.util.TreeSet
import kotlin.math.roundToInt

/**
 * Dao for [io.github.fvasco.pinpoi.model.Placemark]
 *
 * @author Francesco Vasco
 */
class PlacemarkDao(context: Context) : AbstractDao(context) {

    override fun createSqLiteOpenHelper(context: Context): SQLiteOpenHelper {
        return PlacemarkDatabase(context)
    }

    fun isEmpty(): Boolean =
        database!!.query("PLACEMARK", arrayOf("_ID"), null, null, null, null, null, "1")
            .use { cursor -> cursor.isAfterLast }

    fun countByCollectionId(collectionId: Long): Int {
        database!!.rawQuery(
            "SELECT COUNT(*) FROM PLACEMARK WHERE collection_id=?",
            arrayOf(collectionId.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun countFavourites(): Int {
        database!!.rawQuery(
            "SELECT COUNT(*) FROM PLACEMARK p " +
                "INNER JOIN PLACEMARK_ANNOTATION pa USING(latitude,longitude) " +
                "WHERE pa.flag=1",
            null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun findAllFavourites(): List<Placemark> {
        database!!.rawQuery(
            "SELECT p._ID,p.latitude,p.longitude,p.name,p.description,p.collection_id FROM PLACEMARK p " +
                "INNER JOIN PLACEMARK_ANNOTATION pa USING(latitude,longitude) " +
                "WHERE pa.flag=1 ORDER BY p.name",
            null
        ).use { cursor ->
            val res = ArrayList<Placemark>()
            cursor.moveToFirst()
            while (!cursor.isAfterLast) {
                res.add(cursorToPlacemark(cursor))
                cursor.moveToNext()
            }
            return res
        }
    }

    fun findAllPlacemarkByCollectionId(collectionId: Long): List<Placemark> {
        database!!.query(
            "PLACEMARK", null,
            "collection_id=$collectionId", null, null, null, "_ID"
        ).use { cursor ->
            val res = ArrayList<Placemark>()
            cursor.moveToFirst()
            while (!cursor.isAfterLast) {
                res.add(cursorToPlacemark(cursor))
                cursor.moveToNext()
            }
            return res
        }
    }

    /**
     * Search [Placemark] near location within [range] meters.
     * Matches both placemark name and personal note when [nameFilter] is provided.
     */
    fun findAllPlacemarkNear(
        coordinates: Coordinates,
        range: Double,
        collectionIds: Collection<Long>,
        nameFilter: String? = null,
        onlyFavourite: Boolean = false
    ): SortedSet<PlacemarkSearchResult> {
        require(collectionIds.isNotEmpty()) { "collection empty" }
        require(range > 0) { "range not valid $range" }

        val sql = StringBuilder(
            "SELECT p._ID,p.latitude,p.longitude,p.name,pa.flag,pa.note,collection_id FROM PLACEMARK p" +
                " LEFT OUTER JOIN PLACEMARK_ANNOTATION pa USING(latitude,longitude)" +
                " WHERE p.collection_id in ("
        )
        val whereArgs = ArrayList<String>()
        val iterator = collectionIds.iterator()
        sql.append(iterator.next().toString())
        while (iterator.hasNext()) {
            sql.append(',').append(iterator.next().toString())
        }
        sql.append(") AND ")
        createWhereFilter(coordinates, range, "p", sql)

        if (onlyFavourite) {
            sql.append(" AND pa.flag=1")
        }

        if (!nameFilter.isNullOrBlank()) {
            val upper = nameFilter.trim().uppercase()
            sql.append(" AND (instr(upper(p.name),?)>0 OR instr(upper(ifnull(pa.note,'')),?)>0)")
            whereArgs.add(upper)
            whereArgs.add(upper)
        }

        val locationComparator = PlacemarkDistanceComparator(coordinates)
        val res = TreeSet(locationComparator)
        database!!.rawQuery(sql.toString(), whereArgs.toTypedArray()).use { cursor ->
            cursor.moveToFirst()
            var maxDistance = range
            while (!cursor.isAfterLast) {
                val p = cursorToPlacemarkSearchResult(cursor)
                if (coordinates.distanceTo(p.coordinates) <= maxDistance) {
                    res.add(p)
                    if (res.size > MAX_NEAR_RESULT) {
                        val placemarkToDiscard = res.last()
                        res.remove(placemarkToDiscard)
                        maxDistance = coordinates.distanceTo(res.last().coordinates).toDouble()
                    }
                }
                cursor.moveToNext()
            }
        }
        return res
    }

    /**
     * Global search across all distances (ignoring radius cap), ordered by distance when
     * [referenceCoordinates] is valid or alphabetically otherwise.
     */
    fun findAllPlacemarksGlobal(
        referenceCoordinates: Coordinates?,
        collectionIds: Collection<Long>,
        nameFilter: String? = null,
        onlyFavourite: Boolean = false
    ): List<PlacemarkSearchResult> {
        if (collectionIds.isEmpty()) return emptyList()

        val sql = StringBuilder(
            "SELECT p._ID,p.latitude,p.longitude,p.name,pa.flag,pa.note,p.collection_id FROM PLACEMARK p" +
                " LEFT OUTER JOIN PLACEMARK_ANNOTATION pa USING(latitude,longitude)" +
                " WHERE p.collection_id in ("
        )
        val whereArgs = ArrayList<String>()
        val iterator = collectionIds.iterator()
        sql.append(iterator.next().toString())
        while (iterator.hasNext()) {
            sql.append(',').append(iterator.next().toString())
        }
        sql.append(')')

        if (onlyFavourite) {
            sql.append(" AND pa.flag=1")
        }

        if (!nameFilter.isNullOrBlank()) {
            val upper = nameFilter.trim().uppercase()
            sql.append(" AND (instr(upper(p.name),?)>0 OR instr(upper(ifnull(pa.note,'')),?)>0)")
            whereArgs.add(upper)
            whereArgs.add(upper)
        }

        val hasValidRef = referenceCoordinates != null &&
            !referenceCoordinates.latitude.isNaN() &&
            !referenceCoordinates.longitude.isNaN()

        if (!hasValidRef) {
            sql.append(" ORDER BY p.name LIMIT ").append(MAX_GLOBAL_RESULT)
        }

        val results = ArrayList<PlacemarkSearchResult>()
        database!!.rawQuery(sql.toString(), whereArgs.toTypedArray()).use { cursor ->
            cursor.moveToFirst()
            while (!cursor.isAfterLast) {
                results.add(cursorToPlacemarkSearchResult(cursor))
                cursor.moveToNext()
            }
        }

        return if (hasValidRef) {
            results.sortedWith(PlacemarkDistanceComparator(referenceCoordinates!!))
                .take(MAX_GLOBAL_RESULT)
        } else {
            results
        }
    }

    fun getPlacemark(id: Long): Placemark? {
        if (id <= 0) return null
        database!!.query(
            "PLACEMARK", null,
            "_ID=$id", null, null, null, null
        ).use { cursor ->
            cursor.moveToFirst()
            return if (cursor.isAfterLast) null else cursorToPlacemark(cursor)
        }
    }

    fun loadPlacemarkAnnotation(placemark: PlacemarkBase): PlacemarkAnnotation {
        val latitude = placemark.coordinates.latitude
        val longitude = placemark.coordinates.longitude
        database!!.query(
            "PLACEMARK_ANNOTATION",
            null,
            "latitude=" + coordinateToInt(latitude) + " AND longitude=" + coordinateToInt(longitude),
            null,
            null,
            null,
            null
        ).use { cursor ->
            cursor.moveToFirst()
            return if (cursor.isAfterLast) {
                PlacemarkAnnotation(coordinates = Coordinates(latitude, longitude))
            } else {
                cursorToPlacemarkAnnotation(cursor)
            }
        }
    }

    fun update(placemarkAnnotation: PlacemarkAnnotation) {
        val whereClause =
            "latitude=${coordinateToInt(placemarkAnnotation.coordinates.latitude)} AND longitude=${
                coordinateToInt(placemarkAnnotation.coordinates.longitude)
            }"
        if (placemarkAnnotation.note.isBlank() && !placemarkAnnotation.flagged) {
            database!!.delete(
                "PLACEMARK_ANNOTATION",
                whereClause,
                null
            )
        } else {
            val contentValues = placemarkAnnotationToContentValues(placemarkAnnotation)
            val count = database!!.update("PLACEMARK_ANNOTATION", contentValues, whereClause, null)
            if (count == 0) {
                database!!.insertOrThrow("PLACEMARK_ANNOTATION", null, contentValues)
            }
        }
    }

    fun insert(p: Placemark, conflictAlgorithm: Int = SQLiteDatabase.CONFLICT_FAIL): Boolean {
        val id = database!!.insertWithOnConflict(
            "PLACEMARK", null,
            placemarkToContentValues(p), conflictAlgorithm
        )
        return id > 0
    }

    fun insertAndReturnId(
        p: Placemark,
        conflictAlgorithm: Int = SQLiteDatabase.CONFLICT_IGNORE
    ): Long {
        return database!!.insertWithOnConflict(
            "PLACEMARK", null,
            placemarkToContentValues(p), conflictAlgorithm
        )
    }

    /**
     * Update an existing placemark's name, description, and coordinates.
     * Preserves any existing favourite/note annotation if the coordinates change.
     */
    fun updatePlacemark(p: Placemark): Int {
        val existing = getPlacemark(p.id) ?: return 0
        val oldLatInt = coordinateToInt(existing.coordinates.latitude)
        val oldLonInt = coordinateToInt(existing.coordinates.longitude)
        val newLatInt = coordinateToInt(p.coordinates.latitude)
        val newLonInt = coordinateToInt(p.coordinates.longitude)
        val oldAnnotation = if (oldLatInt != newLatInt || oldLonInt != newLonInt) {
            loadPlacemarkAnnotation(existing)
        } else {
            null
        }

        val updated = database!!.updateWithOnConflict(
            "PLACEMARK",
            placemarkToContentValues(p),
            "_ID=?",
            arrayOf(p.id.toString()),
            SQLiteDatabase.CONFLICT_IGNORE
        )
        if (updated > 0 && oldAnnotation != null && (oldAnnotation.flagged || oldAnnotation.note.isNotBlank())) {
            val migrated = PlacemarkAnnotation(
                coordinates = p.coordinates,
                note = oldAnnotation.note,
                flagged = oldAnnotation.flagged
            )
            update(migrated)
        }
        return updated
    }

    fun deletePlacemarkById(id: Long): Int {
        return database!!.delete("PLACEMARK", "_ID=?", arrayOf(id.toString()))
    }

    fun deleteByCollectionId(collectionId: Long) {
        database!!.delete("PLACEMARK", "collection_id=$collectionId", null)
    }

    private fun placemarkToContentValues(p: Placemark): ContentValues {
        val c = p.coordinates
        val cv = ContentValues()
        cv.put("latitude", coordinateToInt(c.latitude))
        cv.put("longitude", coordinateToInt(c.longitude))
        cv.put("name", p.name.trim())
        cv.put("description", p.description.trim())
        cv.put("collection_id", p.collectionId)
        return cv
    }

    private fun placemarkAnnotationToContentValues(pa: PlacemarkAnnotation): ContentValues {
        val ca = pa.coordinates
        val cv = ContentValues()
        cv.put("latitude", coordinateToInt(ca.latitude))
        cv.put("longitude", coordinateToInt(ca.longitude))
        cv.put("note", pa.note.trim())
        cv.put("flag", if (pa.flagged) 1 else 0)
        return cv
    }

    private fun cursorToPlacemark(cursor: Cursor) =
        Placemark(
            id = cursor.getLong(0),
            coordinates = Coordinates(
                coordinateToFloat(cursor.getInt(1)),
                coordinateToFloat(cursor.getInt(2))
            ),
            name = cursor.getString(3),
            description = cursor.getString(4),
            collectionId = cursor.getLong(5)
        )

    private fun cursorToPlacemarkSearchResult(cursor: Cursor) =
        PlacemarkSearchResult(
            id = cursor.getLong(0),
            coordinates = Coordinates(
                coordinateToFloat(cursor.getInt(1)),
                coordinateToFloat(cursor.getInt(2))
            ),
            name = cursor.getString(3),
            note = cursor.getString(5)?.takeIf(String::isNotBlank),
            flagged = cursor.getInt(4) != 0,
            collectionId = cursor.getLong(6)
        )

    private fun cursorToPlacemarkAnnotation(cursor: Cursor) =
        PlacemarkAnnotation(
            coordinates = Coordinates(
                coordinateToFloat(cursor.getInt(1)),
                coordinateToFloat(cursor.getInt(2))
            ),
            note = cursor.getString(3),
            flagged = cursor.getInt(4) != 0
        )

    companion object {

        private const val MAX_NEAR_RESULT = 300
        private const val MAX_GLOBAL_RESULT = 500
        private const val COORDINATE_MULTIPLIER = 1048576f

        private fun coordinateToFloat(i: Int): Float {
            return i / COORDINATE_MULTIPLIER
        }

        private fun coordinateToInt(f: Float): Int = coordinateToInt(f.toDouble())

        private fun coordinateToInt(f: Double): Int {
            return (f * COORDINATE_MULTIPLIER).roundToInt()
        }

        private fun createWhereFilter(
            coordinates: Coordinates,
            range: Double,
            table: String,
            stringBuilder: StringBuilder
        ) {
            val shiftY =
                coordinates.copy(latitude = coordinates.latitude + if (coordinates.latitude > 0) -1 else 1)
            val scaleY = coordinates.distanceTo(shiftY)
            val shiftX =
                coordinates.copy(longitude = coordinates.longitude + if (coordinates.longitude > 0) -1 else 1)
            val scaleX = coordinates.distanceTo(shiftX)

            stringBuilder.append(table).append(".latitude between ")
                .append(coordinateToInt(coordinates.latitude - range / scaleY).toString())
                .append(" AND ")
                .append(coordinateToInt(coordinates.latitude + range / scaleY).toString())

            val longitudeMin = coordinates.longitude - range / scaleX
            val longitudeMax = coordinates.longitude + range / scaleX
            stringBuilder.append(" AND (").append(table).append(".longitude between ")
                .append(coordinateToInt(longitudeMin).toString()).append(" AND ")
                .append(coordinateToInt(longitudeMax).toString())
            if (longitudeMin < -180.0) {
                stringBuilder.append(" OR ").append(table).append(".longitude >=")
                    .append(coordinateToInt(longitudeMin + 360.0).toString())
            } else if (longitudeMax > 180.0) {
                stringBuilder.append(" OR ").append(table).append(".longitude <=")
                    .append(coordinateToInt(longitudeMax - 360.0).toString())
            }
            stringBuilder.append(')')
        }
    }
}
