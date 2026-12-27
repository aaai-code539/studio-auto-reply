package com.studio.autoreply

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Four-destination navigation for STUDIO.
 * Icons are drawn as strokes so no external icon dependency is required.
 */
class StudioBottomNavigation(
    context: Context,
    private val onSelected: (Int) -> Unit
) : LinearLayout(context) {
    private val items = listOf("소개", "워크스페이스", "콘솔", "설정")
    private val iconViews = ArrayList<OutlinedNavigationIcon>()
    private val labels = ArrayList<TextView>()
    private var selectedIndex = 0

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(5), dp(4), dp(5))
        setBackgroundColor(0xFF101827.toInt())
        elevation = dp(8).toFloat()

        items.forEachIndexed { index, label ->
            val item = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(2), dp(3), dp(2), dp(3))
                contentDescription = label
                setOnClickListener { onSelected(pageForNavigation(index)) }
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }

            val icon = OutlinedNavigationIcon(context, index)
            item.addView(icon, LayoutParams(dp(25), dp(25)))

            val text = TextView(context).apply {
                this.text = label
                textSize = 10f
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
                maxLines = 1
            }
            item.addView(text, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            addView(item)
            iconViews.add(icon)
            labels.add(text)
        }
        select(5, false)
    }

    fun select(pageIndex: Int, notify: Boolean = false) {
        val index = navigationIndexForPage(pageIndex)
        selectedIndex = index
        iconViews.forEachIndexed { itemIndex, icon ->
            val active = itemIndex == selectedIndex
            icon.setActive(active)
            labels[itemIndex].setTextColor(
                if (active) 0xFFBCCF5F.toInt() else 0xFF9AA7B8.toInt()
            )
            labels[itemIndex].paint.isFakeBoldText = active
            getChildAt(itemIndex).isSelected = active
        }
        if (notify) onSelected(pageForNavigation(index))
    }

    private fun pageForNavigation(index: Int): Int = when (index) {
        0 -> 5
        1 -> 0
        2 -> 3
        else -> 4
    }

    private fun navigationIndexForPage(pageIndex: Int): Int = when (pageIndex) {
        5 -> 0
        0, 1, 2 -> 1
        3 -> 2
        else -> 3
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}

private class OutlinedNavigationIcon(
    context: Context,
    private val iconType: Int
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.95f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var active = false

    fun setActive(value: Boolean) {
        active = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = resources.displayMetrics.density
        val left = (width - 24f * scale) / 2f
        val top = (height - 24f * scale) / 2f
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        paint.color = if (active) 0xFFBCCF5F.toInt() else 0xFF9AA7B8.toInt()
        paint.style = Paint.Style.STROKE

        when (iconType) {
            0 -> drawIntroduction(canvas)
            1 -> drawWorkspace(canvas)
            2 -> drawConsole(canvas)
            else -> drawSettings(canvas)
        }
        canvas.restore()
    }

    private fun drawIntroduction(canvas: Canvas) {
        canvas.drawCircle(12f, 12f, 9f, paint)
        canvas.drawLine(12f, 10f, 12f, 16f, paint)
        canvas.drawCircle(12f, 7f, 0.7f, paint)
    }

    private fun drawWorkspace(canvas: Canvas) {
        val p = Path().apply {
            moveTo(2.5f, 7f)
            lineTo(10f, 7f)
            lineTo(12f, 9f)
            lineTo(21.5f, 9f)
            lineTo(21.5f, 19f)
            lineTo(2.5f, 19f)
            close()
        }
        canvas.drawPath(p, paint)
        canvas.drawLine(2.5f, 10f, 21.5f, 10f, paint)
    }

    private fun drawCreate(canvas: Canvas) {
        canvas.drawLine(12f, 5f, 12f, 19f, paint)
        canvas.drawLine(5f, 12f, 19f, 12f, paint)
    }
    private fun drawEditor(canvas: Canvas) {
        canvas.drawLine(8f, 5f, 3f, 12f, paint)
        canvas.drawLine(3f, 12f, 8f, 19f, paint)
        canvas.drawLine(16f, 5f, 21f, 12f, paint)
        canvas.drawLine(21f, 12f, 16f, 19f, paint)
        canvas.drawLine(14f, 4f, 10f, 20f, paint)
    }

    private fun drawConsole(canvas: Canvas) {
        canvas.drawRoundRect(RectF(2.5f, 4f, 21.5f, 20f), 2f, 2f, paint)
        canvas.drawLine(6f, 9f, 9f, 12f, paint)
        canvas.drawLine(9f, 12f, 6f, 15f, paint)
        canvas.drawLine(12f, 16f, 17f, 16f, paint)
    }

    private fun drawSettings(canvas: Canvas) {
        canvas.drawCircle(12f, 12f, 3.2f, paint)
        val angles = floatArrayOf(0f, 45f, 90f, 135f, 180f, 225f, 270f, 315f)
        angles.forEach { angle ->
            val radians = Math.toRadians(angle.toDouble())
            val x1 = 12f + kotlin.math.cos(radians).toFloat() * 5.2f
            val y1 = 12f + kotlin.math.sin(radians).toFloat() * 5.2f
            val x2 = 12f + kotlin.math.cos(radians).toFloat() * 7.8f
            val y2 = 12f + kotlin.math.sin(radians).toFloat() * 7.8f
            canvas.drawLine(x1, y1, x2, y2, paint)
        }
    }
}
