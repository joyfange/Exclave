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

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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

/**
 * Round 15: Re-NekoBox's ExpressiveConnectionDock as one control. A floating pill (16dp from the
 * sides, 12dp above the navigation bar) that always shows the connection state and the traffic
 * speed, with the round connect button ([ServiceButton], a child of this view) at its end.
 * The pill color follows the state like Re-NekoBox (surfaceContainer when idle, secondaryContainer
 * while connecting / stopping, primaryContainer when connected) and cross-fades between them.
 * Tapping the pill while connected runs the URL test; the button starts / stops the service.
 * The dock slides out while a list is scrolled down and back in when it is scrolled up.
 */
class StatsBar @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr), CoordinatorLayout.AttachedBehavior {

    private var testJob: Job? = null
    private val statusText: TextView by lazy { findViewById(R.id.status) }
    private val txText: TextView by lazy { findViewById(R.id.tx) }
    private val rxText: TextView by lazy { findViewById(R.id.rx) }
    private val separatorText: TextView? by lazy { findViewById(R.id.stats_separator) }

    private val density = resources.displayMetrics.density
    private val baseMargin = (16 * density).toInt()
    private val baseBottomMargin = (12 * density).toInt()

    private val idleColor = context.getColorAttr(R.attr.topBarPillColor)
    private val busyColor = context.getColorAttr(com.google.android.material.R.attr.colorSecondaryContainer)
    private val activeColor = context.getColorAttr(R.attr.bottomBarColor)
    private val idleTextColor = context.getColorAttr(com.google.android.material.R.attr.colorOnSurface)
    private val idleSubTextColor = context.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)
    private val busyTextColor = context.getColorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer)
    private val activeTextColor = context.getColorAttr(R.attr.bottomBarTextColor)

    private val nightMode = Theme.usingNightMode()
    // the same hairline the floating top bar draws at night; round 22: tinted with the scheme's
    // primary while connected, so the dock and the (primary) connect button read as one control
    private val idleStroke = Color.argb(0x28, 0xFF, 0xFF, 0xFF)
    private val activeStroke = context.getColorAttr(androidx.appcompat.R.attr.colorPrimary).let {
        Color.argb(0x59, Color.red(it), Color.green(it), Color.blue(it))
    }

    private val shape = MaterialShapeDrawable(
        ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()
    ).apply {
        fillColor = ColorStateList.valueOf(idleColor)
        if (nightMode) setStroke(density, idleStroke)
    }

    private var currentColor = idleColor
    private var currentTextColor = idleTextColor
    private var currentSubTextColor = idleSubTextColor
    private var colorAnimator: ValueAnimator? = null

    private val dockBehavior = DockBehavior()
    override fun getBehavior(): CoordinatorLayout.Behavior<*> = dockBehavior

    init {
        val ripple = context.getColorAttr(com.google.android.material.R.attr.colorOnSurface)
        background = RippleDrawable(
            ColorStateList.valueOf(Color.argb(0x1F, Color.red(ripple), Color.green(ripple), Color.blue(ripple))),
            shape,
            null,
        )
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            updateFloatingMargin(insets)
            insets
        }
    }

    /** The pill floats 12dp above the navigation bar and 16dp from the sides (margins, no padding). */
    private fun updateFloatingMargin(insets: WindowInsetsCompat) {
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val lp = layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val bottom = bars.bottom + baseBottomMargin
        val left = bars.left + baseMargin
        val right = bars.right + baseMargin
        if (lp.bottomMargin != bottom || lp.leftMargin != left || lp.rightMargin != right) {
            lp.bottomMargin = bottom
            lp.leftMargin = left
            lp.rightMargin = right
            lp.marginStart = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) right else left
            lp.marginEnd = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) left else right
            layoutParams = lp
        }
    }

    /** Bring the dock back (e.g. when another page is shown). */
    fun slideIn() = dockBehavior.slideIn(this)

    /** Move the dock out of the way (e.g. the end of a list is reached). */
    fun slideOut() = dockBehavior.slideOut(this)

    private fun animateColors(background: Int, text: Int, subText: Int) {
        colorAnimator?.cancel()
        val fromBackground = currentColor
        val fromText = currentTextColor
        val fromSubText = currentSubTextColor
        if (!isLaidOut) {
            applyColors(background, text, subText)
            return
        }
        val evaluator = ArgbEvaluator()
        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = resources.getInteger(android.R.integer.config_mediumAnimTime).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedFraction
                applyColors(
                    evaluator.evaluate(f, fromBackground, background) as Int,
                    evaluator.evaluate(f, fromText, text) as Int,
                    evaluator.evaluate(f, fromSubText, subText) as Int,
                )
            }
            start()
        }
    }

    private fun applyColors(background: Int, text: Int, subText: Int) {
        currentColor = background
        currentTextColor = text
        currentSubTextColor = subText
        shape.fillColor = ColorStateList.valueOf(background)
        statusText.setTextColor(text)
        txText.setTextColor(subText)
        rxText.setTextColor(subText)
        separatorText?.setTextColor(subText)
    }

    override fun onDetachedFromWindow() {
        colorAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun setStatus(text: CharSequence) {
        statusText.text = text
        TooltipCompat.setTooltipText(this, text)
    }

    fun changeState(state: BaseService.State) {
        when (state) {
            BaseService.State.Connected -> {
                if (nightMode) shape.setStroke(density, activeStroke)
                animateColors(activeColor, activeTextColor, activeTextColor)
                setStatus(context.getText(R.string.vpn_connected))
                isEnabled = true
                isClickable = true
            }
            else -> {
                testJob?.cancel()
                updateTraffic(0, 0)
                if (nightMode) shape.setStroke(density, idleStroke)
                val busy = state == BaseService.State.Connecting || state == BaseService.State.Stopping
                if (busy) {
                    animateColors(busyColor, busyTextColor, busyTextColor)
                } else {
                    animateColors(idleColor, idleTextColor, idleSubTextColor)
                }
                setStatus(
                    context.getText(
                        when (state) {
                            BaseService.State.Connecting -> R.string.connecting
                            BaseService.State.Stopping -> R.string.stopping
                            else -> R.string.not_connected
                        }
                    )
                )
                // nothing to test: no ripple / click feedback on the pill itself
                isClickable = false
            }
        }
        slideIn()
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

    /** Slides the dock out while content is scrolled down and back in when it is scrolled up. */
    class DockBehavior : CoordinatorLayout.Behavior<StatsBar>() {
        private var hidden = false

        override fun onStartNestedScroll(
            coordinatorLayout: CoordinatorLayout, child: StatsBar, directTargetChild: View,
            target: View, axes: Int, type: Int,
        ): Boolean = axes and ViewCompat.SCROLL_AXIS_VERTICAL != 0

        override fun onNestedScroll(
            coordinatorLayout: CoordinatorLayout, child: StatsBar, target: View,
            dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int,
            type: Int, consumed: IntArray,
        ) {
            val dy = dyConsumed + dyUnconsumed
            if (dy > 0) slideOut(child) else if (dy < 0) slideIn(child)
        }

        fun slideIn(child: View) {
            if (!hidden) return
            hidden = false
            child.animate().cancel()
            child.animate()
                .translationY(0f)
                .setInterpolator(DecelerateInterpolator())
                .setDuration(225L)
                .start()
        }

        fun slideOut(child: View) {
            if (hidden) return
            hidden = true
            val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
            val distance = child.height + (lp?.bottomMargin ?: 0)
            child.animate().cancel()
            child.animate()
                .translationY(distance.toFloat())
                .setInterpolator(DecelerateInterpolator())
                .setDuration(175L)
                .start()
        }
    }

}
