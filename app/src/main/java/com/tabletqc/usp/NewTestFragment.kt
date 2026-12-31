package com.tabletqc.usp

import android.app.DatePickerDialog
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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tabletqc.usp.databinding.FragmentNewTestBinding
import java.io.File
import java.util.Calendar
import java.util.Locale

class NewTestFragment : Fragment() {

    private var _binding: FragmentNewTestBinding? = null
    private val binding get() = _binding!!

    private lateinit var db: DatabaseHelper
    private val weightStrings = mutableListOf<String>()
    private val rowDevViews = mutableListOf<TextView>()

    private var weightUnit: String = "mg" // "mg" or "g"
    private var friUnit: String = "g"     // "g" or "mg"

    private var currentPhotoUri: Uri? = null
    private var currentPhotoBitmap: Bitmap? = null
    private var existingPhotoPath: String? = null
    private var cameraOutputUri: Uri? = null
    private var lastRawOcrText: String = ""
    private var lastMetadataHints: ParsedMetadataHints? = null

    private var docPhotoBitmap: Bitmap? = null
    private var docCameraOutputUri: Uri? = null
    private var lastDocRawOcrText: String = ""
    private var lastDocHints: ParsedMetadataHints? = null

    private var editingRecordId: Long = 0L
    private var editingCreatedAt: Long = 0L

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            processSelectedSheetPhoto(uri)
        }
    }

    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = cameraOutputUri
        if (success && uri != null) {
            processSelectedSheetPhoto(uri)
        }
    }

    private val pickDocImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            processDocPhoto(uri)
        }
    }

    private val takeDocPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = docCameraOutputUri
        if (success && uri != null) {
            processDocPhoto(uri)
        }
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

        setupDropdowns()
        setupDatePickers()
        setupListeners()
        recalculateAll()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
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
        var initialMonth = cal.get(Calendar.MONTH) + 1 // 1..12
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

        val row = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(pad, pad, pad, pad / 2)
        }

        val monthPicker = android.widget.NumberPicker(requireContext()).apply {
            minValue = 1
            maxValue = 12
            displayedValues = months
            value = initialMonth
            wrapSelectorWheel = true
            layoutParams = android.widget.LinearLayout.LayoutParams(
                0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = (12 * density).toInt()
            }
        }

        val yearPicker = android.widget.NumberPicker(requireContext()).apply {
            minValue = 2010
            maxValue = 2050
            value = initialYear.coerceIn(2010, 2050)
            wrapSelectorWheel = false
            layoutParams = android.widget.LinearLayout.LayoutParams(
                0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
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
        binding.btnPickDocPhoto.setOnClickListener {
            pickDocImageLauncher.launch("image/*")
        }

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
                        "Camera unavailable on this device. Please use Label / BMR Photo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }

        binding.ivDocPreview.setOnClickListener {
            docPhotoBitmap?.let { UiHelpers.showPhotoDialog(requireContext(), it) }
        }

        binding.btnRemoveDocPhoto.setOnClickListener {
            docPhotoBitmap = null
            lastDocRawOcrText = ""
            lastDocHints = null
            binding.layoutDocPhotoPreview.visibility = View.GONE
            binding.layoutDocOcrLoading.visibility = View.GONE
        }

        binding.btnDocReviewApply.setOnClickListener {
            lastDocHints?.let { showMetadataHintsDialog(it, "Detected Indent / BMR / Label Info") }
        }

        binding.btnDocViewRawOcr.setOnClickListener {
            showRawOcrDialog(lastDocRawOcrText, "Indent / BMR / Label OCR Text")
        }

        binding.btnPickPhoto.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        binding.btnTakePhoto.setOnClickListener {
            val photoFile = ImageUtils.createCameraPhotoFile(requireContext())
            val uri = FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                photoFile
            )
            cameraOutputUri = uri
            runCatching { takePhotoLauncher.launch(uri) }
                .onFailure {
                    Toast.makeText(
                        requireContext(),
                        "Camera unavailable on this device. Please use Select Photo.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }

        binding.ivSheetPreview.setOnClickListener {
            currentPhotoBitmap?.let { UiHelpers.showPhotoDialog(requireContext(), it) }
        }

        binding.btnRemovePhoto.setOnClickListener {
            currentPhotoUri = null
            existingPhotoPath = null
            currentPhotoBitmap = null
            lastRawOcrText = ""
            lastMetadataHints = null
            binding.layoutPhotoPreview.visibility = View.GONE
            binding.btnApplyHints.visibility = View.GONE
        }

        binding.btnViewRawOcr.setOnClickListener {
            showRawOcrDialog(lastRawOcrText, "Weight Sheet OCR Text")
        }

        binding.btnApplyHints.setOnClickListener {
            applyMetadataHints()
        }

        binding.toggleWeightUnit.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val newUnit = if (checkedId == R.id.btnUnitG) "g" else "mg"
            if (newUnit != weightUnit) {
                weightUnit = newUnit
                binding.tvWeightColHeader.text = "Weight ($weightUnit)"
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
            override fun afterTextChanged(s: Editable?) {
                recalculateAll()
            }
        }
        binding.etFriInitial.addTextChangedListener(friWatcher)
        binding.etFriFinal.addTextChangedListener(friWatcher)
        binding.cbFriVisualOk.setOnCheckedChangeListener { _, _ -> recalculateAll() }

        binding.btnAddWeight.setOnClickListener {
            weightStrings.add("")
            rebuildWeightRows()
            recalculateAll()
            // Focus the newly added row
            val lastIdx = binding.containerWeightRows.childCount - 1
            if (lastIdx >= 0) {
                binding.containerWeightRows.getChildAt(lastIdx)
                    ?.findViewById<EditText>(R.id.etRowWeight)
                    ?.requestFocus()
            }
        }

        binding.btnPasteWeights.setOnClickListener {
            showPasteWeightsDialog()
        }

        binding.btnSampleWeights.setOnClickListener {
            loadSampleData()
        }

        binding.btnClearWeights.setOnClickListener {
            if (weightStrings.isEmpty()) return@setOnClickListener
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear all weights?")
                .setMessage("Remove all ${weightStrings.size} tablet weight row(s) from this form?")
                .setPositiveButton("Clear") { _, _ ->
                    weightStrings.clear()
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

        binding.btnCancelEdit.setOnClickListener {
            resetForm()
        }

        binding.btnSaveRecord.setOnClickListener {
            saveRecord()
        }
    }

    private fun processSelectedSheetPhoto(uri: Uri) {
        currentPhotoUri = uri
        binding.layoutOcrLoading.visibility = View.VISIBLE
        binding.layoutPhotoPreview.visibility = View.GONE
        binding.tvWvNote.visibility = View.GONE

        val previewBmp = runCatching {
            ImageUtils.decodeOrientedBitmap(requireContext(), uri, maxDimension = 1280)
        }.getOrNull()
        currentPhotoBitmap = previewBmp
        if (previewBmp != null) {
            binding.ivSheetPreview.setImageBitmap(previewBmp)
        }

        SheetOcrParser.recognizeFromUri(
            context = requireContext(),
            uri = uri,
            onSuccess = { result ->
                if (_binding == null) return@recognizeFromUri
                binding.layoutOcrLoading.visibility = View.GONE
                binding.layoutPhotoPreview.visibility = View.VISIBLE

                lastRawOcrText = result.rawText
                lastMetadataHints = result.metadataHints

                val hasHints = hasAnyMetadataHint(result.metadataHints)
                binding.btnApplyHints.visibility = if (hasHints) View.VISIBLE else View.GONE

                // Update unit toggle if detected cleanly
                if (result.detectedUnit == "g" && weightUnit != "g") {
                    weightUnit = "g"
                    binding.toggleWeightUnit.check(R.id.btnUnitG)
                    binding.tvWeightColHeader.text = "Weight (g)"
                } else if (result.detectedUnit == "mg" && weightUnit != "mg") {
                    weightUnit = "mg"
                    binding.toggleWeightUnit.check(R.id.btnUnitMg)
                    binding.tvWeightColHeader.text = "Weight (mg)"
                }

                val selected = result.candidates.filter { it.selected }
                val skipped = result.candidates.filter { !it.selected }

                if (selected.isEmpty()) {
                    binding.tvOcrSummary.text = "No clear table weights detected"
                    binding.tvWvNote.text =
                        "Could not confidently find numeric weights. Tap 'View OCR Text' to inspect, or add rows manually / Paste List."
                    binding.tvWvNote.visibility = View.VISIBLE
                } else {
                    binding.tvOcrSummary.text =
                        "Read ${selected.size} weight(s) (${result.detectedUnit})" +
                            if (skipped.isNotEmpty()) " • ${skipped.size} outlier skipped" else ""

                    if (skipped.isNotEmpty()) {
                        val skippedStr = skipped.joinToString(", ") { formatRawNumber(it.rawValue) }
                        binding.tvWvNote.text =
                            "Unchecked outlier value(s): $skippedStr. Tap '+ Add Row' to include if needed."
                        binding.tvWvNote.visibility = View.VISIBLE
                    }

                    val parsedStrings = selected.map { formatRawNumber(it.rawValue) }
                    if (weightStrings.any { it.isNotBlank() }) {
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle("${parsedStrings.size} weights detected")
                            .setMessage("Do you want to replace the current weights or append the new ones?")
                            .setPositiveButton("Replace") { _, _ ->
                                weightStrings.clear()
                                weightStrings.addAll(parsedStrings)
                                rebuildWeightRows()
                                recalculateAll()
                            }
                            .setNeutralButton("Append") { _, _ ->
                                weightStrings.addAll(parsedStrings)
                                rebuildWeightRows()
                                recalculateAll()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        weightStrings.clear()
                        weightStrings.addAll(parsedStrings)
                        rebuildWeightRows()
                        recalculateAll()
                    }

                    if (hasHints) {
                        Toast.makeText(
                            requireContext(),
                            "Batch info detected on sheet — tap 'Apply Sheet Info' to fill.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            onError = { err ->
                if (_binding == null) return@recognizeFromUri
                binding.layoutOcrLoading.visibility = View.GONE
                binding.tvWvNote.text = "OCR error: ${err.message ?: "Unable to read image."}"
                binding.tvWvNote.visibility = View.VISIBLE
            }
        )
    }

    private fun hasAnyMetadataHint(h: ParsedMetadataHints): Boolean {
        return !h.productName.isNullOrBlank() ||
            !h.batchNo.isNullOrBlank() ||
            !h.batchSize.isNullOrBlank() ||
            !h.mfgDate.isNullOrBlank() ||
            !h.expDate.isNullOrBlank() ||
            h.friabilityW1 != null ||
            h.friabilityW2 != null ||
            !h.dt.isNullOrBlank() ||
            !h.hardness.isNullOrBlank() ||
            !h.thickness.isNullOrBlank()
    }

    private fun processDocPhoto(uri: Uri) {
        binding.layoutDocOcrLoading.visibility = View.VISIBLE
        binding.layoutDocPhotoPreview.visibility = View.GONE
        binding.btnDocReviewApply.visibility = View.GONE

        val previewBmp = runCatching {
            ImageUtils.decodeOrientedBitmap(requireContext(), uri, maxDimension = 1280)
        }.getOrNull()
        docPhotoBitmap = previewBmp
        if (previewBmp != null) {
            binding.ivDocPreview.setImageBitmap(previewBmp)
        }

        BatchDocOcrParser.recognizeFromUri(
            context = requireContext(),
            uri = uri,
            onSuccess = { result ->
                if (_binding == null) return@recognizeFromUri
                binding.layoutDocOcrLoading.visibility = View.GONE
                binding.layoutDocPhotoPreview.visibility = View.VISIBLE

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
                    binding.tvDocOcrSummary.text = "No batch fields matched — tap Raw OCR"
                    binding.btnDocReviewApply.visibility = View.GONE
                    Toast.makeText(
                        requireContext(),
                        "Could not auto-match fields. Tap 'Raw OCR' to inspect detected text.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onError = { err ->
                if (_binding == null) return@recognizeFromUri
                binding.layoutDocOcrLoading.visibility = View.GONE
                Toast.makeText(
                    requireContext(),
                    "Label/BMR OCR error: ${err.message ?: "Unable to read image."}",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    private fun applyMetadataHints() {
        val h = lastMetadataHints ?: return
        showMetadataHintsDialog(h, "Apply detected sheet info?")
    }

    private fun showMetadataHintsDialog(h: ParsedMetadataHints, title: String) {
        val entries = mutableListOf<Triple<String, String, () -> Unit>>()
        h.productName?.let { v -> entries.add(Triple("Product Name", v) { binding.etProductName.setText(v) }) }
        h.batchNo?.let { v -> entries.add(Triple("Batch No.", v) { binding.etBatchNo.setText(v) }) }
        h.batchSize?.let { v -> entries.add(Triple("Batch Size", v) { binding.etBatchSize.setText(v) }) }
        h.mfgDate?.let { v -> entries.add(Triple("MFG Date", v) { binding.etMfgDate.setText(v) }) }
        h.expDate?.let { v -> entries.add(Triple("EXP Date", v) { binding.etExpDate.setText(v) }) }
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
                val text = if (h === lastDocHints) lastDocRawOcrText else lastRawOcrText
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
        val input = EditText(requireContext()).apply {
            hint = "Paste numbers separated by space, comma, or new line\ne.g. 502.4, 498.8, 501.2 ..."
            minLines = 5
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setPadding(36, 28, 36, 28)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Paste Tablet Weights ($weightUnit)")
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
                    weightStrings.clear()
                    weightStrings.addAll(numbers)
                    rebuildWeightRows()
                    recalculateAll()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadSampleData() {
        val sample = listOf(
            "501.4", "498.2", "503.6", "496.9", "500.5",
            "502.1", "497.8", "504.3", "499.1", "501.7",
            "495.8", "503.2", "500.9", "498.6", "502.5",
            "499.4", "501.0", "504.8", "497.3", "500.2"
        )
        weightUnit = "mg"
        binding.toggleWeightUnit.check(R.id.btnUnitMg)
        binding.tvWeightColHeader.text = "Weight (mg)"
        weightStrings.clear()
        weightStrings.addAll(sample)
        if (binding.etProductName.text.isNullOrBlank()) {
            binding.etProductName.setText("Paracetamol 500 mg (Sample)")
        }
        if (binding.etBatchNo.text.isNullOrBlank()) {
            binding.etBatchNo.setText("SAMPLE-001")
        }
        if (binding.etBatchSize.text.isNullOrBlank()) {
            binding.etBatchSize.setText("100,000 tabs")
        }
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
        val container = binding.containerWeightRows
        container.removeAllViews()
        rowDevViews.clear()

        val hasRows = weightStrings.isNotEmpty()
        binding.layoutWeightsHeader.visibility = if (hasRows) View.VISIBLE else View.GONE
        binding.tvWeightsEmpty.visibility = if (hasRows) View.GONE else View.VISIBLE

        val inflater = LayoutInflater.from(requireContext())
        weightStrings.forEachIndexed { index, value ->
            val row = inflater.inflate(R.layout.item_weight_row, container, false)
            val tvIdx = row.findViewById<TextView>(R.id.tvRowIndex)
            val etW = row.findViewById<EditText>(R.id.etRowWeight)
            val tvDev = row.findViewById<TextView>(R.id.tvRowDev)
            val btnDel = row.findViewById<ImageButton>(R.id.btnDeleteRow)

            tvIdx.text = String.format(Locale.US, "%02d", index + 1)
            etW.setText(value)
            etW.hint = "wt ($weightUnit)"

            etW.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val currentPos = container.indexOfChild(row)
                    if (currentPos in weightStrings.indices) {
                        weightStrings[currentPos] = s?.toString().orEmpty()
                        recalculateAll()
                    }
                }
            })

            btnDel.setOnClickListener {
                val currentPos = container.indexOfChild(row)
                if (currentPos in weightStrings.indices) {
                    weightStrings.removeAt(currentPos)
                    rebuildWeightRows()
                    recalculateAll()
                }
            }

            rowDevViews.add(tvDev)
            container.addView(row)
        }
    }

    private fun getWeightsInMg(): List<Double> {
        val factor = if (weightUnit == "g") 1000.0 else 1.0
        return weightStrings.mapNotNull { it.trim().toDoubleOrNull() }
            .filter { it.isFinite() && it > 0.0 }
            .map { it * factor }
    }

    private fun recalculateAll() {
        val b = _binding ?: return
        val factor = if (weightUnit == "g") 1000.0 else 1.0
        val parsedPerRow = weightStrings.map {
            val v = it.trim().toDoubleOrNull()
            if (v != null && v.isFinite() && v > 0.0) v * factor else null
        }
        val validMg = parsedPerRow.filterNotNull()
        val wv = UspCalculator.calculateWeightVariation(validMg)

        if (wv != null) {
            b.layoutWvStats.visibility = View.VISIBLE
            b.tvStatAvg.text = "${UspCalculator.formatDecimal(wv.avgWeightMg, 2)} mg (${wv.count})"
            b.tvStatLimit.text = UspCalculator.formatLimit(wv.uspLimitPercent)
            b.tvStatMinMax.text =
                "${UspCalculator.formatDecimal(wv.minWeightMg, 2)} / ${UspCalculator.formatDecimal(wv.maxWeightMg, 2)}"
            b.tvStatSdRsd.text =
                "${UspCalculator.formatDecimal(wv.stdDevMg, 2)} mg / ${UspCalculator.formatDecimal(wv.rsdPercent, 2)}%"
            b.tvStatVarRange.text =
                "${UspCalculator.formatSignedPercent(wv.maxNegDevPercent, 2)} to ${UspCalculator.formatSignedPercent(wv.maxPosDevPercent, 2)}"
            b.tvStatExceed.text =
                ">1×: ${wv.exceeding1xCount}   •   >2×: ${wv.exceeding2xCount}"

            UiHelpers.applyStatusPill(b.tvWvStatusBadge, wv.status)
            b.tvLiveAvgWt.text = "${UspCalculator.formatDecimal(wv.avgWeightMg, 1)} mg"
            b.tvLiveMaxVar.text = "${UspCalculator.formatDecimal(wv.maxAbsDevPercent, 2)}%"

            // Update USP <1216> sample weight guidance based on avg weight
            b.tvFriSampleHint.text =
                UspCalculator.recommendedFriabilitySampleNote(wv.avgWeightMg)
                    ?: "Limit: NMT 1.0% weight loss after 100 revolutions (25 rpm, 4 min)."

            // Update each row's deviation pill in place (never stealing EditText focus!)
            var validIdx = 0
            rowDevViews.forEachIndexed { rowIdx, tvDev ->
                if (parsedPerRow.getOrNull(rowIdx) != null && validIdx < wv.items.size) {
                    val item = wv.items[validIdx]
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

            if (wv.sampleNote != null && b.layoutPhotoPreview.visibility == View.GONE) {
                b.tvWvNote.text = wv.sampleNote
                b.tvWvNote.visibility = View.VISIBLE
            } else if (wv.sampleNote == null && b.tvWvNote.text.toString().startsWith("Note:")) {
                b.tvWvNote.visibility = View.GONE
            }
        } else {
            b.layoutWvStats.visibility = View.GONE
            UiHelpers.applyStatusPill(b.tvWvStatusBadge, QcStatus.NA, "N/A")
            b.tvLiveAvgWt.text = "—"
            b.tvLiveMaxVar.text = "—"
            b.tvFriSampleHint.text =
                "Limit: NMT 1.0% weight loss after 100 revolutions (25 rpm, 4 min)."
            rowDevViews.forEach { UiHelpers.applyStatusPill(it, QcStatus.NA, "—") }
        }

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
            wv?.status ?: QcStatus.NA,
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

        val weightsMg = getWeightsInMg()
        val wv = UspCalculator.calculateWeightVariation(weightsMg)

        val w1 = binding.etFriInitial.text?.toString()?.trim()?.toDoubleOrNull()
        val w2 = binding.etFriFinal.text?.toString()?.trim()?.toDoubleOrNull()
        val fri = UspCalculator.calculateFriability(w1, w2, friUnit, binding.cbFriVisualOk.isChecked)

        if (wv == null && fri == null &&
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

        // Persist offline photo copy if newly picked
        val savedPhotoPath = if (currentPhotoUri != null) {
            ImageUtils.saveOfflineCopy(requireContext(), currentPhotoUri!!) ?: existingPhotoPath
        } else {
            existingPhotoPath
        }

        val wvStatus = wv?.status ?: QcStatus.NA
        val friStatus = fri?.status ?: QcStatus.NA
        val overall = UspCalculator.computeOverallStatus(wvStatus, friStatus)

        val record = BatchRecord(
            id = editingRecordId,
            productName = product,
            batchNo = batchNo,
            batchSize = binding.etBatchSize.text?.toString()?.trim().orEmpty(),
            mfgDate = BatchDocOcrParser.normalizeDate(binding.etMfgDate.text?.toString().orEmpty()),
            expDate = BatchDocOcrParser.normalizeDate(binding.etExpDate.text?.toString().orEmpty()),
            disintegrationTime = binding.etDt.text?.toString()?.trim().orEmpty(),
            dtUnit = binding.actDtUnit.text?.toString()?.ifBlank { "min" } ?: "min",
            hardness = binding.etHardness.text?.toString()?.trim().orEmpty(),
            hardnessUnit = binding.actHardnessUnit.text?.toString()?.ifBlank { "N" } ?: "N",
            thickness = binding.etThickness.text?.toString()?.trim().orEmpty(),
            thicknessUnit = binding.actThicknessUnit.text?.toString()?.ifBlank { "mm" } ?: "mm",
            weightsMg = weightsMg,
            weightUnit = weightUnit,
            avgWeightMg = wv?.avgWeightMg,
            minWeightMg = wv?.minWeightMg,
            maxWeightMg = wv?.maxWeightMg,
            stdDevMg = wv?.stdDevMg,
            rsdPercent = wv?.rsdPercent,
            maxPosDevPercent = wv?.maxPosDevPercent,
            maxNegDevPercent = wv?.maxNegDevPercent,
            maxAbsDevPercent = wv?.maxAbsDevPercent,
            uspLimitPercent = wv?.uspLimitPercent,
            exceeding1xCount = wv?.exceeding1xCount ?: 0,
            exceeding2xCount = wv?.exceeding2xCount ?: 0,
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
            photoPath = savedPhotoPath,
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
        binding.etDt.setText(record.disintegrationTime)
        binding.actDtUnit.setText(record.dtUnit, false)
        binding.etHardness.setText(record.hardness)
        binding.actHardnessUnit.setText(record.hardnessUnit, false)
        binding.etThickness.setText(record.thickness)
        binding.actThicknessUnit.setText(record.thicknessUnit, false)
        binding.etRemarks.setText(record.remarks)

        weightUnit = record.weightUnit
        binding.toggleWeightUnit.check(if (weightUnit == "g") R.id.btnUnitG else R.id.btnUnitMg)
        binding.tvWeightColHeader.text = "Weight ($weightUnit)"

        val factor = if (weightUnit == "g") 1000.0 else 1.0
        weightStrings.clear()
        record.weightsMg.forEach { mg ->
            weightStrings.add(formatRawNumber(mg / factor))
        }
        rebuildWeightRows()

        friUnit = record.friabilityUnit
        binding.toggleFriUnit.check(if (friUnit == "mg") R.id.btnFriUnitMg else R.id.btnFriUnitG)
        binding.etFriInitial.setText(record.friabilityInitial?.let { formatRawNumber(it) }.orEmpty())
        binding.etFriFinal.setText(record.friabilityFinal?.let { formatRawNumber(it) }.orEmpty())
        binding.etFriRev.setText(record.friabilityRevolutions)
        binding.cbFriVisualOk.isChecked = record.friabilityVisualOk

        currentPhotoUri = null
        existingPhotoPath = record.photoPath
        if (!record.photoPath.isNullOrBlank() && File(record.photoPath).exists()) {
            val bmp = BitmapFactory.decodeFile(record.photoPath)
            currentPhotoBitmap = bmp
            if (bmp != null) {
                binding.ivSheetPreview.setImageBitmap(bmp)
                binding.tvOcrSummary.text = "Saved weight sheet photo"
                binding.btnApplyHints.visibility = View.GONE
                binding.layoutPhotoPreview.visibility = View.VISIBLE
            }
        } else {
            currentPhotoBitmap = null
            binding.layoutPhotoPreview.visibility = View.GONE
        }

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

        weightStrings.clear()
        rebuildWeightRows()

        docPhotoBitmap = null
        lastDocRawOcrText = ""
        lastDocHints = null
        binding.layoutDocPhotoPreview.visibility = View.GONE
        binding.layoutDocOcrLoading.visibility = View.GONE
        binding.btnDocReviewApply.visibility = View.GONE

        currentPhotoUri = null
        existingPhotoPath = null
        currentPhotoBitmap = null
        lastRawOcrText = ""
        lastMetadataHints = null
        binding.layoutPhotoPreview.visibility = View.GONE
        binding.layoutOcrLoading.visibility = View.GONE
        binding.tvWvNote.visibility = View.GONE
        binding.btnApplyHints.visibility = View.GONE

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
