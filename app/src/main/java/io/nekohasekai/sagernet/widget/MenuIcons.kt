/******************************************************************************
 *                                                                            *
 * Copyright (C) 2021 by nekohasekai <contact-sagernet@sekai.icu>             *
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
import android.view.Menu
import android.view.View
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.widget.PopupMenu

/**
 * Round 16: Re-NekoBox's dropdown menus have a leading icon on every row. AppCompat hides the icons
 * of overflow / popup menu rows unless the menu asks for them; this turns them on for a menu and every
 * sub menu in it (sub menus opened from a toolbar action or another popup show their icons by
 * themselves once their items have icons). Row size: layout/abc_popup_menu_item_layout.xml.
 */
@SuppressLint("RestrictedApi")
fun Menu.showIcons() {
    if (this is MenuBuilder) setOptionalIconsVisible(true)
    for (i in 0 until size()) {
        val item = getItem(i)
        if (item.hasSubMenu()) item.subMenu?.showIcons()
    }
}

/**
 * Shows a popup menu with the icons of its rows. Round 24: through [MenuPopups], so that it opens on the
 * side of [anchor] that has room and its sub menus open in the same place instead of off the screen
 * edge; the clicks still go to this popup menu's listener.
 */
fun PopupMenu.showWithIcons(anchor: View) {
    MenuPopups.show(anchor, menu)
}
