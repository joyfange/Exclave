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

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.appcompat.widget.PopupMenu
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ui.appearance.Appearance
import java.lang.ref.WeakReference

/**
 * Round 24: drop-down menus that stay on the screen. AppCompat opens a toolbar action's sub menu
 * (the + menu) from the action's start edge and over the bar, so it ran into the screen edge, and
 * every nested sub menu (手动输入, 连接测试, ...) opened from its anchor's end edge, i.e. squeezed
 * against the right edge of the screen. Here a menu opens below its anchor on the side that has room
 * (the top bar's menus: end edge on the bar's end edge, 8dp below it), a nested sub menu opens in the
 * same place in its turn, and a tap runs the real item of the source menu, so the menu's own listener
 * gets it as before.
 */
@SuppressLint("RestrictedApi")
object MenuPopups {

    private var shown: WeakReference<PopupMenu>? = null

    /** the side with room: a menu from an anchor in the end half of the screen opens leftwards */
    fun gravityFor(anchor: View): Int {
        val location = IntArray(2)
        anchor.getLocationOnScreen(location)
        val center = location[0] + anchor.width / 2
        val screen = anchor.resources.displayMetrics.widthPixels
        return if (center > screen / 2) Gravity.END else Gravity.START
    }

    fun show(
        anchor: View,
        source: Menu,
        gravity: Int = gravityFor(anchor),
        context: Context = anchor.context,
        style: Int = R.style.Widget_SagerNet_PopupMenu,
    ) {
        val root = (source as? MenuBuilder)?.rootMenu ?: source
        showItems(anchor, root, visibleItems(source), gravity, context, style)
    }

    private fun visibleItems(menu: Menu) = (0 until menu.size()).map { menu.getItem(it) }.filter { it.isVisible }

    fun showItems(
        anchor: View,
        root: Menu,
        items: List<MenuItem>,
        gravity: Int,
        context: Context,
        style: Int = R.style.Widget_SagerNet_PopupMenu,
    ) {
        if (items.isEmpty() || anchor.windowToken == null) return
        val popup = PopupMenu(context, anchor, gravity, 0, style)
        val real = HashMap<MenuItem, MenuItem>()
        items.forEachIndexed { index, item ->
            val subMenu = item.subMenu
            val copy: MenuItem = if (item.hasSubMenu() && subMenu != null) {
                // the ▸ of a sub menu row stays; the stub has nothing to show, the sub menu opens here
                val stub = popup.menu.addSubMenu(item.groupId, item.itemId, index, item.title)
                stub.add(Menu.NONE, Menu.NONE, 0, item.title).isVisible = false
                stub.item.setOnMenuItemClickListener {
                    Appearance.haptic(anchor)
                    val children = visibleItems(subMenu)
                    anchor.post { showItems(anchor, root, children, gravity, context, style) }
                    true
                }
                stub.item
            } else {
                popup.menu.add(item.groupId, item.itemId, index, item.title)
            }
            copy.icon = item.icon
            copy.isEnabled = item.isEnabled
            if (item.isCheckable) {
                copy.isCheckable = true
                if ((item as? MenuItemImpl)?.isExclusiveCheckable == true) {
                    (copy as? MenuItemImpl)?.isExclusiveCheckable = true
                }
                // (setChecked on a radio item checks it whatever the value, so only the checked one)
                if (item.isChecked) copy.isChecked = true
            }
            real[copy] = item
        }
        popup.setOnMenuItemClickListener { copy ->
            val item = real[copy] ?: return@setOnMenuItemClickListener false
            if (item.hasSubMenu()) return@setOnMenuItemClickListener true
            Appearance.haptic(anchor)
            if (root is MenuBuilder) {
                root.performItemAction(item, 0)
            } else {
                root.performIdentifierAction(item.itemId, 0)
            }
            true
        }
        popup.menu.showIcons()
        shown?.get()?.dismiss()
        shown = WeakReference(popup)
        popup.show()
    }

    fun dismiss() {
        shown?.get()?.dismiss()
        shown = null
    }
}
