package io.github.fvasco.pinpoi

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.DrawableCompat
import io.github.fvasco.pinpoi.databinding.ActivityPlacemarkDetailBinding
import io.github.fvasco.pinpoi.util.WindowInsetsHelper

/**
 * Activity representing a single Placemark detail screen.
 */
class PlacemarkDetailActivity : BaseActivity() {

    private lateinit var binding: ActivityPlacemarkDetailBinding
    private var placemarkId: Long = 0
    private lateinit var preferences: SharedPreferences
    private var starMenuItem: MenuItem? = null

    private val detailFragment: PlacemarkDetailFragment?
        get() = supportFragmentManager.findFragmentById(R.id.placemarkDetailContainer) as? PlacemarkDetailFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlacemarkDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.detailToolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.title_placemark_detail)

        WindowInsetsHelper.applyTopSystemBarPadding(binding.appBar)
        WindowInsetsHelper.applyBottomSystemBarPadding(binding.placemarkDetailContainer)
        WindowInsetsHelper.applyBottomSystemBarMargin(binding.fabMap)

        preferences = getPreferences(Context.MODE_PRIVATE)
        placemarkId = savedInstanceState?.getLong(PlacemarkDetailFragment.ARG_PLACEMARK_ID)
            ?: intent.getLongExtra(
                PlacemarkDetailFragment.ARG_PLACEMARK_ID,
                preferences.getLong(PlacemarkDetailFragment.ARG_PLACEMARK_ID, 0)
            )
        preferences.edit { putLong(PlacemarkDetailFragment.ARG_PLACEMARK_ID, placemarkId) }

        if (savedInstanceState == null) {
            val arguments = Bundle().apply {
                putLong(PlacemarkDetailFragment.ARG_PLACEMARK_ID, placemarkId)
            }
            val fragment = PlacemarkDetailFragment().apply {
                this.arguments = arguments
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.placemarkDetailContainer, fragment)
                .commit()
        }

        binding.fabMap.setOnLongClickListener { view ->
            detailFragment?.onMapLongClick(view) ?: false
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_placemark_detail, menu)
        tintMenuIcons(menu)
        starMenuItem = menu.findItem(R.id.action_star)
        refreshStarMenuIcon()
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        tintMenuIcons(menu)
        starMenuItem = menu.findItem(R.id.action_star)
        refreshStarMenuIcon()
        return super.onPrepareOptionsMenu(menu)
    }

    fun refreshStarMenuIcon() {
        val flagged = detailFragment?.isFlagged() == true
        val item = starMenuItem ?: return
        item.setIcon(
            if (flagged) R.drawable.ic_bookmark_white
            else R.drawable.ic_bookmark_border_white
        )
        val tintColor = ContextCompat.getColor(
            this,
            if (flagged) R.color.pinpoi_star_tint else R.color.pinpoi_text_primary
        )
        item.icon?.let { raw ->
            val wrapped = DrawableCompat.wrap(raw.mutate())
            DrawableCompat.setTint(wrapped, tintColor)
            item.icon = wrapped
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(PlacemarkDetailFragment.ARG_PLACEMARK_ID, placemarkId)
    }

    fun onMapClick(view: View) {
        detailFragment?.onMapClick(view)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }

            R.id.action_star -> {
                detailFragment?.toggleFavourite()
                refreshStarMenuIcon()
                true
            }

            R.id.action_share -> {
                detailFragment?.onShareClick(binding.root)
                true
            }

            R.id.action_edit_poi -> {
                detailFragment?.editCurrentPlacemark()
                true
            }

            R.id.action_delete_poi -> {
                detailFragment?.confirmDeleteCurrentPlacemark {
                    finish()
                }
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    companion object {
        const val ARG_PLACEMARK_LIST_ID = "placemarkListId"
    }
}
