/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** حلقة تقدم دائرية (للعدّاد التنازلي والسبحة وتقدم الأذكار). */
class RingView(ctx: Context) : View(ctx) {
    var fraction: Float = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var trackColor: Int = Color.parseColor("#33FFFFFF")
    var progressColor: Int = Ui.GOLD
    var strokeDp: Float = 10f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = Ui.dp(context, strokeDp.toInt()).toFloat()
        paint.strokeWidth = stroke
        val pad = stroke / 2 + Ui.dp(context, 2)
        val rect = RectF(pad, pad, width - pad, height - pad)
        paint.color = trackColor
        canvas.drawArc(rect, 0f, 360f, false, paint)
        paint.color = progressColor
        // يبدأ من الأعلى ويدور مع اتجاه عقارب الساعة
        canvas.drawArc(rect, -90f, 360f * fraction, false, paint)
    }
}

/** قرص بوصلة القبلة: يدور مع الجهاز وسهم ذهبي نحو الكعبة. */
class QiblaView(ctx: Context) : View(ctx) {
    /** اتجاه الجهاز الحالي بالدرجات من الشمال. */
    var deviceAzimuth: Float = 0f
        set(v) { field = v; invalidate() }
    /** اتجاه القبلة بالدرجات من الشمال. */
    var qiblaBearing: Float = 0f
        set(v) { field = v; invalidate() }
    var aligned: Boolean = false
        set(v) { field = v; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - Ui.dp(context, 10)

        // قرص الخلفية
        paint.style = Paint.Style.FILL
        paint.color = Ui.CARD
        canvas.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = Ui.dp(context, 2).toFloat()
        paint.color = Ui.BORDER
        canvas.drawCircle(cx, cy, r, paint)
        canvas.drawCircle(cx, cy, r * 0.72f, paint)

        // علامات الدرجات والاتجاهات تدور عكس اتجاه الجهاز
        val dirs = listOf("ش" to 0f, "ق" to 90f, "ج" to 180f, "غ" to 270f)
        for (deg in 0 until 360 step 15) {
            val a = Math.toRadians((deg - deviceAzimuth).toDouble())
            val inner = if (deg % 90 == 0) r * 0.82f else r * 0.90f
            paint.color = Ui.MUTED
            paint.strokeWidth = Ui.dp(context, if (deg % 90 == 0) 3 else 1).toFloat()
            canvas.drawLine(
                cx + inner * sin(a).toFloat(), cy - inner * cos(a).toFloat(),
                cx + r * 0.96f * sin(a).toFloat(), cy - r * 0.96f * cos(a).toFloat(),
                paint
            )
        }
        textPaint.textSize = Ui.dp(context, 17).toFloat()
        for ((label, deg) in dirs) {
            val a = Math.toRadians((deg - deviceAzimuth).toDouble())
            textPaint.color = if (deg == 0f) Ui.RED else Ui.INK
            canvas.drawText(
                label,
                cx + r * 0.62f * sin(a).toFloat(),
                cy - r * 0.62f * cos(a).toFloat() + Ui.dp(context, 6),
                textPaint
            )
        }

        // سهم القبلة
        val qa = Math.toRadians((qiblaBearing - deviceAzimuth).toDouble())
        val tipX = cx + r * 0.80f * sin(qa).toFloat()
        val tipY = cy - r * 0.80f * cos(qa).toFloat()
        paint.color = if (aligned) Ui.GREEN else Ui.GOLD
        paint.strokeWidth = Ui.dp(context, 6).toFloat()
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(cx, cy, tipX, tipY, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(tipX, tipY, Ui.dp(context, 13).toFloat(), paint)
        // علامة الكعبة: مربع صغير داكن داخل الدائرة الذهبية
        paint.color = Ui.GREEN_DEEP
        val s = Ui.dp(context, 7).toFloat()
        canvas.drawRect(tipX - s, tipY - s, tipX + s, tipY + s, paint)
        paint.color = Ui.GOLD
        canvas.drawRect(tipX - s, tipY - s * 0.25f, tipX + s, tipY + s * 0.05f, paint)

        // المركز
        paint.color = Ui.GREEN_DARK
        canvas.drawCircle(cx, cy, Ui.dp(context, 8).toFloat(), paint)
    }
}
