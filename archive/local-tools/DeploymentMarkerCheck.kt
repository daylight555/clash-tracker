package com.example.clashtracker

private const val WIDTH = 320
private const val HEIGHT = 460

private fun rgb(r: Int, g: Int, b: Int): Int = r shl 16 or (g shl 8) or b

private fun field(): IntArray = IntArray(WIDTH * HEIGHT) { rgb(209, 180, 173) }.apply {
    for (y in 30 until 330) {
        for (x in 225 until 250) this[y * WIDTH + x] = rgb(242, 25, 69)
    }
    for (y in 100 until 106) {
        for (x in 41 until 87) this[y * WIDTH + x] = rgb(236, 45, 65)
    }
}
private fun IntArray.clock(x: Int, y: Int, red: Boolean, rim: Boolean) {
    for (dy in -11..11) {
        for (dx in -11..11) {
            val distance = dx * dx + dy * dy
            if (distance > 121) continue
            this[(y + dy) * WIDTH + x + dx] = when {
                distance <= 64 -> if (red) rgb(225, 48, 52) else rgb(45, 174, 239)
                rim -> rgb(229, 169, 55)
                else -> rgb(209, 180, 173)
            }
        }
    }
    for (step in 0..4) this[(y - step) * WIDTH + x - step] = rgb(65, 36, 36)
}

fun main() {
    check(DeploymentMarker.find(field(), WIDTH, HEIGHT).isEmpty())
    val red = field().apply { clock(283, 272, red = true, rim = true) }
    check(DeploymentMarker.find(red, WIDTH, HEIGHT) == listOf(DeploymentMarker(283, 272)))
    val blue = field().apply { clock(299, 329, red = false, rim = true) }
    check(DeploymentMarker.find(blue, WIDTH, HEIGHT).isEmpty())
    val redWithoutRim = field().apply { clock(283, 272, red = true, rim = false) }
    check(DeploymentMarker.find(redWithoutRim, WIDTH, HEIGHT).isEmpty())
    val two = red.apply { clock(84, 225, red = true, rim = true) }
    check(DeploymentMarker.find(two, WIDTH, HEIGHT).toSet() ==
        setOf(DeploymentMarker(283, 272), DeploymentMarker(84, 225)))
    println("Passed red clock, blue clock, red filler, HUD, and multiple-marker fixtures.")
}
