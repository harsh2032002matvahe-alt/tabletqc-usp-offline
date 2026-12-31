package com.tabletqc.usp

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.tabletqc.usp.databinding.FragmentRecordsBinding

class RecordsFragment : Fragment() {

    private var _binding: FragmentRecordsBinding? = null
    private val binding get() = _binding!!

    private lateinit var db: DatabaseHelper
    private lateinit var adapter: RecordsAdapter
    private var currentRecords: List<BatchRecord> = emptyList()
    private var statusFilter: QcStatus? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRecordsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        db = DatabaseHelper(requireContext())

        adapter = RecordsAdapter { record ->
            val intent = Intent(requireContext(), RecordDetailActivity::class.java).apply {
                putExtra(RecordDetailActivity.EXTRA_RECORD_ID, record.id)
            }
            startActivity(intent)
        }

        binding.rvRecords.layoutManager = LinearLayoutManager(requireContext())
        binding.rvRecords.adapter = adapter

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                reload()
            }
        })

        binding.chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            statusFilter = when (checkedIds.firstOrNull()) {
                R.id.chipPass -> QcStatus.PASS
                R.id.chipFail -> QcStatus.FAIL
                else -> null
            }
            reload()
        }

        binding.btnExportAllCsv.setOnClickListener {
            if (currentRecords.isEmpty()) {
                Toast.makeText(requireContext(), "No records to export.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            runCatching {
                val file = CsvExporter.exportRecordsCsv(requireContext(), currentRecords)
                CsvExporter.shareFile(
                    requireContext(),
                    file,
                    "text/csv",
                    "Export Batch QC Records (CSV)"
                )
            }.onFailure {
                Toast.makeText(
                    requireContext(),
                    "Export failed: ${it.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        reload()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    fun reload() {
        if (_binding == null || !::db.isInitialized) return
        val query = binding.etSearch.text?.toString().orEmpty()
        currentRecords = db.getAllRecords(query, statusFilter)
        adapter.submitList(currentRecords)

        val count = currentRecords.size
        binding.tvRecordCount.text = if (count == 1) "1 record" else "$count records"
        binding.layoutEmpty.visibility = if (count == 0) View.VISIBLE else View.GONE
        binding.rvRecords.visibility = if (count == 0) View.GONE else View.VISIBLE
    }
}
