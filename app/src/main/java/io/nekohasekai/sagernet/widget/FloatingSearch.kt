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

import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.core.widget.ImageViewCompat
import io.nekohasekai.sagernet.ktx.getColorAttr

/**
 * Round 15: Re-NekoBox's FloatingSearchBar on AppCompat's SearchView, for a search item that is
 * expanded by the toolbar (showAsAction="always|collapseActionView"). The toolbar's collapse arrow
 * sits in the round start button, the box fills the middle pill of [FloatingToolbar]: the search
 * icon (22dp, onSurfaceVariant) 20dp into the pill, then the text (bodyLarge), and a clear button
 * that only shows while there is text. No underline and no icon inside the hint (the
 * Widget.SagerNet.SearchView style), so the cursor no longer sits in front of a hint icon.
 */
fun SearchView.applyFloatingSearchStyle() {
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val onSurface = context.getColorAttr(com.google.android.material.R.attr.colorOnSurface)
    val onSurfaceVariant = context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)

    // a box while expanded; the toolbar's collapse button closes it
    setIconifiedByDefault(false)
    maxWidth = Int.MAX_VALUE

    findViewById<View>(androidx.appcompat.R.id.search_plate)?.background = null
    findViewById<View>(androidx.appcompat.R.id.submit_area)?.background = null
    findViewById<View>(androidx.appcompat.R.id.search_edit_frame)?.let { frame ->
        (frame.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.leftMargin = 0
            lp.rightMargin = 0
            lp.marginStart = 0
            lp.marginEnd = 0
            frame.layoutParams = lp
        }
    }
    findViewById<ImageView>(androidx.appcompat.R.id.search_mag_icon)?.let { icon ->
        (icon.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.width = dp(22)
            lp.height = dp(22)
            lp.rightMargin = dp(12)
            lp.marginEnd = dp(12)
            icon.layoutParams = lp
        }
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(onSurfaceVariant))
    }
    findViewById<TextView>(androidx.appcompat.R.id.search_src_text)?.let { text ->
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        text.setTextColor(onSurface)
        text.setHintTextColor(onSurfaceVariant)
        text.setPadding(0, text.paddingTop, 0, text.paddingBottom)
    }
    findViewById<ImageView>(androidx.appcompat.R.id.search_close_btn)?.let { close ->
        ImageViewCompat.setImageTintList(close, ColorStateList.valueOf(onSurfaceVariant))
    }
    // the middle pill ends 12dp before the actions pill: keep the clear button 6dp inside it
    setPaddingRelative(0, 0, dp(18), 0)
}
