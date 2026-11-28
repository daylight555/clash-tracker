package com.example.clashtracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc

/** Compares on-device deployment samples with visible content in the arena. */
class CardDetector(private val context: Context) : AutoCloseable {

    companion object {
        private const val MATCH_THRESHOLD = 0.86
        private const val MIN_SCORE_GAP = 0.04
    }

    private data class SearchWindow(val pixels: Mat, val markerX: Int, val markerY: Int)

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

    internal fun detect(region: Bitmap, markers: List<DeploymentMarker>): Pair<String, Double>? {
        if (templates.isEmpty() || markers.isEmpty()) return null
        val scene = Mat()
        val result = Mat()
        val windows = mutableListOf<SearchWindow>()
        try {
            Utils.bitmapToMat(region, scene)
            Imgproc.cvtColor(scene, scene, Imgproc.COLOR_RGBA2RGB)

            markers.forEach { marker ->
                val left = (marker.x - 74).coerceAtLeast(0)
                val top = (marker.y - 104).coerceAtLeast(0)
                val right = (marker.x + 75).coerceAtMost(scene.cols())
                val bottom = (marker.y + 35).coerceAtMost(scene.rows())
                windows.add(SearchWindow(
                    scene.submat(Rect(left, top, right - left, bottom - top)),
                    marker.x - left,
                    marker.y - top
                ))
            }

            var bestName: String? = null
            var bestScore = 0.0
            var runnerUp = 0.0
            for ((name, samples) in templates) {
                var cardScore = 0.0
                for (window in windows) {
                    for (sample in samples) {
                        if (sample.rows() > window.pixels.rows() || sample.cols() > window.pixels.cols()) continue
                        Imgproc.matchTemplate(window.pixels, sample, result, Imgproc.TM_SQDIFF_NORMED)
                        val match = Core.minMaxLoc(result)
                        val x = match.minLoc.x.toInt()
                        val y = match.minLoc.y.toInt()
                        if (window.markerX !in x until (x + sample.cols()) ||
                            window.markerY !in y until (y + sample.rows())
                        ) continue
                        val similarity = 1.0 - match.minVal
                        if (similarity.isFinite()) cardScore = maxOf(cardScore, similarity)
                    }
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
            windows.forEach { it.pixels.release() }
            result.release()
            scene.release()
        }
    }

    override fun close() {
        templates.values.forEach { samples -> samples.forEach { it.release() } }
        templates.clear()
    }
}
