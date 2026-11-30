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
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import kotlin.math.abs

/**
 * Round 14: tabs drawn like Re-NekoBox's group selector, a Material 3 Expressive connected button
 * group: tabs 2dp apart on surfaceContainer, the outer ends fully rounded, 8dp corners between
 * tabs, the selected tab a fully rounded primaryContainer pill (with bold onPrimaryContainer text
 * from the layout's text attributes). Only the tab backgrounds and spacing change; selection,
 * swiping and the ViewPager link are the normal TabLayout's.
 */
class SegmentedTabLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.tabStyle,
) : TabLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val spacing = (2 * density).toInt()
    private val innerCorner = 8 * density
    private val normalColor = context.getColorAttr(R.attr.segmentColor)
    private val selectedColor = context.getColorAttr(R.attr.segmentSelectedColor)
    private val rippleColor = context.getColorAttr(com.google.android.material.R.attr.tabRippleColor).let {
        ColorStateList.valueOf(Color.argb(0x1F, Color.red(it), Color.green(it), Color.blue(it)))
    }

    // TabLayout's constructor may add tabs (TabItem children) before this class is initialised
    private var ready = false

    init {
        ready = true
        restyle()
    }

    override fun addTab(tab: TabLayout.Tab, position: Int, setSelected: Boolean) {
        super.addTab(tab, position, setSelected)
        tab.view.setOnClickListener { io.nekohasekai.sagernet.ui.appearance.Appearance.haptic(it) } // round 16: 触感反馈
        restyle()
    }

    override fun removeTabAt(position: Int) {
        super.removeTabAt(position)
        restyle()
    }

    /**
     * Round 16: one drawable per tab that morphs between its position shape (full outer ends, 8dp
     * corners between tabs) and the selected pill, and fades between the two colors. The old
     * StateListDrawable swapped two shapes and its ripple mask was the near-rectangular position
     * shape, so while a tab turned into a pill the old corners (and the ripple's square corners)
     * showed around it. The ripple now has no mask: it is clipped to what the tab draws.
     */
    private fun background(index: Int, count: Int): Drawable {
        val content = SegmentDrawable(
            normalColor, selectedColor,
            startCorner = if (index == 0) -1f else innerCorner,
            endCorner = if (index == count - 1) -1f else innerCorner,
        )
        return RippleDrawable(rippleColor, content, null)
    }

    private fun restyle() {
        if (!ready) return
        val count = tabCount
        for (i in 0 until count) {
            val view = getTabAt(i)?.view ?: continue
            view.background = background(i, count)
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val end = if (i == count - 1) 0 else spacing
                if (lp.marginEnd != end || lp.rightMargin != end) {
                    lp.marginEnd = end
                    lp.rightMargin = end
                    view.layoutParams = lp
                }
            }
        }
    }
}

/**
 * Round 15: keeps the selected tab in step with [pager], next to a TabLayoutMediator. The mediator
 * follows the pager's callbacks only; a swipe that ends without them (for example cut short by the
 * system back gesture at the screen edge, which cancels the touch) left the page changed and the old
 * tab selected. Once the pager is idle, the page actually on screen decides: the pager is put on it
 * when its current item disagrees, a page left between two positions is settled on the nearer one,
 * and the tab of that page is selected and drawn selected.
 */
fun TabLayout.followPager(pager: ViewPager2) {
    val tabs = this
    fun sync(position: Int) {
        if (position !in 0 until tabs.tabCount) return
        if (tabs.selectedTabPosition != position) tabs.getTabAt(position)?.select()
        if (tabs.getTabAt(position)?.view?.isSelected != true) tabs.setScrollPosition(position, 0f, true)
    }
    pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            // programmatic page changes; drags are followed by the mediator and settled below
            if (pager.scrollState == ViewPager2.SCROLL_STATE_IDLE) sync(position)
        }

        override fun onPageScrollStateChanged(state: Int) {
            if (state == ViewPager2.SCROLL_STATE_IDLE) sync(pager.currentItem)
        }
    })
    (pager.getChildAt(0) as? RecyclerView)?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            if (newState != RecyclerView.SCROLL_STATE_IDLE) return
            val center = recyclerView.width / 2
            var page: View? = null
            var distance = Int.MAX_VALUE
            for (i in 0 until recyclerView.childCount) {
                val child = recyclerView.getChildAt(i)
                val d = abs((child.left + child.right) / 2 - center)
                if (d < distance) {
                    distance = d
                    page = child
                }
            }
            val child = page ?: return
            val position = recyclerView.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) return
            if (child.left != 0) {
                // stopped between two pages
                recyclerView.smoothScrollToPosition(position)
                return
            }
            if (pager.currentItem != position) pager.setCurrentItem(position, false)
            sync(position)
        }
    })
}

/**
 * Round 16: a connected-button-group segment (Re-NekoBox ExpressiveConnectedButtonGroup): a rounded
 * rect whose corners animate to a full pill and whose color animates to the selected color while the
 * view is selected. A corner of -1 is a full (height / 2) corner.
 */
class SegmentDrawable(
    @androidx.annotation.ColorInt private val normalColor: Int,
    @androidx.annotation.ColorInt private val selectedColor: Int,
    private val startCorner: Float,
    private val endCorner: Float,
) : Drawable() {

    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    private val rect = android.graphics.RectF()
    private val radii = FloatArray(8)
    private var progress = 0f
    private var target = false
    private var animator: android.animation.ValueAnimator? = null
    private var alphaValue = 255

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val selected = state.contains(android.R.attr.state_selected)
        if (selected == target) return false
        target = selected
        animator?.cancel()
        val to = if (selected) 1f else 0f
        if (!isVisible || bounds.isEmpty || callback == null) {
            progress = to
            invalidateSelf()
            return true
        }
        animator = android.animation.ValueAnimator.ofFloat(progress, to).apply {
            duration = 220L
            interpolator = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
        return true
    }

    override fun jumpToCurrentState() {
        animator?.cancel()
        animator = null
        progress = if (target) 1f else 0f
        invalidateSelf()
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        if (b.isEmpty) return
        rect.set(b)
        val full = rect.height() / 2f
        fun corner(base: Float): Float {
            val from = if (base < 0f) full else minOf(base, full)
            return from + (full - from) * progress
        }
        val start = corner(startCorner)
        val end = corner(endCorner)
        val rtl = androidx.core.graphics.drawable.DrawableCompat.getLayoutDirection(this) ==
            android.view.View.LAYOUT_DIRECTION_RTL
        val left = if (rtl) end else start
        val right = if (rtl) start else end
        radii[0] = left; radii[1] = left // top left
        radii[2] = right; radii[3] = right // top right
        radii[4] = right; radii[5] = right // bottom right
        radii[6] = left; radii[7] = left // bottom left
        path.rewind()
        path.addRoundRect(rect, radii, android.graphics.Path.Direction.CW)
        val color = androidx.core.graphics.ColorUtils.blendARGB(normalColor, selectedColor, progress)
        paint.color = color
        paint.alpha = android.graphics.Color.alpha(color) * alphaValue / 255
        canvas.drawPath(path, paint)
    }

    override fun getOutline(outline: android.graphics.Outline) {
        val b = bounds
        if (b.isEmpty) return
        // the ripple is clipped to the drawn shape; the outline only matters for elevation
        outline.setRoundRect(b, b.height() / 2f * progress)
    }

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
