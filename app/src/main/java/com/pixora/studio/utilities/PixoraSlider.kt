package com.pixora.studio.utilities

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.pixora.studio.R
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Custom Slider matching the dotted track + white-bordered rounded-square thumb style,
 * with built-in left (-) and right (+) stepper buttons across all sliders in the app.
 * Extends Material [Slider] so all existing ViewBinding, touch, snapping, and listener APIs work unchanged.
 */
class PixoraSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.sliderStyle
) : Slider(context, attrs, defStyleAttr) {

    private enum class StepSide { NONE, MINUS, PLUS }

    private val dp = resources.displayMetrics.density
    private var isStyleLocked = false
    private var activeAccentColor: Int = ContextCompat.getColor(context, R.color.accent_coral)

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val buttonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val buttonStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val buttonGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val shadowRect = RectF()
    private val thumbRect = RectF()
    private val minusRect = RectF()
    private val plusRect = RectF()
    private val minusHitRect = RectF()
    private val plusHitRect = RectF()

    private val changeListenerProxies = IdentityHashMap<OnChangeListener, OnChangeListener>()
    private val trackedChangeListeners = CopyOnWriteArrayList<OnChangeListener>()
    private val trackedTouchListeners = CopyOnWriteArrayList<OnSliderTouchListener>()
    private var suppressInternalProgrammaticDispatch = false

    private var activeButton: StepSide = StepSide.NONE
    private var isPointerInsideActiveButton = false
    private var targetSidePaddingPx = (34f * dp).roundToInt()

    private val repeatRunnable = object : Runnable {
        override fun run() {
            if (activeButton == StepSide.NONE || !isEnabled) return
            if (isPointerInsideActiveButton) {
                performButtonStep(activeButton)
            }
            postDelayed(this, REPEAT_INTERVAL_MS)
        }
    }

    init {
        val xmlActiveColor = super.getTrackActiveTintList()?.defaultColor
        if (xmlActiveColor != null && xmlActiveColor != Color.TRANSPARENT) {
            activeAccentColor = xmlActiveColor
        }

        val thumbSizePx = (18f * dp).roundToInt()

        super.setLabelBehavior(LabelFormatter.LABEL_GONE)
        super.setThumbWidth(thumbSizePx)
        super.setThumbHeight(thumbSizePx)
        super.setThumbRadius(thumbSizePx / 2)
        super.setTrackHeight((4f * dp).roundToInt())
        super.setThumbTrackGapSize(0)
        super.setTrackStopIndicatorSize(0)
        super.setTickVisible(false)
        super.setHaloRadius(0)
        super.setThumbElevation(0f)

        // Ensure BaseSlider reserves room on left and right for the (-) and (+) buttons.
        ensureSidePaddingForButtons(targetSidePaddingPx)

        val transparent = ColorStateList.valueOf(Color.TRANSPARENT)
        super.setTrackActiveTintList(transparent)
        super.setTrackInactiveTintList(transparent)
        super.setTrackTintList(transparent)
        super.setThumbTintList(transparent)
        super.setThumbStrokeColor(transparent)
        super.setThumbStrokeWidth(0f)
        super.setHaloTintList(transparent)
        super.setTickActiveTintList(transparent)
        super.setTickInactiveTintList(transparent)

        isStyleLocked = true
    }

    private fun ensureSidePaddingForButtons(desiredPaddingPx: Int) {
        val currentPad = trackSidePadding
        if (currentPad != desiredPaddingPx) {
            val delta = desiredPaddingPx - currentPad
            val neededThumbW = (super.getThumbWidth().coerceAtLeast(1) + delta * 2).coerceAtLeast(1)
            super.setThumbWidth(neededThumbW)
            val afterPad = trackSidePadding
            if (afterPad < desiredPaddingPx) {
                super.setThumbWidth(neededThumbW + (desiredPaddingPx - afterPad) * 2)
            }
        }
    }

    override fun addOnChangeListener(listener: OnChangeListener) {
        if (changeListenerProxies.containsKey(listener)) return
        val proxy = OnChangeListener { slider, value, fromUser ->
            if (!suppressInternalProgrammaticDispatch || fromUser) {
                listener.onValueChange(slider, value, fromUser)
            }
        }
        changeListenerProxies[listener] = proxy
        trackedChangeListeners.add(listener)
        super.addOnChangeListener(proxy)
    }

    override fun removeOnChangeListener(listener: OnChangeListener) {
        trackedChangeListeners.remove(listener)
        val proxy = changeListenerProxies.remove(listener)
        if (proxy != null) {
            super.removeOnChangeListener(proxy)
        } else {
            super.removeOnChangeListener(listener)
        }
    }

    override fun clearOnChangeListeners() {
        trackedChangeListeners.clear()
        changeListenerProxies.clear()
        super.clearOnChangeListeners()
    }

    override fun addOnSliderTouchListener(listener: OnSliderTouchListener) {
        if (!trackedTouchListeners.contains(listener)) {
            trackedTouchListeners.add(listener)
        }
        super.addOnSliderTouchListener(listener)
    }

    override fun removeOnSliderTouchListener(listener: OnSliderTouchListener) {
        trackedTouchListeners.remove(listener)
        super.removeOnSliderTouchListener(listener)
    }

    override fun clearOnSliderTouchListeners() {
        trackedTouchListeners.clear()
        super.clearOnSliderTouchListeners()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            val desired = if (w < (130f * dp).roundToInt()) {
                (23f * dp).roundToInt()
            } else {
                (34f * dp).roundToInt()
            }
            if (desired != targetSidePaddingPx && abs(trackSidePadding - desired) > (2f * dp)) {
                targetSidePaddingPx = desired
                post { ensureSidePaddingForButtons(desired) }
            }
        }
        updateButtonGeometry(w.toFloat(), h.toFloat())
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(repeatRunnable)
        activeButton = StepSide.NONE
        isPointerInsideActiveButton = false
        super.onDetachedFromWindow()
    }

    private fun updateButtonGeometry(viewW: Float, viewH: Float) {
        if (viewW <= 0f || viewH <= 0f) return
        val contentTop = paddingTop.toFloat()
        val contentHeight = (viewH - paddingTop - paddingBottom).coerceAtLeast(1f)
        val centerY = contentTop + contentHeight * 0.5f

        val isCompact = viewW < 130f * dp
        val btnSize = if (isCompact) 16f * dp else 22f * dp
        val halfBtn = btnSize * 0.5f
        val outerMargin = 1f * dp

        minusRect.set(
            outerMargin,
            centerY - halfBtn,
            outerMargin + btnSize,
            centerY + halfBtn
        )
        plusRect.set(
            viewW - outerMargin - btnSize,
            centerY - halfBtn,
            viewW - outerMargin,
            centerY + halfBtn
        )

        val trackStart = trackSidePadding.toFloat()
        val trackEnd = trackStart + trackWidth.toFloat()
        val thumbHalf = 8.75f * dp
        val leftHitEnd = (trackStart - thumbHalf - 1f * dp).coerceAtLeast(minusRect.right + 2f * dp)
        val rightHitStart = (trackEnd + thumbHalf + 1f * dp).coerceAtMost(plusRect.left - 2f * dp)

        minusHitRect.set(0f, 0f, leftHitEnd.coerceAtMost(viewW * 0.4f), viewH)
        plusHitRect.set(rightHitStart.coerceAtLeast(viewW * 0.6f), 0f, viewW, viewH)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) {
            cancelActiveButtonGesture(notifyTouchStop = false)
            return super.onTouchEvent(event)
        }

        if (width > 0 && height > 0) {
            updateButtonGeometry(width.toFloat(), height.toFloat())
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitSide = when {
                    minusHitRect.contains(event.x, event.y) -> StepSide.MINUS
                    plusHitRect.contains(event.x, event.y) -> StepSide.PLUS
                    else -> StepSide.NONE
                }
                if (hitSide != StepSide.NONE) {
                    activeButton = hitSide
                    isPointerInsideActiveButton = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    trackedTouchListeners.forEach { it.onStartTrackingTouch(this) }
                    performButtonStep(hitSide)
                    removeCallbacks(repeatRunnable)
                    postDelayed(repeatRunnable, INITIAL_REPEAT_DELAY_MS)
                    invalidate()
                    return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeButton != StepSide.NONE) {
                    val slop = 10f * dp
                    val targetRect = if (activeButton == StepSide.MINUS) minusHitRect else plusHitRect
                    val inside = event.x >= targetRect.left - slop &&
                        event.x <= targetRect.right + slop &&
                        event.y >= targetRect.top - slop &&
                        event.y <= targetRect.bottom + slop
                    if (inside != isPointerInsideActiveButton) {
                        isPointerInsideActiveButton = inside
                        invalidate()
                    }
                    return true
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (activeButton != StepSide.NONE) {
                    cancelActiveButtonGesture(notifyTouchStop = true)
                    return true
                }
            }
        }

        return super.onTouchEvent(event)
    }

    private fun cancelActiveButtonGesture(notifyTouchStop: Boolean) {
        val wasActive = activeButton != StepSide.NONE
        removeCallbacks(repeatRunnable)
        activeButton = StepSide.NONE
        isPointerInsideActiveButton = false
        parent?.requestDisallowInterceptTouchEvent(false)
        if (notifyTouchStop && wasActive) {
            trackedTouchListeners.forEach { it.onStopTrackingTouch(this) }
        }
        if (wasActive) {
            invalidate()
        }
    }

    private fun performButtonStep(side: StepSide) {
        val direction = when (side) {
            StepSide.MINUS -> -1
            StepSide.PLUS -> 1
            StepSide.NONE -> return
        }
        val from = valueFrom
        val to = valueTo
        if (to <= from) return

        val step = stepSize
        val nextValue = if (step > 0f) {
            val currentSteps = ((value - from) / step).roundToInt()
            val maxSteps = ((to - from) / step).roundToInt()
            val nextSteps = (currentSteps + direction).coerceIn(0, maxSteps)
            (from + nextSteps * step).coerceIn(from, to)
        } else {
            val span = (to - from).coerceAtLeast(0.001f)
            val delta = when {
                span <= 2f -> 0.1f
                span <= 10f -> 0.5f
                else -> 1f
            }
            val base = if (delta >= 1f) round(value.toDouble()).toFloat() else value
            (base + direction * delta).coerceIn(from, to)
        }

        if (abs(nextValue - value) <= 0.0001f) return

        val feedbackConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            HapticFeedbackConstants.TEXT_HANDLE_MOVE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        performHapticFeedback(feedbackConstant)

        suppressInternalProgrammaticDispatch = true
        try {
            super.setValue(nextValue)
        } finally {
            suppressInternalProgrammaticDispatch = false
        }

        val currentVal = value
        trackedChangeListeners.forEach { listener ->
            listener.onValueChange(this, currentVal, true)
        }
    }

    override fun setTrackActiveTintList(tint: ColorStateList) {
        if (!isStyleLocked) {
            super.setTrackActiveTintList(tint)
            return
        }
        val color = tint.defaultColor
        if (color != Color.TRANSPARENT) {
            activeAccentColor = color
            invalidate()
        }
    }

    override fun setTrackInactiveTintList(tint: ColorStateList) {
        if (!isStyleLocked) super.setTrackInactiveTintList(tint)
    }

    override fun setTrackTintList(tint: ColorStateList) {
        if (!isStyleLocked) super.setTrackTintList(tint)
    }

    override fun setThumbTintList(thumbColor: ColorStateList) {
        if (!isStyleLocked) super.setThumbTintList(thumbColor)
    }

    override fun setThumbStrokeColor(thumbStrokeColor: ColorStateList?) {
        if (!isStyleLocked) super.setThumbStrokeColor(thumbStrokeColor)
    }

    override fun setThumbStrokeWidth(thumbStrokeWidth: Float) {
        if (!isStyleLocked) super.setThumbStrokeWidth(thumbStrokeWidth)
    }

    override fun setHaloTintList(haloColor: ColorStateList) {
        if (!isStyleLocked) super.setHaloTintList(haloColor)
    }

    override fun setThumbWidth(width: Int) {
        if (!isStyleLocked) super.setThumbWidth(width)
    }

    override fun setThumbHeight(height: Int) {
        if (!isStyleLocked) super.setThumbHeight(height)
    }

    override fun setThumbRadius(radius: Int) {
        if (!isStyleLocked) super.setThumbRadius(radius)
    }

    override fun setTrackHeight(trackHeight: Int) {
        if (!isStyleLocked) super.setTrackHeight(trackHeight)
    }

    override fun setThumbTrackGapSize(thumbTrackGapSize: Int) {
        if (!isStyleLocked) super.setThumbTrackGapSize(thumbTrackGapSize)
    }

    override fun setTrackStopIndicatorSize(trackStopIndicatorSize: Int) {
        if (!isStyleLocked) super.setTrackStopIndicatorSize(trackStopIndicatorSize)
    }

    override fun setTickVisible(tickVisible: Boolean) {
        if (!isStyleLocked) super.setTickVisible(tickVisible)
    }

    override fun setHaloRadius(radius: Int) {
        if (!isStyleLocked) super.setHaloRadius(radius)
    }

    override fun setThumbElevation(elevation: Float) {
        if (!isStyleLocked) super.setThumbElevation(elevation)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = trackWidth
        if (w <= 0) return

        val viewW = width.toFloat()
        val viewH = height.toFloat()
        updateButtonGeometry(viewW, viewH)

        val trackStart = trackSidePadding.toFloat()
        val trackEnd = trackStart + w.toFloat()
        val contentTop = paddingTop.toFloat()
        val contentHeight = (height - paddingTop - paddingBottom).toFloat()
        val centerY = contentTop + contentHeight / 2f

        val span = valueTo - valueFrom
        val progress = if (span > 0f) ((value - valueFrom) / span).coerceIn(0f, 1f) else 0f
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val thumbX = if (isRtl) {
            trackStart + (1f - progress) * w
        } else {
            trackStart + progress * w
        }

        val alphaScale = if (isEnabled) 1f else 0.45f
        val activeDotColor = applyAlpha(activeAccentColor, alphaScale)
        val activeLineColor = applyAlpha(activeAccentColor, 0.28f * alphaScale)
        val inactiveDotColor = applyAlpha(0xFF3A3A44.toInt(), alphaScale)
        val inactiveLineColor = applyAlpha(0xFF25252D.toInt(), alphaScale)

        // Subtle continuous guide line beneath the dots
        linePaint.strokeWidth = 1.4f * dp
        if (!isRtl) {
            if (thumbX > trackStart) {
                linePaint.color = activeLineColor
                canvas.drawLine(trackStart, centerY, thumbX, centerY, linePaint)
            }
            if (trackEnd > thumbX) {
                linePaint.color = inactiveLineColor
                canvas.drawLine(thumbX, centerY, trackEnd, centerY, linePaint)
            }
        } else {
            if (thumbX > trackStart) {
                linePaint.color = inactiveLineColor
                canvas.drawLine(trackStart, centerY, thumbX, centerY, linePaint)
            }
            if (trackEnd > thumbX) {
                linePaint.color = activeLineColor
                canvas.drawLine(thumbX, centerY, trackEnd, centerY, linePaint)
            }
        }

        // Evenly spaced circular dots across the track
        val targetSpacing = 6.8f * dp
        val segmentCount = (w / targetSpacing).roundToInt().coerceAtLeast(2)
        val stepX = w.toFloat() / segmentCount
        val dotRadius = 1.95f * dp

        for (i in 0..segmentCount) {
            val dotX = trackStart + i * stepX
            val isActive = if (!isRtl) dotX <= thumbX + 0.5f else dotX >= thumbX - 0.5f
            dotPaint.color = if (isActive) activeDotColor else inactiveDotColor
            canvas.drawCircle(dotX, centerY, dotRadius, dotPaint)
        }

        // Rounded-square thumb with crisp white border
        val scale = if (isPressed) 1.06f else 1f
        val halfBox = (8.75f * dp) * scale
        val corner = (4.4f * dp) * scale

        shadowRect.set(
            thumbX - halfBox - 1.2f * dp,
            centerY - halfBox - 0.6f * dp,
            thumbX + halfBox + 1.2f * dp,
            centerY + halfBox + 1.6f * dp
        )
        shadowPaint.color = applyAlpha(0x66000000, alphaScale)
        canvas.drawRoundRect(shadowRect, corner + 1f * dp, corner + 1f * dp, shadowPaint)

        thumbRect.set(
            thumbX - halfBox,
            centerY - halfBox,
            thumbX + halfBox,
            centerY + halfBox
        )
        thumbFillPaint.color = activeDotColor
        canvas.drawRoundRect(thumbRect, corner, corner, thumbFillPaint)

        thumbStrokePaint.strokeWidth = 1.8f * dp
        thumbStrokePaint.color = applyAlpha(Color.WHITE, alphaScale)
        canvas.drawRoundRect(thumbRect, corner, corner, thumbStrokePaint)

        // Left (-) and Right (+) stepper buttons matching Pixora's dark surface + coral UI
        val isCompact = viewW < 130f * dp
        val canDec = isEnabled && value > valueFrom + 0.0001f
        val canInc = isEnabled && value < valueTo - 0.0001f
        val minusPressed = activeButton == StepSide.MINUS && isPointerInsideActiveButton
        val plusPressed = activeButton == StepSide.PLUS && isPointerInsideActiveButton

        drawStepButton(
            canvas = canvas,
            rect = minusRect,
            isPlus = false,
            isCompact = isCompact,
            isButtonEnabled = canDec,
            isButtonPressed = minusPressed,
            alphaScale = alphaScale
        )
        drawStepButton(
            canvas = canvas,
            rect = plusRect,
            isPlus = true,
            isCompact = isCompact,
            isButtonEnabled = canInc,
            isButtonPressed = plusPressed,
            alphaScale = alphaScale
        )
    }

    private fun drawStepButton(
        canvas: Canvas,
        rect: RectF,
        isPlus: Boolean,
        isCompact: Boolean,
        isButtonEnabled: Boolean,
        isButtonPressed: Boolean,
        alphaScale: Float
    ) {
        val corner = if (isCompact) 4.5f * dp else 6f * dp
        buttonFillPaint.color = if (isButtonPressed) {
            applyAlpha(activeAccentColor, 0.28f * alphaScale)
        } else {
            applyAlpha(0xFF16161C.toInt(), alphaScale)
        }
        canvas.drawRoundRect(rect, corner, corner, buttonFillPaint)

        buttonStrokePaint.strokeWidth = (if (isButtonPressed) 1.3f else 1.0f) * dp
        buttonStrokePaint.color = if (isButtonPressed) {
            applyAlpha(activeAccentColor, alphaScale)
        } else {
            applyAlpha(0xFF2B2B36.toInt(), alphaScale)
        }
        canvas.drawRoundRect(rect, corner, corner, buttonStrokePaint)

        val cx = rect.centerX()
        val cy = rect.centerY()
        val gHalf = if (isCompact) 3.3f * dp else 4.4f * dp
        buttonGlyphPaint.strokeWidth = (if (isCompact) 1.45f else 1.7f) * dp
        val glyphAlpha = when {
            isButtonPressed -> 1f
            isButtonEnabled -> 0.94f * alphaScale
            else -> 0.32f * alphaScale
        }
        buttonGlyphPaint.color = applyAlpha(Color.WHITE, glyphAlpha)

        canvas.drawLine(cx - gHalf, cy, cx + gHalf, cy, buttonGlyphPaint)
        if (isPlus) {
            canvas.drawLine(cx, cy - gHalf, cx, cy + gHalf, buttonGlyphPaint)
        }
    }

    private fun applyAlpha(color: Int, factor: Float): Int {
        val baseAlpha = Color.alpha(color)
        val outAlpha = (baseAlpha * factor).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (outAlpha shl 24)
    }

    companion object {
        private const val INITIAL_REPEAT_DELAY_MS = 380L
        private const val REPEAT_INTERVAL_MS = 65L
    }
}
