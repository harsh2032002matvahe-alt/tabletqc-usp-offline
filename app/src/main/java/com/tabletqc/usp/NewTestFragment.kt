package com.tabletqc.usp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tabletqc.usp.databinding.FragmentNewTestBinding
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.UUID

private data class EditableWeightCheck(
    val id: String = UUID.randomUUID().toString(),
    var label: String,
    var weightUnit: String = "mg",
    val weightStrings: MutableList<String> = mutableListOf(),
    var photoBitmap: Bitmap? = null,
    var existingPhotoPath: String? = null,
    var photoDirty: Boolean = false,
    var rawOcrText: String = "",
    var metadataHints: ParsedMetadataHints? = null,
    var ocrNote: String? = null
)

class NewTestFragment : Fragment() {

    private var _binding: FragmentNewTestBinding? = null
    private val binding get() = _binding!!

    private lateinit var db: DatabaseHelper

    // Multiple Weight Variation checks within one batch
    private val weightChecks = mutableListOf<EditableWeightCheck>()
    private var activeCheckIndex: Int = 0
    private var suppressingLabelWatcher = false
    private var suppressingUnitToggle = false
    private val rowDevViews = mutableListOf<TextView>()

    private var friUnit: String = "g"

    // Indent / BMR / Label photo state
    private var docPhotoBitmap: Bitmap? = null
    private var docCameraOutputUri: Uri? = null
    private var lastDocRawOcrText: String = ""
    private var lastDocHints: ParsedMetadataHints? = null

    private var sheetCameraOutputUri: Uri? = null

    private var editingRecordId: Long = 0L
    private var editingCreatedAt: Long = 0L

