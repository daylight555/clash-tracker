package com.example.clashtracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** Compares on-device deployment samples with visible content in the arena. */
class CardDetector(private val context: Context) : AutoCloseable {

    companion object {
        private const val MATCH_THRESHOLD = 0.86
        private const val MIN_SCORE_GAP = 0.04
    }

    private val templates = mutableMapOf<String, MutableList<Mat>>()
    val cardCount: Int get() = templates.size

    fun loadTemplates() {
        close()
        for ((name, file) in TemplateLibrary.samples(context)) {
            val bitmap = BitmapFactory.decodeFile(file.path) ?: continue
            val template = Mat()
            try {
                Utils.bitmapToMat(bitmap, template)
                Imgproc.cvtColor(template, template, Imgproc.COLOR_RGBA2RGB)
                templates.getOrPut(name) { mutableListOf() }.add(template)
            } catch (error: RuntimeException) {
                template.release()
                throw error
            } finally {
                bitmap.recycle()
            }
        }
    }

    fun detect(region: Bitmap): Pair<String, Double>? {
        if (templates.isEmpty()) return null
        val scene = Mat()
        val result = Mat()
        try {
            Utils.bitmapToMat(region, scene)
            Imgproc.cvtColor(scene, scene, Imgproc.COLOR_RGBA2RGB)

            var bestName: String? = null
            var bestScore = 0.0
            var runnerUp = 0.0
            for ((name, samples) in templates) {
                var cardScore = 0.0
                for (sample in samples) {
                    if (sample.rows() > scene.rows() || sample.cols() > scene.cols()) continue
                    Imgproc.matchTemplate(scene, sample, result, Imgproc.TM_SQDIFF_NORMED)
                    val similarity = 1.0 - Core.minMaxLoc(result).minVal
                    if (similarity.isFinite()) cardScore = maxOf(cardScore, similarity)
                }
                if (cardScore > bestScore) {
                    runnerUp = bestScore
                    bestScore = cardScore
                    bestName = name
                } else {
                    runnerUp = maxOf(runnerUp, cardScore)
                }
            }
            return if (bestName != null && bestScore >= MATCH_THRESHOLD &&
                bestScore - runnerUp >= MIN_SCORE_GAP
            ) bestName to bestScore else null
        } finally {
            result.release()
            scene.release()
        }
    }

    override fun close() {
        templates.values.forEach { samples -> samples.forEach { it.release() } }
        templates.clear()
    }
}
