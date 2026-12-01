/******************************************************************************
 *                                                                            *
 * This program is free software: you can redistribute it and/or modify       *
 * it under the terms of the GNU General Public License as published by       *
 * the Free Software Foundation, either version 3 of the License, or          *
 *  (at your option) any later version.                                       *
 *                                                                            *
 * This program is distributed in the hope that it will be useful,            *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of             *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the              *
 * GNU General Public License for more details.                               *
 *                                                                            *
 * You should have received a copy of the GNU General Public License          *
 * along with this program. If not, see <http://www.gnu.org/licenses/>.       *
 *                                                                            *
 ******************************************************************************/

package io.nekohasekai.sagernet.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.shape.ShapeAppearanceModel
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr

/**
 * Round 14: Re-NekoBox's segmented lists (ExpressiveGroupPosition): items of one group are stacked
 * with 4dp gaps; the outer corners of a group are 24dp, the corners between items 6dp.
 */
object Segmented {

    /** Corner shape for the item at [position] of [count] items. */
    fun shape(context: Context, position: Int, count: Int): ShapeAppearanceModel {
        val outer = context.resources.getDimension(R.dimen.segment_corner_outer)
        val inner = context.resources.getDimension(R.dimen.segment_corner_inner)
        val top = if (position <= 0) outer else inner
        val bottom = if (position >= count - 1) outer else inner
        return ShapeAppearanceModel.builder()
            .setTopLeftCornerSize(top)
            .setTopRightCornerSize(top)
            .setBottomLeftCornerSize(bottom)
            .setBottomRightCornerSize(bottom)
            .build()
    }

    /** Uniform corners (grid cards, cards outside a list). */
    fun uniform(radius: Float): ShapeAppearanceModel =
        ShapeAppearanceModel.builder().setAllCornerSizes(radius).build()

    fun apply(card: MaterialCardView, position: Int, count: Int) {
        // round 17 (卡片不透明度): list cards let a dynamic background show through
        val alpha = io.nekohasekai.sagernet.ui.appearance.Appearance.cardAlpha(card.context)
        if (alpha < 255) {
            val color = card.cardBackgroundColor.defaultColor
            if (android.graphics.Color.alpha(color) != alpha) {
                card.setCardBackgroundColor(androidx.core.graphics.ColorUtils.setAlphaComponent(color, alpha))
            }
        }
        val model = shape(card.context, position, count)
        if (card.shapeAppearanceModel.topLeftCornerSize != model.topLeftCornerSize ||
            card.shapeAppearanceModel.bottomLeftCornerSize != model.bottomLeftCornerSize
        ) {
            card.shapeAppearanceModel = model
        }
    }

    /**
     * Keeps the corner shapes right after items are inserted, removed or moved (drag reorder, undo
     * delete): every visible card is re-shaped from its current position, posted after the change
     * is laid out, so nothing is touched during a layout pass.
     */
    fun keepShapes(recyclerView: RecyclerView, reshape: (RecyclerView.ViewHolder, Int, Int) -> Unit) {
        val adapter = recyclerView.adapter ?: return
        val refresh = Runnable { refresh(recyclerView, reshape) }
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            private fun post() {
                recyclerView.removeCallbacks(refresh)
                recyclerView.post(refresh)
            }

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = post()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = post()
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = post()
        })
    }

    fun refresh(recyclerView: RecyclerView, reshape: (RecyclerView.ViewHolder, Int, Int) -> Unit) {
        val count = recyclerView.adapter?.itemCount ?: return
        for (i in 0 until recyclerView.childCount) {
            val holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i)) ?: continue
            val position = holder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) continue
            reshape(holder, position, count)
        }
    }
}

/**
 * Round 14: Re-NekoBox's PrefCategory look for preference screens: the rows between two categories
 * sit on surfaceContainer segments (16dp from the screen edges, 4dp apart, 24dp outer / 6dp inner
 * corners). Drawn behind the rows; the list's dividers are removed.
 */
class SegmentedPreferenceDecoration(context: Context) : RecyclerView.ItemDecoration() {

    private val side = context.resources.getDimensionPixelSize(R.dimen.segment_side_margin)
    private val gap = context.resources.getDimensionPixelSize(R.dimen.segment_gap)
    private val outer = context.resources.getDimension(R.dimen.segment_corner_outer)
    private val inner = context.resources.getDimension(R.dimen.segment_corner_inner)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColorAttr(com.google.android.material.R.attr.colorSurfaceContainer)
    }

    // round 17 (卡片不透明度): the rows let a dynamic background show through
    private val rowAlpha = io.nekohasekai.sagernet.ui.appearance.Appearance.cardAlpha(context)
    private val path = Path()
    private val rect = RectF()
    private val radii = FloatArray(8)

    private fun isRow(parent: RecyclerView, position: Int): Boolean {
        val adapter = parent.adapter as? PreferenceGroupAdapter ?: return false
        if (position < 0 || position >= adapter.itemCount) return false
        val preference = adapter.getItem(position) ?: return false
        return preference !is PreferenceCategory
    }

    private val rippleColor = android.content.res.ColorStateList.valueOf(
        context.getColorAttr(androidx.appcompat.R.attr.colorControlHighlight)
    )

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION || !isRow(parent, position)) return
        outRect.left = side
        outRect.right = side
        if (position == 0) outRect.top = gap * 2
        if (isRow(parent, position + 1)) outRect.bottom = gap
        val top = if (isRow(parent, position - 1)) inner else outer
        val bottom = if (isRow(parent, position + 1)) inner else outer
        shapeRipple(view, top, bottom)
    }

    /**
     * Round 16: the rows' press ripple was the plain rectangular selectableItemBackground, so a press
     * lit up square corners outside the rounded segment drawn behind the row. The row background is
     * now a ripple masked to the row's own segment shape.
     */
    private fun shapeRipple(view: View, top: Float, bottom: Float) {
        val key = "${top}_${bottom}"
        if (view.getTag(R.id.segment_ripple_shape) == key) return
        val current = view.background
        if (current != null && current !is android.graphics.drawable.RippleDrawable) return
        val mask = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        }
        view.background = android.graphics.drawable.RippleDrawable(rippleColor, null, mask)
        view.setTag(R.id.segment_ripple_shape, key)
        // a drop-down row wraps the normal row (with its own rectangular ripple) in a FrameLayout; the
        // pressed state reaches that inner row too
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                if (child.background is android.graphics.drawable.RippleDrawable) child.background = null
            }
        }
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION || !isRow(parent, position)) continue
            val top = if (isRow(parent, position - 1)) inner else outer
            val bottom = if (isRow(parent, position + 1)) inner else outer
            radii[0] = top; radii[1] = top; radii[2] = top; radii[3] = top
            radii[4] = bottom; radii[5] = bottom; radii[6] = bottom; radii[7] = bottom
            rect.set(
                child.left + child.translationX,
                child.top + child.translationY,
                child.right + child.translationX,
                child.bottom + child.translationY
            )
            path.reset()
            path.addRoundRect(rect, radii, Path.Direction.CW)
            paint.alpha = (child.alpha * rowAlpha).toInt().coerceIn(0, 255)
            c.drawPath(path, paint)
        }
    }
}

/** Round 14: Re-NekoBox list styling for a preference screen (call from onViewCreated). */
fun PreferenceFragmentCompat.applySegmentedStyle() {
    setDivider(null)
    val list = listView ?: return
    for (i in 0 until list.itemDecorationCount) {
        if (list.getItemDecorationAt(i) is SegmentedPreferenceDecoration) return
    }
    list.addItemDecoration(SegmentedPreferenceDecoration(list.context))
}
