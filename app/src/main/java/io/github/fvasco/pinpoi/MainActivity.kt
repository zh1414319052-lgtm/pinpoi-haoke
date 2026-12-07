package io.github.fvasco.pinpoi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Address
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.widget.ImageViewCompat
import com.google.openlocationcode.OpenLocationCode
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.dao.PlacemarkDao
import io.github.fvasco.pinpoi.dao.use
import io.github.fvasco.pinpoi.databinding.ActivityMainBinding
import io.github.fvasco.pinpoi.model.PlacemarkCollection
import io.github.fvasco.pinpoi.model.PlacemarkSearchResult
import io.github.fvasco.pinpoi.updates.HaokeUpdateController
import io.github.fvasco.pinpoi.util.BackupManager
import io.github.fvasco.pinpoi.util.CollectionColorStore
import io.github.fvasco.pinpoi.util.CoordinateConverter
import io.github.fvasco.pinpoi.util.Coordinates
import io.github.fvasco.pinpoi.util.DEBUG
import io.github.fvasco.pinpoi.util.DismissOnClickListener
import io.github.fvasco.pinpoi.util.ExportFormat
import io.github.fvasco.pinpoi.util.InvalidBackupException
import io.github.fvasco.pinpoi.util.LocationUtil
import io.github.fvasco.pinpoi.util.MapTileSourceOption
import io.github.fvasco.pinpoi.util.PinMarkerDrawableHelper
import io.github.fvasco.pinpoi.util.PlacemarkEditorDialog
import io.github.fvasco.pinpoi.util.PlacemarkExporter
import io.github.fvasco.pinpoi.util.PrimaryLanguageHelper
import io.github.fvasco.pinpoi.util.WindowInsetsHelper
import io.github.fvasco.pinpoi.util.doAsync
import io.github.fvasco.pinpoi.util.openExternalUrl
import io.github.fvasco.pinpoi.util.parseCoordinatesText
import io.github.fvasco.pinpoi.util.setUpDebugDatabase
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
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.infowindow.InfoWindow
import org.osmdroid.views.overlay.infowindow.MarkerInfoWindow
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ln
import kotlin.math.min

