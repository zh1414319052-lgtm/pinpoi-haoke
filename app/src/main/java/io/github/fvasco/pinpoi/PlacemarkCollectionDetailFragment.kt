package io.github.fvasco.pinpoi

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.drawable.DrawableCompat
import androidx.fragment.app.Fragment
import io.github.fvasco.pinpoi.dao.PlacemarkCollectionDao
import io.github.fvasco.pinpoi.dao.PlacemarkDao
import io.github.fvasco.pinpoi.dao.use
import io.github.fvasco.pinpoi.databinding.PlacemarkcollectionDetailBinding
import io.github.fvasco.pinpoi.importer.FileFormatFilter
import io.github.fvasco.pinpoi.importer.ImportMode
import io.github.fvasco.pinpoi.importer.ImportPreviewResult
import io.github.fvasco.pinpoi.importer.ImporterFacade
import io.github.fvasco.pinpoi.model.Placemark
import io.github.fvasco.pinpoi.model.PlacemarkCollection
import io.github.fvasco.pinpoi.util.BulkTextParser
import io.github.fvasco.pinpoi.util.CollectionColorStore
import io.github.fvasco.pinpoi.util.DismissOnClickListener
import io.github.fvasco.pinpoi.util.ExportFormat
import io.github.fvasco.pinpoi.util.PlacemarkEditorDialog
import io.github.fvasco.pinpoi.util.PlacemarkExporter
import io.github.fvasco.pinpoi.util.PrimaryLanguageHelper
import io.github.fvasco.pinpoi.util.ProgressDialog
import io.github.fvasco.pinpoi.util.doAsync
import io.github.fvasco.pinpoi.util.runOnUiThread
import io.github.fvasco.pinpoi.util.showLongToast
import io.github.fvasco.pinpoi.util.showProgressDialog
import io.github.fvasco.pinpoi.util.showToast
import io.github.fvasco.pinpoi.util.tryDismiss
import java.io.IOException
import java.text.DecimalFormat

/**
 * Fragment representing a single Placemark Collection detail, previewed import,
 * bulk text import, manual POI addition, export, and custom pin color settings.
 */
class PlacemarkCollectionDetailFragment : Fragment() {

    private var _binding: PlacemarkcollectionDetailBinding? = null
    private val binding get() = _binding!!
    private lateinit var placemarkCollectionDao: PlacemarkCollectionDao
    private var daoOpen: Boolean = false
    private var pendingExportFormat: ExportFormat? = null
    lateinit var placemarkCollection: PlacemarkCollection
        private set

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = PlacemarkcollectionDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        placemarkCollectionDao = PlacemarkCollectionDao(requireContext().applicationContext)
        placemarkCollectionDao.open()
        daoOpen = true

        val args = arguments
        val targetId = savedInstanceState?.getLong(ARG_PLACEMARK_COLLECTION_ID)
            ?: args?.getLong(ARG_PLACEMARK_COLLECTION_ID, 0L)
            ?: 0L

        placemarkCollection = if (targetId > 0L) {
            placemarkCollectionDao.findPlacemarkCollectionById(targetId) ?: PlacemarkCollection()
        } else {
            PlacemarkCollection()
        }

