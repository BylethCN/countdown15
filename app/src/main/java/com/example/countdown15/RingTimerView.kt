package com.example.countdown15

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 倒计时外圈：大圆面 + 内缩一圈的轨道 + 蓝色剩余进度弧 + 弧末端小圆点。
 *
 * 大圆（#FAFAFA）比轨道再外扩 8dp，浅色下在外侧渲染低分辨率柔和阴影避免 8bit 色带，
 * 深色下为圆盘边缘补充细微高光描边，使圆盘在纯黑背景下依然有层次感。
 */
class RingTimerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val strokeWidth = 4.2f * density
    private val knobRadius = 3.6f * density
    private val haloExtra = 3.5f * density

    /** 四周留白，必须大于阴影扩散半径 */
    private val inset = 64f * density

    /** 大圆比轨道多出来的半径 */
    private val discOutset = 8f * density

    val ringInset: Int
        get() = inset.toInt()

    private val trackColorLight = Color.parseColor("#EDEDED")
    private val trackColorDark = Color.parseColor("#383838")
    private val discColorLight = Color.parseColor("#FAFAFA")
    private val discColorDark = Color.parseColor("#242426")
    private val accentColor = Color.parseColor("#3481FF")
    private val accentColorDark = Color.parseColor("#2679F9")

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@RingTimerView.strokeWidth
        strokeCap = Paint.Cap.ROUND
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@RingTimerView.strokeWidth
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accentColor
    }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val darkRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = Color.argb(22, 255, 255, 255)
    }
    /** 圆点底下的“垫圈”，用圆盘底色把弧线切开，让点的左右两侧都留出空隙 */
    private val knobHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isDither = true
    }
    private val shadowBitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    private val arcRect = RectF()
    private val shadowDstRect = Rect()
    private var shadowBitmap: Bitmap? = null
    private var shadowOuter = 0f

    /** 剩余时间占比，1 = 满圈 */
    private var progress = 1f
    private var isDark = false

    /** 响铃呼吸脉动强度 0..1 */
    private var ringingPulse = 0f

    fun setProgress(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (clamped == progress) return
        progress = clamped
        invalidate()
    }

    fun setRingingPulse(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (clamped == ringingPulse) return
        ringingPulse = clamped
        invalidate()
    }

    fun setDarkTheme(dark: Boolean) {
        isDark = dark
        knobPaint.color = if (dark) accentColorDark else accentColor
        buildShadow()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shadowDstRect.set(0, 0, w, h)
        buildShadow()
    }

    private fun ringRadius(): Float =
        min(width, height) / 2f - inset - strokeWidth / 2f

    private fun discRadius(): Float = ringRadius() + discOutset

    private fun buildShadow() {
        shadowBitmap?.recycle()
        shadowBitmap = null

        if (width <= 0 || height <= 0 || isDark) return
        val discR = discRadius()
        if (discR <= 0f) return

        shadowOuter = discR + 46f * density
        val cx = width / 2f
        val cy = height / 2f + 3f * density

        // 柔和外扩阴影，轻微下移模拟自然光源
        val edge = (discR / shadowOuter).coerceIn(0f, 0.95f)
        val mid = edge + (1f - edge) * 0.45f
        shadowPaint.shader = RadialGradient(
            cx, cy, shadowOuter,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(18, 0, 0, 0),
                Color.argb(7, 0, 0, 0),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, edge, mid, 1f),
            Shader.TileMode.CLAMP
        )

        // 1/4 分辨率渲染 + 双线性放大，抹掉 8bit 渐变的色带
        val scale = 4
        val bw = max(1, width / scale)
        val bh = max(1, height / scale)
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(1f / scale, 1f / scale)
        canvas.drawCircle(cx, cy, shadowOuter, shadowPaint)

        shadowBitmap = bitmap
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val cx = width / 2f
        val cy = height / 2f
        val radius = ringRadius()
        if (radius <= 0f) return

        val discR = discRadius()
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        shadowBitmap?.let {
            canvas.drawBitmap(it, null, shadowDstRect, shadowBitmapPaint)
        }

        // 大圆
        discPaint.color = if (isDark) discColorDark else discColorLight
        canvas.drawCircle(cx, cy, discR, discPaint)
        if (isDark) {
            canvas.drawCircle(cx, cy, discR - darkRimPaint.strokeWidth / 2f, darkRimPaint)
        }

        // 内缩的轨道
        ringPaint.color = if (isDark) trackColorDark else trackColorLight
        canvas.drawCircle(cx, cy, radius, ringPaint)

        // 响铃时的柔和呼吸光环
        if (ringingPulse > 0.001f) {
            val accent = if (isDark) accentColorDark else accentColor
            val alpha = (ringingPulse * 140f).roundToInt().coerceIn(0, 255)
            pulsePaint.color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawCircle(cx, cy, radius, pulsePaint)
        }

        if (progress <= 0.0005f) return

        val sweep = 360f * progress
        val accent = if (isDark) accentColorDark else accentColor
        ringPaint.color = accent
        canvas.drawArc(arcRect, START_ANGLE, sweep, false, ringPaint)

        val radians = Math.toRadians((START_ANGLE + sweep).toDouble())
        val knobX = cx + radius * cos(radians).toFloat()
        val knobY = cy + radius * sin(radians).toFloat()

        // 剩余弧线极短时平滑缩小圆点与垫圈，避免结束瞬间突兀消失
        val arcLength = radius * Math.toRadians(sweep.toDouble()).toFloat()
        val haloRadius = knobRadius + haloExtra
        val knobScale = (arcLength / (haloRadius * 1.6f)).coerceIn(0f, 1f)
        if (knobScale > 0.01f) {
            knobHaloPaint.color = if (isDark) discColorDark else discColorLight
            canvas.drawCircle(knobX, knobY, haloRadius * knobScale, knobHaloPaint)
            knobPaint.color = accent
            knobPaint.alpha = (knobScale * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(knobX, knobY, knobRadius * knobScale, knobPaint)
            knobPaint.alpha = 255
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        shadowBitmap?.recycle()
        shadowBitmap = null
    }

    private companion object {
        const val START_ANGLE = -90f
    }
}

