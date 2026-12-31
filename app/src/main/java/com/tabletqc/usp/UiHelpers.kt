package com.tabletqc.usp

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat

object UiHelpers {

    fun applyStatusPill(tv: TextView, status: QcStatus, customLabel: String? = null) {
        val ctx = tv.context
        val (bgRes, fgRes, label) = when (status) {
            QcStatus.PASS -> Triple(R.color.status_pass_bg, R.color.status_pass_fg, "PASS")
            QcStatus.FAIL -> Triple(R.color.status_fail_bg, R.color.status_fail_fg, "FAIL")
            QcStatus.NA -> Triple(R.color.status_na_bg, R.color.status_na_fg, "N/A")
        }
        tv.text = customLabel ?: label
        tv.setTextColor(ContextCompat.getColor(ctx, fgRes))
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(ContextCompat.getColor(ctx, bgRes))
        }
        tv.background = bg
    }

    fun applyDeviationPill(tv: TextView, level: DeviationLevel, text: String) {
        val ctx = tv.context
        val (bgRes, fgRes) = when (level) {
            DeviationLevel.OK -> Pair(R.color.status_pass_bg, R.color.status_pass_fg)
            DeviationLevel.WARN_1X -> Pair(R.color.status_warn_bg, R.color.status_warn_fg)
            DeviationLevel.FAIL_2X -> Pair(R.color.status_fail_bg, R.color.status_fail_fg)
        }
        tv.text = text
        tv.setTextColor(ContextCompat.getColor(ctx, fgRes))
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(ContextCompat.getColor(ctx, bgRes))
        }
        tv.background = bg
    }

    fun showPhotoDialog(context: Context, bitmap: Bitmap) {
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = FrameLayout(context).apply {
            setBackgroundColor(0xFF000000.toInt())
        }
        val iv = ImageView(context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val closeBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x88000000.toInt())
            }
            val size = (44 * context.resources.displayMetrics.density).toInt()
            val margin = (18 * context.resources.displayMetrics.density).toInt()
            layoutParams = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
                setMargins(margin, margin, margin, margin)
            }
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(iv)
        root.addView(closeBtn)
        dialog.setContentView(root)
        dialog.show()
    }
}
