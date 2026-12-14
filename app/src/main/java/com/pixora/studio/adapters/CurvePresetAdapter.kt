package com.pixora.studio.adapters

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.editors.typography.CurvePreviewTileView
import com.pixora.studio.models.TextCurveMode
import kotlin.math.roundToInt

class CurvePresetAdapter(
    private val modes: List<TextCurveMode> = orderedCurveModes,
    private val onSelect: (TextCurveMode) -> Unit
) : RecyclerView.Adapter<CurvePresetAdapter.CurvePresetVH>() {

    companion object {
        val orderedCurveModes: List<TextCurveMode> = listOf(
            TextCurveMode.ARC_UP,
            TextCurveMode.ARC_DOWN,
            TextCurveMode.CIRCLE,
            TextCurveMode.SEMI_CIRCLE,
            TextCurveMode.OVAL,
            TextCurveMode.WAVE,
            TextCurveMode.S_CURVE,
            TextCurveMode.SPIRAL,
            TextCurveMode.ARCH,
            TextCurveMode.REVERSE_ARC
        )
    }

    private var selectedMode: TextCurveMode = TextCurveMode.NONE
    private var liveSampleText: String = ""
    private var liveTypeface: Typeface? = null

    fun submitState(mode: TextCurveMode, sampleText: String, typeface: Typeface?) {
        val textChanged = liveSampleText != sampleText || liveTypeface != typeface
        val modeChanged = selectedMode != mode
        val prevIdx = modes.indexOf(selectedMode)
        val nextIdx = modes.indexOf(mode)
        selectedMode = mode
        liveSampleText = sampleText
        liveTypeface = typeface

        if (textChanged) {
            notifyDataSetChanged()
        } else if (modeChanged) {
            if (prevIdx >= 0) notifyItemChanged(prevIdx)
            if (nextIdx >= 0) notifyItemChanged(nextIdx)
        }
    }

    fun indexOfMode(mode: TextCurveMode): Int = modes.indexOf(mode)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CurvePresetVH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_curve_preset, parent, false)
        return CurvePresetVH(v)
    }

    override fun getItemCount(): Int = modes.size

    override fun onBindViewHolder(holder: CurvePresetVH, position: Int) {
        val mode = modes[position]
        holder.bind(mode, mode == selectedMode, liveSampleText, liveTypeface)
        holder.itemView.setOnClickListener { onSelect(mode) }
    }

    class CurvePresetVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardBox: FrameLayout = itemView.findViewById(R.id.curvePresetCardBox)
        private val tileView: CurvePreviewTileView = itemView.findViewById(R.id.curvePreviewTile)
        private val label: TextView = itemView.findViewById(R.id.tvCurvePresetLabel)

        fun bind(mode: TextCurveMode, selected: Boolean, sampleText: String, typeface: Typeface?) {
            val ctx = itemView.context
            val dp = ctx.resources.displayMetrics.density
            tileView.curveMode = mode
            tileView.isSelectedCard = selected
            tileView.previewText = sampleText
            tileView.previewTypeface = typeface

            label.text = ctx.getString(mode.labelRes)
            label.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (selected) R.color.text_primary else R.color.text_secondary
                )
            )

            cardBox.background = GradientDrawable().apply {
                cornerRadius = 10f * dp
                setColor(if (selected) 0xFF232732.toInt() else 0xFF191B22.toInt())
                setStroke(
                    ((if (selected) 2f else 1f) * dp).roundToInt(),
                    if (selected) ContextCompat.getColor(ctx, R.color.accent_coral) else 0xFF2E3340.toInt()
                )
            }
        }
    }
}
