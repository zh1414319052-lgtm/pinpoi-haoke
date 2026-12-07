package io.github.fvasco.pinpoi

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.recyclerview.widget.RecyclerView
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.databinding.ActivityPlacemarkcollectionListBinding
import io.github.fvasco.pinpoi.importer.ImporterFacade
import io.github.fvasco.pinpoi.model.PlacemarkCollection
import io.github.fvasco.pinpoi.util.CollectionColorStore
import io.github.fvasco.pinpoi.util.DismissOnClickListener
import io.github.fvasco.pinpoi.util.PrimaryLanguageHelper
import io.github.fvasco.pinpoi.util.ProgressDialog
import io.github.fvasco.pinpoi.util.WindowInsetsHelper
import io.github.fvasco.pinpoi.util.doAsync
import io.github.fvasco.pinpoi.util.resolveDisplayName
import io.github.fvasco.pinpoi.util.runOnUiThread
import io.github.fvasco.pinpoi.util.showLongToast
import io.github.fvasco.pinpoi.util.showToast
import io.github.fvasco.pinpoi.util.tryDismiss

/**
 * Activity representing the list of POI Collections.
 */
class PlacemarkCollectionListActivity : BaseActivity() {

    private lateinit var binding: ActivityPlacemarkcollectionListBinding
    private lateinit var placemarkCollectionDao: PlacemarkCollectionDao

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlacemarkcollectionListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.title_placemarkcollection_list)

        WindowInsetsHelper.applyTopSystemBarPadding(binding.appBar)
        WindowInsetsHelper.applyBottomSystemBarPadding(
            binding.placemarkCollectionFrameList.placemarkcollectionList
        )
        WindowInsetsHelper.applyBottomSystemBarMargin(binding.fabAddCollection)

        placemarkCollectionDao = PlacemarkCollectionDao(applicationContext)
        placemarkCollectionDao.open()

        // load intent parameters to create a new collection from external file/link
        intent.data?.let { intentUri ->
            createPlacemarkCollection(this, intentUri)
        }
    }

    override fun onResume() {
        super.onResume()
        setupRecyclerView()
    }

    override fun onDestroy() {
        placemarkCollectionDao.close()
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_collection_list, menu)
        tintMenuIcons(menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }

            R.id.action_update_all -> {
                updateAllOnlineCollections()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun setupRecyclerView() {
        val collections = placemarkCollectionDao.findAllPlacemarkCollection()
        val totalPois = collections.sumOf { it.poiCount }
        supportActionBar?.subtitle = getString(
            R.string.collection_count_subtitle,
            collections.size,
            totalPois
        )

        val recyclerView = binding.placemarkCollectionFrameList.placemarkcollectionList
        val emptyView = binding.placemarkCollectionFrameList.emptyCollectionListView
        if (collections.isEmpty()) {
            recyclerView.visibility = View.GONE
            emptyView.visibility = View.VISIBLE
        } else {
            emptyView.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
            recyclerView.adapter = SimpleItemRecyclerViewAdapter(collections)
        }
    }

    private fun updateAllOnlineCollections() {
        val all = placemarkCollectionDao.findAllPlacemarkCollection()
        val onlineCollections = all.filter {
            val s = it.source.trim().lowercase()
            s.startsWith("http://") || s.startsWith("https://")
        }
        if (onlineCollections.isEmpty()) {
            showLongToast(R.string.update_all_none, this)
            return
        }

        val progressDialog = ProgressDialog(this)
        val total = onlineCollections.size
        progressDialog.setTitle(getString(R.string.update_all_progress, 1, total, onlineCollections[0].name))
        progressDialog.show()

        doAsync {
            var successCount = 0
            var failCount = 0
            var totalImportedPois = 0
            try {
                for ((index, collection) in onlineCollections.withIndex()) {
                    progressDialog.setTitle(
                        getString(R.string.update_all_progress, index + 1, total, collection.name)
                    )
                    try {
                        val facade = ImporterFacade(applicationContext)
                        facade.fileFormatFilter = collection.fileFormatFilter
                        val imported = facade.importPlacemarks(collection, applicationContext)
                        if (imported > 0) {
                            successCount++
                            totalImportedPois += imported
                        } else {
                            failCount++
                        }
                    } catch (e: Exception) {
                        Log.w(
                            PlacemarkCollectionListActivity::class.java.simpleName,
                            "Failed to update ${collection.name}",
                            e
                        )
                        failCount++
                    }
                }
            } finally {
                runOnUiThread {
                    progressDialog.tryDismiss()
                    if (!isFinishing && !isDestroyed) {
                        setupRecyclerView()
                        val msg = if (failCount > 0) {
                            getString(
                                R.string.update_all_summary_with_errors,
                                successCount,
                                total,
                                totalImportedPois,
                                failCount
                            )
                        } else {
                            getString(
                                R.string.update_all_summary,
                                successCount,
                                total,
                                totalImportedPois
                            )
                        }
                        showLongToast(msg, this)
                    }
                }
            }
        }
    }

    fun createPlacemarkCollection(view: View) {
        createPlacemarkCollection(view.context, null)
    }

    private fun createPlacemarkCollection(context: Context, sourceUri: Uri?) {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val input = EditText(this)
        if (sourceUri != null) {
            if (sourceUri.scheme.equals("content", ignoreCase = true)) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        sourceUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            val displayName = resolveDisplayName(sourceUri)
            if (!displayName.isNullOrBlank()) {
                val baseName = displayName.substringBeforeLast('.').ifBlank { displayName }
                input.setText(baseName)
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.title_placemarkcollection_detail))
            .setMessage(getString(R.string.placemark_collection_name))
            .setView(container)
            .setPositiveButton(R.string.ok) { dialog, _ ->
                val placemarkCollectionName = input.text.toString().trim()
                if (placemarkCollectionName.isBlank()) {
                    Toast.makeText(context, R.string.error_rename_duplicate, Toast.LENGTH_SHORT).show()
                } else try {
                    val placemarkCollection = PlacemarkCollection()
                    placemarkCollection.name = placemarkCollectionName
                    placemarkCollection.source = sourceUri?.toString() ?: ""
                    placemarkCollection.category =
                        if (sourceUri?.scheme == "http" || sourceUri?.scheme == "https") {
                            sourceUri.host ?: ""
                        } else {
                            ""
                        }
                    placemarkCollectionDao.insert(placemarkCollection)

                    dialog.tryDismiss()
                    val intent = Intent(this, PlacemarkCollectionDetailActivity::class.java)
                    intent.putExtra(
                        PlacemarkCollectionDetailFragment.ARG_PLACEMARK_COLLECTION_ID,
                        placemarkCollection.id
                    )
                    startActivity(intent)
                } catch (e: Exception) {
                    showToast(e)
                }
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)
            .show()
    }

    inner class SimpleItemRecyclerViewAdapter(private val mValues: List<PlacemarkCollection>) :
        RecyclerView.Adapter<SimpleItemRecyclerViewAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_collection, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val pc = mValues[position]
            holder.mItem = pc

            val pinColor = CollectionColorStore.resolveColor(
                this@PlacemarkCollectionListActivity,
                pc.id,
                pc.name
            )
            holder.colorDot.background?.mutate()?.let { bg ->
                DrawableCompat.setTint(bg, pinColor)
                holder.colorDot.background = bg
            }

            holder.titleView.text = if (pc.category.isEmpty()) {
                pc.name
            } else {
                "${pc.category} / ${pc.name}"
            }

            if (pc.poiCount == 0) {
                holder.badgeView.text = getString(R.string.poi_count_short, 0)
                holder.badgeView.setTextColor(
                    ContextCompat.getColor(this@PlacemarkCollectionListActivity, R.color.pinpoi_empty_badge_text)
                )
                holder.metaView.text = getString(R.string.poi_count_empty)
            } else {
                holder.badgeView.text = getString(R.string.poi_count_short, pc.poiCount)
                holder.badgeView.setTextColor(
                    ContextCompat.getColor(this@PlacemarkCollectionListActivity, R.color.pinpoi_badge_text)
                )
                val updated = if (pc.lastUpdate > 0) {
                    getString(R.string.last_update, PrimaryLanguageHelper.formatDateTime(pc.lastUpdate))
                } else {
                    ""
                }
                holder.metaView.text = listOf(updated, pc.description)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifBlank { getString(R.string.poi_count, pc.poiCount) }
            }

            holder.itemView.setOnClickListener { view ->
                val context = view.context
                val intent = Intent(context, PlacemarkCollectionDetailActivity::class.java)
                intent.putExtra(
                    PlacemarkCollectionDetailFragment.ARG_PLACEMARK_COLLECTION_ID,
                    holder.mItem!!.id
                )
                context.startActivity(intent)
            }
        }

        override fun getItemCount(): Int = mValues.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val colorDot: View = view.findViewById(R.id.collectionColorDot)
            val titleView: TextView = view.findViewById(R.id.collectionTitle)
            val badgeView: TextView = view.findViewById(R.id.collectionPoiBadge)
            val metaView: TextView = view.findViewById(R.id.collectionMeta)
            var mItem: PlacemarkCollection? = null
        }
    }
}
