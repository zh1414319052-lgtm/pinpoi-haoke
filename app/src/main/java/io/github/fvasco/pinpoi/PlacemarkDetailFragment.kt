package io.github.fvasco.pinpoi

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.location.Location
import android.os.Bundle
import android.text.Html
import android.text.method.LinkMovementMethod
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.text.HtmlCompat
import androidx.fragment.app.Fragment
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.openlocationcode.OpenLocationCode
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.dao.PlacemarkDao
import io.github.fvasco.pinpoi.databinding.PlacemarkDetailBinding
import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.model.PlacemarkAnnotation
import io.github.fvasco.pinpoi.util.DismissOnClickListener
import io.github.fvasco.pinpoi.util.LocationUtil
import io.github.fvasco.pinpoi.util.PlacemarkEditorDialog
import io.github.fvasco.pinpoi.util.isHtml
import io.github.fvasco.pinpoi.util.showToast
import io.github.fvasco.pinpoi.util.tryDismiss
import java.util.concurrent.Future

/**
 * Fragment representing a single Placemark detail screen.
 */
class PlacemarkDetailFragment : Fragment() {

    private var _binding: PlacemarkDetailBinding? = null
    private val binding get() = _binding!!

    var placemark: Placemark? = null
        set(value) {
            saveData()
            field = value
            val b = _binding ?: return
            Log.i(PlacemarkDetailFragment::class.java.simpleName, "open placemark ${value?.id}")
            placemarkAnnotation =
                if (value == null) null else placemarkDao.loadPlacemarkAnnotation(value)
            val placemarkCollection =
                if (value == null) null else placemarkCollectionDao.findPlacemarkCollectionById(
                    value.collectionId
                )
            if (value != null) {
                preferences?.edit { putLong(ARG_PLACEMARK_ID, value.id) }
            }

            b.placemarkNameText.text = value?.name.orEmpty()
            if (value == null || value.description.isBlank()) {
                b.detailCard.visibility = View.GONE
            } else {
                b.detailCard.visibility = View.VISIBLE
                b.placemarkDetailText.text = if (value.description.isHtml()) {
                    Html.fromHtml(value.description, HtmlCompat.FROM_HTML_MODE_COMPACT)
                } else {
                    value.description
                }
            }

            b.noteText.setText(placemarkAnnotation?.note.orEmpty())
            b.coordinatesText.text = if (value == null) {
                null
            } else {
                getString(
                    R.string.location,
                    Location.convert(value.coordinates.latitude.toDouble(), Location.FORMAT_DEGREES),
                    Location.convert(value.coordinates.longitude.toDouble(), Location.FORMAT_DEGREES)
                )
            }

            b.plusCodeText.visibility = View.GONE
            if (value != null) {
                val plusCode = OpenLocationCode.encode(
                    value.coordinates.latitude.toDouble(),
                    value.coordinates.longitude.toDouble()
                )
                b.plusCodeText.text = getString(R.string.plus_code_label, plusCode)
                b.plusCodeText.visibility = View.VISIBLE
            }

            searchAddressFuture?.cancel(true)
            b.addressText.text = null
            b.addressText.visibility = View.GONE
            if (value != null) {
                val targetId = value.id
                searchAddressFuture =
                    LocationUtil(requireContext().applicationContext).getAddressStringAsync(value.coordinates) { address ->
                        val currentBinding = _binding ?: return@getAddressStringAsync
                        if (!isAdded || placemark?.id != targetId) return@getAddressStringAsync
                        if (!address.isNullOrEmpty()) {
                            currentBinding.addressText.visibility = View.VISIBLE
                            currentBinding.addressText.text = getString(R.string.address_label, address)
                        }
                    }
            }

            if (placemarkCollection == null) {
                b.collectionInfoCard.visibility = View.GONE
            } else {
                b.collectionInfoCard.visibility = View.VISIBLE
                b.collectionDescriptionTitle.text = placemarkCollection.name
                if (placemarkCollection.description.isBlank()) {
                    b.collectionDescriptionText.visibility = View.GONE
                } else {
                    b.collectionDescriptionText.visibility = View.VISIBLE
                    b.collectionDescriptionText.text = placemarkCollection.description
                }
            }

            (activity as? PlacemarkDetailActivity)?.refreshStarMenuIcon()
        }

    val longClickListener: View.OnLongClickListener = View.OnLongClickListener { view ->
        onMapLongClick(view)
    }

    private lateinit var placemarkDao: PlacemarkDao
    private lateinit var placemarkCollectionDao: PlacemarkCollectionDao
    private var daoOpen: Boolean = false
    private var placemarkAnnotation: PlacemarkAnnotation? = null
    private var preferences: SharedPreferences? = null
    private var searchAddressFuture: Future<Unit>? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = PlacemarkDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        preferences = activity?.getSharedPreferences(
            PlacemarkDetailFragment::class.java.simpleName,
            Context.MODE_PRIVATE
        )
        placemarkDao = PlacemarkDao(requireContext().applicationContext)
        placemarkCollectionDao = PlacemarkCollectionDao(requireContext().applicationContext)
        placemarkDao.open()
        placemarkCollectionDao.open()
        daoOpen = true

        val id = savedInstanceState?.getLong(ARG_PLACEMARK_ID)
            ?: arguments?.getLong(
                ARG_PLACEMARK_ID,
                preferences?.getLong(ARG_PLACEMARK_ID, 0) ?: 0
            ) ?: 0
        preferences?.edit { putLong(ARG_PLACEMARK_ID, id) }

