package com.example.countdown15

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.res.ResourcesCompat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

class WheelPicker @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var minValue: Int = 0
    var maxValue: Int = 23

    var value: Int = 0
        private set

    var wrapSelectorWheel: Boolean = false

    private var visibleCount = 5
    private var itemHeight = 0f
    private var textSize = 56f
    private var currentOffset = 0f

    private var lastY = 0f
    private var dragDistance = 0f
    private var wasAnimatingOnDown = false
    private var velocityTracker: VelocityTracker? = null
    private var minFlingVelocity = 0
    private var touchSlop = 0

    private var animRunnable: Runnable? = null

    private var vibrator: Vibrator? = null
    private var lastRoundedOffset = 0
    private var lastVibrateTime = 0L

    /** 是否黑主题 */
    private var isDark = false

    /** 外围非中心数字展开进度（0 = 完全收拢隐藏，1 = 正常展示），用于飞入/飞回衔接动画 */
    private var peripheralReveal = 1f

    /** 飞入/飞回动画进行时隐藏中心行，避免与飞行副本重叠重影 */
    private var hideCenterItem = false

    var onValueChangedListener: ((Int) -> Unit)? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.BLACK
    }

    init {
        isClickable = true
        isFocusable = true

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        // 用 Roboto-Regular 字体
        try {
            ResourcesCompat.getFont(context, R.font.robotoregular)?.let {
                textPaint.typeface = it
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.WheelPicker)
            minValue = ta.getInt(R.styleable.WheelPicker_wp_minValue, minValue)
            maxValue = ta.getInt(R.styleable.WheelPicker_wp_maxValue, maxValue)
            value = ta.getInt(R.styleable.WheelPicker_wp_value, value)
            wrapSelectorWheel = ta.getBoolean(R.styleable.WheelPicker_wp_wrap, wrapSelectorWheel)
            visibleCount = ta.getInt(R.styleable.WheelPicker_wp_visibleCount, visibleCount)
            textSize = ta.getDimension(R.styleable.WheelPicker_wp_textSize, textSize)
            ta.recycle()
        }
        if (visibleCount < 3) visibleCount = 3
        if (visibleCount % 2 == 0) visibleCount += 1

        val vc = ViewConfiguration.get(context)
        minFlingVelocity = (vc.scaledMinimumFlingVelocity * 3.0f).toInt()
        touchSlop = vc.scaledTouchSlop
    }

    /** 主题切换：黑主题时文字为白色 */
    fun setDarkTheme(dark: Boolean) {
        if (isDark == dark) return
        isDark = dark
        invalidate()
    }

    fun getPeripheralReveal(): Float = peripheralReveal

    /** 同步设置外围数字展开进度与中心行显隐，用于与主界面的飞入/飞回动画衔接 */
    fun setTransitionState(reveal: Float, hideCenter: Boolean) {
        val clamped = reveal.coerceIn(0f, 1f)
        if (peripheralReveal == clamped && hideCenterItem == hideCenter) return
        peripheralReveal = clamped
        hideCenterItem = hideCenter
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        textPaint.textSize = textSize
        val fm = textPaint.fontMetrics
        // 行高系数 0.80
        itemHeight = (fm.descent - fm.ascent) * 0.80f

        val width = (90 * resources.displayMetrics.density).toInt()
        var height = (itemHeight * visibleCount).toInt() + paddingTop + paddingBottom
        if (height < 100) {
            height = (itemHeight * visibleCount).toInt().coerceAtLeast(300)
        }

        setMeasuredDimension(
            resolveSize(width, widthMeasureSpec),
            resolveSize(height, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (itemHeight <= 0f) return

        val centerY = height / 2f
        val halfVisible = visibleCount / 2f

        val minK = floor(((0f - centerY) / itemHeight - currentOffset).toDouble()).toInt() - 1
        val maxK = ceil(((height - centerY) / itemHeight - currentOffset).toDouble()).toInt() + 1

        for (k in minK..maxK) {
            if (hideCenterItem && k == 0) continue

            val displayValue = value + k
            val v = normalizeValue(displayValue) ?: continue

            val distFromCenter = abs(k + currentOffset)
            val edgeProgress = (distFromCenter / halfVisible).coerceIn(0f, 1f)
            if (edgeProgress >= 1f) continue

            val tScale = (distFromCenter / 2f).coerceIn(0f, 1f)
            val scale = 1.0f - tScale * 0.44f
            // 参考小米时钟柔和的灰度层次：外围数字更轻盈，淡入淡出更通透自然
            val baseAlphaRatio = (1.0 - edgeProgress.toDouble()).pow(1.35).toFloat()
            var alphaF = baseAlphaRatio * 255f
            val y = centerY + (k + currentOffset) * itemHeight

            // 飞入/飞回过渡期间，外围数字原地纯粹柔和淡入淡出（无生硬跳动）
            if (k != 0 && peripheralReveal < 0.999f) {
                if (peripheralReveal <= 0.001f) continue
                alphaF *= peripheralReveal
            }

            val alpha = alphaF.roundToInt().coerceIn(0, 255)
            if (alpha <= 0) continue

            drawItem(canvas, v, y, scale, alpha)
        }
    }

    private fun normalizeValue(raw: Int): Int? {
        val range = maxValue - minValue + 1
        if (range <= 0) return null
        return if (wrapSelectorWheel) {
            var v = (raw - minValue) % range
            if (v < 0) v += range
            minValue + v
        } else {
            if (raw < minValue || raw > maxValue) null else raw
        }
    }

    private fun drawItem(canvas: Canvas, v: Int, y: Float, scale: Float, alpha: Int) {
        val text = String.format(Locale.US, "%02d", v)
        textPaint.textSize = textSize * scale
        // 黑主题用白色，白主题用黑色
        val base = if (isDark) 255 else 0
        textPaint.color = Color.argb(alpha, base, base, base)

        val fm = textPaint.fontMetrics
        val baseline = y - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, width / 2f, baseline, textPaint)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || itemHeight <= 0f) return false

        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (peripheralReveal < 1f || hideCenterItem) {
                    peripheralReveal = 1f
                    hideCenterItem = false
                    invalidate()
                }
                wasAnimatingOnDown = animRunnable != null
                cancelAnimation()
                // 仅吸收整数格偏移，保留小数部分，避免按停惯性滑动时画面跳变
                absorbWholeOffset()
                lastRoundedOffset = currentOffset.roundToInt()
                parent?.requestDisallowInterceptTouchEvent(true)
                lastY = event.y
                dragDistance = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - lastY
                lastY = event.y
                var nextOffset = currentOffset + dy / itemHeight
                if (!wrapSelectorWheel) {
                    val minOff = (value - maxValue).toFloat() - 0.35f
                    val maxOff = (value - minValue).toFloat() + 0.35f
                    nextOffset = nextOffset.coerceIn(minOff, maxOff)
                }
                currentOffset = nextOffset
                dragDistance += abs(dy)
                checkVibration()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.computeCurrentVelocity(1000)
                val vy = velocityTracker?.yVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                if (event.actionMasked == MotionEvent.ACTION_UP &&
                    !wasAnimatingOnDown &&
                    dragDistance < touchSlop
                ) {
                    // 点击上下数字直接平滑步进
                    val tapRows = ((event.y - height / 2f) / itemHeight).roundToInt().coerceIn(-2, 2)
                    if (tapRows != 0) {
                        val rawTarget = currentOffset - tapRows
                        val target = clampTargetOffset(rawTarget.roundToInt().toFloat())
                        animateOffsetTo(target)
                        performClick()
                        return true
                    }
                    performClick()
                }

                if (event.actionMasked == MotionEvent.ACTION_UP && abs(vy) > minFlingVelocity) {
                    fling(vy)
                } else {
                    snapToNearest()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun clampTargetOffset(target: Float): Float {
        if (wrapSelectorWheel) return target
        val minOff = (value - maxValue).toFloat()
        val maxOff = (value - minValue).toFloat()
        return target.coerceIn(minOff, maxOff)
    }

    private fun checkVibration() {
        val rounded = currentOffset.roundToInt()
        if (rounded == lastRoundedOffset) return
        lastRoundedOffset = rounded
        vibrate()
    }

    private fun vibrate() {
        try {
            val vb = vibrator ?: return
            if (!vb.hasVibrator()) return
            val now = SystemClock.uptimeMillis()
            if (now - lastVibrateTime < 28L) return
            lastVibrateTime = now
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vb.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vb.vibrate(VibrationEffect.createOneShot(5, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vb.vibrate(5)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun snapToNearest() {
        val target = clampTargetOffset(currentOffset.roundToInt().toFloat())
        animateOffsetTo(target)
    }

    private fun fling(velocityPxPerSec: Float) {
        // 按行高归一化速度，不同屏幕密度下手感一致
        val itemsPerSec = velocityPxPerSec / itemHeight
        val deltaBySpeed = itemsPerSec * 0.30f
        val deltaByDistance = (dragDistance / itemHeight) * 0.12f
        val sign = if (deltaBySpeed >= 0f) 1f else -1f
        val delta = (deltaBySpeed + sign * deltaByDistance).coerceIn(-25f, 25f)
        val target = clampTargetOffset((currentOffset + delta).roundToInt().toFloat())
        animateOffsetTo(target)
    }

    private fun animateOffsetTo(target: Float) {
        cancelAnimation()

        val start = currentOffset
        val diff = target - start
        if (abs(diff) < 0.005f) {
            applyFinalOffset(target)
            return
        }
        val distance = abs(diff)
        val duration = if (distance <= 1.05f) {
            (150 + (distance * 110f).toInt()).coerceIn(140, 260).toLong()
        } else {
            (280 + (sqrt(distance.toDouble()) * 230.0).toInt()).coerceIn(280, 1200).toLong()
        }
        val useQuartic = distance > 1.05f

        val startTime = SystemClock.uptimeMillis()
        val runnable = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.uptimeMillis() - startTime
                val t = min(1f, elapsed / duration.toFloat())
                val inv = 1f - t
                // 单一平滑减速曲线，消除原先末端长时间停滞与分段顿挫
                val eased = if (useQuartic) {
                    1f - inv * inv * inv * inv
                } else {
                    1f - inv * inv * inv
                }
                currentOffset = start + diff * eased
                checkVibration()
                invalidate()
                if (t < 1f) {
                    postOnAnimation(this)
                } else {
                    animRunnable = null
                    applyFinalOffset(target)
                }
            }
        }
        animRunnable = runnable
        postOnAnimation(runnable)
    }

    private fun absorbWholeOffset() {
        val whole = currentOffset.roundToInt()
        if (whole != 0) {
            currentOffset -= whole
            applyValueDelta(-whole)
        }
    }

    private fun applyValueDelta(delta: Int) {
        if (delta == 0) return
        val range = maxValue - minValue + 1
        if (range <= 0) return
        val raw = value + delta
        val newValue = if (wrapSelectorWheel) {
            minValue + ((raw - minValue) % range + range) % range
        } else {
            raw.coerceIn(minValue, maxValue)
        }
        if (newValue != value) {
            value = newValue
            onValueChangedListener?.invoke(value)
        }
    }

    private fun applyFinalOffset(target: Float) {
        val delta = -target.roundToInt()
        currentOffset = 0f
        lastRoundedOffset = 0
        applyValueDelta(delta)
        invalidate()
    }

    fun setValue(v: Int) {
        cancelAnimation()
        val range = maxValue - minValue + 1
        if (range <= 0) return
        value = if (wrapSelectorWheel) {
            minValue + ((v - minValue) % range + range) % range
        } else {
            v.coerceIn(minValue, maxValue)
        }
        currentOffset = 0f
        lastRoundedOffset = 0
        invalidate()
    }

    /** 把还在惯性/回弹动画里的滚轮立刻落位到当前正中间的那个数字 */
    fun commitPendingValue() {
        cancelAnimation()
        applyFinalOffset(currentOffset)
    }

    private fun cancelAnimation() {
        animRunnable?.let { removeCallbacks(it) }
        animRunnable = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelAnimation()
        velocityTracker?.recycle()
        velocityTracker = null
    }
}
