package com.example.clashtracker

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** MobileNet tile probabilities from the bundled Build-A-Bot model. */
internal class ArenaUnitModel(
    weights: ByteArray,
    private val labels: List<String?>
) : AutoCloseable {
    companion object {
        const val WIDTH = 368
        const val HEIGHT = 489
        const val REFERENCE_HEIGHT = 652
        const val STRIP_TOP = 33

        private const val ROWS = 32
        private const val COLUMNS = 18
        private const val TILES = ROWS * COLUMNS
        private const val TILE_LEFT = 33.5
        private const val TILE_TOP = 79.4
        private const val TILE_WIDTH = 16.64
        private const val TILE_HEIGHT = 13.36
        private const val MIN_DEPLOYMENT_SCORE = 0.46f
        private const val MIN_FIELD_SCORE = 0.69f
        private const val SIDE_MARGIN = 0.08f
        private const val LABEL_MARGIN = 0.05f
    }

    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        environment.createSession(weights, options)
    }
    private val inputName = session.inputNames.single()
    private val shape = longArrayOf(1, HEIGHT.toLong(), WIDTH.toLong(), 3)
    private val input = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 3)

    init {
        try {
            val info = session.inputInfo.getValue(inputName).info as TensorInfo
            val output = session.outputInfo.values.single().info as TensorInfo
            check(info.type == OnnxJavaType.UINT8 && info.shape.contentEquals(shape))
            check(output.shape.contentEquals(longArrayOf(1, labels.size * 2L, ROWS.toLong(), COLUMNS.toLong())))
        } catch (error: Exception) {
            session.close()
            throw error
        }
    }

    fun run(pixels: IntArray, offset: Int): Reading {
        require(pixels.size == WIDTH * HEIGHT)
        input.clear()
        for (pixel in pixels) {
            input.put((pixel shr 16).toByte())
            input.put((pixel shr 8).toByte())
            input.put(pixel.toByte())
        }
        input.flip()
        val scores = OnnxTensor.createTensor(environment, input, shape, OnnxJavaType.UINT8).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { results ->
                (results[0] as OnnxTensor).floatBuffer
            }
        }
        return Reading(scores, offset, labels)
    }

    override fun close() = session.close()

    internal class Reading(
        private val scores: FloatBuffer,
        private val offset: Int,
        private val labels: List<String?>
    ) {
        private fun probability(unit: Int, tile: Int, enemy: Boolean): Float {
            val channel = unit * 2 + if (enemy) 1 else 0
            return scores.get(channel * TILES + tile)
        }

        fun around(x: Double, y: Double): Pair<String, Double>? {
            val markerColumn = ((x - TILE_LEFT) / TILE_WIDTH - 0.5).roundToInt()
            val markerRow = ((y - offset - TILE_TOP) / TILE_HEIGHT - 0.5).roundToInt()
            var bestUnit = -1
            var best = 0f
            var alternate = 0f
            for (unit in labels.indices) {
                var closestScore = 0f
                for (row in maxOf(0, markerRow - 2)..minOf(ROWS - 1, markerRow + 1)) {
                    for (column in maxOf(0, markerColumn - 1)..minOf(COLUMNS - 1, markerColumn + 1)) {
                        val tile = row * COLUMNS + column
                        val enemy = probability(unit, tile, true)
                        if (enemy < MIN_DEPLOYMENT_SCORE ||
                            enemy - probability(unit, tile, false) < SIDE_MARGIN
                        ) continue
                        val dx = TILE_LEFT + (column + 0.5) * TILE_WIDTH - x
                        val dy = offset + TILE_TOP + (row + 0.5) * TILE_HEIGHT - y
                        val distance = sqrt(dx * dx + dy * dy)
                        if (distance > 32.0) continue
                        closestScore = maxOf(closestScore, enemy * (1f - distance.toFloat() / 100f))
                    }
                }
                if (closestScore > best) {
                    alternate = best
                    best = closestScore
                    bestUnit = unit
                } else {
                    alternate = maxOf(alternate, closestScore)
                }
            }
            if (bestUnit < 0 || best < MIN_DEPLOYMENT_SCORE || best - alternate < LABEL_MARGIN) {
                return null
            }
            return labels[bestUnit]?.let { it to best.toDouble() }
        }

        fun onField(): List<String> {
            val evidence = mutableMapOf<String, Float>()
            for ((unit, card) in labels.withIndex()) {
                if (card == null) continue
                var best = MIN_FIELD_SCORE
                for (tile in 0 until TILES) {
                    val enemy = probability(unit, tile, true)
                    if (enemy > best && enemy - probability(unit, tile, false) >= SIDE_MARGIN) {
                        best = enemy
                    }
                }
                if (best > MIN_FIELD_SCORE) evidence[card] = maxOf(evidence[card] ?: 0f, best)
            }
            return evidence.entries.sortedByDescending { it.value }.take(4).map { it.key }
        }
    }
}
