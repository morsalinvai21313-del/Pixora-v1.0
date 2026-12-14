package com.pixora.studio.editors.typography

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import com.pixora.studio.models.TextCurveMode

class CurvePreviewTileView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var curveMode: TextCurveMode = TextCurveMode.ARC_UP
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isSelectedCard: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var previewText: String = ""
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var previewTypeface: Typeface? = null
        set(value) {
            if (field != value) {
                field = value
                samplePaint.typeface = value ?: defaultTypeface
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val defaultTypeface: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    private val samplePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = defaultTypeface
        textSize = 15f * density
        style = Paint.Style.FILL
    }

    private val textFillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val envelopeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2689B4C8
        style = Paint.Style.FILL
    }

    private val envelopeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x809CC6DA.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val previewCurvature = when (curveMode) {
            TextCurveMode.NONE -> 0f
            TextCurveMode.ARC_UP -> 55f
            TextCurveMode.ARC_DOWN -> 55f
            TextCurveMode.CIRCLE -> 68f
            TextCurveMode.SEMI_CIRCLE -> 65f
            TextCurveMode.OVAL -> 60f
            TextCurveMode.WAVE -> 68f
            TextCurveMode.S_CURVE -> 58f
            TextCurveMode.SPIRAL -> 62f
            TextCurveMode.ARCH -> 62f
            TextCurveMode.REVERSE_ARC -> 62f
        }
        val previewWaves = 2
        val effectiveText = previewText.ifBlank { "Pixora" }

        val (textPath, envPath) = TextWarpEngine.getOrBuildPreview(
            mode = curveMode,
            paint = samplePaint,
            boxW = w,
            boxH = h,
            sampleText = effectiveText,
            curvature = previewCurvature,
            waves = previewWaves
        )

        envelopeStrokePaint.color = if (isSelectedCard) 0xCCFF6B73.toInt() else 0x809CC6DA.toInt()
        envelopeFillPaint.color = if (isSelectedCard) 0x28FF525A else 0x2489B4C8
        textFillPaint.color = if (isSelectedCard) Color.WHITE else 0xFFE6E9F0.toInt()

        canvas.save()
        canvas.translate(w * 0.5f, h * 0.5f)
        if (!envPath.isEmpty) {
            canvas.drawPath(envPath, envelopeFillPaint)
            canvas.drawPath(envPath, envelopeStrokePaint)
        }
        if (!textPath.isEmpty) {
            canvas.drawPath(textPath, textFillPaint)
        }
        canvas.restore()
    }
}
