package com.example.countdown15

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Locale
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private enum class UiState { IDLE, COUNTING, RINGING }

    private lateinit var rootLayout: FrameLayout
    private lateinit var timePickerLayout: View
    private lateinit var countdownLayout: FrameLayout
    private lateinit var ringView: RingTimerView
    private lateinit var timerRow: LinearLayout
    private lateinit var tvHour: TextView
    private lateinit var tvColon1: TextView
    private lateinit var tvMinute: TextView
    private lateinit var tvColon2: TextView
    private lateinit var tvSecond: TextView

    private lateinit var btnStart: FrameLayout
    private lateinit var btnStop: FrameLayout
    private lateinit var npHour: WheelPicker
    private lateinit var npMinute: WheelPicker
    private lateinit var npSecond: WheelPicker
    private lateinit var btnMenu: ImageView
    private lateinit var colon1: TextView
    private lateinit var colon2: TextView
    private lateinit var menuMask: View

    private val flyViews = mutableListOf<TextView>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val emphasizedDecelerate = PathInterpolator(0.2f, 0f, 0f, 1f)
    /** 贴合小米时钟 120Hz 实测节奏的缓出曲线：起步利落、尾段舒缓 */
    private val miuiDecelerate = PathInterpolator(0.2f, 0.85f, 0.25f, 1f)
    private val softFade = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    /** 冒号墨迹中心相对字体框中心的偏移，滚轮和计时用同一个值 */
    private var colonOffsetY = 0f

    private var uiState = UiState.IDLE
    private var transitionToken = 0
    private var totalSeconds = DEFAULT_SECONDS
    private var totalMillis = DEFAULT_SECONDS * 1000L
    private var endTimeRealtime = 0L
    private var lastShownSecond = -1

    private var ringtone: Ringtone? = null
    private var ringingPulseAnimator: ValueAnimator? = null
    private var pickerRevealAnimator: ValueAnimator? = null
    private var activePopup: PopupWindow? = null

    private var isDarkTheme = false
    private var topInset = 0
    private var bottomInset = 0
    private var lastLayoutWidth = 0
    private var lastLayoutHeight = 0

    private val timerViews: List<TextView>
        get() = listOf(tvHour, tvColon1, tvMinute, tvColon2, tvSecond)

    private val wheelPickers: List<WheelPicker>
        get() = listOf(npHour, npMinute, npSecond)

    /** 基于真实单调时钟的逐帧倒计时刷新（不受系统动画缩放影响） */
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (uiState != UiState.COUNTING) return
            val remaining = endTimeRealtime - SystemClock.elapsedRealtime()
            if (remaining <= 0L) {
                onCountdownFinished()
                return
            }
            ringView.setProgress(remaining.toFloat() / totalMillis.toFloat())
            val seconds = ((remaining + 999L) / 1000L).toInt().coerceIn(0, totalSeconds)
            if (seconds != lastShownSecond) {
                lastShownSecond = seconds
                setTimerValues(seconds)
            }
            rootLayout.postOnAnimation(this)
        }
    }

    /** 兜底结束回调：切后台或息屏导致 VSync 暂停时也能准点响铃 */
    private val finishRunnable = Runnable {
        if (uiState == UiState.COUNTING) {
            onCountdownFinished()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        isDarkTheme = prefs.getBoolean(KEY_DARK_THEME, false)

        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.rootLayout)
        timePickerLayout = findViewById(R.id.timePickerLayout)
        countdownLayout = findViewById(R.id.countdownLayout)
        ringView = findViewById(R.id.ringView)
        timerRow = findViewById(R.id.timerRow)
        tvHour = findViewById(R.id.tvHour)
        tvColon1 = findViewById(R.id.tvColon1)
        tvMinute = findViewById(R.id.tvMinute)
        tvColon2 = findViewById(R.id.tvColon2)
        tvSecond = findViewById(R.id.tvSecond)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        npHour = findViewById(R.id.npHour)
        npMinute = findViewById(R.id.npMinute)
        npSecond = findViewById(R.id.npSecond)
        btnMenu = findViewById(R.id.btnMenu)
        colon1 = findViewById(R.id.colon1)
        colon2 = findViewById(R.id.colon2)
        menuMask = findViewById(R.id.menuMask)

        // 计时数字与滚轮用同一套字体，冒号用同样的视觉对齐
        val timerFont = ResourcesCompat.getFont(this, R.font.robotoregular)
        timerViews.forEach {
            it.typeface = timerFont
            it.includeFontPadding = false
        }
        colonOffsetY = colonOffset(tvColon1.textSize)
        tvColon1.translationY = colonOffsetY
        tvColon2.translationY = colonOffsetY

        setupWindowInsets()
        setupResponsiveLayout()
        attachPressAnimation(btnStart)
        attachPressAnimation(btnStop)

        if (savedInstanceState != null) {
            restoreState(savedInstanceState)
        } else {
            npHour.setValue(0)
            npMinute.setValue(0)
            npSecond.setValue(DEFAULT_SECONDS)
            totalSeconds = DEFAULT_SECONDS
            totalMillis = totalSeconds * 1000L
            showStartState(animate = false)
        }

        applyTheme(isDarkTheme)
        alignColons()

        btnStart.setOnClickListener {
            // 先把还在惯性滑动中的滚轮落位，保证读到的就是中间那个数字
            npHour.commitPendingValue()
            npMinute.commitPendingValue()
            npSecond.commitPendingValue()
            var selected = npHour.value * 3600 + npMinute.value * 60 + npSecond.value
            if (selected <= 0) {
                selected = 1
                npSecond.setValue(1)
            }
            totalSeconds = selected
            startCountdown(animateEntrance = true)
        }

        btnStop.setOnClickListener {
            stopRingtoneAndReset()
        }

        timerRow.setOnClickListener {
            if (uiState == UiState.COUNTING) {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                it.animate().cancel()
                it.scaleX = 0.94f
                it.scaleY = 0.94f
                it.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(emphasizedDecelerate)
                    .start()
                startCountdown(animateEntrance = false)
            }
        }

        btnMenu.setOnClickListener {
            showMenuPopup(prefs)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    activePopup?.isShowing == true -> activePopup?.dismiss()
                    uiState == UiState.RINGING -> stopRingtoneAndReset()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_HOUR, npHour.value)
        outState.putInt(STATE_MINUTE, npMinute.value)
        outState.putInt(STATE_SECOND, npSecond.value)
        outState.putInt(STATE_TOTAL_SECONDS, totalSeconds)
        outState.putString(STATE_UI_STATE, uiState.name)
        outState.putLong(STATE_END_TIME, endTimeRealtime)
    }

    private fun restoreState(saved: Bundle) {
        npHour.setValue(saved.getInt(STATE_HOUR, 0))
        npMinute.setValue(saved.getInt(STATE_MINUTE, 0))
        npSecond.setValue(saved.getInt(STATE_SECOND, DEFAULT_SECONDS))
        totalSeconds = saved.getInt(STATE_TOTAL_SECONDS, DEFAULT_SECONDS).coerceAtLeast(1)
        totalMillis = totalSeconds * 1000L
        endTimeRealtime = saved.getLong(STATE_END_TIME, 0L)

        val savedState = try {
            UiState.valueOf(saved.getString(STATE_UI_STATE, UiState.IDLE.name) ?: UiState.IDLE.name)
        } catch (_: Exception) {
            UiState.IDLE
        }

        when (savedState) {
            UiState.COUNTING -> {
                val remaining = endTimeRealtime - SystemClock.elapsedRealtime()
                if (remaining > 0L) {
                    val shown = ((remaining + 999L) / 1000L).toInt().coerceIn(0, totalSeconds)
                    lastShownSecond = shown
                    setTimerValues(shown)
                    ringView.setProgress(remaining.toFloat() / totalMillis.toFloat())
                    showCountingState(animate = false)
                    scheduleCountdownLoop(remaining)
                } else {
                    ringView.setProgress(0f)
                    setTimerValues(0)
                    showRingingState()
                    playRingtone()
                }
            }
            UiState.RINGING -> {
                ringView.setProgress(0f)
                setTimerValues(0)
                showRingingState()
                playRingtone()
            }
            UiState.IDLE -> showStartState(animate = false)
        }
    }

    override fun onResume() {
        super.onResume()
        if (uiState == UiState.COUNTING) {
            val remaining = endTimeRealtime - SystemClock.elapsedRealtime()
            if (remaining <= 0L) {
                onCountdownFinished()
            } else {
                scheduleCountdownLoop(remaining)
            }
        }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            topInset = bars.top
            bottomInset = bars.bottom

            val menuParams = btnMenu.layoutParams as FrameLayout.LayoutParams
            val desiredMenuTop = topInset + dp(12f)
            if (menuParams.topMargin != desiredMenuTop) {
                menuParams.topMargin = desiredMenuTop
                btnMenu.layoutParams = menuParams
            }

            val desiredBtnBottom = bottomInset + dp(56f)
            listOf(btnStart, btnStop).forEach { btn ->
                val lp = btn.layoutParams as FrameLayout.LayoutParams
                if (lp.bottomMargin != desiredBtnBottom) {
                    lp.bottomMargin = desiredBtnBottom
                    btn.layoutParams = lp
                }
            }

            updateCenterLayouts(force = true)
            windowInsets
        }
    }

    private fun setupResponsiveLayout() {
        rootLayout.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w > 0 && h > 0 && (w != lastLayoutWidth || h != lastLayoutHeight)) {
                lastLayoutWidth = w
                lastLayoutHeight = h
                updateCenterLayouts(force = false)
            }
        }
    }

    private fun updateCenterLayouts(force: Boolean) {
        val w = rootLayout.width
        val h = rootLayout.height
        if (w <= 0 || h <= 0) return

        val pickerHeight = timePickerLayout.height
        if (pickerHeight > 0) {
            val usableTop = topInset + dp(60f)
            val usableBottom = h - bottomInset - dp(136f)
            val centeredTop = (h - pickerHeight) / 2
            val maxTop = (usableBottom - pickerHeight).coerceAtLeast(usableTop)
            val topMargin = centeredTop.coerceIn(usableTop, maxTop)

            val params = timePickerLayout.layoutParams as FrameLayout.LayoutParams
            if (force || params.topMargin != topMargin || params.gravity != (Gravity.TOP or Gravity.CENTER_HORIZONTAL)) {
                params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                params.topMargin = topMargin
                timePickerLayout.layoutParams = params
            }
        }

        // 倒计时圆环：竖屏为 74.2% 屏宽，横屏/分屏时自动约束高度避免与按钮重叠
        val baseDim = min(w, h)
        val maxRingByHeight = (h - topInset - bottomInset - dp(188f)).coerceAtLeast(dp(180f))
        val ringSize = min((baseDim * 0.742f).toInt(), maxRingByHeight)
        val boxSize = ringSize + ringView.ringInset * 2

        val screenHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            resources.displayMetrics.heightPixels
        }
        val rootLocation = IntArray(2)
        rootLayout.getLocationOnScreen(rootLocation)
        val idealTop = ((screenHeight - boxSize) / 2f - rootLocation[1]).toInt()
        val minRingTop = topInset + dp(48f) - ringView.ringInset
        val maxRingTop = h - bottomInset - dp(136f) - ringSize - ringView.ringInset
        val clampedRingTop = if (maxRingTop >= minRingTop) {
            idealTop.coerceIn(minRingTop, maxRingTop)
        } else {
            (h - boxSize) / 2
        }

        val currentLp = countdownLayout.layoutParams as FrameLayout.LayoutParams
        if (force ||
            currentLp.width != boxSize ||
            currentLp.height != boxSize ||
            currentLp.topMargin != clampedRingTop
        ) {
            val ringParams = FrameLayout.LayoutParams(boxSize, boxSize)
            ringParams.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ringParams.topMargin = clampedRingTop
            countdownLayout.layoutParams = ringParams
        }
    }

    private fun showMenuPopup(prefs: android.content.SharedPreferences) {
        activePopup?.let {
            if (it.isShowing) {
                it.dismiss()
                return
            }
        }

        menuMask.animate().cancel()
        menuMask.alpha = 0f
        menuMask.visibility = View.VISIBLE
        menuMask.animate()
            .alpha(1f)
            .setDuration(180L)
            .setInterpolator(emphasizedDecelerate)
            .start()

        val popupView = layoutInflater.inflate(R.layout.popup_menu, null)
        val popupRoot = popupView.findViewById<LinearLayout>(R.id.popupRoot)
        val itemAbout = popupView.findViewById<TextView>(R.id.popupAbout)
        val itemToggle = popupView.findViewById<TextView>(R.id.popupToggleTheme)

        val popupBgColor = if (isDarkTheme) Color.parseColor("#2B2B2D") else Color.parseColor("#FFFFFF")
        val popupTextColor = if (isDarkTheme) Color.parseColor("#FFFFFF") else Color.parseColor("#000000")

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12f).toFloat()
            setColor(popupBgColor)
        }
        popupRoot.background = bg
        popupRoot.clipToOutline = true

        itemToggle.text = if (isDarkTheme) "浅色模式" else "深色模式"
        itemAbout.setTextColor(popupTextColor)
        itemToggle.setTextColor(popupTextColor)

        val popup = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            elevation = dp(10f).toFloat()
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        activePopup = popup

        itemAbout.setOnClickListener {
            popup.dismiss()
            startActivity(Intent(this, AboutActivity::class.java))
        }

        itemToggle.setOnClickListener {
            isDarkTheme = !isDarkTheme
            prefs.edit().putBoolean(KEY_DARK_THEME, isDarkTheme).apply()
            applyTheme(isDarkTheme)
            popup.dismiss()
        }

        popup.setOnDismissListener {
            if (activePopup === popup) {
                activePopup = null
            }
            menuMask.animate().cancel()
            menuMask.animate()
                .alpha(0f)
                .setDuration(150L)
                .setInterpolator(emphasizedDecelerate)
                .withEndAction {
                    menuMask.visibility = View.GONE
                }
                .start()
        }

        menuMask.setOnClickListener {
            popup.dismiss()
        }

        popupView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = popupView.measuredWidth

        val loc = IntArray(2)
        btnMenu.getLocationOnScreen(loc)

        val x = (loc[0] + btnMenu.width - popupWidth - dp(8f)).coerceAtLeast(dp(12f))
        val y = loc[1] + btnMenu.height + dp(6f)

        popup.showAtLocation(rootLayout, Gravity.NO_GRAVITY, x, y)

        popupView.alpha = 0f
        popupView.scaleX = 0.85f
        popupView.scaleY = 0.85f
        popupView.post {
            popupView.pivotX = popupView.width.toFloat()
            popupView.pivotY = 0f
            popupView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .setInterpolator(emphasizedDecelerate)
                .start()
        }
    }

    private fun applyTheme(dark: Boolean) {
        val bgColor = if (dark) Color.parseColor("#000000") else Color.parseColor("#F7F7F7")
        val mainTextColor = if (dark) Color.parseColor("#FFFFFF") else Color.parseColor("#000000")
        val buttonBgColor = if (dark) Color.parseColor("#2C2C2E") else Color.parseColor("#FFFFFF")
        val rippleColor = if (dark) Color.argb(48, 255, 255, 255) else Color.argb(28, 0, 0, 0)

        rootLayout.setBackgroundColor(bgColor)

        colon1.setTextColor(mainTextColor)
        colon2.setTextColor(mainTextColor)

        timerViews.forEach { it.setTextColor(mainTextColor) }
        flyViews.forEach { it.setTextColor(mainTextColor) }

        // 两个按钮各自持有独立 Drawable，避免共享状态污染，并支持点击水波纹
        btnStart.background = createButtonBackground(buttonBgColor, rippleColor)
        btnStop.background = createButtonBackground(buttonBgColor, rippleColor)
        val btnElevation = if (dark) 0f else dp(3f).toFloat()
        btnStart.elevation = btnElevation
        btnStop.elevation = btnElevation

        // 深色下播放/停止图标统一成小米的蓝，浅色保持蓝/红区分
        val playIcon = btnStart.getChildAt(0) as? ImageView
        val stopIcon = btnStop.getChildAt(0) as? ImageView
        if (dark) {
            playIcon?.setColorFilter(Color.parseColor("#2679F9"))
            stopIcon?.setColorFilter(Color.parseColor("#2679F9"))
        } else {
            playIcon?.setColorFilter(Color.parseColor("#2196F3"))
            stopIcon?.setColorFilter(Color.parseColor("#F44336"))
        }

        npHour.setDarkTheme(dark)
        npMinute.setDarkTheme(dark)
        npSecond.setDarkTheme(dark)

        ringView.setDarkTheme(dark)

        btnMenu.setColorFilter(mainTextColor)

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    private fun createButtonBackground(bgColor: Int, rippleColor: Int): Drawable {
        val radius = dp(32f).toFloat()
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(bgColor)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    private fun attachPressAnimation(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.94f)
                        .scaleY(0.94f)
                        .setDuration(90L)
                        .setInterpolator(emphasizedDecelerate)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(150L)
                        .setInterpolator(emphasizedDecelerate)
                        .start()
                }
            }
            false
        }
    }

    /**
     * 冒号与滚轮数字的视觉对齐：字体框居中会让冒号看起来偏低，
     * 按「0」和「:」墨迹包围盒的差值上移。
     */
    private fun alignColons() {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = colon1.typeface
            textSize = colon1.textSize
        }
        val colonBounds = Rect()
        val digitBounds = Rect()
        paint.getTextBounds(":", 0, 1, colonBounds)
        paint.getTextBounds("0", 0, 1, digitBounds)

        val dy = ((digitBounds.top + digitBounds.bottom) -
                (colonBounds.top + colonBounds.bottom)) / 2f
        colon1.translationY = dy
        colon2.translationY = dy
    }

    private fun colonOffset(textSizePx: Float): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = ResourcesCompat.getFont(this@MainActivity, R.font.robotoregular)
            textSize = textSizePx
        }
        val colonBounds = Rect()
        val digitBounds = Rect()
        paint.getTextBounds(":", 0, 1, colonBounds)
        paint.getTextBounds("0", 0, 1, digitBounds)
        return ((digitBounds.top + digitBounds.bottom) -
                (colonBounds.top + colonBounds.bottom)) / 2f
    }

    private fun setTimerValues(total: Int) {
        val safeTotal = total.coerceAtLeast(0)
        val h = safeTotal / 3600
        val m = (safeTotal % 3600) / 60
        val s = safeTotal % 60
        val hStr = String.format(Locale.US, "%02d", h)
        val mStr = String.format(Locale.US, "%02d", m)
        val sStr = String.format(Locale.US, "%02d", s)
        tvHour.text = hStr
        tvMinute.text = mStr
        tvSecond.text = sStr
        if (uiState == UiState.COUNTING && flyViews.size == 5) {
            flyViews[0].text = hStr
            flyViews[2].text = mStr
            flyViews[4].text = sStr
        }
    }

    private fun dp(value: Float): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun updateKeepScreenOn(keep: Boolean) {
        if (keep) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun showActionButton(show: View, hide: View, animate: Boolean, token: Int) {
        show.animate().cancel()
        hide.animate().cancel()
        if (!animate) {
            hide.visibility = View.GONE
            hide.alpha = 1f
            hide.scaleX = 1f
            hide.scaleY = 1f
            show.visibility = View.VISIBLE
            show.alpha = 1f
            show.scaleX = 1f
            show.scaleY = 1f
            return
        }
        if (hide.visibility == View.VISIBLE) {
            hide.animate()
                .alpha(0f)
                .scaleX(0.88f)
                .scaleY(0.88f)
                .setDuration(150L)
                .setInterpolator(emphasizedDecelerate)
                .withEndAction {
                    if (token != transitionToken) return@withEndAction
                    hide.visibility = View.GONE
                    hide.alpha = 1f
                    hide.scaleX = 1f
                    hide.scaleY = 1f
                }
                .start()
        }
        if (show.visibility != View.VISIBLE || show.alpha < 0.99f) {
            show.visibility = View.VISIBLE
            show.alpha = 0f
            show.scaleX = 0.88f
            show.scaleY = 0.88f
            show.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220L)
                .setInterpolator(emphasizedDecelerate)
                .start()
        }
    }

    private fun showStartState(animate: Boolean) {
        val token = ++transitionToken
        uiState = UiState.IDLE
        stopRingingPulse()
        updateKeepScreenOn(false)
        resetPickerTransition()
        countdownLayout.visibility = View.GONE
        timePickerLayout.visibility = View.VISIBLE
        timePickerLayout.alpha = 1f
        showActionButton(show = btnStart, hide = btnStop, animate = animate, token = token)
    }

    private fun showCountingState(animate: Boolean) {
        val token = ++transitionToken
        uiState = UiState.COUNTING
        stopRingingPulse()
        updateKeepScreenOn(true)

        val alreadyInCountdown = countdownLayout.visibility == View.VISIBLE && flyViews.isEmpty()
        if (!animate || alreadyInCountdown) {
            cancelPickerRevealAnimator()
            clearFlyViews()
            ringView.animate().cancel()
            timePickerLayout.animate().cancel()
            timePickerLayout.visibility = View.INVISIBLE
            colon1.alpha = 1f
            colon2.alpha = 1f
            setWheelTransitionState(1f, hideCenter = false)
            countdownLayout.visibility = View.VISIBLE
            countdownLayout.alpha = 1f
            timerRow.alpha = 1f
            ringView.alpha = 1f
            ringView.scaleX = 1f
            ringView.scaleY = 1f
            showActionButton(show = btnStop, hide = btnStart, animate = animate && !alreadyInCountdown, token = token)
            return
        }

        showActionButton(show = btnStop, hide = btnStart, animate = true, token = token)

        cancelPickerRevealAnimator()
        ringView.animate().cancel()
        timePickerLayout.animate().cancel()
        countdownLayout.visibility = View.VISIBLE
        countdownLayout.alpha = 1f
        timerRow.alpha = 0f
        // 参考小米时钟 120Hz 实测：圆环从 0.68x 柔和舒展至 1.0x
        ringView.alpha = 0f
        ringView.scaleX = 0.68f
        ringView.scaleY = 0.68f

        countdownLayout.post {
            if (token != transitionToken) return@post
            val hasActiveFly = flyViews.size == 5
            val startXs = FloatArray(5)
            val startYs = FloatArray(5)
            for (i in 0 until 5) {
                if (hasActiveFly) {
                    startXs[i] = rootLayout.width / 2f + flyViews[i].translationX
                    startYs[i] = rootLayout.height / 2f + flyViews[i].translationY
                } else {
                    startXs[i] = wheelCenterX(i)
                    startYs[i] = wheelCenterY(i)
                }
            }
            clearFlyViews()

            // 五段文字（时、冒号、分、冒号、秒）一起平滑聚拢至圆心
            timerViews.indices.forEach { index ->
                val fly = createFlyView(index)
                addFlyView(fly, startXs[index], startYs[index])
                val animation = fly.animate()
                    .translationX(segCenterX(index) - rootLayout.width / 2f)
                    .translationY(segCenterY(index) - rootLayout.height / 2f)
                    .setDuration(360L)
                    .setInterpolator(miuiDecelerate)
                if (index == timerViews.lastIndex) {
                    animation.withEndAction {
                        if (token != transitionToken) return@withEndAction
                        clearFlyViews()
                        timerRow.alpha = 1f
                    }
                }
                animation.start()
            }

            // 宽冒号立即交由飞行副本接管，仅让外围数字在圆环展开初期快速柔和淡出
            val startReveal = if (timePickerLayout.visibility == View.VISIBLE) {
                npHour.getPeripheralReveal()
            } else {
                0f
            }
            colon1.alpha = 0f
            colon2.alpha = 0f
            if (startReveal > 0.001f) {
                timePickerLayout.visibility = View.VISIBLE
                timePickerLayout.alpha = 1f
                setWheelTransitionState(startReveal, hideCenter = true)
                pickerRevealAnimator = ValueAnimator.ofFloat(startReveal, 0f).apply {
                    duration = 130L
                    interpolator = softFade
                    addUpdateListener { anim ->
                        if (token != transitionToken) return@addUpdateListener
                        setWheelTransitionState(anim.animatedValue as Float, hideCenter = true)
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (token != transitionToken) return
                            pickerRevealAnimator = null
                            timePickerLayout.visibility = View.INVISIBLE
                            setWheelTransitionState(0f, hideCenter = true)
                        }
                    })
                    start()
                }
            } else {
                timePickerLayout.visibility = View.INVISIBLE
                setWheelTransitionState(0f, hideCenter = true)
            }

            ringView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(380L)
                .setInterpolator(miuiDecelerate)
                .start()
        }
    }

    private fun showRingingState() {
        val token = ++transitionToken
        uiState = UiState.RINGING
        updateKeepScreenOn(true)
        cancelPickerRevealAnimator()
        clearFlyViews()
        ringView.animate().cancel()
        timePickerLayout.animate().cancel()
        timePickerLayout.visibility = View.INVISIBLE
        colon1.alpha = 1f
        colon2.alpha = 1f
        setWheelTransitionState(1f, hideCenter = false)
        countdownLayout.visibility = View.VISIBLE
        countdownLayout.alpha = 1f
        timerRow.alpha = 1f
        timerRow.scaleX = 1f
        timerRow.scaleY = 1f
        ringView.alpha = 1f
        ringView.scaleX = 1f
        ringView.scaleY = 1f
        showActionButton(show = btnStop, hide = btnStart, animate = false, token = token)
        startRingingPulse()
    }

    private fun startRingingPulse() {
        stopRingingPulse()
        ringingPulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = emphasizedDecelerate
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                ringView.setRingingPulse(v)
                timerRow.alpha = 1f - v * 0.42f
            }
            start()
        }
    }

    private fun stopRingingPulse() {
        ringingPulseAnimator?.cancel()
        ringingPulseAnimator = null
        ringView.setRingingPulse(0f)
        timerRow.alpha = 1f
    }

    private fun segCenterX(index: Int): Float {
        val view = timerViews[index]
        return countdownLayout.left + timerRow.left + view.left + view.width / 2f
    }

    private fun segCenterY(index: Int): Float {
        val view = timerViews[index]
        val base = if (index % 2 == 1) colonOffsetY else 0f
        return countdownLayout.top + timerRow.top + view.top + view.height / 2f + base
    }

    private fun wheelCenterX(index: Int): Float {
        val wheels = listOf(npHour, colon1, npMinute, colon2, npSecond)
        return timePickerLayout.left + wheels[index].left + wheels[index].width / 2f
    }

    private fun wheelCenterY(index: Int): Float {
        val base = if (index % 2 == 1) colonOffsetY else 0f
        return timePickerLayout.top + timePickerLayout.height / 2f + base
    }

    private fun createFlyView(index: Int, overrideText: CharSequence? = null): TextView {
        val source = timerViews[index]
        return TextView(this).apply {
            text = overrideText ?: source.text
            setTextColor(source.currentTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, source.textSize)
            typeface = source.typeface
            includeFontPadding = false
            gravity = Gravity.CENTER
            val pad = dp(6f)
            setPadding(pad, pad, pad, pad)
        }
    }

    private fun addFlyView(view: TextView, centerX: Float, centerY: Float) {
        rootLayout.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        view.translationX = centerX - rootLayout.width / 2f
        view.translationY = centerY - rootLayout.height / 2f
        flyViews.add(view)
    }

    private fun clearFlyViews() {
        flyViews.forEach {
            it.animate().cancel()
            rootLayout.removeView(it)
        }
        flyViews.clear()
    }

    private fun flyBackToPicker() {
        if (countdownLayout.visibility != View.VISIBLE || timerRow.width == 0 || timePickerLayout.height == 0) {
            showStartState(animate = true)
            return
        }

        val token = ++transitionToken
        uiState = UiState.IDLE
        stopRingingPulse()
        updateKeepScreenOn(false)

        // 若飞入动画仍在进行中，从当前实时坐标平滑接管飞回，避免瞬移闪烁
        val hasActiveFly = flyViews.size == 5
        val startXs = FloatArray(5)
        val startYs = FloatArray(5)
        for (i in 0 until 5) {
            if (hasActiveFly) {
                startXs[i] = rootLayout.width / 2f + flyViews[i].translationX
                startYs[i] = rootLayout.height / 2f + flyViews[i].translationY
            } else {
                startXs[i] = segCenterX(i)
                startYs[i] = segCenterY(i)
            }
        }

        cancelPickerRevealAnimator()
        clearFlyViews()
        ringView.animate().cancel()
        timePickerLayout.animate().cancel()

        // 统一使用设定好的目标时长文本飞回滚轮位置
        val targetTexts = arrayOf(
            String.format(Locale.US, "%02d", totalSeconds / 3600),
            ":",
            String.format(Locale.US, "%02d", (totalSeconds % 3600) / 60),
            ":",
            String.format(Locale.US, "%02d", totalSeconds % 60)
        )

        timerRow.alpha = 0f
        showActionButton(show = btnStart, hide = btnStop, animate = true, token = token)

        // 参考小米时钟 120Hz 实测：圆环快速缩小并淡出（150ms），干净让出舞台
        ringView.animate()
            .alpha(0f)
            .scaleX(0.82f)
            .scaleY(0.82f)
            .setDuration(150L)
            .setInterpolator(softFade)
            .start()

        val startReveal = if (timePickerLayout.visibility == View.VISIBLE) {
            npHour.getPeripheralReveal()
        } else {
            0f
        }
        timePickerLayout.visibility = View.VISIBLE
        timePickerLayout.alpha = 1f
        colon1.alpha = 0f
        colon2.alpha = 0f
        setWheelTransitionState(startReveal, hideCenter = true)

        // 五段文字（数字与冒号）一起平滑舒展飞回滚轮位置
        timerViews.indices.forEach { index ->
            val fly = createFlyView(index, overrideText = targetTexts[index])
            addFlyView(fly, startXs[index], startYs[index])
            val animation = fly.animate()
                .translationX(wheelCenterX(index) - rootLayout.width / 2f)
                .translationY(wheelCenterY(index) - rootLayout.height / 2f)
                .setDuration(340L)
                .setInterpolator(miuiDecelerate)
            if (index == timerViews.lastIndex) {
                animation.withEndAction {
                    if (token != transitionToken) return@withEndAction
                    clearFlyViews()
                    countdownLayout.visibility = View.GONE
                    ringView.alpha = 1f
                    ringView.scaleX = 1f
                    ringView.scaleY = 1f
                    timerRow.alpha = 1f
                    colon1.alpha = 1f
                    colon2.alpha = 1f
                    // 中心数字与冒号像素级无缝落位，外围数字继续完成柔和显形
                    setWheelTransitionState(npHour.getPeripheralReveal(), hideCenter = false)
                }
            }
            animation.start()
        }

        // 外围数字在数字落位尾声（260ms 起）原地缓慢柔和淡入（260ms）
        pickerRevealAnimator = ValueAnimator.ofFloat(startReveal, 1f).apply {
            startDelay = if (startReveal < 0.05f) 260L else 0L
            duration = (260L * (1f - startReveal)).toLong().coerceAtLeast(120L)
            interpolator = softFade
            addUpdateListener { anim ->
                if (token != transitionToken) return@addUpdateListener
                setWheelTransitionState(anim.animatedValue as Float, hideCenter = flyViews.isNotEmpty())
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (token != transitionToken) return
                    pickerRevealAnimator = null
                    setWheelTransitionState(1f, hideCenter = flyViews.isNotEmpty())
                }
            })
            start()
        }
    }

    private fun setWheelTransitionState(reveal: Float, hideCenter: Boolean) {
        wheelPickers.forEach { it.setTransitionState(reveal, hideCenter) }
    }

    private fun cancelPickerRevealAnimator() {
        pickerRevealAnimator?.cancel()
        pickerRevealAnimator = null
    }

    private fun resetPickerTransition() {
        cancelPickerRevealAnimator()
        clearFlyViews()
        timerViews.forEach { it.animate().cancel() }
        countdownLayout.animate().cancel()
        ringView.animate().cancel()
        timePickerLayout.animate().cancel()
        colon1.alpha = 1f
        colon2.alpha = 1f
        setWheelTransitionState(1f, hideCenter = false)
        countdownLayout.alpha = 1f
        ringView.alpha = 1f
        ringView.scaleX = 1f
        ringView.scaleY = 1f
        timerRow.alpha = 1f
        timerRow.scaleX = 1f
        timerRow.scaleY = 1f
        timerViews.forEachIndexed { index, view ->
            view.translationX = 0f
            view.translationY = if (index % 2 == 1) colonOffsetY else 0f
        }
    }

    private fun startCountdown(animateEntrance: Boolean) {
        stopRingtone()
        cancelCountdown()

        totalMillis = totalSeconds * 1000L
        endTimeRealtime = SystemClock.elapsedRealtime() + totalMillis
        lastShownSecond = totalSeconds

        setTimerValues(totalSeconds)
        ringView.setProgress(1f)
        showCountingState(animate = animateEntrance)
        scheduleCountdownLoop(totalMillis)
    }

    private fun scheduleCountdownLoop(remainingMillis: Long) {
        rootLayout.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(finishRunnable)
        rootLayout.postOnAnimation(tickRunnable)
        mainHandler.postDelayed(finishRunnable, remainingMillis.coerceAtLeast(0L))
    }

    private fun onCountdownFinished() {
        if (uiState != UiState.COUNTING) return
        cancelCountdown()
        ringView.setProgress(0f)
        setTimerValues(0)
        showRingingState()
        playRingtone()
    }

    private fun cancelCountdown() {
        rootLayout.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(finishRunnable)
    }

    private fun playRingtone() {
        stopRingtone()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val rt = RingtoneManager.getRingtone(applicationContext, uri) ?: return
            rt.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                rt.isLooping = true
            }
            ringtone = rt
            rt.play()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun stopRingtone() {
        try {
            ringtone?.stop()
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            ringtone = null
        }
    }

    private fun stopRingtoneAndReset() {
        stopRingtone()
        cancelCountdown()
        flyBackToPicker()
    }

    override fun onDestroy() {
        super.onDestroy()
        transitionToken++
        cancelCountdown()
        cancelPickerRevealAnimator()
        stopRingingPulse()
        clearFlyViews()
        activePopup?.setOnDismissListener(null)
        activePopup?.dismiss()
        activePopup = null
        stopRingtone()
    }

    private companion object {
        const val PREFS_NAME = "countdown15_prefs"
        const val KEY_DARK_THEME = "dark_theme"
        const val DEFAULT_SECONDS = 15

        const val STATE_HOUR = "state_hour"
        const val STATE_MINUTE = "state_minute"
        const val STATE_SECOND = "state_second"
        const val STATE_TOTAL_SECONDS = "state_total_seconds"
        const val STATE_UI_STATE = "state_ui_state"
        const val STATE_END_TIME = "state_end_time"
    }
}


