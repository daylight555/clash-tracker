package com.example.clashtracker

import java.io.File
import java.nio.FloatBuffer

fun main(args: Array<String>) {
    val labels = List(110) { i -> if (i == 53) "Knight" else if (i == 13) "Cannon" else null }
    val fullGrid = 32 * 18
    val row = 12
    val col = 12
    val tile = row * 18 + col
    val x = 33.5 + (col + 0.5) * 16.64
    val y = 79.4 + (row + 0.5) * 13.36 + 115
    val values = FloatArray(220 * fullGrid)
    fun set(unit: Int, enemy: Boolean, value: Float) {
        values[(2 * unit + if (enemy) 1 else 0) * fullGrid + tile] = value
    }
    fun read() = ArenaUnitModel.Reading(FloatBuffer.wrap(values), 115, labels)
    set(53, false, 0.92f)
    check(read().around(x, y) == null)
    check(read().onField().isEmpty())
    set(53, false, 0.02f)
    set(53, true, 0.91f)
    check(read().around(x, y)?.first == "Knight")
    check(read().onField() == listOf("Knight"))
    check(read().around(x, y + 110) == null)
    set(13, true, 0.89f)
    check(read().around(x, y) == null)
    set(13, true, 0f)
    set(2, true, 0.99f)
    check(read().around(x, y) == null)

    val tracking = TrackedDeployments()
    val marker = DeploymentMarker(123, 224)
    val knight = "Knight" to 0.91
    val first = tracking.observe(listOf(marker), 0).single()
    check(first.confirm(knight) == null)
    val second = tracking.observe(emptyList(), 400).single()
    check(second.confirm(knight) == knight)
    check(tracking.observe(listOf(marker), 500).isEmpty())
    check(tracking.observe(emptyList(), 1_800).isEmpty())
    check(tracking.observe(listOf(marker), 1_850).single().confirm(knight) == null)

    val modelFile = File(args[0])
    ArenaUnitModel(modelFile.readBytes(), labels).use { model ->
        val blank = model.run(IntArray(ArenaUnitModel.WIDTH * ArenaUnitModel.HEIGHT), 0)
        check(blank.onField().isEmpty())
        check(blank.around(150.0, 285.0) == null)
    }
    println("Model executed locally. Opponent channel, ambiguous/unknown labels, proximity, and one charge per marker passed.")
}
