package io.github.fvasco.pinpoi

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.location.Location
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.DrawableCompat
import androidx.recyclerview.widget.RecyclerView
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.dao.PlacemarkDao
import io.github.fvasco.pinpoi.dao.use
import io.github.fvasco.pinpoi.databinding.ActivityPlacemarkListBinding
import io.github.fvasco.pinpoi.model.PlacemarkSearchResult
import io.github.fvasco.pinpoi.util.CollectionColorStore
import io.github.fvasco.pinpoi.util.CoordinateConverter
import io.github.fvasco.pinpoi.util.Coordinates
import io.github.fvasco.pinpoi.util.LocationUtil
import io.github.fvasco.pinpoi.util.MapTileSourceOption
import io.github.fvasco.pinpoi.util.PinMarkerDrawableHelper
import io.github.fvasco.pinpoi.util.PlacemarkEditorDialog
import io.github.fvasco.pinpoi.util.WindowInsetsHelper
import io.github.fvasco.pinpoi.util.doAsync
import io.github.fvasco.pinpoi.util.showLongToast
import io.github.fvasco.pinpoi.util.showProgressDialog
import io.github.fvasco.pinpoi.util.showToast
import io.github.fvasco.pinpoi.util.tryDismiss
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.infowindow.MarkerInfoWindow
import java.text.DecimalFormat
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Activity displaying POI search results in switchable List or Map view.
 * Supports unlimited-range global search, CN GCJ-02 auto-alignment on AutoNavi tiles,
 * custom per-collection pin colors, and long-press on map to add a new POI.
 */
class PlacemarkListActivity : BaseActivity() {

