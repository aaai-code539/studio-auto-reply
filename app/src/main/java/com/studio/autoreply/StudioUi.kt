package com.studio.autoreply

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared visual system based on the supplied graphite / muted-green console references. */
object StudioUi {
    val background = Color.rgb(13, 19, 17)
    val surface = Color.rgb(20, 29, 25)
    val surfaceRaised = Color.rgb(27, 39, 33)
    val selectedSurface = Color.rgb(29, 52, 42)
    val border = Color.rgb(48, 64, 55)
    val text = Color.rgb(231, 239, 233)
    val muted = Color.rgb(143, 160, 149)
    val accent = Color.rgb(78, 222, 163)
    val green = Color.rgb(78, 222, 163)
    val amber = Color.rgb(238, 184, 92)
    val red = Color.rgb(244, 104, 104)
    val terminal = Color.rgb(7, 11, 9)
    val consoleText = Color.rgb(205, 220, 210)
    val consoleMuted = Color.rgb(120, 143, 129)

    fun mono(): Typeface = Typeface.create("monospace", Typeface.NORMAL)
    fun monoBold(): Typeface = Typeface.create("monospace", Typeface.BOLD)

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun shape(context: Context, color: Int, radius: Int = 10, stroke: Int = 0): GradientDrawable =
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

    fun panel(context: Context, padding: Int = 14): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
            background = shape(context, surface, 10, border)
        }

    fun action(context: Context, value: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = value
            textSize = 11f
            setTextColor(if (primary) Color.rgb(8, 25, 17) else StudioUi.text)
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = monoBold()
            minHeight = dp(context, 46)
            setPadding(dp(context, 13), dp(context, 10), dp(context, 13), dp(context, 10))
            background = shape(context, if (primary) accent else surfaceRaised, 8,
                if (primary) 0 else border)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun chip(context: Context, value: String, color: Int = accent): TextView =
        TextView(context).apply {
            text = value
            textSize = 9f
            setTextColor(if (color == accent || color == green) Color.rgb(8, 25, 17) else color)
            includeFontPadding = false
            typeface = monoBold()
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6))
            background = shape(context, color, 6)
        }

    fun fileGlyph(context: Context, extension: String): TextView =
        TextView(context).apply {
            text = extension.uppercase().take(4)
            textSize = 9f
            typeface = monoBold()
            gravity = Gravity.CENTER
            setTextColor(accent)
            minWidth = dp(context, 42)
            minHeight = dp(context, 38)
            background = shape(context, selectedSurface, 6)
        }

    fun rule(context: Context): View =
        View(context).apply {
            setBackgroundColor(border)
            layoutParams = LinearLayout.LayoutParams(-1, dp(context, 1))
        }

    fun addGap(context: Context, parent: LinearLayout, height: Int) {
        parent.addView(View(context), LinearLayout.LayoutParams(1, dp(context, height)))
    }

    fun addRowGap(context: Context, parent: LinearLayout, width: Int) {
        parent.addView(View(context), LinearLayout.LayoutParams(dp(context, width), 1))
    }

    fun margin(context: Context, top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom))
        }

    fun relativeTime(timestamp: Long): String {
        if (timestamp <= 0L) return "unknown"
        val seconds = ((System.currentTimeMillis() - timestamp) / 1000L).coerceAtLeast(0L)
        return when {
            seconds < 60 -> "${seconds}s ago"
            seconds < 3600 -> "${seconds / 60}m ago"
            seconds < 86400 -> "${seconds / 3600}h ago"
            else -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))
        }
    }
}