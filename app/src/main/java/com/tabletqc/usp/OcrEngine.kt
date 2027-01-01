package com.tabletqc.usp

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/**
 * Shared, thread-safe, resilient offline OCR runner backed by bundled ML Kit Text Recognition.
 * - Keeps a reusable TextRecognizer client (never closed prematurely mid-task).
 * - Decodes photos ONCE on a background thread into software ARGB_8888 bitmaps.
 * - Automatically retries on a high-contrast grayscale copy (for faint handwriting / shadows),
 *   and on 90°/270° rotated copies if the image appears sideways.
 * - Falls back to InputImage.fromFilePath if BitmapFactory/ImageDecoder ever fails.
 */
object OcrEngine {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var client: TextRecognizer? = null

    private fun getClient(): TextRecognizer {
        return client ?: synchronized(this) {
            client ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
                client = it
            }
        }
    }

    fun shutdownClient() {
        synchronized(this) {
            runCatching { client?.close() }
            client = null
        }
    }

    fun formatError(err: Throwable): String {
        return when (err) {
            is MlKitException -> "ML Kit error (code ${err.errorCode}): ${err.message ?: "initialization failed"}"
            else -> "${err.javaClass.simpleName}: ${err.message ?: "Unable to read image"}"
        }
    }

    fun decodeAndRecognize(
        context: Context,
        uri: Uri,
        scoreResult: (Text) -> Int,
        onBitmapReady: (Bitmap?) -> Unit,
        onSuccess: (Text, Bitmap?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            val localFile = ImageUtils.copyUriToTempFile(appContext, uri)
            val bitmap = try {
                if (localFile != null) {
                    ImageUtils.decodeOrientedFile(localFile, maxDimension = 1800)
                } else {
                    ImageUtils.decodeOrientedBitmap(appContext, uri, maxDimension = 1800)
                }
            } catch (_: Throwable) {
                null
            }

            mainHandler.post { onBitmapReady(bitmap) }

            if (bitmap != null) {
                runMultiPassOnBitmap(
                    bitmap = bitmap,
                    scoreResult = scoreResult,
                    onSuccess = { bestText -> onSuccess(bestText, bitmap) },
                    onError = { err ->
                        // Final fallback: let ML Kit read directly from file URI
                        if (localFile != null) {
                            runFilePathFallback(
                                context = appContext,
                                fileUri = Uri.fromFile(localFile),
                                onSuccess = { t -> onSuccess(t, bitmap) },
                                onError = { onError(err) }
                            )
                        } else {
                            onError(err)
                        }
                    }
                )
            } else {
                // Bitmap decode failed (rare OEM format); try InputImage.fromFilePath directly
                val fallbackUri = localFile?.let { Uri.fromFile(it) } ?: uri
                runFilePathFallback(
                    context = appContext,
                    fileUri = fallbackUri,
                    onSuccess = { t -> onSuccess(t, null) },
                    onError = onError
                )
            }
        }
    }

    fun runMultiPassOnBitmap(
        bitmap: Bitmap,
        scoreResult: (Text) -> Int,
        onSuccess: (Text) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val recognizer = try {
            getClient()
        } catch (t: Throwable) {
            mainHandler.post { onError(t) }
            return
        }

        val safeBitmap = ImageUtils.ensureSoftwareArgb8888(bitmap)
        val input1 = InputImage.fromBitmap(safeBitmap, 0)

        recognizer.process(input1)
            .addOnSuccessListener { text1 ->
                val score1 = scoreResult(text1)
                // If Pass 1 already extracted strong data, return immediately
                if (score1 >= 6) {
                    onSuccess(text1)
                    return@addOnSuccessListener
                }

                // Pass 2: high-contrast grayscale (helps faint handwriting, shadows, photocopies)
                executor.execute {
                    val enhanced = runCatching { ImageUtils.enhanceForOcr(safeBitmap) }.getOrNull()
                    if (enhanced == null) {
                        mainHandler.post { onSuccess(text1) }
                        return@execute
                    }
                    recognizer.process(InputImage.fromBitmap(enhanced, 0))
                        .addOnSuccessListener { text2 ->
                            val score2 = scoreResult(text2)
                            runCatching { enhanced.recycle() }
                            val bestText = if (score2 > score1) text2 else text1
                            val bestScore = maxOf(score1, score2)

                            // Pass 3: If practically nothing was read, try 90° and 270° rotated (missing EXIF)
                            if (bestScore == 0 && text1.text.trim().length < 6 && text2.text.trim().length < 6) {
                                tryRotatedFallback(recognizer, safeBitmap, bestText, bestScore, scoreResult, onSuccess)
                            } else {
                                onSuccess(bestText)
                            }
                        }
                        .addOnFailureListener {
                            runCatching { enhanced.recycle() }
                            onSuccess(text1)
                        }
                }
            }
            .addOnFailureListener { err ->
                onError(err)
            }
    }

    private fun tryRotatedFallback(
        recognizer: TextRecognizer,
        bitmap: Bitmap,
        currentBest: Text,
        currentBestScore: Int,
        scoreResult: (Text) -> Int,
        onSuccess: (Text) -> Unit
    ) {
        recognizer.process(InputImage.fromBitmap(bitmap, 90))
            .addOnSuccessListener { t90 ->
                val s90 = scoreResult(t90)
                val best1 = if (s90 > currentBestScore || (s90 == currentBestScore && t90.text.length > currentBest.text.length)) t90 else currentBest
                val bestScore1 = maxOf(currentBestScore, s90)
                if (bestScore1 >= 3) {
                    onSuccess(best1)
                    return@addOnSuccessListener
                }
                recognizer.process(InputImage.fromBitmap(bitmap, 270))
                    .addOnSuccessListener { t270 ->
                        val s270 = scoreResult(t270)
                        val finalBest = if (s270 > bestScore1 || (s270 == bestScore1 && t270.text.length > best1.text.length)) t270 else best1
                        onSuccess(finalBest)
                    }
                    .addOnFailureListener { onSuccess(best1) }
            }
            .addOnFailureListener { onSuccess(currentBest) }
    }

    private fun runFilePathFallback(
        context: Context,
        fileUri: Uri,
        onSuccess: (Text) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val image = try {
            InputImage.fromFilePath(context, fileUri)
        } catch (t: Throwable) {
            mainHandler.post { onError(t) }
            return
        }
        val recognizer = try {
            getClient()
        } catch (t: Throwable) {
            mainHandler.post { onError(t) }
            return
        }
        recognizer.process(image)
            .addOnSuccessListener { text -> onSuccess(text) }
            .addOnFailureListener { err -> onError(err) }
    }
}
