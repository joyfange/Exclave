/******************************************************************************
 *                                                                            *
 * Copyright (C) 2021 by nekohasekai <contact-sagernet@sekai.icu>             *
 * Copyright (C) 2021 by Max Lv <max.c.lv@gmail.com>                          *
 * Copyright (C) 2021 by Mygod Studio <contact-shadowsocks-android@mygod.be>  *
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
import android.os.Build
import android.util.AttributeSet
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import com.google.android.material.bottomappbar.BottomAppBar
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.*
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.utils.FormatFileSizeCompat
import io.nekohasekai.sagernet.utils.Theme
import kotlinx.coroutines.Job

class StatsBar @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.bottomAppBarStyle,
) : BottomAppBar(context, attrs, defStyleAttr) {
    private var testJob: Job? = null
    private lateinit var statusText: TextView
    private lateinit var txText: TextView
    private lateinit var rxText: TextView
    private lateinit var behavior: YourBehavior
    override fun getBehavior(): YourBehavior {
        if (!this::behavior.isInitialized) behavior = YourBehavior()
        return behavior
    }

    private val setNavigationBarColor = DataStore.setNavigationBarColor

    /**
     * Round 14: Re-NekoBox's ExpressiveConnectionDock: a fully rounded pill instead of the edge-to-edge
     * bar (the connect button is embedded at its end, fabAnchorMode="embed"). Only the background
     * drawable changes; BottomAppBar keeps positioning the button and hiding on scroll.
     */
    private val baseBottomMargin = (12 * resources.displayMetrics.density).toInt()

    init {
        background = MaterialShapeDrawable(
            ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()
        ).apply {
            fillColor = backgroundTint ?: ColorStateList.valueOf(context.getColorAttr(R.attr.bottomBarColor))
        }
    }

    /** The pill floats 12dp above the navigation bar (margin, not padding: the bar is not padded). */
    private fun updateFloatingMargin(insets: WindowInsetsCompat) {
        val bottom = insets.getInsets(
            WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
        ).bottom + baseBottomMargin
        val lp = layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.bottomMargin != bottom) {
            lp.bottomMargin = bottom
            layoutParams = lp
        }
    }

    /**
     * The window is edge-to-edge and not resized by the keyboard. BottomAppBar pads itself by the
     * system window bottom inset, which includes the keyboard, so the bar (and the FAB anchored to
     * it) rose above the keyboard. Give the bar the insets without the keyboard: it stays at the
     * bottom, under the keyboard. No visibility changes (those are owned by the hide-on-scroll
     * behavior, which re-showed the bar while scrolling in round 12).
     */
    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
        updateFloatingMargin(compat)
        if (!compat.isVisible(WindowInsetsCompat.Type.ime())) {
            return super.dispatchApplyWindowInsets(insets)
        }
        val withoutIme = WindowInsetsCompat.Builder(compat)
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
            .build()
            .toWindowInsets() ?: return super.dispatchApplyWindowInsets(insets)
        super.dispatchApplyWindowInsets(withoutIme)
        return insets
    }

    override fun performShow() {
        super.performShow()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !setNavigationBarColor
            && isNavigationBarAtBottom(this)) {
            val activity = context.findActivity<MainActivity>()!!
            val insetController = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            insetController.isAppearanceLightNavigationBars =
                !Theme.usingNightMode() // surface-colored bars (round 13): dark icons by day
        }
    }

    override fun performHide() {
        super.performHide()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !setNavigationBarColor
            && isNavigationBarAtBottom(this)) {
            val activity = context.findActivity<MainActivity>()!!
            val insetController = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            insetController.isAppearanceLightNavigationBars = !Theme.usingNightMode()
        }
    }

    private fun isNavigationBarAtBottom(view: View): Boolean {
        val insets = ViewCompat.getRootWindowInsets(view)!!
        val navigationBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
        return navigationBar.bottom > 0 && navigationBar.left == 0 && navigationBar.right == 0
    }

    class YourBehavior : Behavior() {
        private fun isNavigationBarAtBottom(child: View): Boolean {
            val insets = ViewCompat.getRootWindowInsets(child)!!
            val navigationBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            return navigationBar.bottom > 0 && navigationBar.left == 0 && navigationBar.right == 0
        }

        private val setNavigationBarColor = DataStore.setNavigationBarColor

        override fun onNestedScroll(
            coordinatorLayout: CoordinatorLayout, child: BottomAppBar, target: View,
            dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int,
            type: Int, consumed: IntArray,
        ) {
            super.onNestedScroll(
                coordinatorLayout,
                child,
                target,
                dxConsumed,
                dyConsumed + dyUnconsumed,
                dxUnconsumed,
                0,
                type,
                consumed
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !setNavigationBarColor
                && isNavigationBarAtBottom(child)) {
                val activity = child.context.findActivity<MainActivity>()!!
                val insetController = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                when {
                    dyConsumed + dyUnconsumed > 0 -> {
                        insetController.isAppearanceLightNavigationBars = !Theme.usingNightMode()
                    }
                    dyConsumed + dyUnconsumed < 0 -> {
                        insetController.isAppearanceLightNavigationBars =
                            !Theme.usingNightMode() // surface-colored bars (round 13): dark icons by day
                    }
                }
            }
        }
    }


    override fun setOnClickListener(l: OnClickListener?) {
        statusText = findViewById(R.id.status)
        txText = findViewById(R.id.tx)
        rxText = findViewById(R.id.rx)
        super.setOnClickListener(l)
    }

    private fun setStatus(text: CharSequence) {
        statusText.text = text
        TooltipCompat.setTooltipText(this, text)
    }

    fun changeState(state: BaseService.State) {
        if ((state == BaseService.State.Connected).also { hideOnScroll = it }) {
            doOnPreDraw {
                performShow()
                setStatus(context.getText(R.string.vpn_connected))
            }
            isEnabled = true
        } else {
            doOnPreDraw {
                performHide()
            }
            testJob?.cancel()
            updateTraffic(0, 0)
            setStatus(
                context.getText(
                    when (state) {
                        BaseService.State.Connecting -> R.string.connecting
                        BaseService.State.Stopping -> R.string.stopping
                        else -> R.string.not_connected
                    }
                )
            )
        }
    }

    @SuppressLint("SetTextI18n")
    fun updateTraffic(txRate: Long, rxRate: Long) {
        txText.text = "↑ ${
            context.getString(
                R.string.speed, FormatFileSizeCompat.formatFileSize(context, txRate, DataStore.useIECUnit)
            )
        }"
        rxText.text = "↓ ${
            context.getString(
                R.string.speed, FormatFileSizeCompat.formatFileSize(context, rxRate, DataStore.useIECUnit)
            )
        }"
    }

    fun testConnection() {
        testJob?.cancel()
        val activity = context.findActivity<MainActivity>()!!
        isEnabled = false
        setStatus(context.getText(R.string.connection_test_testing))
        testJob = runOnDefaultDispatcher {
            try {
                val elapsed = activity.urlTest()
                onMainDispatcher {
                    isEnabled = true
                    setStatus(
                        context.getString(
                            if (DataStore.connectionTestURL.startsWith("https://", ignoreCase = true)) {
                                R.string.connection_test_available
                            } else {
                                R.string.connection_test_available_http
                            }, elapsed
                        )
                    )
                }

            } catch (e: Exception) {
                Logs.w(e)
                onMainDispatcher {
                    isEnabled = true
                    var msg = e.localizedMessage ?: e.readableMessage
                    when {
                        msg.contains("timeout") || msg.contains("deadline") -> {
                            msg = context.getString(R.string.connection_test_timeout)
                        }
                        msg.contains("refused") || msg.contains("closed pipe") -> {
                            msg = context.getString(R.string.connection_test_refused)
                        }
                    }
                    setStatus(context.getString(R.string.connection_test_error, msg))
                }
            }
        }
    }

}
