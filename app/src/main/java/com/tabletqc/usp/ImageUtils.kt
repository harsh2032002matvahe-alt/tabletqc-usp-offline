package com.tabletqc.usp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

object ImageUtils {

    fun createCameraPhotoFile(context: Context): File {
        val dir = File(context.cacheDir, "photos").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(dir, "sheet_${stamp}_${System.currentTimeMillis() % 1000}.jpg")
    }

    /**
     * Copies any content:// URI (including one-time picker grants) into a local cache file
     * so EXIF inspection, OCR retries, rotation, and offline saving never fail on stream re-open.
     */
    fun copyUriToTempFile(context: Context, uri: Uri): File? {
        return runCatching {
            if (uri.scheme == "file" && uri.path != null) {
                val src = File(uri.path!!)
                if (src.exists() && src.canRead() && src.length() > 0L) return src
            }
            val dir = File(context.cacheDir, "photos").apply { mkdirs() }
            val outFile = File(dir, "scan_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            if (outFile.length() == 0L) {
                outFile.delete()
                null
            } else {
                outFile
            }
        }.getOrNull()
    }

    /**
     * Safely decodes an image into a software ARGB_8888 Bitmap (required by ML Kit),
     * applying EXIF orientation and falling back to ImageDecoder / smaller sizes on OOM.
     */
    fun decodeOrientedBitmap(context: Context, uri: Uri, maxDimension: Int = 2048): Bitmap? {
        val localFile = copyUriToTempFile(context, uri)
        if (localFile != null) {
            return decodeOrientedFile(localFile, maxDimension)
        }
        return decodeViaStream(context, uri, maxDimension)
    }

    fun decodeOrientedFile(file: File, maxDimension: Int = 2048): Bitmap? {
        // Attempt 1: BitmapFactory at target maxDimension, then smaller if OutOfMemory
        for (target in listOf(maxDimension, 1600, 1280, 1024).distinct()) {
            try {
                val bmp = decodeFileWithSampleSize(file, target)
                if (bmp != null) return ensureSoftwareArgb8888(bmp)
            } catch (_: OutOfMemoryError) {
                System.gc()
            }
        }

        // Attempt 2: ImageDecoder on API 28+ (handles HEIC/WebP/unusual OEM JPEG headers)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return runCatching {
                val source = ImageDecoder.createSource(file)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    val side = max(info.size.width, info.size.height)
                    if (side > maxDimension) {
                        val scale = maxDimension.toFloat() / side.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
                ensureSoftwareArgb8888(decoded)
            }.getOrNull()
        }
        return null
    }

    private fun decodeFileWithSampleSize(file: File, maxDimension: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var inSampleSize = 1
        val maxSide = max(rawW, rawH)
        while ((maxSide / inSampleSize) > maxDimension * 1.5) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null

        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val rotated = applyExifOrientation(decoded, orientation)
        val side = max(rotated.width, rotated.height)
        return if (side > maxDimension) {
            val scale = maxDimension.toFloat() / side.toFloat()
            val nw = (rotated.width * scale).toInt().coerceAtLeast(1)
            val nh = (rotated.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(rotated, nw, nh, true).also {
                if (it !== rotated) rotated.recycle()
            }
        } else {
            rotated
        }
    }

    private fun decodeViaStream(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    val side = max(info.size.width, info.size.height)
                    if (side > maxDimension) {
                        val scale = maxDimension.toFloat() / side.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return ensureSoftwareArgb8888(decoded)
        }
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            } ?: return null
            val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
            if (maxSide <= 0) return null
            var sample = 1
            while ((maxSide / sample) > maxDimension * 1.5) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            ensureSoftwareArgb8888(bmp)
        }.getOrNull()
    }

    private fun applyExifOrientation(decoded: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        return if (!matrix.isIdentity) {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }
    }

    fun ensureSoftwareArgb8888(src: Bitmap): Bitmap {
        return if (src.config == Bitmap.Config.ARGB_8888) {
            src
        } else {
            src.copy(Bitmap.Config.ARGB_8888, false) ?: src
        }
    }

    fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /**
     * Generates a high-contrast grayscale bitmap to boost faint pen ink, shadows,
     * and photocopied BMR/Indent sheets for a secondary OCR pass.
     */
    fun enhanceForOcr(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Step 1: Grayscale + moderate contrast & brightness stretch
        val saturation = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.65f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 12f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        saturation.postConcat(contrastMatrix)
        paint.colorFilter = ColorMatrixColorFilter(saturation)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    /**
     * Saves a compressed offline copy of a bitmap into app-private storage.
     */
    fun saveBitmapOfflineCopy(context: Context, bmp: Bitmap, prefix: String = "qc_sheet"): String? {
        return runCatching {
            val dir = File(context.filesDir, "batch_photos").apply { mkdirs() }
            val file = File(dir, "${prefix}_${System.currentTimeMillis()}_${System.nanoTime() % 10000}.jpg")
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            file.absolutePath
        }.getOrNull()
    }

    /**
     * Saves a compressed offline copy of the scanned weight sheet photo into app-private storage.
     */
    fun saveOfflineCopy(context: Context, uri: Uri): String? {
        return runCatching {
            val bmp = decodeOrientedBitmap(context, uri, maxDimension = 1600) ?: return null
            saveBitmapOfflineCopy(context, bmp).also { bmp.recycle() }
        }.getOrNull()
    }
}
