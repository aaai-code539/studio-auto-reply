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

/** Shared STUDIO design system: sans-serif UI, monospace only for source and terminal output. */
object StudioUi {
    val background = Color.rgb(255, 255, 255)
    val surface = Color.rgb(255, 255, 255)
    val surfaceRaised = Color.rgb(241, 245, 249)
    val selectedSurface = Color.rgb(209, 250, 229)
    val border = Color.rgb(226, 232, 240)
    val text = Color.rgb(17, 24, 39)
    val muted = Color.rgb(71, 85, 105)
    val accent = Color.rgb(6, 95, 70)
    val green = Color.rgb(6, 95, 70)
    val amber = Color.rgb(146, 64, 14)
    val red = Color.rgb(185, 28, 28)
    val terminal = Color.rgb(248, 250, 252)
    val consoleText = Color.rgb(17, 24, 39)
    val consoleMuted = Color.rgb(71, 85, 105)

    private val pretendardSemiBold: Typeface by lazy {
        Typeface.createFromAsset(appContext.assets, "fonts/Pretendard-SemiBold.otf")
    }
    private val pretendardBold: Typeface by lazy {
        Typeface.createFromAsset(appContext.assets, "fonts/Pretendard-Bold.otf")
    }
    private lateinit var appContext: Context

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun ui(): Typeface = pretendardSemiBold
    fun uiMedium(): Typeface = pretendardBold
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
            typeface = if (bold) uiMedium() else ui()
            setLineSpacing(dp(context, 3).toFloat(), 1f)
        }

    fun panel(context: Context, padding: Int = 16): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
            background = shape(context, surface, 14, border)
        }

    fun action(context: Context, value: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = value
            textSize = 13f
            setTextColor(if (primary) Color.WHITE else StudioUi.text)
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = uiMedium()
            minHeight = dp(context, 48)
            setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11))
            background = shape(context, if (primary) accent else surfaceRaised, 11,
                if (primary) 0 else border)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun chip(context: Context, value: String, color: Int = accent): TextView =
        TextView(context).apply {
            text = value
            textSize = 10f
            val backgroundColor = when (color) {
                amber -> Color.rgb(254, 243, 199)
                red -> Color.rgb(254, 226, 226)
                else -> color
            }
            val foregroundColor = when (color) {
                accent, green -> Color.WHITE
                amber -> Color.rgb(120, 53, 15)
                red -> Color.rgb(127, 29, 29)
                else -> color
            }
            setTextColor(foregroundColor)
            includeFontPadding = false
            typeface = uiMedium()
            gravity = Gravity.CENTER
            setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6))
            background = shape(context, backgroundColor, 7)
        }

    fun fileGlyph(context: Context, extension: String): TextView =
        TextView(context).apply {
            text = extension.uppercase().take(4)
            textSize = 10f
            typeface = monoBold()
            gravity = Gravity.CENTER
            setTextColor(accent)
            minWidth = dp(context, 44)
            minHeight = dp(context, 42)
            background = shape(context, selectedSurface, 9)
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
        if (timestamp <= 0L) return "알 수 없음"
        val seconds = ((System.currentTimeMillis() - timestamp) / 1000L).coerceAtLeast(0L)
        return when {
            seconds < 60 -> "방금 전"
            seconds < 3600 -> "${seconds / 60}분 전"
            seconds < 86400 -> "${seconds / 3600}시간 전"
            else -> SimpleDateFormat("yyyy.MM.dd", Locale.KOREA).format(Date(timestamp))
        }
    }
}
