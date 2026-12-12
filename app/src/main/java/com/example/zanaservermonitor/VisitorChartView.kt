package com.example.zanaservermonitor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * ZANA_VISITOR_CHART_V1
 * Balkendiagramm: aktuelle Periode (Cyan) neben der Vergleichsperiode (Lila, halbtransparent).
 * Große, kontrastreiche Beschriftung; Antippen wählt einen Balken.
 */
class VisitorChartView(context: Context) : View(context) {

    var labels: List<String> = emptyList()
    var current: List<Int?> = emptyList()
    var previous: List<Int?>? = null
    var selected: Int = -1
    var onSelect: ((Int) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val curColor = Color.parseColor("#3FD3F0")
    private val prevColor = Color.parseColor("#A78BFA")

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#24384E"); strokeWidth = 1f * d
    }
    private val axisText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AFC2D6"); textSize = 12f * sp; typeface = Typeface.DEFAULT
    }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C9D6E3"); textSize = 12f * sp; textAlign = Paint.Align.CENTER
    }
    private val valueText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 12.5f * sp; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val selectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 63, 211, 240) }
    private val rect = RectF()

    fun update(labels: List<String>, current: List<Int?>, previous: List<Int?>?, selected: Int) {
        this.labels = labels; this.current = current; this.previous = previous; this.selected = selected
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (270 * d).toInt())
    }

    /** Obergrenze der Achse: 4 gleichmäßige, „runde“ Schritte. */
    private fun niceMax(v: Int): Int {
        if (v <= 4) return 4
        val x = v / 4.0
        val mag = 10.0.pow(kotlin.math.floor(log10(x)))
        val step = listOf(1.0, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).map { it * mag }.first { it >= x }
        return ceil(step * 4).toInt()
    }

    private fun short(v: Int) = when {
        v >= 1_000_000 -> String.format(Lang.locale(context), "%.1f", v / 1_000_000.0) + Lang.pick(context, " Mio", "M", " ملیۆن")
        v >= 10_000 -> "${v / 1000}" + Lang.pick(context, " Tsd", "k", " هەزار")
        else -> v.toString()
    }

    private val leftPad get() = 40f * d
    private val bottomPad get() = 26f * d
    private val topPad get() = 22f * d

    override fun onDraw(canvas: Canvas) {
        val n = labels.size
        if (n == 0) return
        val all = current.filterNotNull() + previous.orEmpty().filterNotNull()
        val top = niceMax(max(1, all.maxOrNull() ?: 0))
        val chartW = width - leftPad - 4 * d
        val chartH = height - topPad - bottomPad
        val baseY = topPad + chartH

        // Gitter + Achse
        for (i in 0..4) {
            val y = baseY - chartH * i / 4f
            canvas.drawLine(leftPad, y, width.toFloat(), y, gridPaint)
            canvas.drawText(short(top * i / 4), 2 * d, y + 4 * d, axisText)
        }

        val slot = chartW / n
        val pair = previous != null
        val barW = if (pair) slot * 0.36f else slot * 0.62f
        val radius = minOf(5f * d, barW / 2)
        val labelStep = ceil(n / 8.0).toInt().coerceAtLeast(1)
        val showValues = n <= 14

        for (i in 0 until n) {
            val cx = leftPad + slot * i + slot / 2
            if (i == selected) canvas.drawRect(cx - slot / 2, topPad - 6 * d, cx + slot / 2, baseY, selectPaint)

            val prevV = previous?.getOrNull(i)
            if (pair && prevV != null && prevV > 0) {
                val h = chartH * prevV / top
                rect.set(cx + 1 * d, baseY - h, cx + 1 * d + barW, baseY)
                barPaint.color = prevColor; barPaint.alpha = 150
                canvas.drawRoundRect(rect, radius, radius, barPaint)
                canvas.drawRect(rect.left, rect.bottom - radius, rect.right, rect.bottom, barPaint)
            }
            val curV = current.getOrNull(i)
            if (curV != null) {
                val h = if (curV > 0) maxOf(chartH * curV / top, 2 * d) else 0f
                val left = if (pair) cx - 1 * d - barW else cx - barW / 2
                rect.set(left, baseY - h, left + barW, baseY)
                barPaint.color = curColor; barPaint.alpha = 255
                if (h > 0) {
                    canvas.drawRoundRect(rect, radius, radius, barPaint)
                    canvas.drawRect(rect.left, rect.bottom - minOf(radius, h), rect.right, rect.bottom, barPaint)
                }
                if ((showValues || i == selected) && curV > 0) {
                    canvas.drawText(short(curV), rect.centerX(), baseY - h - 5 * d, valueText)
                }
            }
            if (i % labelStep == 0 || i == selected) {
                labelText.typeface = if (i == selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                labelText.color = if (i == selected) Color.WHITE else Color.parseColor("#C9D6E3")
                canvas.drawText(labels[i], cx, height - 8 * d, labelText)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (labels.isEmpty()) return false
        if (event.action == MotionEvent.ACTION_DOWN) return true
        if (event.action == MotionEvent.ACTION_UP) {
            val slot = (width - leftPad - 4 * d) / labels.size
            val i = ((event.x - leftPad) / slot).toInt()
            if (i in labels.indices) {
                selected = i
                invalidate()
                onSelect?.invoke(i)
            }
            return true
        }
        return super.onTouchEvent(event)
    }
}
