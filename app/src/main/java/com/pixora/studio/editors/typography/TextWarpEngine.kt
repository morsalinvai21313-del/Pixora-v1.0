package com.pixora.studio.editors.typography

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import com.pixora.studio.models.TextAlignOption
import com.pixora.studio.models.TextCurveMode
import com.pixora.studio.models.TextTransformMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object TextWarpEngine {

    data class FallbackCluster(
        val text: String,
        val x: Float,
        val y: Float,
        val angleDeg: Float
    )

    data class WarpedTextResult(
        val path: Path,
        val width: Float,
        val height: Float,
        val fallbackClusters: List<FallbackCluster>
    )

    private val warpCache = object : LruCache<String, WarpedTextResult>(96) {}
    private val previewCache = object : LruCache<String, Pair<Path, Path>>(64) {}

    fun clearCache() {
        warpCache.evictAll()
        previewCache.evictAll()
    }

    fun toCurveMode(mode: TextTransformMode): TextCurveMode? = when (mode) {
        TextTransformMode.CURVED,
        TextTransformMode.ARC_UP -> TextCurveMode.ARC_UP
        TextTransformMode.ARC_DOWN -> TextCurveMode.ARC_DOWN
        TextTransformMode.CIRCULAR -> TextCurveMode.CIRCLE
        TextTransformMode.SEMI_CIRCLE -> TextCurveMode.SEMI_CIRCLE
        TextTransformMode.OVAL -> TextCurveMode.OVAL
        TextTransformMode.WAVE -> TextCurveMode.WAVE
        TextTransformMode.S_CURVE -> TextCurveMode.S_CURVE
        TextTransformMode.SPIRAL -> TextCurveMode.SPIRAL
        TextTransformMode.ARCH -> TextCurveMode.ARCH
        TextTransformMode.REVERSE_ARC -> TextCurveMode.REVERSE_ARC
        else -> null
    }

    fun buildWarpedText(
        normalizedText: String,
        basePaint: TextPaint,
        fontKey: String,
        alignment: TextAlignOption,
        lineSpacingMult: Float,
        isUnderline: Boolean,
        mode: TextCurveMode,
        curvature: Float,
        waves: Int,
        scaleY: Float
    ): WarpedTextResult {
        val cleanText = normalizedText.ifBlank { " " }
        val pxRounded = (basePaint.textSize * 2f).roundToInt()
        val cacheKey = buildString {
            append(cleanText.hashCode()).append('|')
            append(cleanText.length).append('|')
            append(fontKey).append('|')
            append(basePaint.typeface?.style ?: 0).append('|')
            append(pxRounded).append('|')
            append((basePaint.letterSpacing * 100f).roundToInt()).append('|')
            append((basePaint.textScaleX * 100f).roundToInt()).append('|')
            append(alignment.ordinal).append('|')
            append((lineSpacingMult * 100f).roundToInt()).append('|')
            append(isUnderline).append('|')
            append(mode.ordinal).append('|')
            append((curvature * 10f).roundToInt()).append('|')
            append(waves.coerceIn(1, 6)).append('|')
            append((scaleY * 100f).roundToInt())
        }
        warpCache.get(cacheKey)?.let { return it }

        val pixelSize = basePaint.textSize.coerceAtLeast(8f)
        val lines = cleanText.split("\n")
        val maxLineW = lines.maxOfOrNull { basePaint.measureText(it) } ?: pixelSize
        val layoutW = (maxLineW + pixelSize * 0.4f).roundToInt().coerceAtLeast(32)
        val layoutAlign = when (alignment) {
            TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val layout = StaticLayout.Builder
            .obtain(cleanText, 0, cleanText.length, basePaint, layoutW)
            .setAlignment(layoutAlign)
            .setLineSpacing(0f, lineSpacingMult.coerceIn(0.75f, 2.2f))
            .setIncludePad(false)
            .build()

        val rawPath = Path().apply { fillType = Path.FillType.WINDING }
        val fallbackRaw = mutableListOf<Triple<String, Float, Float>>()

        for (i in 0 until layout.lineCount) {
            val lStart = layout.getLineStart(i)
            val lEnd = layout.getLineEnd(i)
            val lineStr = cleanText.substring(lStart, lEnd).trimEnd('\n', '\r')
            if (lineStr.isEmpty()) continue
            val lineLeft = layout.getLineLeft(i)
            val lineRight = layout.getLineRight(i)
            val baselineY = layout.getLineBaseline(i).toFloat()

            val linePath = Path()
            basePaint.getTextPath(lineStr, 0, lineStr.length, lineLeft, baselineY, linePath)
            val lineEmpty = linePath.isEmpty
            if (!lineEmpty) {
                rawPath.addPath(linePath)
            }

            if (isUnderline && lineRight > lineLeft) {
                val uTop = baselineY + pixelSize * 0.10f
                val uBot = baselineY + pixelSize * 0.165f
                rawPath.addRect(lineLeft, uTop, lineRight, uBot, Path.Direction.CW)
            }

            if (lineEmpty || containsEmojiCodePoint(lineStr)) {
                val clusters = TextEffectRenderer.splitGraphemeClusters(lineStr)
                var cursor = 0
                for (cluster in clusters) {
                    if (lineEmpty || containsEmojiCodePoint(cluster)) {
                        val prefixW = basePaint.measureText(lineStr, 0, cursor)
                        val cW = basePaint.measureText(cluster)
                        fallbackRaw.add(Triple(cluster, lineLeft + prefixW + cW * 0.5f, baselineY))
                    }
                    cursor += cluster.length
                }
            }
        }

        val rawBounds = RectF()
        rawPath.computeBounds(rawBounds, true)
        if (rawBounds.isEmpty) {
            rawBounds.set(0f, 0f, maxLineW.coerceAtLeast(pixelSize), layout.height.toFloat().coerceAtLeast(pixelSize))
        }

        val stretchY = scaleY.coerceIn(0.35f, 3.0f)
        val cx = rawBounds.centerX()
        val cy = rawBounds.centerY()
        val halfW = max(rawBounds.width() * 0.5f, pixelSize * 0.65f)
        val halfH = max(rawBounds.height() * 0.5f, pixelSize * 0.48f) * stretchY

        val warpedPath = Path().apply { fillType = Path.FillType.WINDING }
        val step = (pixelSize * 0.025f).coerceIn(0.45f, 1.80f)

        if (!rawPath.isEmpty) {
            val pm = PathMeasure(rawPath, false)
            val pos = FloatArray(2)
            val out = FloatArray(2)
            var contourGuard = 0
            var totalVertices = 0
            do {
                val len = pm.length
                if (len > 0.01f) {
                    val sampleCount = (len / step).roundToInt().coerceIn(8, 1200)
                    for (s in 0..sampleCount) {
                        val dist = (s.toFloat() / sampleCount.toFloat()) * len
                        pm.getPosTan(dist, pos, null)
                        val dyScaled = (pos[1] - cy) * stretchY
                        warpLocalPoint(
                            mode = mode,
                            dx = pos[0] - cx,
                            dy = dyScaled,
                            halfW = halfW,
                            halfH = halfH,
                            pixelSize = pixelSize,
                            curvature = curvature,
                            waves = waves,
                            out = out
                        )
                        if (s == 0) {
                            warpedPath.moveTo(out[0], out[1])
                        } else {
                            warpedPath.lineTo(out[0], out[1])
                        }
                        totalVertices++
                    }
                    if (pm.isClosed) {
                        warpedPath.close()
                    }
                }
                contourGuard++
            } while (pm.nextContour() && contourGuard < 2500 && totalVertices < 28000)
        }

        val p0 = FloatArray(2)
        val p1 = FloatArray(2)
        val rawFallback = fallbackRaw.map { (cluster, fx, fy) ->
            val dx = fx - cx
            val dy = (fy - cy) * stretchY
            warpLocalPoint(mode, dx, dy, halfW, halfH, pixelSize, curvature, waves, p0)
            warpLocalPoint(mode, dx + 2f, dy, halfW, halfH, pixelSize, curvature, waves, p1)
            val angle = Math.toDegrees(atan2((p1[1] - p0[1]).toDouble(), (p1[0] - p0[0]).toDouble())).toFloat()
            FallbackCluster(cluster, p0[0], p0[1], angle)
        }

        val outBounds = RectF()
        warpedPath.computeBounds(outBounds, true)
        if (outBounds.isEmpty && rawFallback.isNotEmpty()) {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            rawFallback.forEach { fc ->
                minX = min(minX, fc.x - pixelSize * 0.55f)
                maxX = max(maxX, fc.x + pixelSize * 0.55f)
                minY = min(minY, fc.y - pixelSize * 0.85f)
                maxY = max(maxY, fc.y + pixelSize * 0.35f)
            }
            outBounds.set(minX, minY, maxX, maxY)
        } else if (rawFallback.isNotEmpty()) {
            rawFallback.forEach { fc ->
                outBounds.union(
                    fc.x - pixelSize * 0.5f,
                    fc.y - pixelSize * 0.7f,
                    fc.x + pixelSize * 0.5f,
                    fc.y + pixelSize * 0.3f
                )
            }
        }
        if (outBounds.isEmpty) {
            outBounds.set(-halfW, -halfH, halfW, halfH)
        }

        val shiftX = -outBounds.centerX()
        val shiftY = -outBounds.centerY()
        warpedPath.offset(shiftX, shiftY)
        val centeredFallback = if (rawFallback.isEmpty()) {
            emptyList()
        } else {
            rawFallback.map { it.copy(x = it.x + shiftX, y = it.y + shiftY) }
        }

        val res = WarpedTextResult(
            path = warpedPath,
            width = max(outBounds.width(), pixelSize * 1.2f),
            height = max(outBounds.height(), pixelSize * 1.2f),
            fallbackClusters = centeredFallback
        )
        warpCache.put(cacheKey, res)
        return res
    }

    fun drawWarpedResult(
        canvas: Canvas,
        result: WarpedTextResult,
        paint: TextPaint
    ) {
        if (!result.path.isEmpty) {
            canvas.drawPath(result.path, paint)
        }
        if (result.fallbackClusters.isNotEmpty()) {
            val prevAlign = paint.textAlign
            paint.textAlign = Paint.Align.CENTER
            result.fallbackClusters.forEach { fc ->
                canvas.save()
                canvas.translate(fc.x, fc.y)
                canvas.rotate(fc.angleDeg)
                canvas.drawText(fc.text, 0f, 0f, paint)
                canvas.restore()
            }
            paint.textAlign = prevAlign
        }
    }

    fun getOrBuildPreview(
        mode: TextCurveMode,
        paint: TextPaint,
        boxW: Float,
        boxH: Float,
        sampleText: String = "Pixora",
        curvature: Float = 52f,
        waves: Int = 2
    ): Pair<Path, Path> {
        val sample = TextEffectRenderer.normalizeUnicode(sampleText.replace('\n', ' ').trim())
            .ifEmpty { "Pixora" }
        val tfHash = paint.typeface?.hashCode() ?: 0
        val key = "${mode.ordinal}|${sample.hashCode()}|${sample.length}|$tfHash|${boxW.roundToInt()}|${boxH.roundToInt()}|${curvature.roundToInt()}|$waves"
        previewCache.get(key)?.let { return it }

        val rawTextPath = Path()
        val textW = paint.measureText(sample).coerceAtLeast(boxW * 0.5f)
        val fm = paint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
        paint.getTextPath(sample, 0, sample.length, -textW * 0.5f, baselineOffset, rawTextPath)

        val rawBounds = RectF()
        rawTextPath.computeBounds(rawBounds, true)
        if (rawBounds.isEmpty) {
            rawBounds.set(-textW * 0.5f, -paint.textSize * 0.45f, textW * 0.5f, paint.textSize * 0.45f)
        }

        val padX = paint.textSize * 0.25f
        val padY = paint.textSize * 0.22f
        val envRect = RectF(
            rawBounds.left - padX,
            rawBounds.top - padY,
            rawBounds.right + padX,
            rawBounds.bottom + padY
        )

        val cx = envRect.centerX()
        val cy = envRect.centerY()
        val halfW = max(envRect.width() * 0.5f, 8f)
        val halfH = max(envRect.height() * 0.5f, 6f)

        val warpedText = Path().apply { fillType = Path.FillType.WINDING }
        val warpedEnv = Path()

        val pos = FloatArray(2)
        val out = FloatArray(2)

        if (mode == TextCurveMode.NONE) {
            warpedText.addPath(rawTextPath)
            warpedText.offset(-cx, -cy)
            warpedEnv.addRect(
                envRect.left - cx,
                envRect.top - cy,
                envRect.right - cx,
                envRect.bottom - cy,
                Path.Direction.CW
            )
        } else {
            // Warp text contours
            if (!rawTextPath.isEmpty) {
                val pm = PathMeasure(rawTextPath, false)
                val step = (paint.textSize * 0.04f).coerceIn(0.45f, 1.4f)
                var guard = 0
                do {
                    val len = pm.length
                    if (len > 0.01f) {
                        val samples = (len / step).roundToInt().coerceIn(8, 360)
                        for (s in 0..samples) {
                            val d = (s.toFloat() / samples.toFloat()) * len
                            pm.getPosTan(d, pos, null)
                            warpLocalPoint(
                                mode = mode,
                                dx = pos[0] - cx,
                                dy = pos[1] - cy,
                                halfW = halfW,
                                halfH = halfH,
                                pixelSize = paint.textSize,
                                curvature = curvature,
                                waves = waves,
                                out = out
                            )
                            if (s == 0) warpedText.moveTo(out[0], out[1]) else warpedText.lineTo(out[0], out[1])
                        }
                        if (pm.isClosed) warpedText.close()
                    }
                    guard++
                } while (pm.nextContour() && guard < 512)
            }

            // Warp smooth wireframe envelope around preview
            val steps = 40
            for (s in 0..steps) {
                val u = -1f + (2f * s / steps)
                warpLocalPoint(mode, u * halfW, -halfH, halfW, halfH, paint.textSize, curvature, waves, out)
                if (s == 0) warpedEnv.moveTo(out[0], out[1]) else warpedEnv.lineTo(out[0], out[1])
            }
            for (s in steps downTo 0) {
                val u = -1f + (2f * s / steps)
                warpLocalPoint(mode, u * halfW, halfH, halfW, halfH, paint.textSize, curvature, waves, out)
                warpedEnv.lineTo(out[0], out[1])
            }
            warpedEnv.close()
        }

        val combinedBounds = RectF()
        warpedEnv.computeBounds(combinedBounds, true)
        val txtBounds = RectF()
        warpedText.computeBounds(txtBounds, true)
        if (!txtBounds.isEmpty) combinedBounds.union(txtBounds)

        if (!combinedBounds.isEmpty) {
            val scaleFit = min(
                (boxW * 0.84f) / combinedBounds.width().coerceAtLeast(1f),
                (boxH * 0.78f) / combinedBounds.height().coerceAtLeast(1f)
            ).coerceAtMost(1.35f)
            val m = android.graphics.Matrix().apply {
                postTranslate(-combinedBounds.centerX(), -combinedBounds.centerY())
                postScale(scaleFit, scaleFit)
            }
            warpedText.transform(m)
            warpedEnv.transform(m)
        }

        val pair = warpedText to warpedEnv
        previewCache.put(key, pair)
        return pair
    }

    internal fun warpLocalPoint(
        mode: TextCurveMode,
        dx: Float,
        dy: Float,
        halfW: Float,
        halfH: Float,
        pixelSize: Float,
        curvature: Float,
        waves: Int,
        out: FloatArray
    ) {
        val amt = (curvature / 100f).coerceIn(-1f, 1f)
        val w = waves.coerceIn(1, 6).toFloat()
        val u = (dx / halfW).coerceIn(-1.25f, 1.25f)
        val v = (dy / halfH).coerceIn(-1.25f, 1.25f)

        when (mode) {
            TextCurveMode.NONE -> {
                out[0] = dx
                out[1] = dy
            }

            TextCurveMode.ARC_UP,
            TextCurveMode.ARC_DOWN -> {
                val effAmt = if (mode == TextCurveMode.ARC_DOWN) -amt else amt
                val sweepDeg = effAmt * 135f
                if (abs(sweepDeg) < 1.2f) {
                    out[0] = dx
                    out[1] = dy
                } else {
                    val sweepRad = (abs(sweepDeg) * PI / 180.0).toFloat()
                    val radius = halfW / (sweepRad * 0.5f)
                    val theta = u * (sweepRad * 0.5f)
                    if (sweepDeg > 0f) {
                        val r = (radius - dy).coerceAtLeast(pixelSize * 0.14f)
                        out[0] = r * sin(theta)
                        out[1] = radius - r * cos(theta)
                    } else {
                        val r = (radius + dy).coerceAtLeast(pixelSize * 0.14f)
                        out[0] = r * sin(theta)
                        out[1] = -radius + r * cos(theta)
                    }
                }
            }

            TextCurveMode.CIRCLE -> {
                val sweepDeg = (240f + abs(amt) * 110f).coerceIn(220f, 350f)
                val sweepRad = (sweepDeg * PI / 180.0).toFloat()
                val radius = max(halfW / (sweepRad * 0.5f), halfH * 2.2f)
                val theta = u * (sweepRad * 0.5f)
                if (amt >= 0f) {
                    val r = (radius - dy).coerceAtLeast(pixelSize * 0.14f)
                    out[0] = r * sin(theta)
                    out[1] = radius - r * cos(theta)
                } else {
                    val r = (radius + dy).coerceAtLeast(pixelSize * 0.14f)
                    out[0] = r * sin(theta)
                    out[1] = -radius + r * cos(theta)
                }
            }

            TextCurveMode.SEMI_CIRCLE -> {
                val sweepDeg = (165f + abs(amt) * 25f).coerceIn(160f, 190f)
                val sweepRad = (sweepDeg * PI / 180.0).toFloat()
                val radius = max(halfW / (sweepRad * 0.5f), halfH * 1.9f)
                val theta = u * (sweepRad * 0.5f)
                if (amt >= 0f) {
                    val r = (radius - dy).coerceAtLeast(pixelSize * 0.14f)
                    out[0] = r * sin(theta)
                    out[1] = radius - r * cos(theta)
                } else {
                    val r = (radius + dy).coerceAtLeast(pixelSize * 0.14f)
                    out[0] = r * sin(theta)
                    out[1] = -radius + r * cos(theta)
                }
            }

            TextCurveMode.OVAL -> {
                val sweepDeg = (155f + abs(amt) * 115f).coerceIn(145f, 270f)
                val sweepRad = (sweepDeg * PI / 180.0).toFloat()
                val rx = max(halfW * 0.92f, halfH * 3.0f)
                val ry = rx * (0.42f - 0.12f * abs(amt)).coerceIn(0.26f, 0.48f)
                val theta = u * (sweepRad * 0.5f)
                val sign = if (amt >= 0f) 1f else -1f
                val ex = rx * sin(theta)
                val ey = -sign * ry * cos(theta)
                val tx = rx * cos(theta)
                val ty = sign * ry * sin(theta)
                val mag = kotlin.math.hypot(tx, ty).coerceAtLeast(0.001f)
                val nx = ty / mag
                val ny = -tx / mag
                out[0] = ex + (-dy) * nx
                out[1] = ey + (-dy) * ny
            }

            TextCurveMode.WAVE -> {
                val amp = halfH * 1.15f * amt
                val phase = u * PI.toFloat() * w
                out[0] = dx
                out[1] = dy - amp * sin(phase)
            }

            TextCurveMode.S_CURVE -> {
                val amp = halfH * 1.25f * amt
                val cycles = w * 0.5f
                out[0] = dx
                out[1] = dy - amp * sin(u * PI.toFloat() * cycles)
            }

            TextCurveMode.SPIRAL -> {
                val t = ((u + 1f) * 0.5f).coerceIn(0f, 1f)
                val turns = (0.78f + w * 0.14f + abs(amt) * 0.32f).coerceIn(0.85f, 1.65f)
                val totalSweep = turns * 2f * PI.toFloat()
                val rOuter = max(halfW * 0.62f, halfH * 4.4f)
                val rInner = max(rOuter * 0.34f, pixelSize * 1.45f)
                val rCurr = if (amt >= 0f) {
                    rOuter + (rInner - rOuter) * t
                } else {
                    rInner + (rOuter - rInner) * t
                }
                val drDt = if (amt >= 0f) (rInner - rOuter) else (rOuter - rInner)
                val theta0 = -PI.toFloat() * 0.85f
                val theta = theta0 + t * totalSweep
                val cxS = rCurr * cos(theta)
                val cyS = rCurr * sin(theta)
                val tx = drDt * cos(theta) - rCurr * totalSweep * sin(theta)
                val ty = drDt * sin(theta) + rCurr * totalSweep * cos(theta)
                val mag = kotlin.math.hypot(tx, ty).coerceAtLeast(0.001f)
                val nx = ty / mag
                val ny = -tx / mag
                out[0] = cxS + (-dy) * nx
                out[1] = cyS + (-dy) * ny
            }

            TextCurveMode.ARCH -> {
                val amp = halfH * 1.45f * amt
                out[0] = dx
                out[1] = dy - amp * (cos(u.coerceIn(-1f, 1f) * (PI.toFloat() * 0.5f)) - 0.45f)
            }

            TextCurveMode.REVERSE_ARC -> {
                val amp = halfH * 1.45f * amt
                out[0] = dx
                out[1] = dy + amp * (cos(u.coerceIn(-1f, 1f) * (PI.toFloat() * 0.5f)) - 0.45f)
            }
        }
    }

    private fun containsEmojiCodePoint(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (cp >= 0x1F000 || cp == 0x200D || cp == 0xFE0F || cp in 0x2600..0x27BF) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }
}
