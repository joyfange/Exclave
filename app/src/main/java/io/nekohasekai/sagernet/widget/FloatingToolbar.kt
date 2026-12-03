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
import android.graphics.Path
import android.graphics.RectF
import android.annotation.SuppressLint
import android.util.AttributeSet
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.view.menu.ActionMenuItemView
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.widget.ActionMenuView
import androidx.appcompat.widget.Toolbar
import com.google.android.material.appbar.MaterialToolbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.appearance.Appearance
import io.nekohasekai.sagernet.utils.Theme

/**
 * Round 14: Re-NekoBox's FloatingTopBar on a plain Toolbar. Only drawing changes: behind the
 * navigation button a 56dp circle, behind the title (or an expanded action view such as the search
 * box) a pill, behind the action icons another pill, all in surfaceContainer with 8dp between them
 * and a rim light on their top and bottom edges (round 19, Re-NekoBox glassStroke). Layout, menus and
 * clicks are the normal Toolbar's.
 *
 * Round 24: a bar with a title is one capsule: the navigation button, the title (right after it) and
 * the action icons share a single surfaceContainer bar, like a search bar. The separate title pill
 * (round 19: filling the width, round 16: wrapping the title) left a big empty oval or a stray gap
 * next to a short title such as 分组 / 设置. The navigation and action icons stay exactly where they
 * were, so moving between pages only merges or splits the backgrounds. Bars without a title (the
 * node page) and an expanded search box keep the separate circle and pills. The action sub menus
 * (+) and the overflow menu open through [MenuPopups], below the bar and inside the screen.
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
    private val night = Theme.usingNightMode()

    // round 19: Re-NekoBox glassStroke, a rim light on the top and bottom edges of each pill (night
    // 0x28 / 0x14 white, day white) instead of an even grey outline around every pill
    private val rimWidth = density
    private val topRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rimWidth
        color = if (night) Color.argb(0x28, 0xFF, 0xFF, 0xFF) else Color.WHITE
    }
    private val bottomRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rimWidth * 2f / 3f
        color = if (night) Color.argb(0x14, 0xFF, 0xFF, 0xFF) else Color.WHITE
    }
    private val rect = RectF()
    private val edge = RectF()
    private val clip = Path()

    init {
        setWillNotDraw(false)
    }

    override fun inflateMenu(resId: Int) {
        super.inflateMenu(resId)
        menu.showIcons() // round 16: icons on every overflow / sub menu row (Re-NekoBox)
    }

    // round 24: 触感反馈 for overflow and sub menu items too (the tap on an action icon itself is
    // already seen by the window hook; Appearance.haptic drops the second tick)
    override fun setOnMenuItemClickListener(listener: Toolbar.OnMenuItemClickListener?) {
        if (listener == null) {
            super.setOnMenuItemClickListener(null)
            return
        }
        super.setOnMenuItemClickListener { item: MenuItem ->
            Appearance.haptic(this)
            listener.onMenuItemClick(item)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        hookMenuButtons()
    }

    override fun onDetachedFromWindow() {
        MenuPopups.dismiss()
        super.onDetachedFromWindow()
    }

    /** the context the toolbar's own popups use */
    private fun popupContext() = if (popupTheme != 0) ContextThemeWrapper(context, popupTheme) else context

    /**
     * Round 24: the + (an action with a sub menu) and ⋮ menus open through [MenuPopups]. AppCompat
     * opened an action's sub menu from the icon's start edge over the bar, so the + menu ran into the
     * screen's right edge, and nested sub menus opened against that edge.
     */
    @SuppressLint("RestrictedApi")
    private fun hookMenuButtons() {
        for (i in 0 until childCount) {
            val menuView = getChildAt(i) as? ActionMenuView ?: continue
            for (j in 0 until menuView.childCount) {
                val button = menuView.getChildAt(j)
                if (button is ActionMenuItemView) {
                    // a long press shows the tooltip instead of dragging the old sub menu open
                    button.isLongClickable = button.itemData?.hasSubMenu() == true
                    if (button.getTag(R.id.floating_menu_hooked) == true) continue
                    button.setTag(R.id.floating_menu_hooked, true)
                    button.setOnClickListener { view ->
                        val itemView = view as ActionMenuItemView
                        val item = itemView.itemData
                        val subMenu = item?.subMenu
                        if (item != null && item.hasSubMenu() && subMenu != null && item.isEnabled) {
                            Appearance.haptic(view)
                            item.invoke() // the listeners see the + item as before
                            MenuPopups.show(this, subMenu, Gravity.END, popupContext(), R.style.Widget_SagerNet_PopupMenu_TopBar)
                        } else {
                            itemView.onClick(itemView) // ActionMenuItemView's own click: runs the item
                        }
                    }
                } else if ((button.layoutParams as? ActionMenuView.LayoutParams)?.isOverflowButton == true) {
                    if (button.getTag(R.id.floating_menu_hooked) == true) continue
                    button.setTag(R.id.floating_menu_hooked, true)
                    button.setOnTouchListener(null) // the drag-open of the old overflow popup
                    button.setOnClickListener { view ->
                        val root = menu as? MenuBuilder ?: return@setOnClickListener
                        Appearance.haptic(view)
                        MenuPopups.showItems(
                            this, root, root.nonActionItems.filter { it.isVisible },
                            Gravity.END, popupContext(), R.style.Widget_SagerNet_PopupMenu_TopBar
                        )
                    }
                }
            }
        }
    }

    private fun pill(canvas: Canvas, left: Float, right: Float) {
        val h = height.toFloat()
        if (right - left < 1f || h <= 0f) return
        rect.set(left, 0f, right, h)
        val r = h / 2f
        canvas.drawRoundRect(rect, r, r, fill)
        clip.rewind()
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        rim(canvas, topRim, r, upper = true)
        rim(canvas, bottomRim, r, upper = false)
        canvas.restoreToCount(save)
    }

    /** one edge of Re-NekoBox's drawGlassStroke: the outline moved half a stroke inwards */
    private fun rim(canvas: Canvas, paint: Paint, r: Float, upper: Boolean) {
        val half = paint.strokeWidth / 2f
        val dy = if (upper) half else -half
        edge.set(rect.left - half, rect.top + dy, rect.right + half, rect.bottom + dy)
        val save = canvas.save()
        if (upper) {
            canvas.clipRect(rect.left - half, rect.top, rect.right + half, minOf(rect.top + r * 2f, rect.bottom))
        } else {
            canvas.clipRect(rect.left - half, maxOf(rect.bottom - r * 2f, rect.top), rect.right + half, rect.bottom)
        }
        canvas.drawRoundRect(edge, r, r, paint)
        canvas.restoreToCount(save)
    }

    /** an expanded action view (the search box) or a custom view in the bar */
    private fun hasCustomContent(): Boolean {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width == 0) continue
            if (child !is ActionMenuView && child !is ImageButton && child !is TextView) return true
        }
        return false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val hasTitle = !title.isNullOrEmpty() || !subtitle.isNullOrEmpty()
        if (hasTitle && !hasCustomContent()) {
            // round 24: one capsule for navigation, title and actions
            pill(canvas, 0f, w)
            return
        }
        var leadEnd = -1f
        var menuStart = -1f
        var customContent = false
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
                child is TextView -> Unit // title / subtitle: inside the title pill
                else -> customContent = true // expanded action view (search) or custom view
            }
        }
        if (menuStart >= 0f) {
            menuStart = minOf(menuStart, w - height)
            pill(canvas, menuStart, w)
        }
        if (customContent || hasTitle) {
            val start = if (leadEnd >= 0f) leadEnd + gap else 0f
            val limit = if (menuStart >= 0f) menuStart - gap else w
            // round 19: as in Re-NekoBox's FloatingTopBar (title Row weight 1f), the title pill fills
            // the space between the start button and the actions; the round 16 pill that wrapped
            // the title left a stray gap between it and the actions pill
            val end = limit
            // round 15: a title squeezed to nothing by a wide action view (an always-expanded search
            // box in the actions) left a thin stray bar between the buttons: draw no sliver
            if (end - start >= height) pill(canvas, start, end)
        }
    }
}
