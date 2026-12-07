package io.github.fvasco.pinpoi

import android.app.AlertDialog
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import io.github.fvasco.pinpoi.databinding.ActivityPlacemarkcollectionDetailBinding
import io.github.fvasco.pinpoi.util.DismissOnClickListener
import io.github.fvasco.pinpoi.util.WindowInsetsHelper
import io.github.fvasco.pinpoi.util.tryDismiss

/**
 * Activity representing a single Placemark Collection detail & import screen.
 */
class PlacemarkCollectionDetailActivity : BaseActivity() {

    private lateinit var binding: ActivityPlacemarkcollectionDetailBinding

    private val detailFragment: PlacemarkCollectionDetailFragment?
        get() = supportFragmentManager.findFragmentById(R.id.placemarkcollectionDetailContainer)
            as? PlacemarkCollectionDetailFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlacemarkcollectionDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.detailToolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.title_placemarkcollection_detail)

        WindowInsetsHelper.applyTopSystemBarPadding(binding.appBar)
        WindowInsetsHelper.applyBottomSystemBarPadding(binding.placemarkcollectionDetailContainer)

        if (savedInstanceState == null) {
            val arguments = Bundle().apply {
                putLong(
                    PlacemarkCollectionDetailFragment.ARG_PLACEMARK_COLLECTION_ID,
                    intent.getLongExtra(
                        PlacemarkCollectionDetailFragment.ARG_PLACEMARK_COLLECTION_ID,
                        0
                    )
                )
            }
            val fragment = PlacemarkCollectionDetailFragment().apply {
                this.arguments = arguments
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.placemarkcollectionDetailContainer, fragment)
                .commit()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_collection, menu)
        tintMenuIcons(menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }

            R.id.action_export_collection -> {
                detailFragment?.showExportCollectionDialog()
                true
            }

            R.id.action_rename -> {
                renameCollection()
                true
            }

            R.id.action_delete -> {
                deleteCollection()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    fun openFileChooser(@Suppress("UNUSED_PARAMETER") view: View?) {
        detailFragment?.openFileChooser()
    }

    fun pasteUrl(view: View?) {
        detailFragment?.pasteUrl(view)
    }

    fun updatePlacemarkCollection(@Suppress("UNUSED_PARAMETER") view: View?) {
        detailFragment?.updatePlacemarkCollection()
    }

    private fun renameCollection() {
        val fragment = detailFragment ?: return
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val editText = EditText(this).apply {
            setText(fragment.placemarkCollection.name)
            selectAll()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_rename)
            .setView(container)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                dialog.tryDismiss()
                fragment.renamePlacemarkCollection(editText.text.toString().trim())
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)
            .show()
    }

    private fun deleteCollection() {
        val fragment = detailFragment ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.action_delete)
            .setMessage(R.string.delete_placemark_collection_confirm)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                dialog.tryDismiss()
                fragment.deletePlacemarkCollection()
                finish()
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)
            .show()
    }
}
