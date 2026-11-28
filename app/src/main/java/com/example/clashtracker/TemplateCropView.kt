package com.example.clashtracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class TemplateCropView(context: Context, private val screenshot: Bitmap) : View(context) {
    private val imageBounds = RectF()
    private val selection = RectF()
    private val start = PointF()
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width.toFloat() / screenshot.width, height.toFloat() / screenshot.height)
        val imageWidth = screenshot.width * scale
        val imageHeight = screenshot.height * scale
        val left = (width - imageWidth) / 2f
        val top = (height - imageHeight) / 2f
        imageBounds.set(left, top, left + imageWidth, top + imageHeight)
        canvas.drawBitmap(screenshot, null, imageBounds, imagePaint)
        if (!selection.isEmpty) {
            canvas.save()
            canvas.translate(left, top)
            canvas.scale(scale, scale)
            canvas.drawRect(selection, outlinePaint)
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageBounds.isEmpty) return false
        val x = ((event.x - imageBounds.left) * screenshot.width / imageBounds.width())
            .coerceIn(0f, screenshot.width.toFloat())
        val y = ((event.y - imageBounds.top) * screenshot.height / imageBounds.height())
            .coerceIn(0f, screenshot.height.toFloat())

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!imageBounds.contains(event.x, event.y)) return false
                start.set(x, y)
                selection.setEmpty()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                selection.set(min(start.x, x), min(start.y, y), max(start.x, x), max(start.y, y))
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
            MotionEvent.ACTION_CANCEL -> selection.setEmpty()
            else -> return true
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    fun crop(): Bitmap? {
        val left = floor(selection.left).toInt()
        val top = floor(selection.top).toInt()
        val width = ceil(selection.right).toInt() - left
        val height = ceil(selection.bottom).toInt() - top
        if (width < TemplateLibrary.MIN_SAMPLE_SIZE || height < TemplateLibrary.MIN_SAMPLE_SIZE) {
            return null
        }
        return Bitmap.createBitmap(screenshot, left, top, width, height)
    }
}
