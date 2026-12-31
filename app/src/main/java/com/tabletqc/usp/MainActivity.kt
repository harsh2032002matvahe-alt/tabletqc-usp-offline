package com.tabletqc.usp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.tabletqc.usp.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val newTestFragment = NewTestFragment()
    private val recordsFragment = RecordsFragment()
    private val uspRefFragment = UspRefFragment()
    private var activeFragment: Fragment = newTestFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, uspRefFragment, "ref").hide(uspRefFragment)
                .add(R.id.fragmentContainer, recordsFragment, "records").hide(recordsFragment)
                .add(R.id.fragmentContainer, newTestFragment, "test")
                .commit()
            activeFragment = newTestFragment
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_new_test -> {
                    switchTo(newTestFragment, "TabletQC USP/IP", "100% Offline • USP/IP (2026)")
                    true
                }
                R.id.nav_records -> {
                    switchTo(recordsFragment, "Batch Records", "Stored Offline on Device")
                    recordsFragment.reload()
                    true
                }
                R.id.nav_ref -> {
                    switchTo(uspRefFragment, "USP/IP Reference", "Weight Variation & Friability (2026)")
                    true
                }
                else -> false
            }
        }

        handleEditIntentIfPresent(intent?.getLongExtra(EXTRA_EDIT_RECORD_ID, -1L) ?: -1L)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleEditIntentIfPresent(intent.getLongExtra(EXTRA_EDIT_RECORD_ID, -1L))
    }

    private fun handleEditIntentIfPresent(recordId: Long) {
        if (recordId > 0L) {
            binding.root.post {
                editRecord(recordId)
            }
        }
    }

    private fun switchTo(target: Fragment, title: String, subtitle: String) {
        binding.toolbar.title = title
        binding.toolbar.subtitle = subtitle
        if (activeFragment === target) return
        supportFragmentManager.beginTransaction()
            .hide(activeFragment)
            .show(target)
            .commit()
        activeFragment = target
    }

    fun openRecordsTab() {
        binding.bottomNav.selectedItemId = R.id.nav_records
    }

    fun editRecord(recordId: Long) {
        val db = DatabaseHelper(this)
        val record = db.getRecordById(recordId) ?: return
        binding.bottomNav.selectedItemId = R.id.nav_new_test
        newTestFragment.loadForEdit(record)
    }

    companion object {
        const val EXTRA_EDIT_RECORD_ID = "extra_edit_record_id"
    }
}
