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
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.widget.ActionMenuView
import com.google.android.material.appbar.MaterialToolbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme

/**
 * Round 14: Re-NekoBox's FloatingTopBar on a plain Toolbar. Only drawing changes: behind the
 * navigation button a 56dp circle, behind the title (or an expanded action view such as the search
 * box) a pill, behind the action icons another pill, all in surfaceContainer with 8dp between them
 * and a hairline highlight at night. Layout, menus and clicks are the normal Toolbar's.
 */
class FloatingToolbar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.toolbarStyle,
) : MaterialToolbar(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val gap = resources.getDimension(R.dimen.floating_bar_gap)
    private val menuPadding = 4 * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.getColorAttr(R.attr.topBarPillColor)
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = Color.argb(0x28, 0xFF, 0xFF, 0xFF)
    }
    private val night = Theme.usingNightMode()
    private val rect = RectF()

    init {
        setWillNotDraw(false)
    }

    private fun pill(canvas: Canvas, left: Float, right: Float) {
        val h = height.toFloat()
        if (right - left < 1f || h <= 0f) return
        rect.set(left, 0f, right, h)
        val r = h / 2f
        canvas.drawRoundRect(rect, r, r, fill)
        if (night) {
            val half = stroke.strokeWidth / 2f
            rect.inset(half, half)
            canvas.drawRoundRect(rect, r - half, r - half, stroke)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        var leadEnd = -1f
        var menuStart = -1f
        var middleContent = !title.isNullOrEmpty() || !subtitle.isNullOrEmpty()
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width == 0) continue
            when {
                child is ActionMenuView -> {
                    if (child.childCount > 0) menuStart = child.left - menuPadding
                }
                // navigation / collapse button at the start: a circle (56dp button on a 56dp bar)
                child is ImageButton && child.left < w / 2 -> {
                    pill(canvas, child.left.toFloat(), child.right.toFloat())
                    leadEnd = maxOf(leadEnd, child.right.toFloat())
                }
                child is TextView -> {}
                else -> middleContent = true // expanded action view (search) or custom view
            }
        }
        if (menuStart >= 0f) {
            menuStart = minOf(menuStart, w - height)
            pill(canvas, menuStart, w)
        }
        if (middleContent) {
            val start = if (leadEnd >= 0f) leadEnd + gap else 0f
            val end = if (menuStart >= 0f) menuStart - gap else w
            // round 15: a title squeezed to nothing by a wide action view (an always-expanded search
            // box in the actions) left a thin stray bar between the buttons: draw no sliver
            if (end - start >= height) pill(canvas, start, end)
        }
    }
}