    private lateinit var binding: ActivityPlacemarkListBinding
    private var showMap: Boolean = false
    private var unlimitedRange: Boolean = false
    private var placemarkIdArray: LongArray? = null
    private var currentPlacemarks: List<PlacemarkSearchResult> = emptyList()
    private var collectionNameMap: Map<Long, String> = emptyMap()
    private var searchCompleted: Boolean = false
    private var mapInitialized: Boolean = false
    private var showedMapLongPressHint: Boolean = false
    private var currentTileOption: MapTileSourceOption = MapTileSourceOption.AMAP
    private var fragment: PlacemarkDetailFragment? = null
    private lateinit var searchCoordinate: Coordinates
    private var range: Int = 0
    private lateinit var listAdapter: SimpleItemRecyclerViewAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlacemarkListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val preferences = getPreferences(Context.MODE_PRIVATE)
        val latitude =
            intent.getFloatExtra(ARG_LATITUDE, preferences.getFloat(ARG_LATITUDE, Float.NaN))
        val longitude =
            intent.getFloatExtra(ARG_LONGITUDE, preferences.getFloat(ARG_LONGITUDE, Float.NaN))
        searchCoordinate = Coordinates(latitude, longitude)
        range = intent.getIntExtra(ARG_RANGE, preferences.getInt(ARG_RANGE, 0))
        unlimitedRange = intent.getBooleanExtra(
            ARG_UNLIMITED_RANGE,
            preferences.getBoolean(ARG_UNLIMITED_RANGE, false)
        )
        currentTileOption = MapTileSourceOption.getSaved(this)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.title_placemark_list)
        WindowInsetsHelper.applyTopSystemBarPadding(binding.appBar)
        WindowInsetsHelper.applyBottomSystemBarPadding(binding.placemarkFrameList.placemarkList)

        listAdapter = SimpleItemRecyclerViewAdapter()
        binding.placemarkFrameList.placemarkList.adapter = listAdapter

        showMap = savedInstanceState?.getBoolean(
            ARG_SHOW_MAP,
            intent.getBooleanExtra(ARG_SHOW_MAP, preferences.getBoolean(PREFERENCE_SHOW_MAP, false))
        ) ?: intent.getBooleanExtra(
            ARG_SHOW_MAP,
            preferences.getBoolean(PREFERENCE_SHOW_MAP, false)
        )
        preferences.edit { putBoolean(PREFERENCE_SHOW_MAP, showMap) }

        performInitialSearch()
    }

    override fun onResume() {
        super.onResume()
        if (mapInitialized) {
            binding.placemarkFrameList.map.onResume()
        }
        // Lightweight refresh of favourite/note/edits/deletions when returning from detail screen
        if (searchCompleted && currentPlacemarks.isNotEmpty()) {
            refreshVisibleItemsInBackground()
        }
    }

    override fun onPause() {
        super.onPause()
        if (mapInitialized) {
            binding.placemarkFrameList.map.onPause()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ARG_SHOW_MAP, showMap)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_placemark_list, menu)
        updateMenuVisibility(menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        updateMenuVisibility(menu)
        return super.onPrepareOptionsMenu(menu)
    }

    private fun updateMenuVisibility(menu: Menu) {
        val toggleItem = menu.findItem(R.id.action_toggle_view)
        if (showMap) {
            toggleItem?.setIcon(R.drawable.ic_list_white)
            toggleItem?.setTitle(R.string.action_toggle_list)
        } else {
            toggleItem?.setIcon(R.drawable.ic_map_white)
            toggleItem?.setTitle(R.string.action_toggle_map)
        }
        menu.findItem(R.id.action_map_source)?.isVisible = showMap
        tintMenuIcons(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }

            R.id.action_toggle_view -> {
                showMap = !showMap
                getPreferences(Context.MODE_PRIVATE).edit { putBoolean(PREFERENCE_SHOW_MAP, showMap) }
                renderCurrentMode()
                invalidateOptionsMenu()
                true
            }

            R.id.action_map_source -> {
                showMapSourceChooser()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showMapSourceChooser() {
        val options = MapTileSourceOption.values()
        val checkedIndex = options.indexOf(currentTileOption).coerceAtLeast(0)
        val labels = options.map { getString(it.labelRes) }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.action_map_source)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                dialog.tryDismiss()
                val chosen = options[which]
                currentTileOption = chosen
                MapTileSourceOption.save(this, chosen)
                if (mapInitialized) {
                    val map = binding.placemarkFrameList.map
                    map.setTileSource(chosen.createTileSource())
                    centerMapAppropriately(map)
                    populateMapMarkers(map, currentPlacemarks, collectionNameMap)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun performInitialSearch() {
        searchPoi { placemarks, namesMap ->
            currentPlacemarks = placemarks.toList()
            collectionNameMap = namesMap
            placemarkIdArray = currentPlacemarks.map { it.id }.toLongArray()
            searchCompleted = true
            updateSubtitle()
            renderCurrentMode()
        }
    }

    private fun updateSubtitle() {
        supportActionBar?.subtitle = if (unlimitedRange) {
            getString(R.string.search_result_count_unlimited, currentPlacemarks.size)
        } else {
            getString(
                R.string.search_result_count_subtitle,
                currentPlacemarks.size,
                (range / 1000).coerceAtLeast(1)
            )
        }
    }

    private fun renderCurrentMode() {
        val recycler = binding.placemarkFrameList.placemarkList
        val emptyView = binding.placemarkFrameList.emptyStateView
        val map = binding.placemarkFrameList.map

        if (showMap) {
            recycler.visibility = View.GONE
            emptyView.visibility = View.GONE
            map.visibility = View.VISIBLE
            configureMapIfNeeded(map)
            populateMapMarkers(map, currentPlacemarks, collectionNameMap)
            if (!showedMapLongPressHint) {
                showedMapLongPressHint = true
                showToast(R.string.map_long_press_hint, this)
            }
        } else {
            map.visibility = View.GONE
            if (currentPlacemarks.isEmpty() && searchCompleted) {
                recycler.visibility = View.GONE
                emptyView.visibility = View.VISIBLE
            } else {
                emptyView.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                listAdapter.setData(currentPlacemarks, collectionNameMap)
            }
        }
    }

    private fun toDisplayGeoPoint(coords: Coordinates): GeoPoint {
        return if (currentTileOption == MapTileSourceOption.AMAP) {
            val (gcjLat, gcjLon) = CoordinateConverter.wgs84ToGcj02(
                coords.latitude.toDouble(),
                coords.longitude.toDouble()
            )
            GeoPoint(gcjLat, gcjLon)
        } else {
            GeoPoint(coords.latitude.toDouble(), coords.longitude.toDouble())
        }
    }

    private fun fromDisplayGeoPointToWgs84(point: GeoPoint): Pair<Double, Double> {
        return if (currentTileOption == MapTileSourceOption.AMAP) {
            CoordinateConverter.gcj02ToWgs84(point.latitude, point.longitude)
        } else {
            point.latitude to point.longitude
        }
    }

    private fun hasValidSearchCoordinate(): Boolean =
        !searchCoordinate.latitude.isNaN() && !searchCoordinate.longitude.isNaN()

    private fun centerMapAppropriately(map: MapView) {
        val centerPoint = when {
            hasValidSearchCoordinate() -> toDisplayGeoPoint(searchCoordinate)
            currentPlacemarks.isNotEmpty() -> toDisplayGeoPoint(currentPlacemarks.first().coordinates)
            else -> GeoPoint(39.9042, 116.4074)
        }
        map.controller.setCenter(centerPoint)
        val zoom = if (unlimitedRange) {
            if (currentPlacemarks.size == 1) 12.0 else 5.5
        } else {
            val safeRange = range.coerceAtLeast(1000)
            (ln(40_000_000.0 / safeRange) / ln(2.0)).coerceIn(2.0, 18.0)
        }
        map.controller.setZoom(zoom)
    }

    private fun configureMapIfNeeded(map: MapView) {
        if (mapInitialized) return
        currentTileOption = MapTileSourceOption.getSaved(this)
        map.setTileSource(currentTileOption.createTileSource())
        centerMapAppropriately(map)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
        map.setMultiTouchControls(true)
        mapInitialized = true
        map.onResume()
    }

    private fun populateMapMarkers(
        map: MapView,
        placemarks: List<PlacemarkSearchResult>,
        namesMap: Map<Long, String>
    ) {
        map.overlays.clear()

        // Long-press on map to add a new POI (converting GCJ-02 back to WGS-84 on AutoNavi tiles)
        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean = false

            override fun longPressHelper(p: GeoPoint): Boolean {
                val (wgsLat, wgsLon) = fromDisplayGeoPointToWgs84(p)
                PlacemarkEditorDialog.showAddDialog(
                    context = this@PlacemarkListActivity,
                    fixedCollectionId = null,
                    initialLatitude = wgsLat,
                    initialLongitude = wgsLon
                ) {
                    performInitialSearch()
                }
                return true
            }
        })
        map.overlays.add(eventsOverlay)

        val sorted = placemarks.sortedWith(
            compareBy(PlacemarkSearchResult::flagged).thenBy { !it.note.isNullOrEmpty() }
        )
        for (placemark in sorted) {
            val collectionName = namesMap[placemark.collectionId] ?: ""
            val marker = Marker(map)
            marker.id = placemark.id.toString()
            marker.title = placemark.name
            marker.snippet = collectionName
            marker.subDescription = placemark.note
            marker.position = toDisplayGeoPoint(placemark.coordinates)
            marker.relatedObject = placemark
            val pinColor = CollectionColorStore.resolveColor(this, placemark.collectionId, collectionName)
            marker.icon = PinMarkerDrawableHelper.createPinDrawable(
                context = this,
                fillColor = pinColor,
                isFavourite = placemark.flagged,
                hasNote = !placemark.note.isNullOrBlank()
            )
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            marker.infoWindow = PoiMarker(map)
            map.overlays.add(marker)
        }

        if (hasValidSearchCoordinate()) {
            map.overlays.add(Marker(map).apply {
                position = toDisplayGeoPoint(searchCoordinate)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> true }
                icon = ContextCompat.getDrawable(this@PlacemarkListActivity, R.drawable.ic_map_center_dot)
            })
        }

        map.invalidate()
        map.requestLayout()
    }

    private fun refreshVisibleItemsInBackground() {
        val snapshot = currentPlacemarks
        doAsync {
            val updated: List<PlacemarkSearchResult> = PlacemarkDao(applicationContext).use { dao ->
                snapshot.mapNotNull { item ->
                    val fresh = dao.getPlacemark(item.id) ?: return@mapNotNull null
                    val ann = dao.loadPlacemarkAnnotation(fresh)
                    PlacemarkSearchResult(
                        id = fresh.id,
                        coordinates = fresh.coordinates,
                        name = fresh.name,
                        note = ann.note.takeIf { it.isNotBlank() },
                        flagged = ann.flagged,
                        collectionId = fresh.collectionId
                    )
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                currentPlacemarks = updated
                placemarkIdArray = updated.map { it.id }.toLongArray()
                updateSubtitle()
                renderCurrentMode()
            }
        }
    }

    private fun searchPoi(
        placemarksConsumer: (Collection<PlacemarkSearchResult>, Map<Long, String>) -> Unit
    ) {
        val preferences = getPreferences(Context.MODE_PRIVATE)
        val nameFilter: String = intent.getStringExtra(ARG_NAME_FILTER)
            ?: preferences.getString(ARG_NAME_FILTER, null)
            ?: ""
        val favourite =
            intent.getBooleanExtra(ARG_FAVOURITE, preferences.getBoolean(ARG_FAVOURITE, false))

        val collectionIds = intent.getLongArrayExtra(ARG_COLLECTION_IDS)?.toSet()
            ?: preferences.getStringSet(ARG_COLLECTION_IDS, emptySet())?.mapNotNull(String::toLongOrNull)?.toSet()
            ?: emptySet()

        preferences.edit {
            putFloat(ARG_LATITUDE, searchCoordinate.latitude)
            putFloat(ARG_LONGITUDE, searchCoordinate.longitude)
            putInt(ARG_RANGE, range)
            putBoolean(ARG_UNLIMITED_RANGE, unlimitedRange)
            putBoolean(ARG_FAVOURITE, favourite)
            putString(ARG_NAME_FILTER, nameFilter)
            putStringSet(ARG_COLLECTION_IDS, collectionIds.map(Long::toString).toSet())
        }

        if (collectionIds.isEmpty()) {
            placemarksConsumer(emptyList(), emptyMap())
            return
        }
        if (!unlimitedRange && (range <= 0 || !hasValidSearchCoordinate())) {
            placemarksConsumer(emptyList(), emptyMap())
            return
        }

        showProgressDialog(getString(R.string.title_placemark_list), this) {
            try {
                val placemarks: Collection<PlacemarkSearchResult> =
                    PlacemarkDao(applicationContext).use { placemarkDao ->
                        if (unlimitedRange) {
                            placemarkDao.findAllPlacemarksGlobal(
                                referenceCoordinates = searchCoordinate.takeIf { hasValidSearchCoordinate() },
                                collectionIds = collectionIds,
                                nameFilter = nameFilter,
                                onlyFavourite = favourite
                            )
                        } else {
                            placemarkDao.findAllPlacemarkNear(
                                searchCoordinate,
                                range.toDouble(),
                                collectionIds,
                                nameFilter,
                                favourite
                            )
                        }
                    }
                val namesMap: Map<Long, String> = PlacemarkCollectionDao(applicationContext).use { dao ->
                    runCatching { dao.findAllPlacemarkCollection().associate { it.id to it.name } }
                        .getOrDefault(emptyMap())
                }
                Log.d(
                    PlacemarkListActivity::class.java.simpleName,
                    "searchPoi unlimited=$unlimitedRange size=${placemarks.size}"
                )
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showToast(
                        getString(R.string.n_placemarks_found, placemarks.size),
                        this
                    )
                    placemarksConsumer(placemarks, namesMap)
                }
            } catch (e: Exception) {
                Log.e(PlacemarkListActivity::class.java.simpleName, "searchPoi progress", e)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    showLongToast(
                        getString(R.string.error_search, e.message ?: e.javaClass.simpleName),
                        this
                    )
                    placemarksConsumer(emptyList(), emptyMap())
                }
            }
        }
    }

    fun openPlacemark(placemarkId: Long) {
        val intent = Intent(this, PlacemarkDetailActivity::class.java)
        intent.putExtra(PlacemarkDetailFragment.ARG_PLACEMARK_ID, placemarkId)
        intent.putExtra(PlacemarkDetailActivity.ARG_PLACEMARK_LIST_ID, placemarkIdArray)
        startActivity(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fragment?.resetStarFabIcon(binding.fabStar)
    }

    fun onStarClick(@Suppress("UNUSED_PARAMETER") view: View) {
        fragment?.onStarClick(binding.fabStar)
    }

    fun onMapClick(view: View) {
        fragment?.onMapClick(view)
    }

    inner class SimpleItemRecyclerViewAdapter :
        RecyclerView.Adapter<SimpleItemRecyclerViewAdapter.ViewHolder>() {

        private val decimalFormat = DecimalFormat("0.0")
        private val floatArray = FloatArray(2)
        private var placemarks: List<PlacemarkSearchResult> = emptyList()
        private var namesMap: Map<Long, String> = emptyMap()

        fun setData(placemarks: List<PlacemarkSearchResult>, namesMap: Map<Long, String>) {
            this.placemarks = placemarks
            this.namesMap = namesMap
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_placemark, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val placemark = placemarks[position]
            holder.placemark = placemark

            val collectionName = namesMap[placemark.collectionId] ?: ""
            val pinColor = CollectionColorStore.resolveColor(
                this@PlacemarkListActivity,
                placemark.collectionId,
                collectionName
            )
            holder.colorDot.background?.mutate()?.let { bg ->
                DrawableCompat.setTint(bg, pinColor)
                holder.colorDot.background = bg
            }

            val prefix = buildString {
                append(position + 1).append(". ")
                if (placemark.flagged) append("★ ")
                append(placemark.name)
            }
            holder.titleView.text = prefix
            holder.titleView.typeface = if (placemark.flagged) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

            if (hasValidSearchCoordinate()) {
                Location.distanceBetween(
                    searchCoordinate.latitude.toDouble(),
                    searchCoordinate.longitude.toDouble(),
                    placemark.coordinates.latitude.toDouble(),
                    placemark.coordinates.longitude.toDouble(),
                    floatArray
                )
                val distance = floatArray[0]
                var arrowIndex = (floatArray[1] + 45f / 2f).roundToInt()
                if (arrowIndex < 0) arrowIndex += 360
                arrowIndex /= 45
                if (arrowIndex !in ARROWS.indices) arrowIndex = 0
                val directionChar = if (distance <= 1f) CENTER else ARROWS[arrowIndex]

                val distanceText = if (distance < 1000f) {
                    getString(R.string.label_distance_m, distance.toInt())
                } else {
                    val kmText = if (distance < 10000f) {
                        decimalFormat.format((distance / 1000f).toDouble())
                    } else {
                        (distance.toInt() / 1000).toString()
                    }
                    getString(R.string.label_distance_km, kmText)
                }
                holder.distanceView.visibility = View.VISIBLE
                holder.distanceView.text = "$distanceText $directionChar"
            } else {
                holder.distanceView.visibility = View.GONE
            }

            val subtitleParts = mutableListOf<String>()
            namesMap[placemark.collectionId]?.takeIf { it.isNotBlank() }?.let { subtitleParts.add(it) }
            placemark.note?.takeIf { it.isNotBlank() }?.let { subtitleParts.add(it) }
            if (subtitleParts.isEmpty()) {
                holder.subtitleView.visibility = View.GONE
            } else {
                holder.subtitleView.visibility = View.VISIBLE
                holder.subtitleView.text = subtitleParts.joinToString(" · ")
            }

            holder.itemView.setOnClickListener {
                holder.placemark?.let { openPlacemark(it.id) }
            }
            holder.itemView.setOnLongClickListener {
                holder.placemark?.let {
                    LocationUtil(this@PlacemarkListActivity).showNavigationChooser(this@PlacemarkListActivity, it)
                }
                true
            }
        }

        override fun getItemCount() = placemarks.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val colorDot: View = view.findViewById(R.id.placemarkColorDot)
            val titleView: TextView = view.findViewById(R.id.placemarkTitle)
            val distanceView: TextView = view.findViewById(R.id.placemarkDistance)
            val subtitleView: TextView = view.findViewById(R.id.placemarkSubtitle)
            var placemark: PlacemarkSearchResult? = null
        }
    }

    private inner class PoiMarker(mapView: MapView) :
        MarkerInfoWindow(R.layout.map_placemark_bublle, mapView) {

        init {
            val btn = mView.findViewById<Button>(R.id.bubble_moreinfo)
            btn.background = ContextCompat.getDrawable(this@PlacemarkListActivity, R.drawable.information)
            btn.visibility = View.VISIBLE
            btn.setOnClickListener {
                val psr = markerReference.relatedObject as? PlacemarkSearchResult
                if (psr != null) {
                    openPlacemark(psr.id)
                }
            }
        }
    }

    companion object {
        const val ARG_LATITUDE = "latitude"
        const val ARG_LONGITUDE = "longitude"
        const val ARG_RANGE = "range"
        const val ARG_UNLIMITED_RANGE = "unlimitedRange"
        const val ARG_FAVOURITE = "favourite"
        const val ARG_COLLECTION_IDS = "collectionIds"
        const val ARG_NAME_FILTER = "nameFilter"
        const val ARG_SHOW_MAP = "showMap"
        private const val PREFERENCE_SHOW_MAP = "showMap"

        private val ARROWS = charArrayOf(
            '\u2191', // N
            '\u2197', // NE
            '\u2192', // E
            '\u2198', // SE
            '\u2193', // S
            '\u2199', // SW
            '\u2190', // W
            '\u2196'  // NW
        )

        private const val CENTER = '\u2690'
    }
}
