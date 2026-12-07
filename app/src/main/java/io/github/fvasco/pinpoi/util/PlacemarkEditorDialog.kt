package io.github.fvasco.pinpoi.util

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import io.github.fvasco.pinpoi.R
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.dao.PlacemarkDao
import io.github.fvasco.pinpoi.dao.use
import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.model.PlacemarkCollection
import java.util.Locale

/**
 * Shared dialog for manually adding a new POI or editing an existing POI.
 */
object PlacemarkEditorDialog {

    fun showAddDialog(
        context: Context,
        fixedCollectionId: Long? = null,
        initialLatitude: Double? = null,
        initialLongitude: Double? = null,
        onSaved: (Placemark) -> Unit
    ) {
        val collections = PlacemarkCollectionDao(context.applicationContext).use { dao ->
            val all = dao.findAllPlacemarkCollection()
            if (all.isEmpty()) {
                val defaultCollection = PlacemarkCollection(
                    name = context.getString(R.string.default_manual_collection_name)
                )
                dao.insert(defaultCollection)
                listOf(defaultCollection)
            } else {
                all
            }
        }
        showEditor(
            context = context,
            existing = null,
            collections = collections,
            fixedCollectionId = fixedCollectionId,
            initialLatitude = initialLatitude,
            initialLongitude = initialLongitude,
            onSaved = onSaved
        )
    }

    fun showEditDialog(
        context: Context,
        existing: Placemark,
        onSaved: (Placemark) -> Unit
    ) {
        showEditor(
            context = context,
            existing = existing,
            collections = emptyList(),
            fixedCollectionId = existing.collectionId,
            initialLatitude = existing.coordinates.latitude.toDouble(),
            initialLongitude = existing.coordinates.longitude.toDouble(),
            onSaved = onSaved
        )
    }

    private fun showEditor(
        context: Context,
        existing: Placemark?,
        collections: List<PlacemarkCollection>,
        fixedCollectionId: Long?,
        initialLatitude: Double?,
        initialLongitude: Double?,
        onSaved: (Placemark) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val gap = (8 * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        var collectionSpinner: Spinner? = null
        if (existing == null && fixedCollectionId == null && collections.isNotEmpty()) {
            val label = TextView(context).apply {
                text = context.getString(R.string.select_target_collection)
                textSize = 13f
            }
            root.addView(label)
            collectionSpinner = Spinner(context).apply {
                val names = collections.map {
                    if (it.category.isBlank()) it.name else "${it.category} / ${it.name}"
                }
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, names)
            }
            root.addView(collectionSpinner)
        }

        val nameInput = EditText(context).apply {
            hint = context.getString(R.string.poi_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(existing?.name.orEmpty())
        }
        root.addView(nameInput)

        val coordRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, gap, 0, 0)
        }
        val latInput = EditText(context).apply {
            hint = context.getString(R.string.latitude)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = gap / 2
            }
            if (initialLatitude != null && !initialLatitude.isNaN()) {
                setText(String.format(Locale.US, "%.6f", initialLatitude))
            }
        }
        val lonInput = EditText(context).apply {
            hint = context.getString(R.string.longitude)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = gap / 2
            }
            if (initialLongitude != null && !initialLongitude.isNaN()) {
                setText(String.format(Locale.US, "%.6f", initialLongitude))
            }
        }
        coordRow.addView(latInput)
        coordRow.addView(lonInput)
        root.addView(coordRow)

        val descInput = EditText(context).apply {
            hint = context.getString(R.string.poi_description_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 5
            setText(existing?.description.orEmpty())
        }
        root.addView(descInput)

        val scroll = ScrollView(context).apply { addView(root) }

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val builder = AlertDialog.Builder(context)
            .setTitle(if (existing == null) R.string.action_add_poi else R.string.action_edit_poi)
            .setView(scroll)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, DismissOnClickListener)

        if (clipboard?.hasPrimaryClip() == true) {
            builder.setNeutralButton(R.string.paste_coords_hint, null)
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                val clip = clipboard?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(context)
                    ?.toString()
                    .orEmpty()
                val parsed = parseCoordinatesText(clip)
                if (parsed != null) {
                    latInput.setText(parsed.first)
                    lonInput.setText(parsed.second)
                } else {
                    showToast(R.string.validation_error, context)
                }
            }

            val saveBtn: Button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                val name = nameInput.text.toString().trim()
                val lat = latInput.text.toString().trim().replace(',', '.').toFloatOrNull()
                val lon = lonInput.text.toString().trim().replace(',', '.').toFloatOrNull()
                if (name.isBlank() || lat == null || lon == null || lat !in -90f..90f || lon !in -180f..180f) {
                    showToast(R.string.validation_error, context)
                    return@setOnClickListener
                }
                val desc = descInput.text.toString().trim()
                val targetColId = fixedCollectionId
                    ?: collections.getOrNull(collectionSpinner?.selectedItemPosition ?: 0)?.id
                    ?: return@setOnClickListener

                val appCtx = context.applicationContext
                if (existing == null) {
                    val newPlacemark = Placemark(
                        coordinates = Coordinates(lat, lon),
                        name = name,
                        description = desc,
                        collectionId = targetColId
                    )
                    val newId = PlacemarkDao(appCtx).use { dao ->
                        dao.insertAndReturnId(newPlacemark)
                    }
                    if (newId <= 0L) {
                        showLongToast(R.string.poi_save_duplicate, context)
                        return@setOnClickListener
                    }
                    newPlacemark.id = newId
                    syncCollectionCount(appCtx, targetColId)
                    dialog.tryDismiss()
                    showToast(R.string.poi_saved, context)
                    onSaved(newPlacemark)
                } else {
                    val updated = Placemark(
                        id = existing.id,
                        coordinates = Coordinates(lat, lon),
                        name = name,
                        description = desc,
                        collectionId = existing.collectionId
                    )
                    val rows = PlacemarkDao(appCtx).use { dao ->
                        dao.updatePlacemark(updated)
                    }
                    if (rows <= 0) {
                        showLongToast(R.string.poi_save_duplicate, context)
                        return@setOnClickListener
                    }
                    syncCollectionCount(appCtx, existing.collectionId)
                    dialog.tryDismiss()
                    showToast(R.string.poi_saved, context)
                    onSaved(updated)
                }
            }
        }
        dialog.show()
    }

    fun syncCollectionCount(appContext: Context, collectionId: Long) {
        val count = PlacemarkDao(appContext).use { it.countByCollectionId(collectionId) }
        PlacemarkCollectionDao(appContext).use { colDao ->
            colDao.findPlacemarkCollectionById(collectionId)?.let { col ->
                col.poiCount = count
                col.lastUpdate = System.currentTimeMillis()
                colDao.update(col)
            }
        }
    }
}
