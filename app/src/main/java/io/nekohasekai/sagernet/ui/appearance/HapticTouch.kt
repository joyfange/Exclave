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

package io.nekohasekai.sagernet.ui.appearance

import android.annotation.SuppressLint
import android.app.Dialog
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.widget.AbsListView
import android.widget.Checkable
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.view.WindowCallbackWrapper
import com.google.android.material.tabs.TabLayout
import kotlin.math.abs

/**
 * Round 24: 触感反馈 for every tap, in one place. Only the buttons that called [Appearance.haptic]
 * themselves used to tick. Each window (every screen through [ThemedActivity.dispatchTouchEvent], every
 * dialog through [install]) feeds its touches to a [Tracker]: a finger that goes down on a tappable
 * view (anything clickable: buttons, the connect button, cards, rows, preference rows, switches,
 * chips, tabs, drawer and toolbar items, list rows in dialogs) and comes up without moving ticks
 * once. Text fields and views with hapticFeedbackEnabled=false are left out; long presses keep the
 * system's own long-press tick. [Appearance.haptic] checks the setting and drops a second tick for
 * the same tap (a listener that also calls it).
 */
object HapticTouch {

    class Tracker {
        private var target: View? = null
        private var downX = 0f
        private var downY = 0f
        private var slop = 0
        private val location = IntArray(2)

        fun onTouch(root: View?, event: MotionEvent) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target = null
                    if (root == null) return
                    downX = event.rawX
                    downY = event.rawY
                    slop = ViewConfiguration.get(root.context).scaledTouchSlop
                    target = try {
                        find(root, downX.toInt(), downY.toInt())
                    } catch (_: RuntimeException) {
                        null
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (target != null && (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop)) {
                        target = null // a scroll, a swipe or a drag: no tick
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val view = target ?: return
                    target = null
                    if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) return
                    val held = event.eventTime - event.downTime
                    // a long press already got the system's long-press tick
                    if (held >= ViewConfiguration.getLongPressTimeout() && view.isLongClickable) return
                    if (!view.isEnabled || view.windowToken == null) return
                    Appearance.haptic(view)
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> target = null
            }
        }

        /** the view that takes a tap at (x, y) on screen, as the touch dispatch would find it */
        private fun find(view: View, x: Int, y: Int): View? {
            if (view.visibility != View.VISIBLE) return null
            view.getLocationOnScreen(location)
            if (x < location[0] || y < location[1] ||
                x >= location[0] + view.width || y >= location[1] + view.height
            ) return null
            if (view is ViewGroup) {
                for (i in view.childCount - 1 downTo 0) {
                    val hit = find(view.getChildAt(i), x, y)
                    if (hit != null) return hit
                }
            }
            return if (tappable(view)) view else null
        }

        private fun tappable(view: View): Boolean {
            if (!view.isHapticFeedbackEnabled) return false
            // a row of a dialog list, a popup or a drop-down: the list takes the tap
            if (view.parent is AbsListView) return view.isEnabled
            if (!view.isClickable) return false
            if (view is EditText || (view is TextView && view.onCheckIsTextEditor())) return false
            return view.hasOnClickListeners() || view is Checkable || view is Spinner ||
                    (view.parent as? View)?.parent is TabLayout // TabLayout tabs select in performClick
        }
    }

    /** dialogs: the same tracker on the dialog's window */
    @SuppressLint("RestrictedApi")
    fun install(dialog: Dialog) {
        val window = dialog.window ?: return
        val callback = window.callback ?: return
        if (callback is DialogCallback) return
        window.callback = DialogCallback(callback, window)
    }

    @SuppressLint("RestrictedApi")
    private class DialogCallback(wrapped: Window.Callback, private val window: Window) :
        WindowCallbackWrapper(wrapped) {
        private val tracker = Tracker()

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            tracker.onTouch(window.peekDecorView(), event)
            return super.dispatchTouchEvent(event)
        }
    }
}
