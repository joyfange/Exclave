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
import android.view.ViewGroup
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr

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