class MainActivity :
    BaseActivity(),
    LocationListener {

    override val useImmersiveEdgeToEdge: Boolean = true

    private lateinit var binding: ActivityMainBinding
    private lateinit var locationManager: LocationManager
    private lateinit var locationUtil: LocationUtil

    private var selectedPlacemarkCategory: String = ""
    private var selectedPlacemarkCollection: PlacemarkCollection? = null
    private var centerLatitude: Double = 39.9042
    private var centerLongitude: Double = 116.4074
    private var gpsEnabled: Boolean = false
    private var onlyFavourite: Boolean = false
    private var openResultsInMap: Boolean = false
    private var unlimitedRange: Boolean = false
    private var rangeProgress: Int = DEFAULT_RANGE_PROGRESS
    private var totalLibraryPois: Int = 0
    private var latestMatchCount: Int = 0
    private var lastLocation: Location? = null
    private var futureSearchAddress: Future<*>? = null
    private var pendingFavouriteExportFormat: ExportFormat? = null
    private var currentTileOption: MapTileSourceOption = MapTileSourceOption.AMAP
    private var mapReady: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshSequence = AtomicLong(0L)
    private val debouncedFilterRefresh = Runnable {
        refreshMapAndMatchCount(recenterCamera = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowInsetsHelper.applyTopSystemBarPadding(binding.floatingTopBar)
        WindowInsetsHelper.applyBottomSystemBarPadding(binding.bottomSheet)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationUtil = LocationUtil(applicationContext)
        currentTileOption = MapTileSourceOption.getSaved(this)

        // Restore persisted user state
        val preference = getPreferences(Context.MODE_PRIVATE)
        val defaultLat = if (PrimaryLanguageHelper.isSimplifiedChinese()) 39.9042 else 50.0
        val defaultLon = if (PrimaryLanguageHelper.isSimplifiedChinese()) 116.4074 else 10.0
        gpsEnabled = preference.getBoolean(PREFERENCE_GPS, false)
        centerLatitude = preference.getString(PREFERENCE_LATITUDE, null)
            ?.trim()?.replace(',', '.')?.toDoubleOrNull()
            ?.takeIf { it in -90.0..90.0 } ?: defaultLat
        centerLongitude = preference.getString(PREFERENCE_LONGITUDE, null)
            ?.trim()?.replace(',', '.')?.toDoubleOrNull()
            ?.takeIf { it in -180.0..180.0 } ?: defaultLon
        binding.nameFilterText.setText(preference.getString(PREFERENCE_NAME_FILTER, null))
        onlyFavourite = preference.getBoolean(PREFERENCE_FAVOURITE, false)
        openResultsInMap = preference.getBoolean(PREFERENCE_SHOW_MAP, false)
        unlimitedRange = preference.getBoolean(PREFERENCE_UNLIMITED_RANGE, false)
        rangeProgress = min(preference.getInt(PREFERENCE_RANGE, DEFAULT_RANGE_PROGRESS), RANGE_MAX_SHIFT)
        selectedPlacemarkCategory = preference.getString(PREFERENCE_CATEGORY, "") ?: ""
        val savedCollectionId = preference.getLong(PREFERENCE_COLLECTION, 0L)
        if (savedCollectionId > 0L) {
            PlacemarkCollectionDao(applicationContext).use { dao ->
                selectedPlacemarkCollection = dao.findPlacemarkCollectionById(savedCollectionId)
            }
        }

        setupMapView()
        bindControls()
        handleGeoIntent(intent)
        updateAllUiIndicators()
    }

    private fun setupMapView() {
        val map = binding.homeMapView
        map.setTileSource(currentTileOption.createTileSource())
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.setMultiTouchControls(true)
        map.isTilesScaledToDpi = true
        mapReady = true
        centerHomeMapCamera(animate = false)
    }

    private fun bindControls() {
        binding.btnCollections.setOnClickListener { onManagePlacemarkCollections() }
        binding.btnAddPoi.setOnClickListener { openQuickAddPoiDialog() }
        binding.btnOverflow.setOnClickListener { showOverflowMenu(it) }
        binding.btnGps.setOnClickListener { toggleGpsMode() }
        binding.favPillButton.setOnClickListener { openAllFavourites() }
        binding.emptyCollectionsStrip.setOnClickListener { onManagePlacemarkCollections() }
        binding.coordinateStrip.setOnClickListener { openCoordinateEditorDialog() }
        binding.chipRange.setOnClickListener { openRangePickerDialog() }
        binding.chipMoreFilters.setOnClickListener { openMoreFiltersDialog() }
        binding.clearFiltersButton.setOnClickListener { resetSearchFilters() }

        binding.nameFilterText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                mainHandler.removeCallbacks(debouncedFilterRefresh)
                mainHandler.postDelayed(debouncedFilterRefresh, 180L)
            }
        })
        binding.nameFilterText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                onSearchPoi(v)
                true
            } else {
                false
            }
        }
    }

    private fun handleGeoIntent(intent: Intent?) {
        val intentUri = intent?.data?.takeIf { it.scheme == "geo" } ?: return
        Log.d(MainActivity::class.java.simpleName, "Intent data $intentUri")
        val paramQ: String? = runCatching {
            val normalizedUri = if (intentUri.isHierarchical) {
                intentUri
            } else {
                Uri.parse(intentUri.toString().replaceFirst("geo:", "geo://"))
            }
            normalizedUri.getQueryParameter("q")
        }.getOrNull()

        val parsed = paramQ?.let(::parseCoordinatesText)
            ?: intentUri.host?.let(::parseCoordinatesText)
            ?: parseCoordinatesText(intentUri.toString())

        if (parsed != null) {
            val lat = parsed.first.toDoubleOrNull()
            val lon = parsed.second.toDoubleOrNull()
            if (lat != null && lon != null) {
                gpsEnabled = false
                setCenterCoordinates(lat, lon, recenter = true)
            }
        } else if (!paramQ.isNullOrBlank()) {
            openSearchAddress(this, paramQ)
        }
    }

    override fun onResume() {
        super.onResume()
        if (mapReady) {
            val savedTile = MapTileSourceOption.getSaved(this)
            if (savedTile != currentTileOption) {
                currentTileOption = savedTile
                binding.homeMapView.setTileSource(savedTile.createTileSource())
            }
            binding.homeMapView.onResume()
        }
        refreshCollectionsStatus()
        setUseLocationManagerListener(gpsEnabled && hasAnyLocationPermission(), requestIfMissing = false)
        HaokeUpdateController.getInstance().checkOnForeground(this)
    }

    override fun onPause() {
        HaokeUpdateController.getInstance().onHostPaused(this)
        if (mapReady) {
            binding.homeMapView.onPause()
        }
        setUseLocationManagerListener(false, requestIfMissing = false)
        persistPreferences()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        HaokeUpdateController.getInstance().onHostWindowFocusChanged(this, hasFocus)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(debouncedFilterRefresh)
        futureSearchAddress?.cancel(true)
        super.onDestroy()
    }

    private fun persistPreferences() {
        getPreferences(Context.MODE_PRIVATE).edit {
            putBoolean(PREFERENCE_GPS, gpsEnabled)
            putString(PREFERENCE_LATITUDE, formatCoordValue(centerLatitude))
            putString(PREFERENCE_LONGITUDE, formatCoordValue(centerLongitude))
            putString(PREFERENCE_NAME_FILTER, binding.nameFilterText.text?.toString().orEmpty())
            putBoolean(PREFERENCE_FAVOURITE, onlyFavourite)
            putBoolean(PREFERENCE_SHOW_MAP, openResultsInMap)
            putBoolean(PREFERENCE_UNLIMITED_RANGE, unlimitedRange)
            putInt(PREFERENCE_RANGE, rangeProgress)
            putString(PREFERENCE_CATEGORY, selectedPlacemarkCategory)
            putLong(PREFERENCE_COLLECTION, selectedPlacemarkCollection?.id ?: 0L)
        }
    }

    private fun currentRangeKm(): Int = rangeProgress + RANGE_MIN

    private fun formatCoordValue(value: Double): String =
        String.format(Locale.US, "%.4f", value)

    private fun setCenterCoordinates(lat: Double, lon: Double, recenter: Boolean) {
        centerLatitude = lat.coerceIn(-90.0, 90.0)
        centerLongitude = lon.coerceIn(-180.0, 180.0)
        updateCoordinateIndicator()
        refreshMapAndMatchCount(recenterCamera = recenter)
    }

    private fun updateAllUiIndicators() {
        updateCoordinateIndicator()
        updateGpsButtonAppearance()
        updateFilterChipsAppearance()
        updatePrimaryCtaText()
    }

    private fun updateCoordinateIndicator() {
        val latStr = formatCoordValue(centerLatitude)
        val lonStr = formatCoordValue(centerLongitude)
        binding.coordinateText.text = if (gpsEnabled) {
            getString(R.string.home_coord_gps, latStr, lonStr)
        } else {
            getString(R.string.home_coord_manual, latStr, lonStr)
        }
    }

    private fun updateGpsButtonAppearance() {
        binding.btnGps.setBackgroundResource(
            if (gpsEnabled) R.drawable.bg_floating_circle_active else R.drawable.bg_floating_circle
        )
        val tintColor = ContextCompat.getColor(
            this,
            if (gpsEnabled) R.color.pinpoi_primary else R.color.pinpoi_icon_dark
        )
        ImageViewCompat.setImageTintList(
            binding.btnGps,
            android.content.res.ColorStateList.valueOf(tintColor)
        )
    }

    private fun styleChip(view: TextView, label: String, active: Boolean) {
        view.text = label
        view.setBackgroundResource(
            if (active) R.drawable.bg_filter_chip_active else R.drawable.bg_filter_chip
        )
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.pinpoi_chip_active_text else R.color.pinpoi_text_primary
            )
        )
    }

    private fun updateFilterChipsAppearance() {
        val catLabel = if (selectedPlacemarkCategory.isEmpty()) {
            getString(R.string.home_chip_all_categories)
        } else {
            getString(R.string.home_chip_value, selectedPlacemarkCategory)
        }
        styleChip(binding.chipCategory, catLabel, selectedPlacemarkCategory.isNotEmpty())

        val colLabel = selectedPlacemarkCollection?.let {
            getString(R.string.home_chip_value, it.name)
        } ?: getString(R.string.home_chip_all_collections)
        styleChip(binding.chipCollection, colLabel, selectedPlacemarkCollection != null)

        val rangeLabel = if (unlimitedRange) {
            getString(R.string.home_chip_range_unlimited)
        } else {
            getString(R.string.home_chip_range_km, currentRangeKm())
        }
        styleChip(binding.chipRange, rangeLabel, unlimitedRange || rangeProgress != DEFAULT_RANGE_PROGRESS)

        val moreLabel = if (onlyFavourite) {
            getString(R.string.home_chip_fav_only)
        } else {
            getString(R.string.home_chip_more_filters)
        }
        styleChip(binding.chipMoreFilters, moreLabel, onlyFavourite || openResultsInMap)
    }

    private fun updatePrimaryCtaText() {
        binding.searchPlacemarkButton.text = when {
            totalLibraryPois <= 0 -> getString(R.string.home_cta_import_start)
            unlimitedRange -> getString(R.string.home_cta_global_count, latestMatchCount)
            else -> getString(R.string.home_cta_nearby_count, latestMatchCount)
        }
    }

    private fun refreshCollectionsStatus() {
        PlacemarkCollectionDao(applicationContext).use { dao ->
            val allCollections = dao.findAllPlacemarkCollection()
            totalLibraryPois = allCollections.sumOf { it.poiCount }
            binding.emptyCollectionsStrip.visibility =
                if (totalLibraryPois > 0) View.GONE else View.VISIBLE

            selectedPlacemarkCollection?.let { current ->
                val fresh = dao.findPlacemarkCollectionById(current.id)
                selectedPlacemarkCollection = fresh?.takeIf { it.poiCount > 0 }
            }

            if (selectedPlacemarkCategory.isNotEmpty()) {
                val categories = dao.findAllPlacemarkCollectionCategory()
                if (selectedPlacemarkCategory !in categories) {
                    selectedPlacemarkCategory = ""
                }
            }
        }

        val favCount = runCatching {
            PlacemarkDao(applicationContext).use { it.countFavourites() }
        }.getOrDefault(0)
        binding.favPillText.text = getString(R.string.home_fav_pill, favCount)

        updateAllUiIndicators()
        refreshMapAndMatchCount(recenterCamera = false)
    }

    private fun resolveTargetCollectionIds(): LongArray {
        val chosen = selectedPlacemarkCollection
        if (chosen != null) return longArrayOf(chosen.id)
        return PlacemarkCollectionDao(applicationContext).use { dao ->
            val list = if (selectedPlacemarkCategory.isEmpty()) {
                dao.findAllPlacemarkCollection()
            } else {
                dao.findAllPlacemarkCollectionInCategory(selectedPlacemarkCategory)
            }
            list.filter { it.poiCount > 0 }.map { it.id }.toLongArray()
        }
    }

    private fun refreshMapAndMatchCount(recenterCamera: Boolean) {
        val seq = refreshSequence.incrementAndGet()
        val lat = centerLatitude.toFloat()
        val lon = centerLongitude.toFloat()
        val rangeMeters = currentRangeKm() * 1000.0
        val unlimited = unlimitedRange
        val favOnly = onlyFavourite
        val keyword = binding.nameFilterText.text?.toString().orEmpty()
        val selectedCat = selectedPlacemarkCategory
        val selectedColId = selectedPlacemarkCollection?.id ?: 0L

        doAsync {
            val (collectionIds, namesMap) = PlacemarkCollectionDao(applicationContext).use { dao ->
                val all = dao.findAllPlacemarkCollection()
                val map = all.associate { it.id to it.name }
                val ids = when {
                    selectedColId > 0L -> setOf(selectedColId)
                    selectedCat.isEmpty() -> all.filter { it.poiCount > 0 }.map { it.id }.toSet()
                    else -> all.filter { it.poiCount > 0 && it.category == selectedCat }.map { it.id }.toSet()
                }
                ids to map
            }

            val matches: List<PlacemarkSearchResult> = if (collectionIds.isEmpty()) {
                emptyList()
            } else {
                runCatching {
                    PlacemarkDao(applicationContext).use { dao ->
                        val ref = Coordinates(lat, lon)
                        if (unlimited) {
                            dao.findAllPlacemarksGlobal(ref, collectionIds, keyword, favOnly).toList()
                        } else {
                            dao.findAllPlacemarkNear(ref, rangeMeters, collectionIds, keyword, favOnly).toList()
                        }
                    }
                }.getOrDefault(emptyList())
            }

            runOnUiThread {
                if (isFinishing || isDestroyed || seq != refreshSequence.get()) return@runOnUiThread
                latestMatchCount = matches.size
                updatePrimaryCtaText()
                renderHomeMapOverlays(matches, namesMap, recenterCamera)
            }
        }
    }

    private fun toDisplayGeoPoint(lat: Double, lon: Double): GeoPoint {
        return if (currentTileOption == MapTileSourceOption.AMAP) {
            val (gcjLat, gcjLon) = CoordinateConverter.wgs84ToGcj02(lat, lon)
            GeoPoint(gcjLat, gcjLon)
        } else {
            GeoPoint(lat, lon)
        }
    }

    private fun fromDisplayGeoPointToWgs84(point: GeoPoint): Pair<Double, Double> {
        return if (currentTileOption == MapTileSourceOption.AMAP) {
            CoordinateConverter.gcj02ToWgs84(point.latitude, point.longitude)
        } else {
            point.latitude to point.longitude
        }
    }

    private fun centerHomeMapCamera(animate: Boolean) {
        if (!mapReady) return
        val map = binding.homeMapView
        val target = toDisplayGeoPoint(centerLatitude, centerLongitude)
        val zoom = if (unlimitedRange) {
            6.0
        } else {
            val safeRangeMeters = (currentRangeKm() * 1000.0).coerceAtLeast(1000.0)
            (ln(15_200_000.0 / safeRangeMeters) / ln(2.0)).coerceIn(4.2, 16.0)
        }
        map.controller.setZoom(zoom)
        if (animate) {
            map.controller.animateTo(target)
        } else {
            map.controller.setCenter(target)
        }
    }

    private fun renderHomeMapOverlays(
        placemarks: List<PlacemarkSearchResult>,
        namesMap: Map<Long, String>,
        recenterCamera: Boolean
    ) {
        if (!mapReady) return
        val map = binding.homeMapView
        InfoWindow.closeAllInfoWindowsOn(map)
        map.overlays.clear()

        // Long-press on home map: either move search center or drop a new POI
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                InfoWindow.closeAllInfoWindowsOn(map)
                return false
            }

            override fun longPressHelper(p: GeoPoint): Boolean {
                val (wgsLat, wgsLon) = fromDisplayGeoPointToWgs84(p)
                showMapLongPressActionDialog(wgsLat, wgsLon)
                return true
            }
        }))

        val centerGeo = toDisplayGeoPoint(centerLatitude, centerLongitude)

        // Translucent Style B search radius ring when bounded radius is active
        if (!unlimitedRange) {
            val circle = Polygon(map).apply {
                points = Polygon.pointsAsCircle(centerGeo, currentRangeKm() * 1000.0)
                fillPaint.color = Color.argb(34, 30, 115, 232)
                outlinePaint.color = Color.argb(135, 30, 115, 232)
                outlinePaint.strokeWidth = 2.2f * resources.displayMetrics.density
            }
            map.overlays.add(circle)
        }

        // Render up to 150 matching POI teardrop pins (ordered so favourites stay visible on top)
        val visiblePins = placemarks.take(MAX_HOME_MAP_PINS).sortedWith(
            compareBy<PlacemarkSearchResult> { it.flagged }.thenBy { !it.note.isNullOrBlank() }
        )
        for (placemark in visiblePins) {
            val collectionName = namesMap[placemark.collectionId] ?: ""
            val pinColor = CollectionColorStore.resolveColor(this, placemark.collectionId, collectionName)
            val marker = Marker(map).apply {
                id = placemark.id.toString()
                title = placemark.name
                snippet = collectionName
                subDescription = placemark.note
                position = toDisplayGeoPoint(
                    placemark.coordinates.latitude.toDouble(),
                    placemark.coordinates.longitude.toDouble()
                )
                relatedObject = placemark
                icon = PinMarkerDrawableHelper.createPinDrawable(
                    context = this@MainActivity,
                    fillColor = pinColor,
                    isFavourite = placemark.flagged,
                    hasNote = !placemark.note.isNullOrBlank()
                )
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                infoWindow = HomePoiInfoWindow(map)
            }
            map.overlays.add(marker)
        }

        // Glowing blue center dot matching Style B
        map.overlays.add(Marker(map).apply {
            position = centerGeo
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setOnMarkerClickListener { _, _ -> true }
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_map_center_dot)
        })

        if (recenterCamera) {
            centerHomeMapCamera(animate = true)
        }
        map.invalidate()
    }

    private fun showMapLongPressActionDialog(wgsLat: Double, wgsLon: Double) {
        val actions = arrayOf(
            getString(R.string.home_map_set_center),
            getString(R.string.home_map_add_poi_here)
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.home_map_long_press_title))
            .setItems(actions) { dialog, which ->
                dialog.tryDismiss()
                if (which == 0) {
                    gpsEnabled = false
                    setUseLocationManagerListener(false, requestIfMissing = false)
                    updateGpsButtonAppearance()
                    setCenterCoordinates(wgsLat, wgsLon, recenter = true)
                    showToast(R.string.home_center_updated, this)
                } else {
                    PlacemarkEditorDialog.showAddDialog(
                        context = this,
                        fixedCollectionId = selectedPlacemarkCollection?.id,
                        initialLatitude = wgsLat,
                        initialLongitude = wgsLon
                    ) {
                        refreshCollectionsStatus()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showOverflowMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_main, popup.menu)
        popup.menu.findItem(R.id.menu_debug)?.isVisible = DEBUG
        popup.setOnMenuItemClickListener { item -> handleMenuItem(item) }
        popup.show()
    }

    private fun handleMenuItem(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_export_favourites -> {
                showExportFavouritesDialog()
                true
            }

            R.id.action_map_source -> {
                showMapSourceChooser()
                true
            }

            R.id.create_backup -> {
                showCreateBackupConfirm()
                true
            }

            R.id.restore_backup -> {
                showRestoreBackupConfirm()
                true
            }

            R.id.action_check_update -> {
                triggerManualHaokeUpdateCheck()
                true
            }

            R.id.action_about -> {
                showAboutDialog()
                true
            }

            R.id.action_web_site -> {
                openExternalUrl(UPSTREAM_WEBSITE_URL)
                true
            }

            R.id.debug_create_db -> {
                setUpDebugDatabase(this)
                refreshCollectionsStatus()
                true
            }

            R.id.debug_import_collection -> {
                debugImportCollection()
                true
            }

            else -> false
        }
    }

    private fun triggerManualHaokeUpdateCheck() {
        HaokeUpdateController.getInstance().checkManually(
            this,
            object : HaokeUpdateController.ManualFeedback {
                override fun onChecking() {
                    showToast(R.string.haoke_update_checking, this@MainActivity)
                }

                override fun onResultMessage(message: String) {
                    showLongToast(message, this@MainActivity)
                }
            }
        )
    }

    private fun toggleGpsMode() {
        if (locationManager.allProviders.isEmpty()) {
            showLongToast(R.string.error_gps_unavailable, this)
            return
        }
        if (gpsEnabled) {
            gpsEnabled = false
            setUseLocationManagerListener(false, requestIfMissing = false)
            updateGpsButtonAppearance()
            updateCoordinateIndicator()
            showToast(R.string.home_gps_disabled, this)
        } else {
            gpsEnabled = true
            setUseLocationManagerListener(true, requestIfMissing = true)
            updateGpsButtonAppearance()
            updateCoordinateIndicator()
        }
    }

    private fun openCoordinateEditorDialog() {
        val density = resources.displayMetrics.density
        val pad = (18 * density).toInt()
        val latInput = EditText(this).apply {
            hint = getString(R.string.latitude)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(formatCoordValue(centerLatitude))
            selectAll()
        }
        val lonInput = EditText(this).apply {
            hint = getString(R.string.longitude)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(formatCoordValue(centerLongitude))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10 * density).toInt(), pad, 0)
            addView(latInput)
            addView(lonInput)
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.edit_coordinates)
            .setView(container)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                val lat = latInput.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull()
                val lon = lonInput.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull()
                if (lat == null || lat !in -90.0..90.0 || lon == null || lon !in -180.0..180.0) {
                    showLongToast(R.string.validation_error, this)
                    return@setPositiveButton
                }
                dialog.tryDismiss()
                gpsEnabled = false
                setUseLocationManagerListener(false, requestIfMissing = false)
                updateGpsButtonAppearance()
                setCenterCoordinates(lat, lon, recenter = true)
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)

        if (clipboard?.hasPrimaryClip() == true) {
            builder.setNeutralButton(R.string.paste_clipboard, null)
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                val text = clipboard?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(this)
                    ?.toString()
                    .orEmpty()
                val parsed = parseCoordinatesText(text)
                if (parsed != null) {
                    latInput.setText(parsed.first)
                    lonInput.setText(parsed.second)
                } else {
                    showToast(R.string.validation_error, this)
                }
            }
        }
        dialog.show()
    }

    private fun openRangePickerDialog() {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()

        var tempProgress = rangeProgress
        var tempUnlimited = unlimitedRange

        val label = TextView(this).apply {
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.pinpoi_text_primary))
        }
        val seekBar = SeekBar(this).apply {
            max = RANGE_MAX_SHIFT
            progress = tempProgress
        }
        val unlimitedBox = CheckBox(this).apply {
            text = getString(R.string.unlimited_range)
            isChecked = tempUnlimited
            minHeight = (48 * density).toInt()
        }

        fun syncDialogState() {
            seekBar.isEnabled = !tempUnlimited
            seekBar.alpha = if (tempUnlimited) 0.4f else 1f
            label.text = if (tempUnlimited) {
                getString(R.string.search_range_unlimited)
            } else {
                getString(R.string.search_range, tempProgress + RANGE_MIN)
            }
        }
        syncDialogState()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                tempProgress = progress
                syncDialogState()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        unlimitedBox.setOnCheckedChangeListener { _, checked ->
            tempUnlimited = checked
            syncDialogState()
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * density).toInt(), pad, 0)
            addView(label)
            addView(seekBar)
            addView(unlimitedBox)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.home_range_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                dialog.tryDismiss()
                rangeProgress = tempProgress
                unlimitedRange = tempUnlimited
                updateFilterChipsAppearance()
                refreshMapAndMatchCount(recenterCamera = true)
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)
            .show()
    }

    private fun openMoreFiltersDialog() {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()

        val favBox = CheckBox(this).apply {
            text = getString(R.string.only_favourite)
            isChecked = onlyFavourite
            minHeight = (48 * density).toInt()
        }
        val openMapBox = CheckBox(this).apply {
            text = getString(R.string.home_open_map_default)
            isChecked = openResultsInMap
            minHeight = (48 * density).toInt()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10 * density).toInt(), pad, 0)
            addView(favBox)
            addView(openMapBox)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.home_more_filters_title)
            .setView(container)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                dialog.tryDismiss()
                onlyFavourite = favBox.isChecked
                openResultsInMap = openMapBox.isChecked
                updateFilterChipsAppearance()
                refreshMapAndMatchCount(recenterCamera = false)
            }
            .setNeutralButton(R.string.action_map_source) { dialog, _ ->
                dialog.tryDismiss()
                onlyFavourite = favBox.isChecked
                openResultsInMap = openMapBox.isChecked
                updateFilterChipsAppearance()
                refreshMapAndMatchCount(recenterCamera = false)
                showMapSourceChooser()
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)
            .show()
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
                if (mapReady) {
                    binding.homeMapView.setTileSource(chosen.createTileSource())
                    refreshMapAndMatchCount(recenterCamera = true)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openAllFavourites() {
        val collectionsIds = PlacemarkCollectionDao(applicationContext).use { dao ->
            dao.findAllPlacemarkCollection().filter { it.poiCount > 0 }.map { it.id }.toLongArray()
        }
        if (collectionsIds.isEmpty()) {
            showLongToast(R.string.all_favourites_empty, this)
            return
        }
        val favCount = runCatching {
            PlacemarkDao(applicationContext).use { it.countFavourites() }
        }.getOrDefault(0)
        if (favCount <= 0) {
            showLongToast(R.string.all_favourites_empty, this)
            return
        }
        val intent = Intent(this, PlacemarkListActivity::class.java).apply {
            putExtra(PlacemarkListActivity.ARG_LATITUDE, centerLatitude.toFloat())
            putExtra(PlacemarkListActivity.ARG_LONGITUDE, centerLongitude.toFloat())
            putExtra(PlacemarkListActivity.ARG_NAME_FILTER, "")
            putExtra(PlacemarkListActivity.ARG_FAVOURITE, true)
            putExtra(PlacemarkListActivity.ARG_SHOW_MAP, openResultsInMap)
            putExtra(PlacemarkListActivity.ARG_UNLIMITED_RANGE, true)
            putExtra(PlacemarkListActivity.ARG_RANGE, currentRangeKm() * 1000)
            putExtra(PlacemarkListActivity.ARG_COLLECTION_IDS, collectionsIds)
        }
        startActivity(intent)
    }

    private fun resetSearchFilters() {
        binding.nameFilterText.setText("")
        selectedPlacemarkCategory = ""
        selectedPlacemarkCollection = null
        onlyFavourite = false
        openResultsInMap = false
        unlimitedRange = false
        rangeProgress = DEFAULT_RANGE_PROGRESS
        updateAllUiIndicators()
        refreshMapAndMatchCount(recenterCamera = true)
    }

    private fun openQuickAddPoiDialog() {
        PlacemarkEditorDialog.showAddDialog(
            context = this,
            fixedCollectionId = selectedPlacemarkCollection?.id,
            initialLatitude = centerLatitude,
            initialLongitude = centerLongitude
        ) {
            refreshCollectionsStatus()
        }
    }

    private fun showExportFavouritesDialog() {
        val favourites = PlacemarkDao(applicationContext).use { it.findAllFavourites() }
        if (favourites.isEmpty()) {
            showLongToast(R.string.all_favourites_empty, this)
            return
        }
        val formats = ExportFormat.values()
        val labels = formats.map { getString(it.labelRes) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.export_format_title)
            .setItems(labels) { dialog, which ->
                dialog.tryDismiss()
                showExportDestinationDialog(formats[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showExportDestinationDialog(format: ExportFormat) {
        val actions = arrayOf(
            getString(R.string.export_action_share),
            getString(R.string.export_action_save)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.action_export_favourites)
            .setItems(actions) { dialog, which ->
                dialog.tryDismiss()
                if (which == 0) {
                    exportFavouritesAndShare(format)
                } else {
                    pendingFavouriteExportFormat = format
                    val fileName = "${getString(R.string.export_favourites_default_name)}.${format.extension}"
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = format.mimeType
                        putExtra(Intent.EXTRA_TITLE, fileName)
                        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, EXPORT_FAVOURITES_RESULT_ID)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun exportFavouritesAndShare(format: ExportFormat) {
        showProgressDialog(getString(R.string.action_export_favourites), this) {
            val favourites = PlacemarkDao(applicationContext).use { it.findAllFavourites() }
            if (favourites.isEmpty()) {
                runOnUiThread { showLongToast(R.string.export_empty, this) }
                return@showProgressDialog
            }
            val title = getString(R.string.export_favourites_default_name)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    runCatching {
                        PlacemarkExporter.exportAndShare(this, favourites, title, format)
                    }.onFailure { err ->
                        showToast(err)
                    }
                }
            }
        }
    }

    private fun exportFavouritesToUri(uri: Uri, format: ExportFormat) {
        showProgressDialog(getString(R.string.action_export_favourites), this) {
            val favourites = PlacemarkDao(applicationContext).use { it.findAllFavourites() }
            if (favourites.isEmpty()) {
                runOnUiThread { showLongToast(R.string.export_empty, this) }
                return@showProgressDialog
            }
            val title = getString(R.string.export_favourites_default_name)
            val outputStream = contentResolver.openOutputStream(uri)
                ?: throw IOException("Cannot write export file")
            outputStream.use { os ->
                PlacemarkExporter.exportToStream(favourites, title, format, os)
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    showLongToast(getString(R.string.export_success, favourites.size), this)
                }
            }
        }
    }

    private fun showAboutDialog() {
        val summary = getString(
            R.string.about_edition_summary,
            BuildConfig.VERSION_NAME,
            BuildConfig.UPSTREAM_VERSION
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(summary)
            .setPositiveButton(R.string.haoke_tools) { dialog, _ ->
                dialog.tryDismiss()
                openExternalUrl(HAOKE_TOOLS_URL)
            }
            .setNeutralButton(R.string.action_check_update) { dialog, _ ->
                dialog.tryDismiss()
                triggerManualHaokeUpdateCheck()
            }
            .setNegativeButton(R.string.close, DismissOnClickListener)
            .show()
    }

    private fun setPlacemarkCategory(placemarkCategory: String) {
        selectedPlacemarkCategory = placemarkCategory
        if (placemarkCategory.isNotEmpty() && placemarkCategory != selectedPlacemarkCollection?.category) {
            selectedPlacemarkCollection = null
        }
        updateFilterChipsAppearance()
        refreshMapAndMatchCount(recenterCamera = false)
    }

    private fun setPlacemarkCollection(placemarkCollection: PlacemarkCollection?) {
        selectedPlacemarkCollection = placemarkCollection
        updateFilterChipsAppearance()
        refreshMapAndMatchCount(recenterCamera = false)
    }

    fun openPlacemarkCategoryChooser(view: View) {
        PlacemarkCollectionDao(applicationContext).use { placemarkCollectionDao ->
            val categories = placemarkCollectionDao.findAllPlacemarkCollectionCategory()
            AlertDialog.Builder(view.context)
                .setTitle(getString(R.string.category))
                .setItems(
                    arrayOf(
                        getString(R.string.any_filter),
                        *categories.toTypedArray()
                    )
                ) { dialog, which ->
                    dialog.tryDismiss()
                    setPlacemarkCategory(if (which == 0) "" else categories[which - 1])
                }
                .show()
        }
    }

    fun openPlacemarkCollectionChooser(view: View) {
        PlacemarkCollectionDao(applicationContext).use { placemarkCollectionDao ->
            val placemarkCollections = ArrayList<PlacemarkCollection?>()
            val placemarkCollectionNames = ArrayList<String>()

            val sourceList = if (selectedPlacemarkCategory.isEmpty()) {
                placemarkCollectionDao.findAllPlacemarkCollection()
            } else {
                placemarkCollectionDao.findAllPlacemarkCollectionInCategory(selectedPlacemarkCategory)
            }

            for (placemarkCollection in sourceList) {
                if (placemarkCollection.poiCount > 0) {
                    placemarkCollections.add(placemarkCollection)
                    val baseLabel = if (selectedPlacemarkCategory == placemarkCollection.category ||
                        placemarkCollection.category.isEmpty()
                    ) {
                        placemarkCollection.name
                    } else {
                        "${placemarkCollection.category} / ${placemarkCollection.name}"
                    }
                    placemarkCollectionNames.add(
                        "$baseLabel (${getString(R.string.poi_count_short, placemarkCollection.poiCount)})"
                    )
                }
            }
            if (selectedPlacemarkCategory.isEmpty() && placemarkCollections.isEmpty()) {
                onManagePlacemarkCollections()
            } else {
                placemarkCollections.add(0, null)
                placemarkCollectionNames.add(0, getString(R.string.any_filter))
                AlertDialog.Builder(view.context)
                    .setTitle(getString(R.string.collection))
                    .setItems(placemarkCollectionNames.toTypedArray()) { dialog, which ->
                        dialog.tryDismiss()
                        setPlacemarkCollection(if (which == 0) null else placemarkCollections[which])
                    }
                    .show()
            }
        }
    }

    fun onSearchAddress(view: View) {
        val preference = getPreferences(Context.MODE_PRIVATE)
        openSearchAddress(view.context, preference.getString(PREFERENCE_ADDRESS, ""))
    }

    private fun openSearchAddress(context: Context, suggestedText: String?) {
        futureSearchAddress?.cancel(true)
        val preference = getPreferences(Context.MODE_PRIVATE)
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val editText = EditText(context).apply {
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setText(suggestedText)
            selectAll()
        }

        val dialogView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }

        val clipboardManager = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
        val builder = AlertDialog.Builder(context)
            .setTitle(R.string.search_address)
            .setMessage(R.string.insert_address)
            .setView(dialogView)
            .setPositiveButton(R.string.search) { dialog, _ ->
                dialog.tryDismiss()
                val address = editText.text.toString().trim()
                if (address.isNotBlank()) {
                    gpsEnabled = false
                    setUseLocationManagerListener(false, requestIfMissing = false)
                    updateGpsButtonAppearance()
                    preference.edit { putString(PREFERENCE_ADDRESS, address) }
                    resolveManualLocationInput(address, context)
                }
            }
            .setNegativeButton(R.string.close, DismissOnClickListener)

        if (clipboardManager?.hasPrimaryClip() == true) {
            builder.setNeutralButton(R.string.paste_clipboard, null)
        }

        val alertDialog = builder.create()
        alertDialog.setOnShowListener {
            val neutralBtn: Button? = alertDialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            neutralBtn?.setOnClickListener {
                val clipText = clipboardManager?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(this)
                    ?.toString()
                    .orEmpty()
                if (clipText.isNotBlank()) {
                    editText.setText(clipText)
                    editText.setSelection(clipText.length)
                }
            }
        }
        alertDialog.show()

        editText.postDelayed({
            editText.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.showSoftInput(editText, 0)
        }, 200)
    }

    private fun resolveManualLocationInput(address: String, context: Context) {
        val parsedCoord = parseCoordinatesText(address)
        if (parsedCoord != null) {
            val lat = parsedCoord.first.toDoubleOrNull()
            val lon = parsedCoord.second.toDoubleOrNull()
            if (lat != null && lon != null) {
                setCenterCoordinates(lat, lon, recenter = true)
                showToast(R.string.home_center_updated, context)
                return
            }
        }

        val olcResult = runCatching {
            var olc = OpenLocationCode(address)
            if (olc.isShort) {
                olc = olc.recover(centerLatitude, centerLongitude)
            }
            olc.decode()
        }.getOrNull()

        if (olcResult != null) {
            setCenterCoordinates(olcResult.centerLatitude, olcResult.centerLongitude, recenter = true)
            showToast(R.string.home_center_updated, context)
            return
        }

        val geocoder = locationUtil.geocoder
        if (geocoder == null) {
            showLongToast(R.string.error_no_address_found, context)
            return
        }

        showProgressDialog(address, context) {
            try {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocationName(address, 25)
                    ?.filter { it.hasLatitude() && it.hasLongitude() }
                    ?: emptyList()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        chooseAddress(addresses, context)
                    }
                }
            } catch (e: IOException) {
                Log.e(MainActivity::class.java.simpleName, "searchAddress IO", e)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showLongToast(R.string.error_network, context)
                    }
                }
            } catch (e: Exception) {
                Log.e(MainActivity::class.java.simpleName, "searchAddress", e)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showLongToast(R.string.error_no_address_found, context)
                    }
                }
            }
        }
    }

    private fun chooseAddress(addresses: List<Address>, context: Context) {
        if (addresses.isEmpty()) {
            showLongToast(R.string.error_no_address_found, context)
            return
        }
        val options = addresses.map { LocationUtil.toString(it) }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle(R.string.search_address)
            .setItems(options) { dialog, which ->
                dialog.tryDismiss()
                val a = addresses[which]
                setCenterCoordinates(a.latitude, a.longitude, recenter = true)
                showToast(R.string.home_center_updated, context)
            }
            .show()
    }

    fun onSearchPoi(view: View) {
        try {
            val collectionsIds = resolveTargetCollectionIds()
            if (collectionsIds.isEmpty()) {
                onManagePlacemarkCollections()
                return
            }

            val context = view.context
            val intent = Intent(context, PlacemarkListActivity::class.java).apply {
                putExtra(PlacemarkListActivity.ARG_LATITUDE, centerLatitude.toFloat())
                putExtra(PlacemarkListActivity.ARG_LONGITUDE, centerLongitude.toFloat())
                putExtra(
                    PlacemarkListActivity.ARG_NAME_FILTER,
                    binding.nameFilterText.text?.toString().orEmpty()
                )
                putExtra(PlacemarkListActivity.ARG_FAVOURITE, onlyFavourite)
                putExtra(PlacemarkListActivity.ARG_SHOW_MAP, openResultsInMap)
                putExtra(PlacemarkListActivity.ARG_UNLIMITED_RANGE, unlimitedRange)
                putExtra(PlacemarkListActivity.ARG_RANGE, currentRangeKm() * 1000)
                putExtra(PlacemarkListActivity.ARG_COLLECTION_IDS, collectionsIds)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            showLongToast(R.string.validation_error, view.context)
            Log.e(MainActivity::class.java.simpleName, "onSearchPoi", e)
        }
    }

    fun onManagePlacemarkCollections() {
        startActivity(Intent(this, PlacemarkCollectionListActivity::class.java))
    }

    private fun showCreateBackupConfirm() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "pinpoi.backup")
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, BACKUP_CREATE_RESULT_ID)
    }

    private fun createBackup(uri: Uri) {
        showProgressDialog(getString(R.string.action_create_backup), this) {
            try {
                val outputStream = contentResolver.openOutputStream(uri)
                    ?: throw IOException("Cannot write selected backup file")
                outputStream.use { stream ->
                    val backupManager = BackupManager(
                        PlacemarkCollectionDao(applicationContext),
                        PlacemarkDao(applicationContext)
                    )
                    backupManager.create(stream)
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showLongToast(R.string.backup_create_success, this)
                    }
                }
            } catch (e: Exception) {
                Log.w(MainActivity::class.java.simpleName, "create backup failed", e)
                showToast(e)
            }
        }
    }

    private fun showRestoreBackupConfirm() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, BACKUP_RESTORE_RESULT_ID)
    }

    private fun restoreBackup(uri: Uri) {
        showProgressDialog(getString(R.string.action_restore_backup), this) {
            try {
                val inputStream = contentResolver.openInputStream(uri)
                    ?: throw IOException("Cannot read selected backup file")
                inputStream.use { stream ->
                    val backupManager = BackupManager(
                        PlacemarkCollectionDao(applicationContext),
                        PlacemarkDao(applicationContext)
                    )
                    backupManager.restore(stream)
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        selectedPlacemarkCategory = ""
                        selectedPlacemarkCollection = null
                        refreshCollectionsStatus()
                        showLongToast(R.string.backup_restore_success, this)
                    }
                }
            } catch (e: InvalidBackupException) {
                Log.w(MainActivity::class.java.simpleName, "invalid backup file", e)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showLongToast(R.string.backup_restore_invalid, this)
                    }
                }
            } catch (e: Exception) {
                Log.w(MainActivity::class.java.simpleName, "restore backup failed", e)
                showToast(e)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return

        val uri = data?.data ?: return
        when (requestCode) {
            BACKUP_CREATE_RESULT_ID -> createBackup(uri)
            BACKUP_RESTORE_RESULT_ID -> restoreBackup(uri)
            EXPORT_FAVOURITES_RESULT_ID -> {
                val fmt = pendingFavouriteExportFormat ?: ExportFormat.GPX
                pendingFavouriteExportFormat = null
                exportFavouritesToUri(uri, fmt)
            }
        }
    }

    private fun debugImportCollection() {
        if (!DEBUG) throw AssertionError()

        val uri = Uri.Builder().scheme("http").authority("my.poi.server")
            .appendEncodedPath("/dir/subdir/poisource.ov2")
            .appendQueryParameter("q", "customValue").build()
        val intent = Intent(Intent.ACTION_VIEW, uri)
        startActivity(intent)
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasCoarseLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasAnyLocationPermission(): Boolean =
        hasFineLocationPermission() || hasCoarseLocationPermission()

    @SuppressLint("MissingPermission")
    private fun setUseLocationManagerListener(on: Boolean, requestIfMissing: Boolean) {
        try {
            if (on) {
                if (hasAnyLocationPermission()) {
                    val providers = locationManager.allProviders.filter { provider ->
                        hasFineLocationPermission() || provider != LocationManager.GPS_PROVIDER
                    }
                    if (providers.isEmpty()) {
                        gpsEnabled = false
                        updateGpsButtonAppearance()
                        updateCoordinateIndicator()
                        showLongToast(R.string.error_gps_unavailable, this)
                    } else {
                        lastLocation = null
                        for (provider in providers) {
                            runCatching {
                                locationManager.getLastKnownLocation(provider)?.let(::onLocationChanged)
                                locationManager.requestLocationUpdates(
                                    provider,
                                    LOCATION_TIME_ACCURACY.toLong(),
                                    LOCATION_RANGE_ACCURACY.toFloat(),
                                    this
                                )
                            }.onFailure { err ->
                                Log.w(MainActivity::class.java.simpleName, "Skip provider $provider", err)
                            }
                        }
                        if (requestIfMissing) {
                            showToast(R.string.home_gps_enabled, this)
                        }
                    }
                } else if (requestIfMissing) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ),
                        PERMISSION_GPS_ON
                    )
                }
            } else {
                locationManager.removeUpdates(this)
            }
        } catch (se: SecurityException) {
            showToast(se)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
        if (requestCode == PERMISSION_GPS_ON) {
            gpsEnabled = granted
            setUseLocationManagerListener(granted, requestIfMissing = false)
            updateGpsButtonAppearance()
            updateCoordinateIndicator()
            if (granted) {
                showToast(R.string.home_gps_enabled, this)
            } else {
                showLongToast(R.string.error_location_permission_denied, this)
            }
        }
    }

    override fun onLocationChanged(location: Location) {
        val minTime = System.currentTimeMillis() - LOCATION_TIME_ACCURACY
        val prev = lastLocation
        val isFresherOrMoreAccurate = prev == null ||
            prev.time <= minTime ||
            location.accuracy <= prev.accuracy ||
            location.accuracy <= LOCATION_RANGE_ACCURACY

        if (location.time >= minTime && isFresherOrMoreAccurate) {
            lastLocation = location
            setCenterCoordinates(location.latitude, location.longitude, recenter = true)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String, status: Int, extras: Bundle) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    private inner class HomePoiInfoWindow(mapView: MapView) :
        MarkerInfoWindow(R.layout.map_placemark_bublle, mapView) {

        init {
            val btn = mView.findViewById<Button>(R.id.bubble_moreinfo)
            btn.background = ContextCompat.getDrawable(this@MainActivity, R.drawable.information)
            btn.visibility = View.VISIBLE
            btn.setOnClickListener {
                val psr = markerReference.relatedObject as? PlacemarkSearchResult
                if (psr != null) {
                    val intent = Intent(this@MainActivity, PlacemarkDetailActivity::class.java).apply {
                        putExtra(PlacemarkDetailFragment.ARG_PLACEMARK_ID, psr.id)
                    }
                    startActivity(intent)
                }
            }
        }
    }

    companion object {
        private const val HAOKE_TOOLS_URL = "https://haoke.org"
        private const val UPSTREAM_WEBSITE_URL = "https://fvasco.github.io/pinpoi"

        private const val MAX_HOME_MAP_PINS = 150
        private const val LOCATION_RANGE_ACCURACY = 100
        private const val LOCATION_TIME_ACCURACY = 2 * 60000

        private const val PREFERENCE_LATITUDE = "latitude"
        private const val PREFERENCE_LONGITUDE = "longitude"
        private const val PREFERENCE_NAME_FILTER = "nameFilter"
        private const val PREFERENCE_RANGE = "range"
        private const val PREFERENCE_UNLIMITED_RANGE = "unlimitedRange"
        private const val PREFERENCE_FAVOURITE = "favourite"
        private const val PREFERENCE_CATEGORY = "category"
        private const val PREFERENCE_COLLECTION = "collection"
        private const val PREFERENCE_GPS = "gps"
        private const val PREFERENCE_ADDRESS = "address"
        private const val PREFERENCE_SHOW_MAP = "showMap"
        private const val PERMISSION_GPS_ON = 1

        private const val BACKUP_CREATE_RESULT_ID = 2
        private const val BACKUP_RESTORE_RESULT_ID = 3
        private const val EXPORT_FAVOURITES_RESULT_ID = 4

        private const val RANGE_MIN = 5
        private const val RANGE_MAX_SHIFT = 195
        private const val DEFAULT_RANGE_PROGRESS = 45 // 50 km default
    }
}
