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
import android.graphics.drawable.StateListDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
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
        restyle()
    }

    override fun removeTabAt(position: Int) {
        super.removeTabAt(position)
        restyle()
    }

    private fun shapeFor(index: Int, count: Int): ShapeAppearanceModel {
        val full = RelativeCornerSize(0.5f)
        val builder = ShapeAppearanceModel.builder()
        if (index == 0) {
            builder.setTopLeftCornerSize(full).setBottomLeftCornerSize(full)
        } else {
            builder.setTopLeftCornerSize(innerCorner).setBottomLeftCornerSize(innerCorner)
        }
        if (index == count - 1) {
            builder.setTopRightCornerSize(full).setBottomRightCornerSize(full)
        } else {
            builder.setTopRightCornerSize(innerCorner).setBottomRightCornerSize(innerCorner)
        }
        return builder.build()
    }

    private fun background(index: Int, count: Int): Drawable {
        val positionShape = shapeFor(index, count)
        val pill = ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()
        val selected = MaterialShapeDrawable(pill).apply {
            fillColor = ColorStateList.valueOf(selectedColor)
        }
        val normal = MaterialShapeDrawable(positionShape).apply {
            fillColor = ColorStateList.valueOf(normalColor)
        }
        val content = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), selected)
            addState(intArrayOf(), normal)
        }
        val mask = MaterialShapeDrawable(positionShape).apply {
            fillColor = ColorStateList.valueOf(Color.WHITE)
        }
        return RippleDrawable(rippleColor, content, mask)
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
