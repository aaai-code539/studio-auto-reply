package com.studio.autoreply

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Shared Termux-inspired typography and clean coding-workspace colors. */
object StudioUi {
    val background = Color.rgb(246, 246, 246)
    val surface = Color.WHITE
    val surfaceRaised = Color.rgb(207, 247, 244)
    val border = Color.rgb(205, 205, 205)
    val text = Color.rgb(20, 20, 20)
    val muted = Color.rgb(92, 92, 92)
    val accent = Color.rgb(244, 76, 126)
    val cyan = Color.rgb(67, 190, 184)
    val green = Color.rgb(58, 155, 112)
    val amber = Color.rgb(174, 125, 37)
    val red = Color.rgb(205, 65, 75)
    val terminal = Color.rgb(0, 0, 0)

    fun mono(): Typeface = Typeface.create("monospace", Typeface.NORMAL)
    fun monoBold(): Typeface = Typeface.create("monospace", Typeface.BOLD)

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun shape(context: Context, color: Int, radius: Int = 12, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radius).toFloat()
            if (stroke != 0) setStroke(dp(context, 1), stroke)
        }

    fun label(context: Context, value: String, size: Float = 14f, color: Int = text, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            includeFontPadding = false
            typeface = if (bold) monoBold() else mono()
            setLineSpacing(dp(context, 3).toFloat(), 1f)
        }

    fun panel(context: Context, padding: Int = 16): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
            background = shape(context, surface, 12, border)
        }

    fun action(context: Context, value: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = value
            textSize = 13f
            setTextColor(if (primary) Color.WHITE else StudioUi.text)
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = monoBold()
            minHeight = dp(context, 48)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            background = shape(context, if (primary) accent else surface, 10, if (primary) 0 else border)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun chip(context: Context, value: String, color: Int = cyan): TextView =
        TextView(context).apply {
            text = value
            textSize = 10f
            setTextColor(if (color == accent) Color.WHITE else StudioUi.text)
            includeFontPadding = false
            typeface = monoBold()
            gravity = Gravity.CENTER
            setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6))
            background = shape(context, color, 7)
        }

    fun addGap(context: Context, parent: LinearLayout, height: Int) {
        parent.addView(View(context), LinearLayout.LayoutParams(1, dp(context, height)))
    }

    fun addRowGap(context: Context, parent: LinearLayout, width: Int) {
        parent.addView(View(context), LinearLayout.LayoutParams(dp(context, width), 1))
    }

    fun section(context: Context, value: String): TextView =
        label(context, value, 15f, StudioUi.text, true).apply {
            setPadding(0, dp(context, 10), 0, dp(context, 10))
        }

    fun margin(context: Context, top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom))
        }
}
