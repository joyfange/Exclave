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

package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.widget.ImageView
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.ui.appearance.AnimatedBackgroundView
import io.nekohasekai.sagernet.ui.appearance.Appearance
import io.nekohasekai.sagernet.ui.appearance.HapticTouch
import android.view.MotionEvent
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import io.nekohasekai.sagernet.widget.showIcons

abstract class ThemedActivity : AppCompatActivity {
    constructor() : super()
    constructor(contentLayoutId: Int) : super(contentLayoutId)

    enum class Type {
        Default,
        Dialog
    }

    open val type = Type.Default

    var themeResId = 0
    var uiMode = 0

    private val setNavigationBarColor = DataStore.setNavigationBarColor

    /** round 16: Re-NekoBox 动态背景 behind this screen (when one is chosen) */
    open val animatedBackground get() = type == Type.Default

    /** round 16: the animated background shown behind the content, if any */
    var backgroundView: AnimatedBackgroundView? = null
        private set

    /**
     * Round 17 (卡片不透明度): alpha (0-255) of the card and row surfaces, below 255 only while a
     * dynamic background is shown so that it shows through them.
     */
    var cardAlpha = 255
        private set

    override fun attachBaseContext(newBase: Context) {
        // round 16: Re-NekoBox 界面缩放 (display scale / font size / auto scale)
        super.attachBaseContext(Appearance.wrapScale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        when (type) {
            Type.Default -> {
                Theme.apply(this)
            }
            Type.Dialog -> {
                Theme.applyDialog(this)
            }
        }
        // round 16: custom color / palette style / contrast scheme and AMOLED black (外观自定义)
        Appearance.applyColors(this)
        Theme.applyNightTheme()

        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // https://stackoverflow.com/questions/79319740/edge-to-edge-doesnt-work-when-activity-recreated-or-appcompatdelegate-setdefaul
            // BAKLAVA and later VANILLA_ICE_CREAM have fixed this
            // set this before super.onCreate(savedInstanceState)
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }

        super.onCreate(savedInstanceState)
        uiMode = resources.configuration.uiMode

        // round 24: 触感反馈 in the dialogs of dialog fragments (preference dialogs, sheets)
        supportFragmentManager.registerFragmentLifecycleCallbacks(object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
                (f as? DialogFragment)?.dialog?.let { HapticTouch.install(it) }
            }
        }, true)

        onBackPressedCallback?.let {
            onBackPressedDispatcher.addCallback(this, it)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Build.VERSION.SDK_INT <= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }


        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val insetController = WindowCompat.getInsetsController(window, window.decorView)
            if (setNavigationBarColor) {
                insetController.isAppearanceLightNavigationBars =
                    !Theme.usingNightMode() // surface-colored bars (round 13): dark icons by day
                @Suppress("DEPRECATION")
                window.navigationBarColor = getColorAttr(android.R.attr.colorBackground)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = true
                }
            } else {
                insetController.isAppearanceLightNavigationBars = !Theme.usingNightMode()
            }
            insetController.isAppearanceLightStatusBars =
                !Theme.usingNightMode() // surface-colored bars (round 13): dark icons by day
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            findViewById<AppBarLayout>(R.id.appbar)?.apply {
                updatePadding(
                    top = bars.top,
                    left = bars.left,
                    right = bars.right,
                )
            }
            insets
        }
    }

    /** round 24: 触感反馈 for every tap on this screen (see [HapticTouch]) */
    private val hapticTracker = HapticTouch.Tracker()

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        hapticTracker.onTouch(window.peekDecorView(), ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onContentChanged() {
        super.onContentChanged()
        findViewById<View>(R.id.appbar)?.let { applyTopBarInsets(it) }
        installAnimatedBackground()
        showCrossfade()
    }

    /**
     * Round 17: applies an appearance change (color scheme, night mode, background, scale) by
     * recreating the screen without the white flash: a picture of the screen as it is now is laid
     * over the recreated one and fades out, so the old look crossfades into the new one.
     */
    fun recreateSmoothly() {
        crossfadeSnapshot = try {
            val decor = window.decorView
            if (decor.width > 0 && decor.height > 0) {
                Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888).also {
                    decor.draw(Canvas(it))
                }
            } else null
        } catch (e: Throwable) {
            Logs.w(e)
            null
        }
        crossfadeTime = SystemClock.uptimeMillis()
        ActivityCompat.recreate(this)
    }

    private fun showCrossfade() {
        val snapshot = crossfadeSnapshot ?: return
        crossfadeSnapshot = null
        if (SystemClock.uptimeMillis() - crossfadeTime > CROSSFADE_MAX_AGE_MS) return
        val decor = window.decorView as? ViewGroup ?: return
        val cover = ImageView(this).apply {
            setImageBitmap(snapshot)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        decor.addView(
            cover,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        cover.animate()
            .alpha(0f)
            .setStartDelay(CROSSFADE_DELAY_MS)
            .setDuration(CROSSFADE_DURATION_MS)
            .withEndAction {
                decor.removeView(cover)
                cover.setImageDrawable(null)
            }
            .start()
    }

    private fun installAnimatedBackground() {
        if (!animatedBackground) return
        val content = findViewById<ViewGroup>(android.R.id.content) ?: return
        val existing = (0 until content.childCount).map { content.getChildAt(it) }
            .firstOrNull { it is AnimatedBackgroundView } as? AnimatedBackgroundView
        if (existing != null) {
            backgroundView = existing
            cardAlpha = Appearance.cardOpacityAlpha()
        } else {
            val background = Appearance.activeBackground()
            if (background == Appearance.BackgroundType.NONE) return
            val view = AnimatedBackgroundView(this, background, DataStore.uiBackgroundParallax)
            content.addView(
                view, 0,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            backgroundView = view
            cardAlpha = Appearance.cardOpacityAlpha()
        }
        clearBarBackground(findViewById(R.id.appbar))
    }

    /**
     * the top bar area shows the animated background (the bar's pills stay opaque). Round 19: under
     * Re-NekoBox's top scrim (the window color at 85 % under the status bar, fading out smoothly by
     * the bottom of the bar), so the clock and battery stay readable and the bar blends into the page.
     */
    fun clearBarBackground(appBar: View?) {
        if (backgroundView == null || appBar == null) return
        val base = getColorAttr(android.R.attr.colorBackground)
        val steps = 16
        val colors = IntArray(steps + 1) { i ->
            val t = i / steps.toFloat()
            val smooth = t * t * (3f - 2f * t)
            val alpha = (Color.alpha(base) * 0.85f * (1f - smooth)).toInt().coerceIn(0, 255)
            Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
        }
        appBar.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.showIcons() // round 16: an icon on every overflow / sub menu row (Re-NekoBox)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun setTheme(resId: Int) {
        super.setTheme(resId)

        themeResId = resId
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        if (newConfig.uiMode != uiMode) {
            uiMode = newConfig.uiMode

            if (DataStore.appTheme == Theme.BLACK) {
                Theme.apply(this)
            }

            ActivityCompat.recreate(this)
        }
    }

    fun snackbar(@StringRes resId: Int): Snackbar = snackbar("").setText(resId).apply {
        view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).apply {
            maxLines = 10
        }
    }
    fun snackbar(text: CharSequence): Snackbar = snackbarInternal(text).apply {
        view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).apply {
            maxLines = 10
        }
    }

    internal open fun snackbarInternal(text: CharSequence): Snackbar = throw NotImplementedError()

    open val onBackPressedCallback: OnBackPressedCallback? get() = null

    companion object {
        // round 17: the picture of the screen being recreated (recreateSmoothly), shown once
        private var crossfadeSnapshot: Bitmap? = null
        private var crossfadeTime = 0L
        private const val CROSSFADE_MAX_AGE_MS = 5_000L
        private const val CROSSFADE_DELAY_MS = 60L
        private const val CROSSFADE_DURATION_MS = 320L

        /**
         * Round 18: the top bar pads itself for the status bar (and side cutouts). The activity-wide
         * listener only found the first "appbar" of the window: since round 17 keeps the node page
         * alive (hidden) under the other pages of MainActivity, that was always the node page's bar,
         * so the bars of 分组 / 路由 / 设置 / 日志 / 流量 ... stayed under the status bar.
         */
        fun applyTopBarInsets(appBar: View) {
            ViewCompat.setOnApplyWindowInsetsListener(appBar) { v, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                v.updatePadding(top = bars.top, left = bars.left, right = bars.right)
                insets
            }
            // a page added after the window got its insets has to ask for them again
            if (appBar.isAttachedToWindow) {
                ViewCompat.requestApplyInsets(appBar)
            } else {
                appBar.doOnAttach { ViewCompat.requestApplyInsets(it) }
            }
        }
    }

}