        binding.fileFormatFilterButton.setOnClickListener { openFileFormatFilterChooser() }
        binding.pasteTextImportButton.setOnClickListener { showBulkTextImportDialog() }
        binding.addManualPoiButton.setOnClickListener { openAddManualPoiDialog() }
        binding.pinColorButton.setOnClickListener { openColorChooser() }
    }

    override fun onStart() {
        super.onStart()
        binding.categoryText.setAdapter(
            ArrayAdapter(
                requireContext(),
                android.R.layout.simple_dropdown_item_1line,
                placemarkCollectionDao.findAllPlacemarkCollectionCategory()
            )
        )

        binding.descriptionText.setText(placemarkCollection.description)
        binding.sourceText.setText(placemarkCollection.source)
        binding.categoryText.setText(placemarkCollection.category)
        binding.fileFormatFilterButton.text = getString(placemarkCollection.fileFormatFilter.labelRes)
        showUpdatedCollectionInfo()
        refreshPinColorUi()
    }

    override fun onPause() {
        savePlacemarkCollection()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(ARG_PLACEMARK_COLLECTION_ID, placemarkCollection.id)
    }

    override fun onDestroyView() {
        savePlacemarkCollection()
        if (daoOpen) {
            placemarkCollectionDao.close()
            daoOpen = false
        }
        _binding = null
        super.onDestroyView()
    }

    fun savePlacemarkCollection() {
        if (!daoOpen) return
        val b = _binding ?: return
        placemarkCollection.description = b.descriptionText.text?.toString().orEmpty()
        placemarkCollection.source = b.sourceText.text?.toString().orEmpty().trim()
        placemarkCollection.category = b.categoryText.text?.toString().orEmpty()

        try {
            if (placemarkCollection.id == 0L) {
                placemarkCollectionDao.insert(placemarkCollection)
            } else {
                placemarkCollectionDao.update(placemarkCollection)
            }
        } catch (e: Exception) {
            Log.e(
                PlacemarkCollectionDetailFragment::class.java.simpleName,
                "savePlacemarkCollection",
                e
            )
            Toast.makeText(activity, R.string.validation_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUpdatedCollectionInfo() {
        val b = _binding ?: return
        b.collectionNameText.text = placemarkCollection.name
        val poiCount = placemarkCollection.poiCount
        b.poiCountText.text = if (poiCount == 0) {
            getString(R.string.poi_count_empty)
        } else {
            getString(R.string.poi_count, poiCount)
        }
        if (poiCount == 0 || placemarkCollection.lastUpdate <= 0L) {
            b.lastUpdateText.visibility = View.GONE
        } else {
            b.lastUpdateText.visibility = View.VISIBLE
            b.lastUpdateText.text = getString(
                R.string.last_update,
                PrimaryLanguageHelper.formatDateTime(placemarkCollection.lastUpdate)
            )
        }
    }

    private fun refreshPinColorUi() {
        val ctx = context ?: return
        val b = _binding ?: return
        val option = CollectionColorStore.getOption(ctx, placemarkCollection.id)
        b.pinColorButton.text = getString(option.labelRes)
        val colorInt = CollectionColorStore.resolveColor(ctx, placemarkCollection.id, placemarkCollection.name)
        b.colorPreviewDot.background?.mutate()?.let { bg ->
            DrawableCompat.setTint(bg, colorInt)
            b.colorPreviewDot.background = bg
        }
    }

    private fun openColorChooser() {
        val ctx = context ?: return
        savePlacemarkCollection()
        val options = CollectionColorStore.OPTIONS
        val current = CollectionColorStore.getOption(ctx, placemarkCollection.id)
        val checked = options.indexOf(current).coerceAtLeast(0)
        val labels = options.map { getString(it.labelRes) }.toTypedArray()
        AlertDialog.Builder(ctx)
            .setTitle(R.string.pin_color)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.tryDismiss()
                CollectionColorStore.setOption(ctx, placemarkCollection.id, options[which])
                refreshPinColorUi()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openAddManualPoiDialog() {
        val ctx = context ?: return
        savePlacemarkCollection()
        PlacemarkEditorDialog.showAddDialog(
            context = ctx,
            fixedCollectionId = placemarkCollection.id
        ) {
            placemarkCollectionDao.findPlacemarkCollectionById(placemarkCollection.id)?.let { fresh ->
                placemarkCollection.poiCount = fresh.poiCount
                placemarkCollection.lastUpdate = fresh.lastUpdate
            }
            showUpdatedCollectionInfo()
        }
    }

    fun showExportCollectionDialog() {
        val ctx = context ?: return
        savePlacemarkCollection()
        if (placemarkCollection.poiCount <= 0) {
            showLongToast(R.string.export_empty, ctx)
            return
        }
        val formats = ExportFormat.values()
        val labels = formats.map { getString(it.labelRes) }.toTypedArray()
        AlertDialog.Builder(ctx)
            .setTitle(R.string.export_format_title)
            .setItems(labels) { dialog, which ->
                dialog.tryDismiss()
                showExportDestinationDialog(formats[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showExportDestinationDialog(format: ExportFormat) {
        val ctx = context ?: return
        val actions = arrayOf(
            getString(R.string.export_action_share),
            getString(R.string.export_action_save)
        )
        AlertDialog.Builder(ctx)
            .setTitle(R.string.action_export_collection)
            .setItems(actions) { dialog, which ->
                dialog.tryDismiss()
                if (which == 0) {
                    exportCollectionAndShare(format)
                } else {
                    pendingExportFormat = format
                    val safeName = PlacemarkExporter.sanitizeFileName(placemarkCollection.name).ifBlank { "pinpoi" }
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = format.mimeType
                        putExtra(Intent.EXTRA_TITLE, "$safeName.${format.extension}")
                        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, EXPORT_COLLECTION_RESULT_ID)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun exportCollectionAndShare(format: ExportFormat) {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        ctx.showProgressDialog(getString(R.string.action_export_collection), ctx) {
            val placemarks = PlacemarkDao(appCtx).use {
                it.findAllPlacemarkByCollectionId(placemarkCollection.id)
            }
            if (placemarks.isEmpty()) {
                runOnUiThread { showLongToast(R.string.export_empty, context) }
                return@showProgressDialog
            }
            runOnUiThread {
                val safeCtx = context ?: return@runOnUiThread
                runCatching {
                    PlacemarkExporter.exportAndShare(safeCtx, placemarks, placemarkCollection.name, format)
                }.onFailure { err ->
                    safeCtx.showToast(err)
                }
            }
        }
    }

    private fun exportCollectionToUri(uri: Uri, format: ExportFormat) {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        ctx.showProgressDialog(getString(R.string.action_export_collection), ctx) {
            val placemarks = PlacemarkDao(appCtx).use {
                it.findAllPlacemarkByCollectionId(placemarkCollection.id)
            }
            if (placemarks.isEmpty()) {
                runOnUiThread { showLongToast(R.string.export_empty, context) }
                return@showProgressDialog
            }
            val outputStream = appCtx.contentResolver.openOutputStream(uri)
                ?: throw IOException("Cannot write export file")
            outputStream.use { os ->
                PlacemarkExporter.exportToStream(placemarks, placemarkCollection.name, format, os)
            }
            runOnUiThread {
                context?.let {
                    showLongToast(getString(R.string.export_success, placemarks.size), it)
                }
            }
        }
    }

    private fun showBulkTextImportDialog() {
        val ctx = context ?: return
        savePlacemarkCollection()
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val editText = EditText(ctx).apply {
            hint = getString(R.string.paste_text_dialog_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
            minLines = 6
            maxLines = 12
        }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(editText)
        }
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val builder = AlertDialog.Builder(ctx)
            .setTitle(R.string.paste_text_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.parse_and_preview, null)
            .setNegativeButton(R.string.cancel, DismissOnClickListener)

        if (clipboard?.hasPrimaryClip() == true) {
            builder.setNeutralButton(R.string.paste_clipboard, null)
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                val clip = clipboard?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(ctx)
                    ?.toString()
                    .orEmpty()
                if (clip.isNotBlank()) {
                    editText.setText(clip)
                    editText.setSelection(clip.length)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = editText.text.toString()
                val parsed = BulkTextParser.parse(raw, placemarkCollection.fileFormatFilter)
                if (parsed.isEmpty()) {
                    showLongToast(R.string.import_preview_empty, ctx)
                } else {
                    dialog.tryDismiss()
                    showImportPreviewDialog(
                        formatLabel = getString(R.string.format_bulk_text),
                        totalCount = parsed.size,
                        samples = parsed.take(3),
                        onConfirm = { mode ->
                            commitBulkTextImport(parsed, mode)
                        },
                        onCancel = {}
                    )
                }
            }
        }
        dialog.show()
    }

    private fun commitBulkTextImport(parsed: List<Placemark>, mode: ImportMode) {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        val oldCount = placemarkCollection.poiCount
        ctx.showProgressDialog(getString(R.string.update, placemarkCollection.name), ctx) {
            val facade = ImporterFacade(appCtx)
            val (added, totalAfter) = facade.importPlacemarkList(placemarkCollection, parsed, mode)
            runOnUiThread {
                val safeCtx = context ?: return@runOnUiThread
                showImportResultToast(safeCtx, mode, added, totalAfter, oldCount)
                showUpdatedCollectionInfo()
            }
        }
    }

    private fun showImportPreviewDialog(
        formatLabel: String,
        totalCount: Int,
        samples: List<Placemark>,
        onConfirm: (ImportMode) -> Unit,
        onCancel: () -> Unit
    ) {
        val ctx = context ?: run {
            onCancel()
            return
        }
        if (totalCount <= 0) {
            onCancel()
            AlertDialog.Builder(ctx)
                .setTitle(R.string.import_preview_title)
                .setMessage(R.string.import_preview_empty)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }

        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val sampleLines = samples.mapIndexed { idx, p ->
            "${idx + 1}. ${p.name} (${p.coordinates})"
        }.joinToString("\n")
        val summaryText = getString(R.string.import_preview_summary, formatLabel, totalCount, sampleLines)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val msgView = TextView(ctx).apply {
            text = summaryText
            textSize = 14f
        }
        root.addView(msgView)

        var replaceRadio: RadioButton? = null
        var appendRadio: RadioButton? = null
        if (placemarkCollection.poiCount > 0) {
            val radioGroup = RadioGroup(ctx).apply {
                orientation = RadioGroup.VERTICAL
                setPadding(0, (12 * density).toInt(), 0, 0)
            }
            replaceRadio = RadioButton(ctx).apply {
                id = View.generateViewId()
                text = getString(R.string.import_mode_replace)
            }
            appendRadio = RadioButton(ctx).apply {
                id = View.generateViewId()
                text = getString(R.string.import_mode_append)
                isChecked = true
            }
            radioGroup.addView(appendRadio)
            radioGroup.addView(replaceRadio)
            root.addView(radioGroup)
        }

        val scroll = ScrollView(ctx).apply { addView(root) }
        var confirmed = false
        AlertDialog.Builder(ctx)
            .setTitle(R.string.import_preview_title)
            .setView(scroll)
            .setPositiveButton(R.string.import_confirm) { dialog, _ ->
                confirmed = true
                dialog.tryDismiss()
                val mode = if (appendRadio?.isChecked == true) ImportMode.APPEND else ImportMode.REPLACE
                onConfirm(mode)
            }
            .setNegativeButton(R.string.cancel) { dialog, _ ->
                dialog.tryDismiss()
                onCancel()
            }
            .setOnDismissListener {
                if (!confirmed) onCancel()
            }
            .show()
    }

    private fun showImportResultToast(
        ctx: Context,
        mode: ImportMode,
        addedOrImported: Int,
        totalAfter: Int,
        oldCount: Int
    ) {
        val msg = when {
            mode == ImportMode.APPEND && addedOrImported == 0 ->
                getString(R.string.import_append_none_new, totalAfter)

            mode == ImportMode.APPEND ->
                getString(R.string.import_append_success, addedOrImported, totalAfter)

            totalAfter == 0 ->
                getString(
                    R.string.error_update,
                    placemarkCollection.name,
                    getString(R.string.n_placemarks_found, 0)
                )

            else ->
                getString(
                    R.string.update_collection_success,
                    totalAfter,
                    DecimalFormat("+0;-0").format(totalAfter - oldCount)
                )
        }
        showLongToast(msg, ctx)
    }

    fun updatePlacemarkCollection() {
        savePlacemarkCollection()
        val source = placemarkCollection.source.trim()
        if (source.isEmpty()) {
            showLongToast(R.string.error_source_empty, context)
            return
        }
        val progressDialog = ProgressDialog(requireContext())
        val appCtx = requireContext().applicationContext
        doAsync { updatePlacemarkCollectionImpl(progressDialog, appCtx) }
    }

    private fun updatePlacemarkCollectionImpl(
        progressDialog: ProgressDialog,
        appContext: Context
    ) {
        try {
            progressDialog.setTitle(getString(R.string.update, placemarkCollection.name))
            val oldCount = placemarkCollection.poiCount
            val importerFacade = ImporterFacade(appContext)
            importerFacade.setProgressDialog(progressDialog)
            importerFacade.setProgressDialogMessageFormat(getString(R.string.poi_count))
            importerFacade.fileFormatFilter = placemarkCollection.fileFormatFilter
            val count = importerFacade.importPlacemarks(placemarkCollection, appContext, ImportMode.REPLACE)

            runOnUiThread {
                val ctx = context ?: return@runOnUiThread
                showImportResultToast(ctx, ImportMode.REPLACE, count, placemarkCollection.poiCount, oldCount)
            }
        } catch (e: SecurityException) {
            Log.e(
                PlacemarkCollectionDetailFragment::class.java.simpleName,
                "Permission expired on local URI",
                e
            )
            runOnUiThread {
                val ctx = context ?: return@runOnUiThread
                AlertDialog.Builder(ctx)
                    .setMessage(R.string.local_file_reimport_unavailable)
                    .setPositiveButton(R.string.ok, null)
                    .show()
            }
        } catch (e: Exception) {
            Log.e(
                PlacemarkCollectionDetailFragment::class.java.simpleName,
                "updatePlacemarkCollection",
                e
            )
            runOnUiThread {
                val ctx = context ?: return@runOnUiThread
                val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                AlertDialog.Builder(ctx)
                    .setTitle(R.string.title_placemarkcollection_detail)
                    .setMessage(getString(R.string.error_update, placemarkCollection.name, detail))
                    .setPositiveButton(R.string.ok, null)
                    .show()
            }
        } finally {
            runOnUiThread {
                if (isAdded && _binding != null) {
                    showUpdatedCollectionInfo()
                }
            }
        }
    }

    private fun previewAndImportSelectedFile(uri: Uri) {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        val progressDialog = ProgressDialog(ctx)
        progressDialog.setTitle(getString(R.string.update, placemarkCollection.name))
        progressDialog.show()

        doAsync {
            try {
                val facade = ImporterFacade(appCtx)
                facade.fileFormatFilter = placemarkCollection.fileFormatFilter
                val preview: ImportPreviewResult = facade.previewFromUri(placemarkCollection.id, uri, appCtx)
                runOnUiThread {
                    progressDialog.tryDismiss()
                    if (!isAdded || _binding == null) {
                        preview.stagedFile?.delete()
                        return@runOnUiThread
                    }
                    showImportPreviewDialog(
                        formatLabel = preview.formatLabel,
                        totalCount = preview.totalCount,
                        samples = preview.samplePlacemarks,
                        onConfirm = { mode ->
                            commitStagedFileImport(preview, mode)
                        },
                        onCancel = {
                            preview.stagedFile?.delete()
                        }
                    )
                }
            } catch (e: Exception) {
                Log.e(PlacemarkCollectionDetailFragment::class.java.simpleName, "previewFromUri", e)
                runOnUiThread {
                    progressDialog.tryDismiss()
                    val safeCtx = context ?: return@runOnUiThread
                    val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                    AlertDialog.Builder(safeCtx)
                        .setTitle(R.string.title_placemarkcollection_detail)
                        .setMessage(getString(R.string.error_update, placemarkCollection.name, detail))
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun commitStagedFileImport(preview: ImportPreviewResult, mode: ImportMode) {
        val stagedFile = preview.stagedFile ?: return
        val ctx = context ?: run {
            stagedFile.delete()
            return
        }
        val appCtx = ctx.applicationContext
        val oldCount = placemarkCollection.poiCount
        ctx.showProgressDialog(getString(R.string.update, placemarkCollection.name), ctx) {
            try {
                val facade = ImporterFacade(appCtx)
                facade.fileFormatFilter = placemarkCollection.fileFormatFilter
                val (added, totalAfter) = facade.importStagedFile(
                    placemarkCollection = placemarkCollection,
                    stagedFile = stagedFile,
                    resourceHint = preview.resourceHint,
                    mimeType = preview.mimeType,
                    mode = mode,
                    context = appCtx
                )
                runOnUiThread {
                    val safeCtx = context ?: return@runOnUiThread
                    showImportResultToast(safeCtx, mode, added, totalAfter, oldCount)
                    showUpdatedCollectionInfo()
                }
            } catch (e: Exception) {
                Log.e(PlacemarkCollectionDetailFragment::class.java.simpleName, "commitStagedFileImport", e)
                runOnUiThread {
                    val safeCtx = context ?: return@runOnUiThread
                    val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                    AlertDialog.Builder(safeCtx)
                        .setTitle(R.string.title_placemarkcollection_detail)
                        .setMessage(getString(R.string.error_update, placemarkCollection.name, detail))
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
            }
        }
    }

    fun renamePlacemarkCollection(newPlacemarkCollectionName: String) {
        val trimmed = newPlacemarkCollectionName.trim()
        if (trimmed.isEmpty()) {
            showLongToast(R.string.error_rename_duplicate, context)
            return
        }
        if (trimmed == placemarkCollection.name) return

        if (placemarkCollectionDao.findPlacemarkCollectionByName(trimmed) != null) {
            showLongToast(R.string.error_rename_duplicate, context)
            return
        }
        placemarkCollection.name = trimmed
        try {
            savePlacemarkCollection()
        } catch (e: Exception) {
            context?.showToast(e)
        } finally {
            showUpdatedCollectionInfo()
        }
    }

    fun deletePlacemarkCollection() {
        val appCtx = requireContext().applicationContext
        PlacemarkDao(appCtx).use { placemarkDao ->
            placemarkDao.deleteByCollectionId(placemarkCollection.id)
        }
        CollectionColorStore.removeColor(appCtx, placemarkCollection.id)
        placemarkCollectionDao.delete(placemarkCollection)
    }

    fun openFileFormatFilterChooser() {
        val ctx = context ?: return
        val values = FileFormatFilter.values()
        val labels = values.map { getString(it.labelRes) }.toTypedArray()
        val checked = values.indexOf(placemarkCollection.fileFormatFilter).coerceAtLeast(0)
        AlertDialog.Builder(ctx)
            .setTitle(getString(R.string.fileFormatFilter))
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.tryDismiss()
                setFileFormatFilter(values[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun setFileFormatFilter(fileFormatFilter: FileFormatFilter) {
        placemarkCollection.fileFormatFilter = fileFormatFilter
        _binding?.fileFormatFilterButton?.text = getString(fileFormatFilter.labelRes)
    }

    fun openFileChooser() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, CHOOSE_FILE_RESULT_ID)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return

        val uri = data?.data ?: return
        when (requestCode) {
            CHOOSE_FILE_RESULT_ID -> {
                val ctx = context ?: return
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                binding.sourceText.setText(uri.toString())
                savePlacemarkCollection()
                previewAndImportSelectedFile(uri)
            }

            EXPORT_COLLECTION_RESULT_ID -> {
                val format = pendingExportFormat ?: ExportFormat.GPX
                pendingExportFormat = null
                exportCollectionToUri(uri, format)
            }
        }
    }

    fun pasteUrl(@Suppress("UNUSED_PARAMETER") view: View?) {
        val ctx = context ?: return
        val item = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.takeIf { it.hasPrimaryClip() }
            ?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
        val text = item?.coerceToText(ctx)?.toString()
        if (!text.isNullOrBlank()) {
            binding.sourceText.setText(text.trim())
        }
    }

    companion object {
        const val ARG_PLACEMARK_COLLECTION_ID = "placemarkCollectionId"
        private const val CHOOSE_FILE_RESULT_ID = 1
        private const val EXPORT_COLLECTION_RESULT_ID = 2
    }
}
