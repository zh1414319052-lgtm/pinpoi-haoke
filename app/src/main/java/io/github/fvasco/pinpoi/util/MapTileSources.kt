package io.github.fvasco.pinpoi.util

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.content.edit
import io.github.fvasco.pinpoi.R
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.MapTileIndex

/**
 * Selectable map tile sources so users in mainland China and globally can reliably load basemaps.
 */
enum class MapTileSourceOption(
    val prefKey: String,
    @StringRes val labelRes: Int
) {
    AMAP("amap_standard", R.string.map_source_amap),
    OSM("osm_mapnik", R.string.map_source_osm),
    CARTO("carto_voyager", R.string.map_source_carto),
    OPENTOPO("opentopo", R.string.map_source_opentopo);

    fun createTileSource(): ITileSource = when (this) {
        AMAP -> object : OnlineTileSourceBase(
            "AutoNaviStandard",
            1,
            18,
            256,
            ".png",
            arrayOf(
                "https://webrd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8",
                "https://webrd02.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8",
                "https://webrd03.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8",
                "https://webrd04.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8"
            )
        ) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                val x = MapTileIndex.getX(pMapTileIndex)
                val y = MapTileIndex.getY(pMapTileIndex)
                val z = MapTileIndex.getZoom(pMapTileIndex)
                return "${baseUrl}&x=$x&y=$y&z=$z"
            }
        }

        OSM -> TileSourceFactory.MAPNIK

        CARTO -> XYTileSource(
            "CartoVoyager",
            0,
            19,
            256,
            ".png",
            arrayOf(
                "https://a.basemaps.cartocdn.com/rastertiles/voyager/",
                "https://b.basemaps.cartocdn.com/rastertiles/voyager/",
                "https://c.basemaps.cartocdn.com/rastertiles/voyager/"
            ),
            "© OpenStreetMap contributors, © CARTO"
        )

        OPENTOPO -> TileSourceFactory.OpenTopo
    }

    companion object {
        private const val PREFS_NAME = "pinpoi_map_prefs"
        private const val KEY_SELECTED_SOURCE = "selected_tile_source"

        fun defaultForCurrentLanguage(): MapTileSourceOption =
            if (PrimaryLanguageHelper.isSimplifiedChinese()) AMAP else OSM

        fun getSaved(context: Context): MapTileSourceOption {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedKey = prefs.getString(KEY_SELECTED_SOURCE, null)
            return values().find { it.prefKey == savedKey } ?: defaultForCurrentLanguage()
        }

        fun save(context: Context, option: MapTileSourceOption) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(KEY_SELECTED_SOURCE, option.prefKey)
            }
        }
    }
}
