package com.studio.autoreply

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Shared compact visual language for the STUDIO developer workspace. */
object StudioUi {
    val background = Color.rgb(10, 14, 24)
    val surface = Color.rgb(18, 25, 40)
    val surfaceRaised = Color.rgb(25, 35, 54)
    val border = Color.rgb(43, 57, 80)
    val text = Color.rgb(239, 244, 255)
    val muted = Color.rgb(153, 169, 194)
    val accent = Color.rgb(130, 105, 255)
    val cyan = Color.rgb(56, 211, 201)
    val green = Color.rgb(81, 211, 151)
    val amber = Color.rgb(232, 184, 91)
    val red = Color.rgb(242, 112, 125)

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun shape(context: Context, color: Int, radius: Int = 18, stroke: Int = 0): GradientDrawable =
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
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setLineSpacing(dp(context, 3).toFloat(), 1f)
        }

    fun panel(context: Context, padding: Int = 16): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
            background = shape(context, surface, 16, border)
        }

    fun action(context: Context, value: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = value
            textSize = 14f
            setTextColor(if (primary) Color.WHITE else StudioUi.text)
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            minHeight = dp(context, 48)
            setPadding(dp(context, 15), dp(context, 10), dp(context, 15), dp(context, 10))
            background = shape(context, if (primary) accent else surfaceRaised, 12, if (primary) 0 else border)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun chip(context: Context, value: String, color: Int = cyan): TextView =
        TextView(context).apply {
            text = value
            textSize = 10f
            setTextColor(color)
            includeFontPadding = false
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6))
            background = shape(context, Color.argb(28, Color.red(color), Color.green(color), Color.blue(color)), 50)
        }

    fun addGap(context: Context, parent: LinearLayout, height: Int) {
        parent.addView(View(context), LinearLayout.LayoutParams(1, dp(context, height)))
    }

    fun addRowGap(context: Context, parent: LinearLayout, width: Int) {
        parent.addView(View(context), LinearLayout.LayoutParams(dp(context, width), 1))
    }

    fun section(context: Context, value: String): TextView =
        label(context, value, 16f, StudioUi.text, true).apply {
            setPadding(0, dp(context, 10), 0, dp(context, 10))
        }

    fun margin(context: Context, top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom))
        }
}