    private val currentCheck: EditableWeightCheck
        get() {
            if (weightChecks.isEmpty()) {
                weightChecks.add(EditableWeightCheck(label = defaultLabelFor(0)))
                activeCheckIndex = 0
            }
            if (activeCheckIndex !in weightChecks.indices) activeCheckIndex = 0
            return weightChecks[activeCheckIndex]
        }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) processSelectedSheetPhoto(uri)
    }

    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = sheetCameraOutputUri
        if (success && uri != null) processSelectedSheetPhoto(uri)
    }

    private val pickDocImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) processDocPhoto(uri)
    }

    private val takeDocPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = docCameraOutputUri
        if (success && uri != null) processDocPhoto(uri)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNewTestBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        db = DatabaseHelper(requireContext())

        if (weightChecks.isEmpty()) {
            weightChecks.add(EditableWeightCheck(label = defaultLabelFor(0)))
        }

        setupDropdowns()
        setupDatePickers()
        setupListeners()
        syncActiveCheckToUi(rebuildChips = true)
        recalculateAll()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun defaultLabelFor(index: Int): String = when (index) {
        0 -> "Check 1 (Start)"
        1 -> "Check 2 (Middle)"
        2 -> "Check 3 (End)"
        else -> "Check ${index + 1}"
    }

    private fun setupDropdowns() {
        val dtUnits = arrayOf("min", "sec", "min:sec")
        binding.actDtUnit.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, dtUnits)
        )
        binding.actDtUnit.setText("min", false)

        val hUnits = arrayOf("N", "kp", "kg/cm²", "SC")
        binding.actHardnessUnit.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, hUnits)
        )
        binding.actHardnessUnit.setText("N", false)

        val tUnits = arrayOf("mm", "cm")
        binding.actThicknessUnit.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, tUnits)
        )
        binding.actThicknessUnit.setText("mm", false)
    }

    private fun setupDatePickers() {
        binding.tilMfgDate.setEndIconOnClickListener {
            showMonthYearPicker("Select MFG Date", binding.etMfgDate.text?.toString().orEmpty()) { formatted ->
                binding.etMfgDate.setText(formatted)
            }
        }
        binding.tilExpDate.setEndIconOnClickListener {
            showMonthYearPicker("Select EXP Date", binding.etExpDate.text?.toString().orEmpty()) { formatted ->
                binding.etExpDate.setText(formatted)
            }
        }
    }

    private fun showMonthYearPicker(title: String, currentValue: String, onPicked: (String) -> Unit) {
        val cal = Calendar.getInstance()
        var initialMonth = cal.get(Calendar.MONTH) + 1
        var initialYear = cal.get(Calendar.YEAR)

        val normalized = BatchDocOcrParser.normalizeDate(currentValue)
        Regex("""^(\d{2})/(\d{4})$""").find(normalized)?.let { m ->
            val parsedM = m.groupValues[1].toIntOrNull()
            val parsedY = m.groupValues[2].toIntOrNull()
            if (parsedM != null && parsedM in 1..12) initialMonth = parsedM
            if (parsedY != null && parsedY in 2010..2050) initialYear = parsedY
        }

        val months = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(pad, pad, pad, pad / 2)
        }

        val monthPicker = NumberPicker(requireContext()).apply {
            minValue = 1
            maxValue = 12
            displayedValues = months
            value = initialMonth
            wrapSelectorWheel = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (12 * density).toInt()
            }
        }

        val yearPicker = NumberPicker(requireContext()).apply {
            minValue = 2010
            maxValue = 2050
            value = initialYear.coerceIn(2010, 2050)
            wrapSelectorWheel = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (12 * density).toInt()
            }
        }

        row.addView(monthPicker)
        row.addView(yearPicker)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(row)
            .setPositiveButton("Set") { _, _ ->
                onPicked(String.format(Locale.US, "%02d/%04d", monthPicker.value, yearPicker.value))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupListeners() {
        // Target / BMR Avg Weight live watcher
        binding.etTargetAvgWt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                recalculateAll()
            }
        })

        // Multi-check controls
        binding.btnAddWvCheck.setOnClickListener {
            val newIdx = weightChecks.size
            weightChecks.add(EditableWeightCheck(label = defaultLabelFor(newIdx)))
            activeCheckIndex = newIdx
            syncActiveCheckToUi(rebuildChips = true)
            recalculateAll()
            Toast.makeText(
                requireContext(),
                "Added ${currentCheck.label}",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.etCheckLabel.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (suppressingLabelWatcher) return
                currentCheck.label = s?.toString()?.trim().orEmpty().ifBlank { defaultLabelFor(activeCheckIndex) }
                refreshCheckChipLabels()
            }
        })

        binding.btnRemoveWvCheck.setOnClickListener {
            if (weightChecks.size <= 1) return@setOnClickListener
            val label = currentCheck.label
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Remove $label?")
                .setMessage("Delete this weight variation check and its weights from the current batch?")
                .setPositiveButton("Remove") { _, _ ->
                    weightChecks.removeAt(activeCheckIndex)
                    activeCheckIndex = (activeCheckIndex - 1).coerceAtLeast(0)
                    syncActiveCheckToUi(rebuildChips = true)
                    recalculateAll()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Indent / BMR / Label photo scan
        binding.btnPickDocPhoto.setOnClickListener { pickDocImageLauncher.launch("image/*") }

        binding.btnTakeDocPhoto.setOnClickListener {
            val photoFile = ImageUtils.createCameraPhotoFile(requireContext())
            val uri = FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                photoFile
            )
            docCameraOutputUri = uri
            runCatching { takeDocPhotoLauncher.launch(uri) }
                .onFailure {
                    Toast.makeText(
                        requireContext(),
                        "Camera unavailable. Please use Label / BMR Photo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }

        binding.ivDocPreview.setOnClickListener {
            docPhotoBitmap?.let { UiHelpers.showPhotoDialog(requireContext(), it) }
        }

        binding.btnDocRotatePhoto.setOnClickListener {
            val bmp = docPhotoBitmap ?: return@setOnClickListener
            val rotated = ImageUtils.rotateBitmap(bmp, 90f)
            docPhotoBitmap = rotated
            binding.ivDocPreview.setImageBitmap(rotated)
            runDocOcrOnBitmap(rotated)
        }

        binding.btnRemoveDocPhoto.setOnClickListener {
            docPhotoBitmap = null
            lastDocRawOcrText = ""
            lastDocHints = null
            binding.layoutDocPhotoPreview.visibility = View.GONE
            binding.layoutDocOcrLoading.visibility = View.GONE
            binding.btnDocReviewApply.visibility = View.GONE
        }

        binding.btnDocReviewApply.setOnClickListener {
            lastDocHints?.let { showMetadataHintsDialog(it, "Detected Indent / BMR / Label Info") }
        }

        binding.btnDocViewRawOcr.setOnClickListener {
            showRawOcrDialog(lastDocRawOcrText, "Indent / BMR / Label OCR Text")
        }

        // Weight sheet photo scan (per active check)
        binding.btnPickPhoto.setOnClickListener { pickImageLauncher.launch("image/*") }

        binding.btnTakePhoto.setOnClickListener {
            val photoFile = ImageUtils.createCameraPhotoFile(requireContext())
            val uri = FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                photoFile
            )
            sheetCameraOutputUri = uri
            runCatching { takePhotoLauncher.launch(uri) }
                .onFailure {
                    Toast.makeText(
                        requireContext(),
                        "Camera unavailable. Please use Select Photo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }

        binding.ivSheetPreview.setOnClickListener {
            currentCheck.photoBitmap?.let { UiHelpers.showPhotoDialog(requireContext(), it) }
        }

        binding.btnRotatePhoto.setOnClickListener {
            val check = currentCheck
            val bmp = check.photoBitmap ?: return@setOnClickListener
            val rotated = ImageUtils.rotateBitmap(bmp, 90f)
            check.photoBitmap = rotated
            check.photoDirty = true
            binding.ivSheetPreview.setImageBitmap(rotated)
            runSheetOcrOnBitmap(check, rotated)
        }

        binding.btnRemovePhoto.setOnClickListener {
            val check = currentCheck
            check.photoBitmap = null
            check.existingPhotoPath = null
            check.photoDirty = false
            check.rawOcrText = ""
            check.metadataHints = null
            check.ocrNote = null
            binding.layoutPhotoPreview.visibility = View.GONE
            binding.btnApplyHints.visibility = View.GONE
            binding.tvWvNote.visibility = View.GONE
        }

        binding.btnViewRawOcr.setOnClickListener {
            showRawOcrDialog(currentCheck.rawOcrText, "${currentCheck.label} — OCR Text")
        }

        binding.btnApplyHints.setOnClickListener {
            currentCheck.metadataHints?.let { showMetadataHintsDialog(it, "Apply detected sheet info?") }
        }

        binding.toggleWeightUnit.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressingUnitToggle) return@addOnButtonCheckedListener
            val newUnit = if (checkedId == R.id.btnUnitG) "g" else "mg"
            if (newUnit != currentCheck.weightUnit) {
                currentCheck.weightUnit = newUnit
                binding.tvWeightColHeader.text = "Weight ($newUnit)"
                recalculateAll()
            }
        }

        binding.toggleFriUnit.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            friUnit = if (checkedId == R.id.btnFriUnitMg) "mg" else "g"
            recalculateAll()
        }

        val friWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { recalculateAll() }
        }
        binding.etFriInitial.addTextChangedListener(friWatcher)
        binding.etFriFinal.addTextChangedListener(friWatcher)
        binding.cbFriVisualOk.setOnCheckedChangeListener { _, _ -> recalculateAll() }

        binding.btnAddWeight.setOnClickListener {
            currentCheck.weightStrings.add("")
            rebuildWeightRows()
            recalculateAll()
            val lastIdx = binding.containerWeightRows.childCount - 1
            if (lastIdx >= 0) {
                binding.containerWeightRows.getChildAt(lastIdx)
                    ?.findViewById<EditText>(R.id.etRowWeight)
                    ?.requestFocus()
            }
        }

        binding.btnPasteWeights.setOnClickListener { showPasteWeightsDialog() }
        binding.btnSampleWeights.setOnClickListener { loadSampleData() }

        binding.btnClearWeights.setOnClickListener {
            val check = currentCheck
            if (check.weightStrings.isEmpty()) return@setOnClickListener
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear weights in ${check.label}?")
                .setMessage("Remove all ${check.weightStrings.size} tablet weight row(s) from this check?")
                .setPositiveButton("Clear") { _, _ ->
                    check.weightStrings.clear()
                    rebuildWeightRows()
                    recalculateAll()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnResetForm.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Reset form?")
                .setMessage("Clear all unsaved inputs on this screen?")
                .setPositiveButton("Reset") { _, _ -> resetForm() }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnCancelEdit.setOnClickListener { resetForm() }
        binding.btnSaveRecord.setOnClickListener { saveRecord() }
    }

    private fun rebuildCheckChips() {
        val group = binding.chipGroupWvChecks
        group.setOnCheckedStateChangeListener(null)
        group.removeAllViews()

        weightChecks.forEachIndexed { idx, check ->
            val chip = Chip(requireContext()).apply {
                id = View.generateViewId()
                isCheckable = true
                isCheckedIconVisible = false
                text = formatChipText(check)
                isChecked = (idx == activeCheckIndex)
                tag = idx
            }
            group.addView(chip)
        }

        group.setOnCheckedStateChangeListener { g, checkedIds ->
            val selectedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val chip = g.findViewById<Chip>(selectedId) ?: return@setOnCheckedStateChangeListener
            val idx = chip.tag as? Int ?: return@setOnCheckedStateChangeListener
            if (idx != activeCheckIndex && idx in weightChecks.indices) {
                activeCheckIndex = idx
                syncActiveCheckToUi(rebuildChips = false)
                recalculateAll()
            }
        }
    }

    private fun refreshCheckChipLabels() {
        val group = binding.chipGroupWvChecks
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? Chip ?: continue
            val idx = chip.tag as? Int ?: continue
            val check = weightChecks.getOrNull(idx) ?: continue
            chip.text = formatChipText(check)
        }
    }

    private fun formatChipText(check: EditableWeightCheck): String {
        val valid = getWeightsInMgFor(check)
        val res = UspCalculator.calculateWeightVariation(valid)
        return if (res == null) {
            check.label
        } else {
            val mark = if (res.status == QcStatus.PASS) "✓" else "✕"
            "${check.label} (${res.count}) $mark"
        }
    }

    private fun syncActiveCheckToUi(rebuildChips: Boolean) {
        val check = currentCheck
        if (rebuildChips) rebuildCheckChips() else refreshCheckChipLabels()

        suppressingLabelWatcher = true
        binding.etCheckLabel.setText(check.label)
        suppressingLabelWatcher = false

        binding.btnRemoveWvCheck.visibility = if (weightChecks.size > 1) View.VISIBLE else View.GONE

        suppressingUnitToggle = true
        binding.toggleWeightUnit.check(if (check.weightUnit == "g") R.id.btnUnitG else R.id.btnUnitMg)
        suppressingUnitToggle = false
        binding.tvWeightColHeader.text = "Weight (${check.weightUnit})"

        binding.layoutOcrLoading.visibility = View.GONE
        if (check.photoBitmap != null) {
            binding.ivSheetPreview.setImageBitmap(check.photoBitmap)
            binding.layoutPhotoPreview.visibility = View.VISIBLE
            binding.tvOcrSummary.text = if (check.rawOcrText.isNotBlank()) {
                val n = check.weightStrings.count { it.isNotBlank() }
                "OCR done • $n row(s) (${check.weightUnit})"
            } else {
                "Saved weight sheet photo"
            }
            binding.btnApplyHints.visibility =
                if (check.metadataHints?.let { hasAnyMetadataHint(it) } == true) View.VISIBLE else View.GONE
        } else {
            binding.layoutPhotoPreview.visibility = View.GONE
            binding.btnApplyHints.visibility = View.GONE
        }

        if (!check.ocrNote.isNullOrBlank()) {
            binding.tvWvNote.text = check.ocrNote
            binding.tvWvNote.visibility = View.VISIBLE
        } else {
            binding.tvWvNote.visibility = View.GONE
        }

        rebuildWeightRows()
    }

    // ==================== OCR: WEIGHT SHEET ====================

    private fun processSelectedSheetPhoto(uri: Uri) {
        val targetCheck = currentCheck
        binding.layoutOcrLoading.visibility = View.VISIBLE
        binding.layoutPhotoPreview.visibility = View.GONE
        binding.tvWvNote.visibility = View.GONE

        SheetOcrParser.recognizeFromUri(
            context = requireContext(),
            uri = uri,
            onBitmapReady = { bmp ->
                if (_binding == null) return@recognizeFromUri
                targetCheck.photoBitmap = bmp
                targetCheck.photoDirty = bmp != null
                if (bmp != null && targetCheck === currentCheck) {
                    binding.ivSheetPreview.setImageBitmap(bmp)
                }
            },
            onSuccess = { result, bmp ->
                if (_binding == null) return@recognizeFromUri
                if (bmp != null) {
                    targetCheck.photoBitmap = bmp
                    targetCheck.photoDirty = true
                }
                applySheetParseResult(targetCheck, result)
            },
            onError = { err ->
                if (_binding == null) return@recognizeFromUri
                binding.layoutOcrLoading.visibility = View.GONE
                val msg = OcrEngine.formatError(err)
                targetCheck.ocrNote = "Scan failed: $msg"
                if (targetCheck === currentCheck) {
                    if (targetCheck.photoBitmap != null) {
                        binding.layoutPhotoPreview.visibility = View.VISIBLE
                        binding.tvOcrSummary.text = "OCR failed — try ↻ Rotate or add rows"
                    }
                    binding.tvWvNote.text = targetCheck.ocrNote
                    binding.tvWvNote.visibility = View.VISIBLE
                }
            }
        )
    }

    private fun runSheetOcrOnBitmap(targetCheck: EditableWeightCheck, bmp: Bitmap) {
        binding.layoutOcrLoading.visibility = View.VISIBLE
        binding.tvWvNote.visibility = View.GONE
        SheetOcrParser.recognizeFromBitmap(
            bitmap = bmp,
            onSuccess = { result ->
                if (_binding == null) return@recognizeFromBitmap
                applySheetParseResult(targetCheck, result)
            },
            onError = { err ->
                if (_binding == null) return@recognizeFromBitmap
                binding.layoutOcrLoading.visibility = View.GONE
                val msg = "Scan failed: ${OcrEngine.formatError(err)}"
                targetCheck.ocrNote = msg
                if (targetCheck === currentCheck) {
                    binding.tvWvNote.text = msg
                    binding.tvWvNote.visibility = View.VISIBLE
                }
            }
        )
    }

    private fun applySheetParseResult(targetCheck: EditableWeightCheck, result: SheetParseResult) {
        targetCheck.rawOcrText = result.rawText
        targetCheck.metadataHints = result.metadataHints

        val selected = result.candidates.filter { it.selected }
        val skipped = result.candidates.filter { !it.selected }

        if (selected.isNotEmpty()) {
            targetCheck.weightUnit = result.detectedUnit
        }

        targetCheck.ocrNote = when {
            selected.isEmpty() && result.rawText.isBlank() ->
                "No text detected. Try rotating (↻), brighter light, or closer crop — cursive handwriting may need manual entry."
            selected.isEmpty() ->
                "Text was read, but no clear weight table numbers matched. Tap 'View OCR Text' to inspect, or Paste List."
            skipped.isNotEmpty() ->
                "Unchecked outlier value(s): ${skipped.joinToString(", ") { formatRawNumber(it.rawValue) }}. Tap '+ Add Row' to include if needed."
            else -> null
        }

        if (targetCheck !== currentCheck) {
            // If user switched tabs during OCR, simply store extracted weights
            if (selected.isNotEmpty()) {
                targetCheck.weightStrings.clear()
                targetCheck.weightStrings.addAll(selected.map { formatRawNumber(it.rawValue) })
            }
            refreshCheckChipLabels()
            recalculateAll()
            return
        }

        binding.layoutOcrLoading.visibility = View.GONE
        binding.layoutPhotoPreview.visibility = if (targetCheck.photoBitmap != null) View.VISIBLE else View.GONE
        binding.btnApplyHints.visibility = if (hasAnyMetadataHint(result.metadataHints)) View.VISIBLE else View.GONE

        suppressingUnitToggle = true
        binding.toggleWeightUnit.check(if (targetCheck.weightUnit == "g") R.id.btnUnitG else R.id.btnUnitMg)
        suppressingUnitToggle = false
        binding.tvWeightColHeader.text = "Weight (${targetCheck.weightUnit})"

        if (selected.isEmpty()) {
            binding.tvOcrSummary.text = "No clear table weights detected"
            binding.tvWvNote.text = targetCheck.ocrNote
            binding.tvWvNote.visibility = View.VISIBLE
            return
        }

        binding.tvOcrSummary.text = "Read ${selected.size} weight(s) (${result.detectedUnit})" +
            if (skipped.isNotEmpty()) " • ${skipped.size} outlier skipped" else ""

        if (targetCheck.ocrNote != null) {
            binding.tvWvNote.text = targetCheck.ocrNote
            binding.tvWvNote.visibility = View.VISIBLE
        } else {
            binding.tvWvNote.visibility = View.GONE
        }

        val parsedStrings = selected.map { formatRawNumber(it.rawValue) }
        if (targetCheck.weightStrings.any { it.isNotBlank() }) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("${parsedStrings.size} weights detected")
                .setMessage("Replace the weights in ${targetCheck.label} or append the new ones?")
                .setPositiveButton("Replace") { _, _ ->
                    targetCheck.weightStrings.clear()
                    targetCheck.weightStrings.addAll(parsedStrings)
                    rebuildWeightRows()
                    recalculateAll()
                }
                .setNeutralButton("Append") { _, _ ->
                    targetCheck.weightStrings.addAll(parsedStrings)
                    rebuildWeightRows()
                    recalculateAll()
                }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            targetCheck.weightStrings.clear()
            targetCheck.weightStrings.addAll(parsedStrings)
            rebuildWeightRows()
            recalculateAll()
        }

        if (hasAnyMetadataHint(result.metadataHints)) {
            Toast.makeText(
                requireContext(),
                "Batch info detected on sheet — tap 'Apply Sheet Info' to fill.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ==================== OCR: INDENT / BMR / LABEL ====================

    private fun processDocPhoto(uri: Uri) {
        binding.layoutDocOcrLoading.visibility = View.VISIBLE
        binding.layoutDocPhotoPreview.visibility = View.GONE
        binding.btnDocReviewApply.visibility = View.GONE

        BatchDocOcrParser.recognizeFromUri(
            context = requireContext(),
            uri = uri,
            onBitmapReady = { bmp ->
                if (_binding == null) return@recognizeFromUri
                docPhotoBitmap = bmp
                if (bmp != null) binding.ivDocPreview.setImageBitmap(bmp)
            },
            onSuccess = { result, bmp ->
                if (_binding == null) return@recognizeFromUri
                if (bmp != null) docPhotoBitmap = bmp
                applyDocParseResult(result)
            },
            onError = { err ->
                if (_binding == null) return@recognizeFromUri
                binding.layoutDocOcrLoading.visibility = View.GONE
                val msg = OcrEngine.formatError(err)
                if (docPhotoBitmap != null) {
                    binding.layoutDocPhotoPreview.visibility = View.VISIBLE
                    binding.tvDocOcrSummary.text = "OCR failed — try ↻ Rotate"
                }
                Toast.makeText(requireContext(), "Label/BMR scan failed: $msg", Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun runDocOcrOnBitmap(bmp: Bitmap) {
        binding.layoutDocOcrLoading.visibility = View.VISIBLE
        BatchDocOcrParser.recognizeFromBitmap(
            bitmap = bmp,
            onSuccess = { result ->
                if (_binding == null) return@recognizeFromBitmap
                applyDocParseResult(result)
            },
            onError = { err ->
                if (_binding == null) return@recognizeFromBitmap
                binding.layoutDocOcrLoading.visibility = View.GONE
                Toast.makeText(
                    requireContext(),
                    "Label/BMR scan failed: ${OcrEngine.formatError(err)}",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    private fun applyDocParseResult(result: BatchDocParseResult) {
        binding.layoutDocOcrLoading.visibility = View.GONE
        binding.layoutDocPhotoPreview.visibility = if (docPhotoBitmap != null) View.VISIBLE else View.GONE

        lastDocRawOcrText = result.rawText
        lastDocHints = result.hints

        if (hasAnyMetadataHint(result.hints)) {
            val count = result.detectedCount
            binding.tvDocOcrSummary.text = if (count > 0) {
                "Detected $count batch field(s)"
            } else {
                "Detected test parameters"
            }
            binding.btnDocReviewApply.visibility = View.VISIBLE
            showMetadataHintsDialog(result.hints, "Detected Indent / BMR / Label Info")
        } else {
            binding.tvDocOcrSummary.text = if (result.rawText.isBlank()) {
                "No text detected — try ↻ Rotate / brighter photo"
            } else {
                "No batch fields matched — tap Raw OCR"
            }
            binding.btnDocReviewApply.visibility = View.GONE
            Toast.makeText(
                requireContext(),
                if (result.rawText.isBlank()) "No text found. Try rotating (↻) or sharper lighting."
                else "Could not auto-match fields. Tap 'Raw OCR' to inspect detected text.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun hasAnyMetadataHint(h: ParsedMetadataHints): Boolean {
        return !h.productName.isNullOrBlank() ||
            !h.batchNo.isNullOrBlank() ||
            !h.batchSize.isNullOrBlank() ||
            !h.mfgDate.isNullOrBlank() ||
            !h.expDate.isNullOrBlank() ||
            h.targetAvgWeightMg != null ||
            h.friabilityW1 != null ||
            h.friabilityW2 != null ||
            !h.dt.isNullOrBlank() ||
            !h.hardness.isNullOrBlank() ||
            !h.thickness.isNullOrBlank()
    }

    private fun showMetadataHintsDialog(h: ParsedMetadataHints, title: String) {
        val entries = mutableListOf<Triple<String, String, () -> Unit>>()
        h.productName?.let { v -> entries.add(Triple("Product Name", v) { binding.etProductName.setText(v) }) }
        h.batchNo?.let { v -> entries.add(Triple("Batch No.", v) { binding.etBatchNo.setText(v) }) }
        h.batchSize?.let { v -> entries.add(Triple("Batch Size", v) { binding.etBatchSize.setText(v) }) }
        h.mfgDate?.let { v -> entries.add(Triple("MFG Date", v) { binding.etMfgDate.setText(v) }) }
        h.expDate?.let { v -> entries.add(Triple("EXP Date", v) { binding.etExpDate.setText(v) }) }
        h.targetAvgWeightMg?.let { v ->
            val fmt = formatRawNumber(v)
            entries.add(Triple("Avg. Weight (BMR/Label)", "$fmt mg") { binding.etTargetAvgWt.setText(fmt) })
        }
        h.friabilityW1?.let { v ->
            val fmt = formatRawNumber(v)
            entries.add(Triple("Friability W1", fmt) { binding.etFriInitial.setText(fmt) })
        }
        h.friabilityW2?.let { v ->
            val fmt = formatRawNumber(v)
            entries.add(Triple("Friability W2", fmt) { binding.etFriFinal.setText(fmt) })
        }
        h.dt?.let { v -> entries.add(Triple("DT", v) { binding.etDt.setText(v) }) }
        h.hardness?.let { v -> entries.add(Triple("Hardness (H)", v) { binding.etHardness.setText(v) }) }
        h.thickness?.let { v -> entries.add(Triple("Thickness (T)", v) { binding.etThickness.setText(v) }) }

        if (entries.isEmpty()) return

        val labels = entries.map { "${it.first}: ${it.second}" }.toTypedArray()
        val checked = BooleanArray(entries.size) { true }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Apply Selected") { _, _ ->
                var applied = 0
                entries.forEachIndexed { idx, (_, _, setter) ->
                    if (checked[idx]) {
                        setter()
                        applied++
                    }
                }
                if (applied > 0) {
                    binding.tilProductName.error = null
                    binding.tilBatchNo.error = null
                    recalculateAll()
                    Toast.makeText(
                        requireContext(),
                        "Applied $applied field(s). Please verify before saving.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNeutralButton("Raw OCR") { _, _ ->
                val text = if (h === lastDocHints) lastDocRawOcrText else currentCheck.rawOcrText
                showRawOcrDialog(text, "Raw OCR Text (On-Device)")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRawOcrDialog(rawText: String, title: String) {
        val text = rawText.ifBlank { "(No text detected)" }
        val tv = TextView(requireContext()).apply {
            this.text = text
            textSize = 12f
            setPadding(40, 24, 40, 24)
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(requireContext()).apply { addView(tv) }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showPasteWeightsDialog() {
        val check = currentCheck
        val input = EditText(requireContext()).apply {
            hint = "Paste numbers separated by space, comma, or new line\ne.g. 502.4, 498.8, 501.2 ..."
            minLines = 5
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setPadding(36, 28, 36, 28)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Paste Weights — ${check.label} (${check.weightUnit})")
            .setView(input)
            .setPositiveButton("Load") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                val numbers = Regex("""\d+(?:\.\d+)?""")
                    .findAll(raw.replace(',', ' '))
                    .mapNotNull { it.value.toDoubleOrNull() }
                    .filter { it > 0.0 && it < 5000.0 }
                    .map { formatRawNumber(it) }
                    .toList()
                if (numbers.isEmpty()) {
                    Toast.makeText(requireContext(), "No valid weights found.", Toast.LENGTH_SHORT).show()
                } else {
                    check.weightStrings.clear()
                    check.weightStrings.addAll(numbers)
                    rebuildWeightRows()
                    recalculateAll()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadSampleData() {
        val check = currentCheck
        val sample = listOf(
            "501.4", "498.2", "503.6", "496.9", "500.5",
            "502.1", "497.8", "504.3", "499.1", "501.7",
            "495.8", "503.2", "500.9", "498.6", "502.5",
            "499.4", "501.0", "504.8", "497.3", "500.2"
        )
        check.weightUnit = "mg"
        suppressingUnitToggle = true
        binding.toggleWeightUnit.check(R.id.btnUnitMg)
        suppressingUnitToggle = false
        binding.tvWeightColHeader.text = "Weight (mg)"
        check.weightStrings.clear()
        check.weightStrings.addAll(sample)

        if (binding.etProductName.text.isNullOrBlank()) binding.etProductName.setText("Paracetamol 500 mg (Sample)")
        if (binding.etBatchNo.text.isNullOrBlank()) binding.etBatchNo.setText("SAMPLE-001")
        if (binding.etBatchSize.text.isNullOrBlank()) binding.etBatchSize.setText("1,00,000 Tablets")
        if (binding.etTargetAvgWt.text.isNullOrBlank()) binding.etTargetAvgWt.setText("500.0")
        if (binding.etFriInitial.text.isNullOrBlank() && binding.etFriFinal.text.isNullOrBlank()) {
            friUnit = "g"
            binding.toggleFriUnit.check(R.id.btnFriUnitG)
            binding.etFriInitial.setText("6.5120")
            binding.etFriFinal.setText("6.4985")
        }
        if (binding.etDt.text.isNullOrBlank()) binding.etDt.setText("04:15")
        if (binding.etHardness.text.isNullOrBlank()) binding.etHardness.setText("88.5")
        if (binding.etThickness.text.isNullOrBlank()) binding.etThickness.setText("4.32")

        rebuildWeightRows()
        recalculateAll()
    }

    private fun rebuildWeightRows() {
        val check = currentCheck
        val container = binding.containerWeightRows
        container.removeAllViews()
        rowDevViews.clear()

        val hasRows = check.weightStrings.isNotEmpty()
        binding.layoutWeightsHeader.visibility = if (hasRows) View.VISIBLE else View.GONE
        binding.tvWeightsEmpty.visibility = if (hasRows) View.GONE else View.VISIBLE

        val inflater = LayoutInflater.from(requireContext())
        check.weightStrings.forEachIndexed { index, value ->
            val row = inflater.inflate(R.layout.item_weight_row, container, false)
            val tvIdx = row.findViewById<TextView>(R.id.tvRowIndex)
            val etW = row.findViewById<EditText>(R.id.etRowWeight)
            val tvDev = row.findViewById<TextView>(R.id.tvRowDev)
            val btnDel = row.findViewById<ImageButton>(R.id.btnDeleteRow)

            tvIdx.text = String.format(Locale.US, "%02d", index + 1)
            etW.setText(value)
            etW.hint = "wt (${check.weightUnit})"

            etW.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val currentPos = container.indexOfChild(row)
                    if (currentPos in currentCheck.weightStrings.indices) {
                        currentCheck.weightStrings[currentPos] = s?.toString().orEmpty()
                        recalculateAll()
                    }
                }
            })

            btnDel.setOnClickListener {
                val currentPos = container.indexOfChild(row)
                if (currentPos in currentCheck.weightStrings.indices) {
                    currentCheck.weightStrings.removeAt(currentPos)
                    rebuildWeightRows()
                    recalculateAll()
                }
            }

            rowDevViews.add(tvDev)
            container.addView(row)
        }
    }

    private fun getWeightsInMgFor(check: EditableWeightCheck): List<Double> {
        val factor = if (check.weightUnit == "g") 1000.0 else 1.0
        return check.weightStrings.mapNotNull { it.trim().toDoubleOrNull() }
            .filter { it.isFinite() && it > 0.0 }
            .map { it * factor }
    }

    private fun recalculateAll() {
        val b = _binding ?: return
        val check = currentCheck
        val targetAvgMg = b.etTargetAvgWt.text?.toString()?.trim()?.toDoubleOrNull()

        // Active check stats
        val factor = if (check.weightUnit == "g") 1000.0 else 1.0
        val parsedPerRow = check.weightStrings.map {
            val v = it.trim().toDoubleOrNull()
            if (v != null && v.isFinite() && v > 0.0) v * factor else null
        }
        val activeWv = UspCalculator.calculateWeightVariation(parsedPerRow.filterNotNull())

        if (activeWv != null) {
            b.layoutWvStats.visibility = View.VISIBLE
            b.tvStatAvg.text = "${UspCalculator.formatDecimal(activeWv.avgWeightMg, 2)} mg (${activeWv.count})"
            b.tvStatLimit.text = UspCalculator.formatLimit(activeWv.uspLimitPercent)
            b.tvStatTotalWt.text = "Total Weight: ${UspCalculator.formatTotalWeight(activeWv.totalWeightMg)}"

            val targetDiff = UspCalculator.targetDiffPercent(activeWv.avgWeightMg, targetAvgMg)
            if (targetDiff != null && targetAvgMg != null) {
                b.tvStatTargetDiff.visibility = View.VISIBLE
                b.tvStatTargetDiff.text =
                    "vs BMR/Label (${UspCalculator.formatDecimal(targetAvgMg, 2)} mg): ${UspCalculator.formatSignedPercent(targetDiff, 2)}"
            } else {
                b.tvStatTargetDiff.visibility = View.GONE
            }

            b.tvStatMinMax.text =
                "${UspCalculator.formatDecimal(activeWv.minWeightMg, 2)} / ${UspCalculator.formatDecimal(activeWv.maxWeightMg, 2)}"
            b.tvStatSdRsd.text =
                "${UspCalculator.formatDecimal(activeWv.stdDevMg, 2)} mg / ${UspCalculator.formatDecimal(activeWv.rsdPercent, 2)}%"
            b.tvStatVarRange.text =
                "${UspCalculator.formatSignedPercent(activeWv.maxNegDevPercent, 2)} to ${UspCalculator.formatSignedPercent(activeWv.maxPosDevPercent, 2)}"
            b.tvStatExceed.text =
                ">1×: ${activeWv.exceeding1xCount}   •   >2×: ${activeWv.exceeding2xCount}"

            UiHelpers.applyStatusPill(b.tvWvStatusBadge, activeWv.status)

            var validIdx = 0
            rowDevViews.forEachIndexed { rowIdx, tvDev ->
                if (parsedPerRow.getOrNull(rowIdx) != null && validIdx < activeWv.items.size) {
                    val item = activeWv.items[validIdx]
                    UiHelpers.applyDeviationPill(
                        tvDev,
                        item.level,
                        UspCalculator.formatSignedPercent(item.deviationPercent, 2)
                    )
                    validIdx++
                } else {
                    UiHelpers.applyStatusPill(tvDev, QcStatus.NA, "—")
                }
            }

            if (activeWv.sampleNote != null && b.layoutPhotoPreview.visibility == View.GONE && check.ocrNote == null) {
                b.tvWvNote.text = activeWv.sampleNote
                b.tvWvNote.visibility = View.VISIBLE
            } else if (activeWv.sampleNote == null && check.ocrNote == null && b.tvWvNote.text.toString().startsWith("Note:")) {
                b.tvWvNote.visibility = View.GONE
            }
        } else {
            b.layoutWvStats.visibility = View.GONE
            b.tvStatTargetDiff.visibility = View.GONE
            UiHelpers.applyStatusPill(b.tvWvStatusBadge, QcStatus.NA, "N/A")
            rowDevViews.forEach { UiHelpers.applyStatusPill(it, QcStatus.NA, "—") }
        }

        // Combined summary across ALL populated checks in this batch
        val allResults = weightChecks.mapNotNull { UspCalculator.calculateWeightVariation(getWeightsInMgFor(it)) }
        val combined = UspCalculator.summarizeBatchChecks(allResults)

        if (combined != null && combined.checkCount > 1) {
            b.tvCombinedWvSummary.visibility = View.VISIBLE
            b.tvCombinedWvSummary.text =
                "Combined (${combined.checkCount} checks • ${combined.totalTablets} tabs) — " +
                    "Total: ${UspCalculator.formatTotalWeight(combined.combinedTotalWeightMg)} • " +
                    "Avg: ${UspCalculator.formatDecimal(combined.combinedAvgWeightMg, 2)} mg • " +
                    "Worst |Var|: ${UspCalculator.formatDecimal(combined.worstMaxAbsDevPercent, 2)}% • " +
                    combined.overallStatus.label
        } else {
            b.tvCombinedWvSummary.visibility = View.GONE
        }

        if (combined != null) {
            b.tvLiveAvgWt.text = "${UspCalculator.formatDecimal(combined.combinedAvgWeightMg, 1)} mg"
            b.tvLiveMaxVar.text = "${UspCalculator.formatDecimal(combined.worstMaxAbsDevPercent, 2)}%"
            b.tvLiveTotalWt.text =
                "Total Tablet Weight: ${UspCalculator.formatTotalWeight(combined.combinedTotalWeightMg)}" +
                    if (combined.checkCount > 1) " (${combined.checkCount} checks)" else ""
            b.tvFriSampleHint.text =
                UspCalculator.recommendedFriabilitySampleNote(combined.combinedAvgWeightMg)
                    ?: "Limit: NMT 1.0% weight loss after 100 revolutions (25 rpm, 4 min)."
        } else {
            b.tvLiveAvgWt.text = "—"
            b.tvLiveMaxVar.text = "—"
            b.tvLiveTotalWt.text = "Total Tablet Weight: —"
            b.tvFriSampleHint.text =
                "Limit: NMT 1.0% weight loss after 100 revolutions (25 rpm, 4 min)."
        }

        refreshCheckChipLabels()

        // Friability
        val w1 = b.etFriInitial.text?.toString()?.trim()?.toDoubleOrNull()
        val w2 = b.etFriFinal.text?.toString()?.trim()?.toDoubleOrNull()
        val fri = UspCalculator.calculateFriability(w1, w2, friUnit, b.cbFriVisualOk.isChecked)

        if (fri != null) {
            b.layoutFriResult.visibility = View.VISIBLE
            b.tvFriResultValue.text = "${UspCalculator.formatDecimal(fri.friabilityPercent, 2)}%"
            b.tvFriResultSub.text = fri.note
                ?: "Weight loss: ${UspCalculator.formatDecimal(fri.weightLoss, 4)} ${fri.unit} • Limit NMT 1.0%"
            UiHelpers.applyStatusPill(b.tvFriStatusBadge, fri.status)
            b.tvLiveFriability.text = "${UspCalculator.formatDecimal(fri.friabilityPercent, 2)}%"
        } else {
            b.layoutFriResult.visibility = View.GONE
            UiHelpers.applyStatusPill(b.tvFriStatusBadge, QcStatus.NA, "N/A")
            b.tvLiveFriability.text = "—"
        }

        // Overall
        val overall = UspCalculator.computeOverallStatus(
            combined?.overallStatus ?: QcStatus.NA,
            fri?.status ?: QcStatus.NA
        )
        UiHelpers.applyStatusPill(
            b.tvLiveOverallBadge,
            overall,
            if (overall == QcStatus.NA) "PENDING" else overall.label
        )
    }

    private fun saveRecord() {
        val product = binding.etProductName.text?.toString()?.trim().orEmpty()
        val batchNo = binding.etBatchNo.text?.toString()?.trim().orEmpty()

        var valid = true
        if (product.isBlank()) {
            binding.tilProductName.error = "Product name is required"
            valid = false
        } else {
            binding.tilProductName.error = null
        }
        if (batchNo.isBlank()) {
            binding.tilBatchNo.error = "Batch no. is required"
            valid = false
        } else {
            binding.tilBatchNo.error = null
        }
        if (!valid) {
            binding.scrollView.smoothScrollTo(0, 0)
            return
        }

        // Persist photos for checks that have new bitmaps
        val savedSessions = weightChecks.mapNotNull { check ->
            val ws = getWeightsInMgFor(check)
            if (ws.isEmpty()) return@mapNotNull null
            val savedPath = if (check.photoDirty && check.photoBitmap != null) {
                ImageUtils.saveBitmapOfflineCopy(requireContext(), check.photoBitmap!!) ?: check.existingPhotoPath
            } else {
                check.existingPhotoPath
            }
            WeightCheckSession(
                id = check.id,
                label = check.label.ifBlank { "Check" },
                weightUnit = check.weightUnit,
                weightsMg = ws,
                photoPath = savedPath,
                recordedAt = System.currentTimeMillis()
            )
        }

        val sessionResults = savedSessions.mapNotNull { UspCalculator.calculateWeightVariation(it.weightsMg) }
        val combined = UspCalculator.summarizeBatchChecks(sessionResults)
        val allWeightsMg = savedSessions.flatMap { it.weightsMg }
        val aggregateWv = if (savedSessions.size == 1) sessionResults.firstOrNull() else UspCalculator.calculateWeightVariation(allWeightsMg)

        val w1 = binding.etFriInitial.text?.toString()?.trim()?.toDoubleOrNull()
        val w2 = binding.etFriFinal.text?.toString()?.trim()?.toDoubleOrNull()
        val fri = UspCalculator.calculateFriability(w1, w2, friUnit, binding.cbFriVisualOk.isChecked)

        if (savedSessions.isEmpty() && fri == null &&
            binding.etDt.text.isNullOrBlank() &&
            binding.etHardness.text.isNullOrBlank() &&
            binding.etThickness.text.isNullOrBlank()
        ) {
            Toast.makeText(
                requireContext(),
                "Please enter at least one test result (weights, friability, DT, H, or T).",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val wvStatus = combined?.overallStatus ?: QcStatus.NA
        val friStatus = fri?.status ?: QcStatus.NA
        val overall = UspCalculator.computeOverallStatus(wvStatus, friStatus)

        val primaryPhoto = savedSessions.firstOrNull { !it.photoPath.isNullOrBlank() }?.photoPath
        val targetAvgWt = binding.etTargetAvgWt.text?.toString()?.trim()?.toDoubleOrNull()

        val record = BatchRecord(
            id = editingRecordId,
            productName = product,
            batchNo = batchNo,
            batchSize = binding.etBatchSize.text?.toString()?.trim().orEmpty(),
            mfgDate = BatchDocOcrParser.normalizeDate(binding.etMfgDate.text?.toString().orEmpty()),
            expDate = BatchDocOcrParser.normalizeDate(binding.etExpDate.text?.toString().orEmpty()),
            targetAvgWeightMg = targetAvgWt,
            disintegrationTime = binding.etDt.text?.toString()?.trim().orEmpty(),
            dtUnit = binding.actDtUnit.text?.toString()?.ifBlank { "min" } ?: "min",
            hardness = binding.etHardness.text?.toString()?.trim().orEmpty(),
            hardnessUnit = binding.actHardnessUnit.text?.toString()?.ifBlank { "N" } ?: "N",
            thickness = binding.etThickness.text?.toString()?.trim().orEmpty(),
            thicknessUnit = binding.actThicknessUnit.text?.toString()?.ifBlank { "mm" } ?: "mm",
            weightsMg = allWeightsMg,
            weightUnit = savedSessions.firstOrNull()?.weightUnit ?: currentCheck.weightUnit,
            weightChecks = savedSessions,
            totalWeightMg = combined?.combinedTotalWeightMg,
            avgWeightMg = combined?.combinedAvgWeightMg,
            minWeightMg = aggregateWv?.minWeightMg,
            maxWeightMg = aggregateWv?.maxWeightMg,
            stdDevMg = aggregateWv?.stdDevMg,
            rsdPercent = aggregateWv?.rsdPercent,
            maxPosDevPercent = aggregateWv?.maxPosDevPercent,
            maxNegDevPercent = aggregateWv?.maxNegDevPercent,
            maxAbsDevPercent = combined?.worstMaxAbsDevPercent,
            uspLimitPercent = aggregateWv?.uspLimitPercent,
            exceeding1xCount = combined?.totalExceeding1x ?: 0,
            exceeding2xCount = combined?.totalExceeding2x ?: 0,
            weightVarStatus = wvStatus,
            friabilityInitial = fri?.initialWeight,
            friabilityFinal = fri?.finalWeight,
            friabilityUnit = friUnit,
            friabilityPercent = fri?.friabilityPercent,
            friabilityVisualOk = binding.cbFriVisualOk.isChecked,
            friabilityRevolutions = binding.etFriRev.text?.toString()?.trim().orEmpty()
                .ifBlank { "100 rev @ 25 rpm" },
            friabilityStatus = friStatus,
            overallStatus = overall,
            photoPath = primaryPhoto,
            remarks = binding.etRemarks.text?.toString()?.trim().orEmpty(),
            createdAt = if (editingRecordId > 0L) editingCreatedAt else System.currentTimeMillis()
        )

        if (editingRecordId > 0L) {
            db.updateRecord(record)
            Toast.makeText(requireContext(), "Batch record updated offline.", Toast.LENGTH_SHORT).show()
        } else {
            db.insertRecord(record)
            Toast.makeText(requireContext(), "Batch record saved offline.", Toast.LENGTH_SHORT).show()
        }

        resetForm()
        (activity as? MainActivity)?.openRecordsTab()
    }

    fun loadForEdit(record: BatchRecord) {
        if (_binding == null) return
        editingRecordId = record.id
        editingCreatedAt = record.createdAt

        binding.cardEditingBanner.visibility = View.VISIBLE
        binding.tvEditingBanner.text = "Editing: ${record.productName} (${record.batchNo})"
        binding.btnSaveRecord.text = "Update Batch Record"

        binding.etProductName.setText(record.productName)
        binding.etBatchNo.setText(record.batchNo)
        binding.etBatchSize.setText(record.batchSize)
        binding.etMfgDate.setText(record.mfgDate)
        binding.etExpDate.setText(record.expDate)
        binding.etTargetAvgWt.setText(record.targetAvgWeightMg?.let { formatRawNumber(it) }.orEmpty())
        binding.etDt.setText(record.disintegrationTime)
        binding.actDtUnit.setText(record.dtUnit, false)
        binding.etHardness.setText(record.hardness)
        binding.actHardnessUnit.setText(record.hardnessUnit, false)
        binding.etThickness.setText(record.thickness)
        binding.actThicknessUnit.setText(record.thicknessUnit, false)
        binding.etRemarks.setText(record.remarks)

        weightChecks.clear()
        val sessions = record.weightChecks.ifEmpty {
            if (record.weightsMg.isNotEmpty()) {
                listOf(WeightCheckSession(label = defaultLabelFor(0), weightUnit = record.weightUnit, weightsMg = record.weightsMg, photoPath = record.photoPath))
            } else {
                emptyList()
            }
        }
        if (sessions.isNotEmpty()) {
            sessions.forEach { s ->
                val factor = if (s.weightUnit == "g") 1000.0 else 1.0
                val bmp = s.photoPath?.takeIf { File(it).exists() }?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
                weightChecks.add(
                    EditableWeightCheck(
                        id = s.id,
                        label = s.label,
                        weightUnit = s.weightUnit,
                        weightStrings = s.weightsMg.map { formatRawNumber(it / factor) }.toMutableList(),
                        photoBitmap = bmp,
                        existingPhotoPath = s.photoPath,
                        photoDirty = false
                    )
                )
            }
        } else {
            weightChecks.add(EditableWeightCheck(label = defaultLabelFor(0)))
        }
        activeCheckIndex = 0

        friUnit = record.friabilityUnit
        binding.toggleFriUnit.check(if (friUnit == "mg") R.id.btnFriUnitMg else R.id.btnFriUnitG)
        binding.etFriInitial.setText(record.friabilityInitial?.let { formatRawNumber(it) }.orEmpty())
        binding.etFriFinal.setText(record.friabilityFinal?.let { formatRawNumber(it) }.orEmpty())
        binding.etFriRev.setText(record.friabilityRevolutions)
        binding.cbFriVisualOk.isChecked = record.friabilityVisualOk

        syncActiveCheckToUi(rebuildChips = true)
        recalculateAll()
        binding.scrollView.smoothScrollTo(0, 0)
    }

    private fun resetForm() {
        editingRecordId = 0L
        editingCreatedAt = 0L
        binding.cardEditingBanner.visibility = View.GONE
        binding.btnSaveRecord.text = "Save Batch Record"

        binding.tilProductName.error = null
        binding.tilBatchNo.error = null
        binding.etProductName.setText("")
        binding.etBatchNo.setText("")
        binding.etBatchSize.setText("")
        binding.etMfgDate.setText("")
        binding.etExpDate.setText("")
        binding.etTargetAvgWt.setText("")
        binding.etDt.setText("")
        binding.actDtUnit.setText("min", false)
        binding.etHardness.setText("")
        binding.actHardnessUnit.setText("N", false)
        binding.etThickness.setText("")
        binding.actThicknessUnit.setText("mm", false)
        binding.etFriInitial.setText("")
        binding.etFriFinal.setText("")
        binding.etFriRev.setText("100 rev @ 25 rpm")
        binding.cbFriVisualOk.isChecked = true
        binding.etRemarks.setText("")

        docPhotoBitmap = null
        lastDocRawOcrText = ""
        lastDocHints = null
        binding.layoutDocPhotoPreview.visibility = View.GONE
        binding.layoutDocOcrLoading.visibility = View.GONE
        binding.btnDocReviewApply.visibility = View.GONE

        weightChecks.clear()
        weightChecks.add(EditableWeightCheck(label = defaultLabelFor(0)))
        activeCheckIndex = 0
        syncActiveCheckToUi(rebuildChips = true)
        recalculateAll()
    }

    private fun formatRawNumber(v: Double): String {
        return if (v == v.toLong().toDouble()) {
            v.toLong().toString()
        } else {
            String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
        }
    }
}
