package io.github.fvasco.pinpoi.util

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import android.util.Log
import io.github.fvasco.pinpoi.PlacemarkDetailActivity
import io.github.fvasco.pinpoi.R
import io.github.fvasco.pinpoi.model.PlacemarkBase
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.math.min

/**
 * Location related utility, including CN coordinate-corrected navigation launchers.
 *
 * @author Francesco Vasco
 */
class LocationUtil(private val context: Context) {

    private val addressCache =
        LinkedHashMap<Coordinates, String>(ADDRESS_CACHE_SIZE * 2, .75f, true)
    private val addressCacheFile by lazy { File(context.cacheDir, "addressCache") }

    val geocoder: Geocoder?
        get() =
            if (Geocoder.isPresent())
                Geocoder(context, PrimaryLanguageHelper.resolveSystemPrimaryLocale())
            else null

    fun getAddressStringAsync(
        coordinates: Coordinates,
        addressConsumer: ((String?) -> Unit)
    ) = doAsync {
        var addressString: String? = synchronized(addressCache) {
            if (addressCache.isEmpty()) restoreAddressCache()
            addressCache[coordinates]
        }
        if (addressString == null) {
            @Suppress("DEPRECATION")
            val addresses = try {
                geocoder?.getFromLocation(
                    coordinates.latitude.toDouble(),
                    coordinates.longitude.toDouble(),
                    1
                ).orEmpty()
            } catch (_: Exception) {
                listOf<Address>()
            }

            if (addresses.isNotEmpty()) {
                addressString = toString(addresses.first())
                synchronized(addressCache) {
                    addressCache[coordinates] = addressString
                    saveAddressCache()
                }
            }
        }

        if (Thread.interrupted()) throw InterruptedException()
        runOnUiThread { addressConsumer(addressString) }
    }

