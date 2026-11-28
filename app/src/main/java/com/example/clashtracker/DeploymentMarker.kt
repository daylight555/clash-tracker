package com.example.clashtracker

/** Finds compact red clock faces with a gold rim in a 320 px wide arena image. */
internal data class DeploymentMarker(val x: Int, val y: Int) {
    companion object {
        private const val MIN_DIAMETER = 8
        private const val MAX_DIAMETER = 24

        internal fun find(pixels: IntArray, width: Int, height: Int): List<DeploymentMarker> {
            val unvisited = BooleanArray(pixels.size) { isRed(pixels[it]) }
            val queue = IntArray(pixels.size)
            val markers = mutableListOf<DeploymentMarker>()

            for (index in pixels.indices) {
                if (!unvisited[index]) continue
                var head = 0
                var tail = 1
                queue[0] = index
                unvisited[index] = false

                var left = width
                var right = 0
                var top = height
                var bottom = 0
                while (head < tail) {
                    val pixel = queue[head++]
                    val x = pixel % width
                    val y = pixel / width
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    top = minOf(top, y)
                    bottom = maxOf(bottom, y)

                    if (x > 0 && unvisited[pixel - 1]) {
                        unvisited[pixel - 1] = false
                        queue[tail++] = pixel - 1
                    }
                    if (x + 1 < width && unvisited[pixel + 1]) {
                        unvisited[pixel + 1] = false
                        queue[tail++] = pixel + 1
                    }
                    if (y > 0 && unvisited[pixel - width]) {
                        unvisited[pixel - width] = false
                        queue[tail++] = pixel - width
                    }
                    if (y + 1 < height && unvisited[pixel + width]) {
                        unvisited[pixel + width] = false
                        queue[tail++] = pixel + width
                    }
                }

                val componentWidth = right - left + 1
                val componentHeight = bottom - top + 1
                val shortest = minOf(componentWidth, componentHeight)
                val longest = maxOf(componentWidth, componentHeight)
                if (shortest < MIN_DIAMETER || longest > MAX_DIAMETER ||
                    shortest * 3 < longest * 2 || tail * 10 < componentWidth * componentHeight * 4
                ) continue

                val center = DeploymentMarker((left + right) / 2, (top + bottom) / 2)
                if (hasGoldRim(pixels, width, height, center, (shortest + longest) / 4.0)) {
                    markers.add(center)
                }
            }
            return markers
        }

        private fun hasGoldRim(
            pixels: IntArray,
            width: Int,
            height: Int,
            center: DeploymentMarker,
            radius: Double
        ): Boolean {
            val innerRadius = radius * 0.9
            val outerRadius = radius + 4.0
            val innerSquare = innerRadius * innerRadius
            val outerSquare = outerRadius * outerRadius
            val limit = outerRadius.toInt() + 1
            var rimPixels = 0
            var goldPixels = 0
            for (y in maxOf(0, center.y - limit)..minOf(height - 1, center.y + limit)) {
                for (x in maxOf(0, center.x - limit)..minOf(width - 1, center.x + limit)) {
                    val dx = x - center.x
                    val dy = y - center.y
                    val distance = dx * dx + dy * dy
                    if (distance < innerSquare || distance > outerSquare) continue
                    rimPixels++
                    if (isGold(pixels[y * width + x])) goldPixels++
                }
            }
            return goldPixels > 0 && goldPixels * 5 >= rimPixels
        }

        private fun isRed(pixel: Int): Boolean {
            val red = pixel shr 16 and 255
            val green = pixel shr 8 and 255
            val blue = pixel and 255
            return red >= 140 && red - green >= 62 && red - blue >= 62 && green < 135
        }

        private fun isGold(pixel: Int): Boolean {
            val red = pixel shr 16 and 255
            val green = pixel shr 8 and 255
            val blue = pixel and 255
            return red >= 150 && green >= 95 && red >= green &&
                red - green <= 105 && green - blue >= 40
        }
    }
}
