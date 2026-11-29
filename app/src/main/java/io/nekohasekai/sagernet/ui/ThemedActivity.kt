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
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2pxf
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.SkinManager
import io.nekohasekai.sagernet.utils.Theme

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

    /** True when this activity draws the background skin (then [skinLook] says how cards and bars are drawn). */
    var skinApplied = false
        private set
    var skinLook: SkinManager.Look? = null
        private set
    /** True when the window background is the transparent skin overlay (the activity may show the skin). */
    var skinWanted = false
        private set
    private var skinGeneration = 0
    // false while the current page is outside 应用范围 (MainActivity under 仅主页)
    private var skinPageActive = true
    private var skinStarted = false

    /** The skin settings page always previews the skin, whatever the scope. */
    open val skinAlways = false

    /** Whether a page (a top-level [ToolbarFragment]) shows the skin. MainActivity limits 仅主页 to its node list. */
    open fun skinAllowsPage(fragment: Fragment): Boolean = true

    /** Called after the skin was switched on or off for the current page, or its look changed. */
    open fun onSkinStateChanged() {}

    override fun attachBaseContext(newBase: Context) {
        // 字体大小 (100 % = the base context untouched)
        super.attachBaseContext(SkinManager.wrapFontScale(newBase))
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
        skinWanted = type == Type.Default && SkinManager.wants(this)
        if (skinWanted) {
            // transparent window background in the theme, so nothing solid is drawn under the skin
            theme.applyStyle(R.style.ThemeOverlay_SagerNet_Skin, true)
            // a page switch (also the page restored in super.onCreate) decides whether the skin shows;
            // pre-attach runs before the page builds any view, so its cards and bars come out right
            supportFragmentManager.registerFragmentLifecycleCallbacks(object :
                FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentPreAttached(fm: FragmentManager, f: Fragment, context: Context) {
                    if (f is ToolbarFragment) setSkinPage(skinAllowsPage(f))
                }
            }, false)
            // settings lists (also nested ones) draw their text straight on the background: give them one
            // frosted panel behind their rows
            supportFragmentManager.registerFragmentLifecycleCallbacks(object :
                FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
                    if (f is PreferenceFragmentCompat && skinApplied) SkinManager.stylePanelList(f.listView)
                }
            }, true)
        }
        Theme.applyNightTheme()

        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // https://stackoverflow.com/questions/79319740/edge-to-edge-doesnt-work-when-activity-recreated-or-appcompatdelegate-setdefaul
            // BAKLAVA and later VANILLA_ICE_CREAM have fixed this
            // set this before super.onCreate(savedInstanceState)
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }

        super.onCreate(savedInstanceState)
        uiMode = resources.configuration.uiMode
        skinGeneration = SkinManager.generation
        if (skinWanted) applySkinBackground()
        skinStarted = true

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
                    if (DataStore.appTheme == Theme.BLACK) !Theme.usingNightMode() else false
                @Suppress("DEPRECATION")
                window.navigationBarColor = getColorAttr(androidx.appcompat.R.attr.colorPrimaryDark)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = true
                }
            } else {
                insetController.isAppearanceLightNavigationBars = !Theme.usingNightMode()
            }
            insetController.isAppearanceLightStatusBars =
                if (DataStore.appTheme == Theme.BLACK) !Theme.usingNightMode() else false
        }
        if (skinApplied) {
            applySkinSystemBars()
            // layouts set through the constructor are already in place
            findViewById<View>(android.R.id.content)?.let { styleSkinBars(it) }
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

    private fun setSkinPage(active: Boolean) {
        if (skinPageActive == active) return
        skinPageActive = active
        if (skinStarted) {
            applySkinBackground()
            applySkinSystemBars()
        }
    }

    private fun applySkinBackground() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val bitmap = if (skinPageActive) SkinManager.bitmap(night) else null
        if (bitmap != null) {
            window.setBackgroundDrawable(SkinManager.createDrawable(bitmap))
            skinApplied = true
            skinLook = SkinManager.look(this)
        } else {
            // the image could not be read: plain background instead of a transparent window
            window.setBackgroundDrawable(ColorDrawable(com.google.android.material.color.MaterialColors.getColor(
                this, android.R.attr.colorBackground, 0
            )))
            skinApplied = false
            skinLook = null
        }
        onSkinStateChanged()
    }

    /** A skin setting changed on this screen and is already shown here: no recreate on resume. */
    fun skinChangedHere() {
        skinGeneration = SkinManager.generation
    }

    /** Live preview from the 背景皮肤 sliders: [bitmap] with [veil] drawn on top, no re-processing. */
    fun showSkinPreview(bitmap: Bitmap, veil: Int) {
        if (!skinApplied) return
        window.setBackgroundDrawable(SkinManager.createDrawable(bitmap, veil))
    }

    /**
     * A card / toolbar setting changed on this screen (背景皮肤 page): recompute the look, restyle the bars
     * and redraw the lists, without re-baking or recreating.
     */
    fun refreshSkinLook() {
        if (!skinApplied) return
        skinLook = SkinManager.look(this)
        onSkinStateChanged()
        findViewById<View>(android.R.id.content)?.let { root ->
            styleSkinBars(root)
            fun walk(v: View) {
                if (v is androidx.recyclerview.widget.RecyclerView) v.invalidate()
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(root)
        }
    }

    override fun onContentChanged() {
        super.onContentChanged()
        if (skinApplied) findViewById<View>(android.R.id.content)?.let { styleSkinBars(it) }
    }

    /**
     * 工具栏不透明度: the app bar (which also lies behind the status bar, edge-to-edge) and the tab strip
     * under [root] get colorPrimary at the chosen opacity. Only while this page shows the skin; the
     * views of other pages are left exactly as inflated.
     */
    fun styleSkinBars(root: View) {
        if (!skinApplied) return
        val look = skinLook ?: return
        val primary = getColorAttr(androidx.appcompat.R.attr.colorPrimary)
        val translucent = look.barTranslucent
        root.findViewById<AppBarLayout>(R.id.appbar)?.let { bar ->
            // 毛玻璃: frost + colorPrimary tint lined up with the window; otherwise colorPrimary at 工具栏不透明度
            if (translucent) bar.background = SkinManager.barBackground(bar, look) else bar.setBackgroundColor(primary)
            if (translucent) {
                bar.stateListAnimator = null // its elevation shadow would show through
                bar.elevation = 0f
            } else {
                bar.elevation = dp2pxf(4)
            }
            bar.findViewById<View>(R.id.toolbar)?.let { toolbar ->
                if (translucent) toolbar.background = null else toolbar.setBackgroundColor(primary)
                // halo only as a fallback when the bar tint is too thin to carry white text
                if (look.barShadow) toolbar.post { SkinManager.applyTextShadow(toolbar) }
            }
        }
        for (id in intArrayOf(R.id.group_tab, R.id.tools_tab, R.id.traffic_tab)) {
            root.findViewById<View>(id)?.let { tab ->
                if (translucent) tab.background = SkinManager.barBackground(tab, look) else tab.setBackgroundColor(primary)
                tab.elevation = if (translucent) 0f else dp2pxf(4)
            }
        }
    }

    /** Navigation bar color (only used with 设置导航栏颜色) follows 工具栏不透明度 on skinned pages. */
    private fun applySkinSystemBars() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !setNavigationBarColor) return
        val base = getColorAttr(androidx.appcompat.R.attr.colorPrimaryDark)
        @Suppress("DEPRECATION")
        val alpha = skinLook?.takeIf { skinApplied }?.let { Color.alpha(it.bottomBarColor) } ?: 255
        window.navigationBarColor = androidx.core.graphics.ColorUtils.setAlphaComponent(base, Color.alpha(base) * alpha / 255)
    }

    /**
     * After a skin change made on this screen: swap the background in place when possible,
     * otherwise recreate. Other activities pick the change up in onResume.
     */
    fun refreshSkin(recreateNeeded: Boolean = false) {
        skinGeneration = SkinManager.generation
        val wantedNow = type == Type.Default && SkinManager.wants(this)
        if (recreateNeeded || wantedNow != skinWanted) {
            ActivityCompat.recreate(this)
        } else if (wantedNow) {
            applySkinBackground()
            applySkinSystemBars()
            findViewById<View>(android.R.id.content)?.let { styleSkinBars(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        if (skinGeneration != SkinManager.generation) {
            // skin or font size changed elsewhere (e.g. on the skin settings page)
            skinGeneration = SkinManager.generation
            ActivityCompat.recreate(this)
        }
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

}