    /**
     * Show a navigation target chooser supporting AutoNavi (GCJ-02), Baidu (BD-09),
     * Tencent (GCJ-02), and generic WGS-84 / GCJ-02 geo intents.
     */
    fun showNavigationChooser(activityContext: Context, placemark: PlacemarkBase) {
        val options = arrayOf(
            activityContext.getString(R.string.nav_amap),
            activityContext.getString(R.string.nav_baidu),
            activityContext.getString(R.string.nav_tencent),
            activityContext.getString(R.string.nav_generic_wgs84),
            activityContext.getString(R.string.nav_generic_gcj02)
        )
        AlertDialog.Builder(activityContext)
            .setTitle(R.string.nav_chooser_title)
            .setItems(options) { dialog, which ->
                dialog.tryDismiss()
                when (which) {
                    0 -> openInAmap(activityContext, placemark)
                    1 -> openInBaiduMap(activityContext, placemark)
                    2 -> openInTencentMap(activityContext, placemark)
                    3 -> openGeoUri(activityContext, placemark, convertToGcj02 = false, forceAppChooser = true)
                    4 -> openGeoUri(activityContext, placemark, convertToGcj02 = true, forceAppChooser = true)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openInAmap(ctx: Context, placemark: PlacemarkBase) {
        val (gcjLat, gcjLon) = CoordinateConverter.wgs84ToGcj02(
            placemark.coordinates.latitude.toDouble(),
            placemark.coordinates.longitude.toDouble()
        )
        val encodedName = Uri.encode(placemark.name.ifBlank { "POI" })
        val uri = Uri.parse(
            "androidamap://viewMap?sourceApplication=PinPoi&poiname=$encodedName" +
                "&lat=${formatCoord(gcjLat)}&lon=${formatCoord(gcjLon)}&dev=0"
        )
        launchMapUri(ctx, uri, ctx.getString(R.string.nav_app_amap_name))
    }

    private fun openInBaiduMap(ctx: Context, placemark: PlacemarkBase) {
        val (bdLat, bdLon) = CoordinateConverter.wgs84ToBd09(
            placemark.coordinates.latitude.toDouble(),
            placemark.coordinates.longitude.toDouble()
        )
        val encodedName = Uri.encode(placemark.name.ifBlank { "POI" })
        val uri = Uri.parse(
            "baidumap://map/marker?location=${formatCoord(bdLat)},${formatCoord(bdLon)}" +
                "&title=$encodedName&coord_type=bd09ll&src=PinPoi"
        )
        launchMapUri(ctx, uri, ctx.getString(R.string.nav_app_baidu_name))
    }

    private fun openInTencentMap(ctx: Context, placemark: PlacemarkBase) {
        val (gcjLat, gcjLon) = CoordinateConverter.wgs84ToGcj02(
            placemark.coordinates.latitude.toDouble(),
            placemark.coordinates.longitude.toDouble()
        )
        val encodedName = Uri.encode(placemark.name.ifBlank { "POI" })
        val uri = Uri.parse(
            "qqmap://map/marker?marker=coord:${formatCoord(gcjLat)},${formatCoord(gcjLon)};title:$encodedName&referer=PinPoi"
        )
        launchMapUri(ctx, uri, ctx.getString(R.string.nav_app_tencent_name))
    }

    private fun launchMapUri(ctx: Context, uri: Uri, appDisplayName: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            if (ctx !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(LocationUtil::class.java.simpleName, "App not installed: $appDisplayName", e)
            runOnUiThread {
                showLongToast(ctx.getString(R.string.nav_app_not_installed, appDisplayName), ctx)
            }
        } catch (e: Exception) {
            Log.e(LocationUtil::class.java.simpleName, "Error launching $appDisplayName", e)
            ctx.showToast(e)
        }
    }

    private fun openGeoUri(
        ctx: Context,
        placemark: PlacemarkBase,
        convertToGcj02: Boolean,
        forceAppChooser: Boolean
    ) {
        try {
            val (lat, lon) = if (convertToGcj02) {
                CoordinateConverter.wgs84ToGcj02(
                    placemark.coordinates.latitude.toDouble(),
                    placemark.coordinates.longitude.toDouble()
                )
            } else {
                placemark.coordinates.latitude.toDouble() to placemark.coordinates.longitude.toDouble()
            }
            val coords = "${formatCoord(lat)},${formatCoord(lon)}"
            val query = if (placemark.name.isNotBlank()) {
                "$coords(${Uri.encode(placemark.name)})"
            } else {
                coords
            }
            var intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$coords?q=$query"))
            if (forceAppChooser) {
                intent = Intent.createChooser(intent, placemark.name)
            }
            if (ctx !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(PlacemarkDetailActivity::class.java.simpleName, "No external map app", e)
            runOnUiThread { showLongToast(R.string.error_open_map, ctx) }
        } catch (e: Exception) {
            Log.e(PlacemarkDetailActivity::class.java.simpleName, "Error on map click", e)
            ctx.showToast(e)
        }
    }

    /**
     * Open external map app (kept compatible with original signature).
     */
    fun openExternalMap(placemark: PlacemarkBase, forceAppChooser: Boolean) {
        openGeoUri(context, placemark, convertToGcj02 = false, forceAppChooser = forceAppChooser)
    }

    private fun formatCoord(v: Double): String = String.format(Locale.US, "%.6f", v)

    private fun restoreAddressCache() {
        assertDebug(Thread.holdsLock(addressCache))
        if (addressCacheFile.canRead()) {
            try {
                DataInputStream(BufferedInputStream(FileInputStream(addressCacheFile))).use { inputStream ->
                    repeat(inputStream.readShort().toInt()) {
                        val latitude = inputStream.readFloat()
                        val longitude = inputStream.readFloat()
                        val address = inputStream.readUTF()
                        addressCache[Coordinates(latitude, longitude)] = address
                    }
                }
            } catch (e: IOException) {
                Log.w(LocationUtil::class.java.simpleName, e)
                addressCacheFile.delete()
            }
        }
    }

    private fun saveAddressCache() {
        assertDebug(Thread.holdsLock(addressCache))
        try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(addressCacheFile))).use { outputStream ->
                outputStream.writeShort(min(ADDRESS_CACHE_SIZE, addressCache.size))
                val iterator = addressCache.entries.iterator()
                repeat(addressCache.size - ADDRESS_CACHE_SIZE) {
                    iterator.next()
                }
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    val coordinates = entry.key
                    outputStream.writeFloat(coordinates.latitude)
                    outputStream.writeFloat(coordinates.longitude)
                    outputStream.writeUTF(entry.value)
                }
            }
        } catch (e: IOException) {
            Log.w(LocationUtil::class.java.simpleName, e)
            addressCacheFile.delete()
        }
    }

    companion object {
        private const val ADDRESS_CACHE_SIZE = 512

        fun newLocation(latitude: Double, longitude: Double): Location {
            val location = Location(LocationUtil::class.java.simpleName)
            location.latitude = latitude
            location.longitude = longitude
            location.accuracy = 0f
            location.time = System.currentTimeMillis()
            return location
        }

        fun toString(address: Address): String {
            val separator = ", "
            return when {
                address.maxAddressLineIndex == 0 -> address.getAddressLine(0)
                address.maxAddressLineIndex > 0 -> {
                    val stringBuilder = StringBuilder(address.getAddressLine(0))
                    for (i in 1..address.maxAddressLineIndex) {
                        stringBuilder.append(separator).append(address.getAddressLine(i))
                    }
                    stringBuilder.toString()
                }

                else -> try {
                    val stringBuilder = StringBuilder()
                    append(address.featureName, separator, stringBuilder)
                    append(address.locality, separator, stringBuilder)
                    append(address.adminArea, separator, stringBuilder)
                    append(address.countryCode, separator, stringBuilder)
                    if (stringBuilder.isEmpty())
                        Coordinates(
                            address.latitude.toFloat(),
                            address.longitude.toFloat()
                        ).toString()
                    else
                        stringBuilder.toString()
                } catch (e: Exception) {
                    Log.w(LocationUtil::class.java.simpleName, "Failed to format address", e)
                    address.toString()
                }
            }
        }
    }
}
