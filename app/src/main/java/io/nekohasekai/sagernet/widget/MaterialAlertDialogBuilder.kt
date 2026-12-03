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
import androidx.appcompat.app.AlertDialog
import io.nekohasekai.sagernet.ui.appearance.HapticTouch

/**
 * Round 24: Material's dialog builder whose dialogs tick on taps when 触感反馈 is on (buttons, list
 * rows, switches and anything else tappable in them, see [HapticTouch]). Same API, so the app's
 * dialogs only import this one instead.
 */
open class MaterialAlertDialogBuilder @JvmOverloads constructor(
    context: Context,
    overrideThemeResId: Int = 0,
) : com.google.android.material.dialog.MaterialAlertDialogBuilder(context, overrideThemeResId) {

    override fun create(): AlertDialog {
        return super.create().also { HapticTouch.install(it) }
    }
}
