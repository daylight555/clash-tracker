package com.example.clashtracker

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import kotlin.math.roundToInt

/** Bitmap capture geometry and local model access. Runs only on the capture thread. */
internal class BattlefieldReader(context: Context) : AutoCloseable {
    private val model: ArenaUnitModel
    private val pixels = IntArray(ArenaUnitModel.WIDTH * ArenaUnitModel.HEIGHT)

    init {
        val catalog = context.assets.open("vision/unit-cards.json").bufferedReader().use { it.readText() }
        val units = JSONObject(catalog).getJSONArray("units")
        val cards = List(units.length()) { index ->
            units.getJSONObject(index).optString("card", "").takeIf { it in CardDatabase.allCardNames() }
        }
        val weights = context.assets.open("vision/units-tiles.onnx").use { it.readBytes() }
        model = ArenaUnitModel(weights, cards)
    }

    fun read(frame: Bitmap): ArenaUnitModel.Reading? {
        val height = (frame.height.toDouble() * ArenaUnitModel.WIDTH / frame.width).roundToInt()
        if (height < ArenaUnitModel.HEIGHT) return null
        val scaled = Bitmap.createScaledBitmap(frame, ArenaUnitModel.WIDTH, height, true)
        try {
            // The board keeps its width-based scale and its HUD sits near the bottom.
            val extraHeight = (height - ArenaUnitModel.REFERENCE_HEIGHT).coerceAtLeast(0)
            val top = (extraHeight + ArenaUnitModel.STRIP_TOP).coerceAtMost(height - ArenaUnitModel.HEIGHT)
            scaled.getPixels(pixels, 0, ArenaUnitModel.WIDTH, 0, top, ArenaUnitModel.WIDTH, ArenaUnitModel.HEIGHT)
            return model.run(pixels, top - ArenaUnitModel.STRIP_TOP)
        } finally {
            if (scaled !== frame) scaled.recycle()
        }
    }

    override fun close() = model.close()
}