        binding.copyCoordinatesButton.setOnClickListener {
            copyCurrentCoordinates()
        }
    }

    override fun onStart() {
        super.onStart()
        binding.placemarkDetailText.movementMethod = LinkMovementMethod.getInstance()
        val id = preferences?.getLong(ARG_PLACEMARK_ID, 0) ?: 0
        placemark = placemarkDao.getPlacemark(id)
    }

    override fun onPause() {
        saveData()
        super.onPause()
    }

    override fun onDestroyView() {
        searchAddressFuture?.cancel(true)
        saveData()
        if (daoOpen) {
            placemarkDao.close()
            placemarkCollectionDao.close()
            daoOpen = false
        }
        _binding = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        placemark?.let { outState.putLong(ARG_PLACEMARK_ID, it.id) }
    }

    fun editCurrentPlacemark() {
        val current = placemark ?: return
        val ctx = context ?: return
        saveData()
        PlacemarkEditorDialog.showEditDialog(ctx, current) { updated ->
            placemark = placemarkDao.getPlacemark(updated.id) ?: updated
        }
    }

    fun confirmDeleteCurrentPlacemark(onDeleted: () -> Unit) {
        val current = placemark ?: return
        val ctx = context ?: return
        AlertDialog.Builder(ctx)
            .setTitle(R.string.action_delete_poi)
            .setMessage(getString(R.string.delete_poi_confirm, current.name))
            .setPositiveButton(R.string.action_delete) { dialog, _ ->
                dialog.tryDismiss()
                placemarkDao.deletePlacemarkById(current.id)
                PlacemarkEditorDialog.syncCollectionCount(ctx.applicationContext, current.collectionId)
                placemarkAnnotation = null
                placemark = null
                showToast(R.string.poi_deleted, ctx)
                onDeleted()
            }
            .setNegativeButton(R.string.cancel, DismissOnClickListener)
            .show()
    }

    private fun copyCurrentCoordinates() {
        val current = placemark ?: return
        val coordsText = current.coordinates.toString()
        val cm = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(current.name, coordsText))
        showToast(getString(R.string.coordinates_copied, coordsText), context)
    }

    fun isFlagged(): Boolean = placemarkAnnotation?.flagged == true

    fun toggleFavourite() {
        val annotation = placemarkAnnotation ?: return
        annotation.flagged = !annotation.flagged
        saveData()
    }

    fun onMapClick(@Suppress("UNUSED_PARAMETER") view: View) {
        val current = placemark ?: return
        val ctx = context ?: return
        LocationUtil(ctx).showNavigationChooser(ctx, current)
    }

    fun onMapLongClick(@Suppress("UNUSED_PARAMETER") view: View): Boolean {
        val current = placemark ?: return false
        LocationUtil(requireContext()).openExternalMap(current, true)
        return true
    }

    fun onShareClick(view: View) {
        val current = placemark ?: return
        val places = mutableListOf<String?>(current.name)
        if (current.description.length in 1..100) {
            places.add(current.description)
        }
        places.add(placemarkAnnotation?.note)
        places.add(_binding?.addressText?.text?.toString())
        with(current.coordinates) {
            places.add(this.toString())
            places.add(
                Location.convert(latitude.toDouble(), Location.FORMAT_DEGREES) +
                    ' ' +
                    Location.convert(longitude.toDouble(), Location.FORMAT_DEGREES)
            )
            places.add(
                Location.convert(latitude.toDouble(), Location.FORMAT_MINUTES) +
                    ' ' +
                    Location.convert(longitude.toDouble(), Location.FORMAT_MINUTES)
            )
            places.add(
                Location.convert(latitude.toDouble(), Location.FORMAT_SECONDS) +
                    ' ' +
                    Location.convert(longitude.toDouble(), Location.FORMAT_SECONDS)
            )
            places.add(OpenLocationCode.encode(latitude.toDouble(), longitude.toDouble()))
        }
        val cleanPlaces = places.filterNotNull().filter { it.isNotBlank() }.distinct()
        if (cleanPlaces.isEmpty()) return

        AlertDialog.Builder(view.context)
            .setTitle(getString(R.string.share))
            .setItems(cleanPlaces.toTypedArray()) { dialog, which ->
                dialog.tryDismiss()
                try {
                    val text = cleanPlaces[which]
                    var intent = Intent(Intent.ACTION_SEND)
                    intent.type = "text/plain"
                    intent.putExtra(Intent.EXTRA_TEXT, text)
                    intent = Intent.createChooser(intent, text)
                    requireContext().startActivity(intent)
                } catch (e: Exception) {
                    Log.e(PlacemarkDetailActivity::class.java.simpleName, "Error on share", e)
                    context?.showToast(e)
                }
            }
            .show()
    }

    fun resetStarFabIcon(starFab: FloatingActionButton) {
        val drawable = if (placemarkAnnotation?.flagged == true) {
            R.drawable.ic_bookmark_white
        } else {
            R.drawable.ic_bookmark_border_white
        }
        starFab.setImageDrawable(ContextCompat.getDrawable(requireContext(), drawable))
    }

    fun onStarClick(starFab: FloatingActionButton) {
        toggleFavourite()
        resetStarFabIcon(starFab)
    }

    private fun saveData() {
        if (!daoOpen) return
        val b = _binding ?: return
        placemarkAnnotation?.apply {
            note = b.noteText.text?.toString().orEmpty()
            placemarkDao.update(this)
        }
    }

    companion object {
        const val ARG_PLACEMARK_ID = "placemarkId"
    }
}
