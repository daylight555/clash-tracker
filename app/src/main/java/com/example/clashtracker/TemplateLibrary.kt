package com.example.clashtracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.IOException

/** User-supplied deployment samples stay in the app's private storage. */
object TemplateLibrary {
    const val FRAME_WIDTH = 320
    const val MIN_SAMPLE_SIZE = 12
    private const val MAX_SAMPLE_SIZE = 120
    private const val MAX_SAMPLES_PER_CARD = 4

    private fun root(context: Context) = File(context.noBackupFilesDir, "deployment-samples")

    fun samples(context: Context): List<Pair<String, File>> =
        CardDatabase.allCardNames().sorted().flatMap { name ->
            val directory = File(root(context), name)
            (1..MAX_SAMPLES_PER_CARD).mapNotNull { slot ->
                val file = File(directory, "$slot.png")
                if (file.isFile) name to file else null
            }
        }

    fun readScreenshot(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth < FRAME_WIDTH || bounds.outHeight <= bounds.outWidth ||
            bounds.outHeight > bounds.outWidth * 4L
        ) return null

        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        while (bounds.outWidth / options.safeSampleSize() >= FRAME_WIDTH * 2) {
            options.inSampleSize = options.safeSampleSize() * 2
        }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null
        return scaleFrame(bitmap).also { if (it !== bitmap) bitmap.recycle() }
    }

    private fun BitmapFactory.Options.safeSampleSize(): Int = inSampleSize.coerceAtLeast(1)

    fun scaleFrame(bitmap: Bitmap): Bitmap {
        val height = (bitmap.height.toLong() * FRAME_WIDTH / bitmap.width).toInt()
        return Bitmap.createScaledBitmap(bitmap, FRAME_WIDTH, height.coerceAtLeast(1), true)
    }

    @Synchronized
    fun save(context: Context, cardName: String, bitmap: Bitmap) {
        require(cardName in CardDatabase.allCardNames() && '/' !in cardName && '\\' !in cardName)
        require(bitmap.width in MIN_SAMPLE_SIZE..MAX_SAMPLE_SIZE &&
            bitmap.height in MIN_SAMPLE_SIZE..MAX_SAMPLE_SIZE
        ) { "Select a tighter rectangle around the deployed unit or effect." }
        val directory = File(root(context), cardName)
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("Could not create the sample folder.")
        }
        val candidates = (1..MAX_SAMPLES_PER_CARD).map { File(directory, "$it.png") }
        val destination = candidates.firstOrNull { !it.exists() }
            ?: candidates.minBy { it.lastModified() }
        val file = AtomicFile(destination)
        val output = file.startWrite()
        try {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw IOException("Could not encode the sample.")
            }
            file.finishWrite(output)
        } catch (exception: Exception) {
            file.failWrite(output)
            throw exception
        }
    }
}
